package app.convoy

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The groups I'm in, as this phone keeps them. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class GroupsTest {
    private val now = 1_800_000_000_000L
    private val app: Application = ApplicationProvider.getApplicationContext()
    private fun rider(uid: String, name: String = uid, riding: Boolean = false, ts: Long = now) = Rider(uid, name, 18.5, 73.8, 0.0, 80, ts, null, riding)
    private val sunday = MyGroup("K7QX2M", listOf("Meera", "Ravi"), rodeAt = 7, openedAt = 20)
    private val office = MyGroup("P4WN8Q", listOf("Kabir"), openedAt = 30)

    @Test fun `the one group from before there were several is on the list`() {
        app.getSharedPreferences("convoy", Context.MODE_PRIVATE).edit().putString("group", "AE7CRX").commit()
        assertEquals(listOf(MyGroup("AE7CRX")), Prefs(app).groups)
    }

    @Test fun `they're kept on the phone`() {
        val prefs = Prefs(app)
        assertEquals(emptyList<MyGroup>(), prefs.groups)
        prefs.groupCode = "P4WN8Q"
        prefs.groups = listOf(sunday, office)
        assertEquals(listOf(sunday, office), Prefs(app).groups)
    }

    @Test fun `a damaged list still has the open group`() {
        assertEquals(emptyList<MyGroup>(), Groups.parse("""[{"code": "K7"""))
        assertEquals(emptyList<MyGroup>(), Groups.parse(null))
        assertEquals(listOf(MyGroup("K7QX2M")), Groups.with(Groups.parse("oops"), "K7QX2M"))
    }

    @Test fun `joining adds one, and opening it doesn't add it again`() {
        val joined = Groups.opened(listOf(sunday), "P4WN8Q", 40)
        assertEquals(listOf(sunday, MyGroup("P4WN8Q", openedAt = 40)), joined)
        assertEquals(listOf(sunday.copy(openedAt = 50), MyGroup("P4WN8Q", openedAt = 40)), Groups.opened(joined, "K7QX2M", 50))
    }

    @Test fun `after leaving one, it's back to the one I was in last`() {
        val third = MyGroup("AE7CRX", openedAt = 10)
        assertEquals("K7QX2M", Groups.next(Groups.without(listOf(third, sunday, office), "P4WN8Q"))?.code)
        assertNull("that was the only one", Groups.next(Groups.without(listOf(sunday), "K7QX2M")))
    }

    @Test fun `who's in a group is kept as it's heard, the other groups stay as they were`() {
        val riders = listOf(rider("me", "Asha"), rider("r", "Ravi"), rider("k", "Kabir", ts = now - 5))
        val heard = Groups.heard(listOf(sunday, office), "P4WN8Q", riders, "me")
        assertEquals(listOf(sunday, office.copy(friends = listOf("Kabir", "Ravi"), rodeAt = now)), heard)
        val again = Groups.heard(heard, "P4WN8Q", riders.map { it.copy(ts = now + 60_000) }, "me")
        assertEquals("a position isn't worth writing down", heard, again)
        assertEquals("nobody's left", listOf("Kabir" to emptyList<String>()), Groups.heard(listOf(office), "P4WN8Q", emptyList(), "me").map { "Kabir" to it.friends })
    }

    @Test fun `friends read the same way every time, and someone who reinstalled is there once`() {
        val riders = listOf(rider("z", "ravi"), rider("a", "Zoya"), rider("old", "Ravi"), rider("me", "Asha"), rider("x", "?"), rider("k", "Kabir"))
        assertEquals(listOf("Kabir", "ravi", "Zoya"), Groups.friends(riders, "me"))
        assertEquals("nor am I my own friend", listOf("Kabir", "ravi", "Zoya"), Groups.friends(riders + rider("before", "asha"), "me"))
    }

    @Test fun `riding means a position from just now`() {
        val riders = listOf(rider("r", "Ravi", riding = true), rider("m", "Meera", riding = true, ts = now - Thresholds.STALE_MS - 1), rider("k", "Kabir"))
        assertEquals(listOf("Ravi"), Groups.riding(riders, "me", now))
    }

    @Test fun `the others are listed with someone riding first, then the latest one`() {
        val third = MyGroup("AE7CRX", openedAt = 25)
        assertEquals(listOf("P4WN8Q", "AE7CRX"), Groups.others(listOf(sunday, third, office), "K7QX2M", emptyMap()).map { it.code })
        assertEquals(listOf("AE7CRX", "P4WN8Q"), Groups.others(listOf(sunday, third, office), "K7QX2M", mapOf("AE7CRX" to listOf("Zoya"))).map { it.code })
    }

    @Test fun `a push says which group it's from, without naming the sender twice`() {
        assertEquals("your group with Ravi", Groups.from(sunday, "Meera"))
        assertEquals("your group with Meera and Ravi", Groups.from(sunday, "Somebody new"))
        assertEquals("group P4WN8Q", Groups.from(office, "Kabir"))
    }

    @Test fun `a name counts as taken in any of my groups`() {
        val riders = listOf(rider("me", "Asha"), rider("r", "Ravi"))
        assertEquals(Namesake("Ravi", "this group"), Groups.namesake("ravi ", riders, "me", listOf(office)))
        assertEquals(Namesake("Kabir", "group P4WN8Q"), Groups.namesake("KABIR", riders, "me", listOf(office)))
        assertNull(Groups.namesake("Asha", riders, "me", listOf(office)))
    }

    @Test fun `a group goes by who's in it, or else by its code`() {
        fun label(vararg names: String) = Groups.label(MyGroup("K7QX2M", names.toList()))
        assertEquals("K7QX2M", label())
        assertEquals("Ravi", label("Ravi"))
        assertEquals("Meera and Ravi", label("Meera", "Ravi"))
        assertEquals("Kabir, Meera and Ravi", label("Kabir", "Meera", "Ravi"))
        assertEquals("Kabir, Meera and 2 more", label("Kabir", "Meera", "Ravi", "Zoya"))
    }
}
