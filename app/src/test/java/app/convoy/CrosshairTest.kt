package app.convoy

import android.app.Application
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The way back on the map: the same crosshair before and during a ride, no words, only once there's somewhere to go back to. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class CrosshairTest {
    @get:Rule val compose = createComposeRule()

    private var handle: MapHandle? = null
    private val map: MapSlot = { h, riders, places, trails, padding, longPress, tap ->
        handle = h
        FakeMap(h, riders, places, trails, padding, longPress, tap)
    }

    private fun show(state: RideUiState) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, Fake.settings, NoActions(), map) } }
        compose.mainClock.advanceTimeBy(900)
    }

    private fun move() {
        compose.runOnUiThread { handle!!.onTouched(); Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(900)
    }

    private fun noWords() {
        for (word in listOf("Everyone", "Recentre", "Find me")) compose.onNodeWithText(word).assertDoesNotExist()
    }

    @Test fun `during a ride, once the map has been moved`() {
        show(Fake.riding)
        compose.onNodeWithTag("everyone").assertDoesNotExist()
        move()
        compose.onNodeWithTag("everyone").assertContentDescriptionEquals("Show everyone")
        noWords()
        compose.onNodeWithTag("everyone").performClick()
        compose.mainClock.advanceTimeBy(900)
        compose.onNodeWithTag("everyone").assertDoesNotExist()
    }

    @Test fun `before a ride, once the map has been moved`() {
        show(Fake.notRiding)
        compose.onNodeWithTag("center_me").assertDoesNotExist()
        move()
        compose.onNodeWithTag("center_me").assertContentDescriptionEquals("Show everyone")
        noWords()
    }

    @Test fun `before a ride, while my place isn't known yet, the same crosshair finds me`() {
        show(Fake.notRiding.copy(me = null))
        compose.onNodeWithTag("center_me").assertContentDescriptionEquals("Find me")
        noWords()
    }
}
