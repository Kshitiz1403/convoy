package app.convoy

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Two riders with the same name: noticed when joining and when renaming, without locking out someone who reinstalled. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class NamesTest {
    @get:Rule val compose = createComposeRule()

    private val now = Fake.NOW
    private fun rider(uid: String, name: String, ts: Long = 0, seen: Long = 0, riding: Boolean = false) =
        Rider(uid, name, null, null, 0.0, null, ts, null, riding, seen = seen)

    @Test fun `however it's typed, it's the same name`() {
        val rahul = rider("r1", "Rahul K")
        for (typed in listOf("Rahul K", "rahul k", " Rahul  K ", "RAHUL K")) assertEquals(typed, rahul, Names.taken(typed, listOf(rahul), "me"))
        for (other in listOf("Rahul", "Rahul S", "", "  ")) assertNull(other, Names.taken(other, listOf(rahul), "me"))
    }

    @Test fun `my own name isn't taken, by me`() = assertNull(Names.taken("Asha", listOf(rider("me", "Asha")), "me"))

    @Test fun `someone without a name doesn't stand in the way`() = assertNull(Names.taken("", listOf(rider("r1", "")), "me"))

    @Test fun `with several, it's about the one heard from last`() {
        val old = rider("r1", "Rahul", ts = now - 1_000_000)
        val latest = rider("r2", "Rahul", seen = now - 1_000)
        assertEquals(latest, Names.taken("Rahul", listOf(old, latest), "me"))
    }

    @Test fun `when they were here, to tell whether that was me`() {
        val hour = 3_600_000L
        fun said(ago: Long, riding: Boolean = false) = Names.lastHere(rider("r1", "Rahul", ts = now - ago, riding = riding), now)
        assertEquals("Riding right now", said(5_000, riding = true))
        assertEquals("Last here less than an hour ago", said(5_000))
        assertEquals("Last here 1 hour ago", said(hour))
        assertEquals("Last here 23 hours ago", said(23 * hour))
        assertEquals("Last here 1 day ago", said(47 * hour))
        assertEquals("a ride that was never ended", "Last here 12 days ago", said(12 * 24 * hour, riding = true))
        assertNull(Names.lastHere(rider("r1", "Rahul"), now))
    }

    private val did = mutableListOf<String>()
    private fun settle() = compose.mainClock.advanceTimeBy(900)

    private var same by mutableStateOf<Rider?>(null)
    private fun ask(other: Rider, typed: String = "rahul") {
        same = other
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ConvoyTheme {
                BottomCard(same, { "Is that you?" }, { did += "closed" }, {}) {
                    SameNameCard(it, Color.Red, typed, now, { did += "me" }, { name -> did += "join $name" }, { did += "closed" })
                }
            }
        }
        settle()
    }
    private fun tap(tag: String) { compose.onNodeWithTag(tag, useUnmergedTree = true).performClick(); settle() }
    private fun type(text: String) { compose.onNodeWithTag("new_name").performTextReplacement(text); settle() }

    @Test fun `that's me - joins right away`() {
        ask(rider("r1", "Rahul", ts = now - 12 * 86_400_000L))
        compose.onNodeWithText("There's already a Rahul in this group").assertExists()
        compose.onNodeWithText("Last here 12 days ago").assertExists()
        tap("same_me")
        assertEquals(listOf("me"), did)
    }

    @Test fun `someone else - another name, and what friends will hear`() {
        ask(rider("r1", "Rahul"))
        tap("same_not_me")
        assertEquals("goes on from what was typed", "rahul ", compose.onNodeWithTag("new_name").fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        compose.onNodeWithTag("name_join").assertIsNotEnabled()
        type("Rahul K")
        compose.onNodeWithTag("name_note").assertTextContains("Halt! Rahul K needs fuel.", substring = true)
        tap("name_join")
        assertEquals(listOf("join Rahul K"), did)
    }

    @Test fun `the same name again, or none, won't do`() {
        ask(rider("r1", "Rahul"))
        tap("same_not_me")
        for (no in listOf("Rahul", " RAHUL ", "", "  ")) {
            type(no)
            compose.onNodeWithTag("name_join").assertIsNotEnabled()
        }
        type("a name that's far too long for this")
        assertEquals("not more than fits", "  ", compose.onNodeWithTag("new_name").fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    @Test fun `back to the question`() {
        ask(rider("r1", "Rahul"))
        tap("same_not_me")
        tap("name_back")
        tap("same_me")
        assertEquals(listOf("me"), did)
    }

    @Test fun `the next name is taken too - it asks about that one`() {
        ask(rider("r1", "Rahul"))
        tap("same_not_me")
        compose.runOnUiThread { same = rider("r2", "Rahul K"); Snapshot.sendApplyNotifications() }
        settle()
        compose.onNodeWithText("There's already a Rahul K in this group").assertExists()
    }

    @Test fun `close - nothing happens`() {
        ask(rider("r1", "Rahul"))
        tap("card_close")
        assertEquals(listOf("closed"), did)
    }

    private val actions = object : NoActions() { override fun setName(name: String) { did += "name $name" } }
    private fun settings(myName: String = "Asha") {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(Fake.riding, Fake.settings.copy(name = myName), actions, FakeMap, null, RidePage.SETTINGS) } }
        settle()
    }
    private fun rename(to: String) { compose.onNodeWithTag("my_name").performTextReplacement(to); settle() }
    private fun leave() { compose.onNodeWithContentDescription("Back").performClick(); settle() }

    @Test fun `renaming to a friend's name is refused`() {
        settings()
        rename("ravi")
        compose.onNodeWithText("There's already a Ravi in this group, so your name stays Asha.").assertExists()
        leave()
        assertEquals(emptyList<String>(), did)
    }

    @Test fun `unless that was me, before I reinstalled`() {
        settings()
        rename("Ravi")
        compose.onNodeWithTag("name_me").performClick()
        settle()
        compose.onNodeWithTag("name_me").assertDoesNotExist()
        leave()
        assertEquals(listOf("name Ravi"), did)
    }

    @Test fun `that was about one name, not about the next`() {
        settings()
        rename("Ravi")
        compose.onNodeWithTag("name_me").performClick()
        rename("Meera")
        compose.onNodeWithTag("name_me").assertExists()
        leave()
        assertEquals(emptyList<String>(), did)
    }

    @Test fun `any other name is fine`() {
        settings()
        rename("  Asha  K ")
        compose.onNodeWithTag("name_me").assertDoesNotExist()
        leave()
        assertEquals(listOf("name Asha K"), did)
    }

    @Test fun `already the same as a friend's - only a new name is looked at`() {
        settings("Ravi")
        compose.onNodeWithTag("name_me").assertDoesNotExist()
        rename("RAVI")
        compose.onNodeWithTag("name_me").assertDoesNotExist()
    }
}
