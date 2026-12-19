package app.convoy

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Hold to talk: what gets played and when, and the button. (Recording and playing need a phone.) */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class TalkTest {
    @get:Rule val compose = createComposeRule()

    private val now = Fake.NOW
    private val min = 60_000L
    private val said = Said("t1", "ravi", "Ravi", sentAt = now - 5_000, ms = 7_300)

    // --- what's played ---

    private fun plays(s: Said = said, since: Long = now - 60 * min) = TalkRules.plays(s, "asha", since, now)

    @Test fun `what friends say is played, also when it took a few minutes to get through`() {
        assertTrue(plays())
        assertTrue(plays(said.copy(sentAt = now - 9 * min)))
        assertFalse("nobody is waiting for it any more", plays(said.copy(sentAt = now - 10 * min)))
    }

    @Test fun `not my own, and not what was said before I set off`() {
        assertFalse(plays(said.copy(uid = "asha")))
        assertFalse(plays(said.copy(sentAt = now - 5 * min), since = now - min))
        assertTrue("just before: I was a little late", plays(said.copy(sentAt = now - 2 * min), since = now - min))
    }

    @Test fun `says who is talking, and when if it's late`() {
        assertEquals("Ravi:", TalkRules.intro(said, now))
        assertEquals("Ravi, a minute ago:", TalkRules.intro(said.copy(sentAt = now - 80_000), now))
        assertEquals("Ravi, 4 minutes ago:", TalkRules.intro(said.copy(sentAt = now - 4 * min - 5_000), now))
    }

    @Test fun `twenty seconds fits in what the database takes`() {
        val bytes = (24_000 / 8) * (TalkRules.MAX_MS / 1000) * 1.3 + 4_000 // the rate isn't exact, and the file has a frame around it
        assertTrue(bytes * 4 / 3 < TalkRules.MAX_CHARS)
        assertEquals("0:07", TalkRules.clock(7_300))
        assertEquals("0:20", TalkRules.clock(TalkRules.MAX_MS))
    }

    @Test fun `mine go off the server once nobody will play them any more`() {
        val prefs = Prefs(ApplicationProvider.getApplicationContext())
        assertEquals(emptyMap<String, Long>(), prefs.talkSent)
        prefs.talkSent += "-Oa:b" to now - 11 * min
        prefs.talkSent += "-Oc" to now
        assertEquals(setOf("-Oa:b"), TalkRules.old(prefs.talkSent, now))
        prefs.talkSent -= TalkRules.old(prefs.talkSent, now)
        assertEquals(mapOf("-Oc" to now), prefs.talkSent)
    }

    // --- the button ---

    private val did = mutableListOf<String>()
    private val actions = object : NoActions() {
        override fun talk() { did += "talk" }
        override fun talked(send: Boolean) { did += if (send) "send" else "cancel" }
        override fun playAgain(id: String) { did += "play $id" }
        override fun setTalk(on: Boolean) { did += "switch $on" }
    }
    private fun show(state: RideUiState, settings: SettingsUiState = Fake.settings, page: RidePage = RidePage.MAP) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, settings, actions, FakeMap, initialPage = page) } }
        compose.mainClock.advanceTimeBy(500)
    }
    private val button get() = compose.onNodeWithTag("talk")

    @Test fun `held, and let go - it's sent`() {
        show(Fake.riding)
        button.performTouchInput { down(center) }
        assertEquals(listOf("talk"), did)
        button.performTouchInput { advanceEventTime(3_000); moveBy(Offset(10.dp.toPx(), 0f)); up() }
        assertEquals(listOf("talk", "send"), did)
    }

    @Test fun `slid away first - it isn't`() {
        show(Fake.riding)
        button.performTouchInput { down(center); moveBy(Offset(0f, -150.dp.toPx())); up() }
        assertEquals(listOf("talk", "cancel"), did)
    }

    @Test fun `slid away and back - it is`() {
        show(Fake.riding)
        button.performTouchInput { down(center); moveBy(Offset(0f, -150.dp.toPx())); moveBy(Offset(0f, 150.dp.toPx())); up() }
        assertEquals(listOf("talk", "send"), did)
    }

    @Test fun `Android takes the touch away - nothing is sent by accident`() {
        show(Fake.riding)
        button.performTouchInput { down(center); cancel() }
        assertEquals(listOf("talk", "cancel"), did)
    }

    @Test fun `only during a ride, with friends to talk to`() {
        show(Fake.notRiding)
        button.assertDoesNotExist()
    }

    @Test fun `alone there's nobody to talk to`() {
        show(Fake.riding.copy(riders = mapOf("asha" to Fake.riders.getValue("asha"))))
        button.assertDoesNotExist()
    }

    private val all = Fake.riders.mapValues { it.value.copy(talk = true) }

    @Test fun `says who hears it, and to wait for the beep`() {
        show(Fake.riding.copy(talk = TalkState.GettingReady, riders = all))
        compose.onNodeWithText("Wait for the beep…").assertExists()
        compose.onNodeWithText("Talking to Meera and Ravi").assertExists()
        compose.onNodeWithText("turned off", substring = true).assertDoesNotExist()
    }

    @Test fun `and who doesn't`() {
        show(Fake.riding.copy(talk = TalkState.GettingReady, riders = all + ("ravi" to Fake.riders.getValue("ravi"))))
        compose.onNodeWithText("Talking to Meera").assertExists()
        compose.onNodeWithText("Not Ravi: turned off, or an older Convoy").assertExists()
    }

    @Test fun `nobody does`() {
        show(Fake.riding.copy(talk = TalkState.GettingReady))
        compose.onNodeWithText("No one can hear this yet").assertExists()
        assertEquals(emptyList<String>() to listOf("Kabir", "Meera", "Ravi"), TalkRules.hearing((Fake.riders + Fake.extraRiders).values, "asha")) // not Zoya: not riding
    }

    // --- the switch ---

    @Test fun `on unless it's turned off`() {
        assertTrue(Prefs(ApplicationProvider.getApplicationContext()).talk)
        assertTrue(SettingsUiState("", ThemeMode.SYSTEM, true, true, MapProvider.GOOGLE, true, false, true, true).talk)
    }

    @Test fun `turned off, there's no button`() {
        show(Fake.riding, Fake.settings.copy(talk = false))
        button.assertDoesNotExist()
        compose.onNodeWithTag("speed_dial").assertExists()
    }

    @Test
    @Config(qualifiers = "w411dp-h1500dp-xxhdpi")
    fun `the switch is in Settings`() {
        show(Fake.riding, page = RidePage.SETTINGS)
        compose.onNodeWithText("Hold to talk").performClick()
        assertEquals(listOf("switch false"), did)
    }

    // --- what friends said ---

    @Test fun `it can be played again, or put away`() {
        show(Fake.riding.copy(heard = listOf(said)))
        compose.onNodeWithText("Said 0:07 · 5s ago").assertExists()
        compose.onNodeWithTag("said_play").performClick()
        assertEquals(listOf("play t1"), did)
        compose.onNodeWithTag("said_dismiss").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("said_card").assertDoesNotExist()
    }

    @Test fun `for a few minutes`() {
        show(Fake.riding.copy(heard = listOf(said.copy(sentAt = now - TalkRules.VISIBLE_MS))))
        compose.onNodeWithTag("said_card").assertDoesNotExist()
    }
}
