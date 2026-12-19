package app.convoy

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.TimeZone

/** SOS by text: when it's sent, what it says (always with the time), and who gets it. */
@RunWith(RobolectricTestRunner::class) // for a real org.json
@Config(application = Application::class, sdk = [36])
class SosTextsTest {
    private val india: TimeZone = TimeZone.getTimeZone("Asia/Kolkata")
    private val start = 1_765_100_000_000L // 7 Dec 2025, 15:03 in India
    private val me = "asha"

    private fun sos(id: String = "s1", uid: String = me, reason: Reason = Reason.SOS, ts: Long = start + 60_000, cancelled: Boolean = false, crash: Boolean = false) =
        Halt(id, uid, "Asha", reason, 18.52, 73.85, ts, cancelled, crash)

    // --- when ---

    private val nothing = emptyList<SosTextDue>()

    @Test fun `an SOS is texted after 30 seconds, once, to my contacts and to friends without it`() {
        val f = SosTexting(startedAt = start)
        assertEquals(nothing, f.due(listOf(sos()), me, now = start + 61_000))
        assertEquals(nothing, f.due(listOf(sos()), me, now = start + 61_000 + 29_000))
        assertEquals(listOf(SosTextDue(sos(), contacts = true, friends = true)), f.due(listOf(sos()), me, now = start + 61_000 + 30_000))
        assertEquals(nothing, f.due(listOf(sos()), me, now = start + 200_000))
    }

    @Test fun `after a crash my contacts get it at once, and friends still have 30 seconds to confirm`() {
        val f = SosTexting(startedAt = start)
        val crash = sos(crash = true)
        assertEquals(listOf(SosTextDue(crash, contacts = true, friends = false)), f.due(listOf(crash), me, now = start + 61_000))
        assertEquals(nothing, f.due(listOf(crash), me, now = start + 70_000))
        assertEquals(listOf(SosTextDue(crash, contacts = false, friends = true)), f.due(listOf(crash), me, now = start + 91_000))
        assertEquals(nothing, f.due(listOf(crash), me, now = start + 200_000))
    }

    @Test fun `an SOS cancelled in time isn't texted`() {
        val f = SosTexting(startedAt = start)
        f.due(listOf(sos()), me, now = start + 61_000)
        assertEquals(nothing, f.due(listOf(sos(cancelled = true)), me, now = start + 100_000))
    }

    @Test fun `only my own SOS calls - not a friend's, not a halt, not one from before the ride`() {
        val f = SosTexting(startedAt = start)
        val others = listOf(
            sos(id = "friend", uid = "ravi"),
            sos(id = "halt", reason = Reason.HALT),
            sos(id = "old", ts = start - AlertEngine.GRACE_MS - 1),
        )
        f.due(others, me, now = start)
        assertEquals(nothing, f.due(others, me, now = start + 120_000))
    }

    @Test fun `a texted SOS that's cancelled afterwards is followed up once, an untexted one isn't`() {
        val f = SosTexting(startedAt = start)
        val both = listOf(sos(cancelled = true), sos(id = "s2", cancelled = true))
        assertEquals(listOf("s1"), f.cancelledAfterTexting(both, texted = setOf("s1")).map { it.id })
        assertEquals(emptyList<Halt>(), f.cancelledAfterTexting(both, texted = setOf("s1")))
    }

    @Test fun `the card says who will be texted while it can still be stopped`() {
        val mum = listOf(SosContact("Mum", "1234567"))
        val h = sos(ts = start)
        assertEquals("Mum will be texted in a moment, unless you cancel", SosText.soon(h, texting = true, contacts = mum, now = start + 10_000))
        assertNull("too late", SosText.soon(h, true, mum, start + 31_000))
        assertNull("texts are off", SosText.soon(h, false, mum, start))
        assertNull("nobody to text", SosText.soon(h, true, emptyList(), start))
        assertNull("a crash: at once", SosText.soon(sos(ts = start, crash = true), true, mum, start))
    }

    // --- what ---

    @Test fun `the text says who, when, what happened and where`() {
        val text = SosText.message("Asha", crash = true, sosAt = start, lat = 18.52040, lng = 73.85670, fixAt = start - 5_000, zone = india)
        assertEquals("SOS from Asha (Convoy) at 3:03 PM, 7 Dec: may have crashed. Location: https://maps.google.com/?q=18.52040,73.85670", text)
        assertTrue("fits one text message", text.length <= 160)
    }

    @Test fun `a manual SOS needs help, an old location says how old, no location says so`() {
        val stale = SosText.message("Asha", crash = false, sosAt = start, lat = 18.5204, lng = 73.8567, fixAt = start - 10 * 60_000, zone = india)
        assertTrue(stale, stale.contains(": needs help."))
        assertTrue(stale, stale.endsWith("(as of 2:53 PM)"))
        val none = SosText.message("Asha", crash = false, sosAt = start, lat = null, lng = null, fixAt = null, zone = india)
        assertTrue(none, none.endsWith("Location unknown."))
    }

    @Test fun `the cancellation text has its own time`() {
        assertEquals("Asha cancelled their Convoy SOS at 3:13 PM, 7 Dec.", SosText.cancelled("Asha", start + 10 * 60_000, india))
    }

    // --- who ---

    private fun rider(uid: String, phone: String?) = Rider(uid, uid, null, null, 0.0, null, 0, null, riding = false, phone = phone)

    private val riders = listOf(
        rider("asha", "+91 98765 00001"),          // me
        rider("ravi", "+91 98765-43210"),
        rider("meera", null),                       // hasn't added one
        rider("kabir", "09812345678"),
    )

    @Test fun `friends with a number whose phone doesn't have it, never me`() {
        assertEquals(listOf("ravi", "kabir"), SosText.friends(riders, "asha", got = emptySet()).map { it.name })
        assertEquals(listOf("kabir"), SosText.friends(riders, "asha", got = setOf("ravi")).map { it.name })
        assertEquals(emptyList<SosContact>(), SosText.friends(riders, "asha", got = setOf("ravi", "kabir")))
    }

    @Test fun `everyone once, not my own number, and nobody who has it already`() {
        val people = listOf(
            SosContact("Mum", "+91 99999 11111"),
            SosContact("ravi", "+91 98765-43210"),
            SosContact("Ravi again", "9876543210"),       // the same, written differently
            SosContact("", "98765 00001"),               // my own
            SosContact("a typo", "12"),
        )
        val mum = SosContact("Mum", "+919999911111")
        val ravi = SosContact("ravi", "+919876543210")
        assertEquals(listOf(mum, ravi), SosText.recipients(people, myNumber = "+91 98765 00001"))
        assertEquals(listOf(ravi), SosText.recipients(people, myNumber = "+91 98765 00001", already = listOf(mum)))
    }

    @Test fun `says who by name, or how many`() {
        fun p(vararg names: String) = names.map { SosContact(it, "1234567") }
        assertEquals("Mum", SosText.who(p("Mum")))
        assertEquals("Mum, Ravi and Meera", SosText.who(p("Mum", "Ravi", "Meera")))
        assertEquals("4 people", SosText.who(p("Mum", "Ravi", "Meera", "Kabir")))
        assertEquals("2 people", SosText.who(p("Mum", "")))
        assertEquals("1 person", SosText.who(p("")))
    }

    @Test fun `numbers are cleaned to digits and a leading plus`() {
        assertEquals("+919876543210", SosText.clean(" +91 (98765) 43-210 "))
        assertEquals("09876543210", SosText.clean("098765 43210"))
    }

    @Test fun `who was texted is kept, so that they hear of it being cancelled`() {
        val prefs = Prefs(ApplicationProvider.getApplicationContext())
        assertEquals(emptyMap<String, List<SosContact>>(), prefs.sosTextedTo)
        val mum = SosContact("Mum", "+919999911111")
        prefs.sosTextedTo += "s1" to listOf(mum, SosContact("", "5556"))
        prefs.sosTextedTo += "s2" to listOf(mum)
        prefs.sosTextedTo -= "s1"
        assertEquals(mapOf("s2" to listOf(mum)), prefs.sosTextedTo)
        assertEquals(5, SosContacts.parseTexted(SosContacts.textedToJson((1..9).associate { "s$it" to listOf(mum) })).size)
        assertEquals(emptyMap<String, List<SosContact>>(), SosContacts.parseTexted("not json"))
    }

    @Test fun `extra numbers survive being stored, and an unreadable list starts empty`() {
        val list = listOf(SosContact("Mum", "+919999911111"), SosContact("", "5556"))
        assertEquals(list, SosContacts.parse(SosContacts.toJson(list)))
        assertEquals(emptyList<SosContact>(), SosContacts.parse("not json"))
        assertEquals(emptyList<SosContact>(), SosContacts.parse(null))
    }
}
