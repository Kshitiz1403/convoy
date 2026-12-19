package app.convoy

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Road calls on screen: the buttons send them, a friend's shows for a minute. */
@RunWith(RobolectricTestRunner::class)
// Phone-sized: on the default tiny screen the bottom panel overlaps the cards at the top.
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class RoadCallsTest {
    @get:Rule val compose = createComposeRule()

    private val sent = mutableListOf<RoadCall>()
    private var halts = 0
    private val actions = object : NoActions() {
        override fun call(kind: RoadCall) { sent += kind }
        override fun halt(reason: Reason) { halts++ }
    }

    private val police = Call("c1", "ravi", "Ravi", RoadCall.POLICE, 18.51, 73.80, ts = Fake.NOW - 9_000, sentAt = Fake.NOW - 10_000)

    private var state by mutableStateOf(Fake.riding)

    private fun show(s: RideUiState) {
        state = s
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, Fake.settings, actions, FakeMap) } }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun update(s: RideUiState) {
        state = s
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun `each button sends its call, and none of them is a halt`() {
        show(Fake.riding)
        for (kind in RoadCall.entries) for (tag in listOf("more", "call_${kind.name}")) {
            compose.onNodeWithTag(tag).performClick()
            compose.mainClock.advanceTimeBy(500)
        }
        assertEquals(RoadCall.entries.toList(), sent)
        assertEquals(0, halts)
    }

    @Test fun `a friend's call shows for a minute`() {
        show(Fake.riding.copy(calls = listOf(police)))
        compose.onNodeWithText("Ravi: Police").assertExists()
        update(state.copy(now = police.sentAt + Thresholds.CALL_VISIBLE_MS + 1_000))
        compose.onNodeWithTag("call_card").assertDoesNotExist()
    }

    @Test fun `my own call isn't shown back to me, and a card can be dismissed`() {
        show(Fake.riding.copy(calls = listOf(police.copy(id = "c0", uid = "asha", name = "Asha"), police)))
        compose.onNodeWithText("Asha: Police").assertDoesNotExist()
        compose.onNodeWithTag("call_dismiss").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("call_card").assertDoesNotExist()
    }

    @Test fun `no call buttons or cards when not riding`() {
        show(Fake.notRiding.copy(calls = listOf(police)))
        compose.onNodeWithTag("call_SLOW").assertDoesNotExist()
        compose.onNodeWithTag("call_card").assertDoesNotExist()
    }
}
