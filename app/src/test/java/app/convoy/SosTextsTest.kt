package app.convoy

import android.app.Application
import org.junit.Assert.assertEquals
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

    private fun ack(id: String, vararg uids: String) = mapOf(id to uids.associateWith { start })

    // --- when ---

    @Test fun `an SOS no friend's phone confirms is texted after 30 seconds, once`() {
        val f = SosFallback(startedAt = start)
        assertEquals(emptyList<Halt>(), f.due(listOf(sos()), emptyMap(), me, now = start + 61_000))
        assertEquals(emptyList<Halt>(), f.due(listOf(sos()), emptyMap(), me, now = start + 61_000 + 29_000))
        assertEquals(listOf("s1"), f.due(listOf(sos()), emptyMap(), me, now = start + 61_000 + 30_000).map { it.id })
        assertEquals(emptyList<Halt>(), f.due(listOf(sos()), emptyMap(), me, now = start + 200_000))
    }

    @Test fun `an SOS a friend's phone confirmed is never texted`() {
        val f = SosFallback(startedAt = start)
        f.due(listOf(sos()), emptyMap(), me, now = start + 61_000)
        assertEquals(emptyList<Halt>(), f.due(listOf(sos()), ack("s1", "ravi"), me, now = start + 100_000))
    }

    @Test fun `my own phone's confirmation doesn't count`() {
        val f = SosFallback(startedAt = start)
        f.due(listOf(sos()), ack("s1", me), me, now = start + 61_000)
        assertEquals(1, f.due(listOf(sos()), ack("s1", me), me, now = start + 100_000).size)
    }

    @Test fun `an SOS cancelled in time isn't texted`() {
        val f = SosFallback(startedAt = start)
        f.due(listOf(sos()), emptyMap(), me, now = start + 61_000)
        assertEquals(emptyList<Halt>(), f.due(listOf(sos(cancelled = true)), emptyMap(), me, now = start + 100_000))
    }

    @Test fun `only my own SOS calls - not a friend's, not a halt, not one from before the ride`() {
        val f = SosFallback(startedAt = start)
        val others = listOf(
            sos(id = "friend", uid = "ravi"),
            sos(id = "halt", reason = Reason.HALT),
            sos(id = "old", ts = start - AlertEngine.GRACE_MS - 1),
        )
        f.due(others, emptyMap(), me, now = start)
        assertEquals(emptyList<Halt>(), f.due(others, emptyMap(), me, now = start + 120_000))
    }

    @Test fun `a texted SOS that's cancelled afterwards is followed up once, an untexted one isn't`() {
        val f = SosFallback(startedAt = start)
        f.due(listOf(sos(), sos(id = "s2")), ack("s2", "ravi"), me, now = start + 61_000)
        f.due(listOf(sos(), sos(id = "s2")), ack("s2", "ravi"), me, now = start + 100_000)
        val both = listOf(sos(cancelled = true), sos(id = "s2", cancelled = true))
        assertEquals(listOf("s1"), f.cancelledAfterTexting(both).map { it.id })
        assertEquals(emptyList<Halt>(), f.cancelledAfterTexting(both))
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

    @Test fun `friends with a number and my extra numbers, each once, never me`() {
        val riders = listOf(
            rider("asha", "+91 98765 00001"),          // me
            rider("ravi", "+91 98765-43210"),
            rider("meera", null),                       // hasn't added one
            rider("kabir", "09812345678"),
        )
        val contacts = listOf(
            SosContact("Mum", "+91 99999 11111"),
            SosContact("Ravi again", "9876543210"),       // same as Ravi's, written differently
            SosContact("", "98765 00001"),               // my own number
        )
        assertEquals(
            listOf("+919876543210", "09812345678", "+919999911111"),
            SosText.recipients(riders, myId = "asha", myNumber = "+91 98765 00001", contacts = contacts),
        )
    }

    @Test fun `numbers are cleaned to digits and a leading plus`() {
        assertEquals("+919876543210", SosText.clean(" +91 (98765) 43-210 "))
        assertEquals("09876543210", SosText.clean("098765 43210"))
    }

    @Test fun `extra numbers survive being stored, and an unreadable list starts empty`() {
        val list = listOf(SosContact("Mum", "+919999911111"), SosContact("", "5556"))
        assertEquals(list, SosContacts.parse(SosContacts.toJson(list)))
        assertEquals(emptyList<SosContact>(), SosContacts.parse("not json"))
        assertEquals(emptyList<SosContact>(), SosContacts.parse(null))
    }
}
