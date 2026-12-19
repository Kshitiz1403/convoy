package app.convoy

import android.app.Application
import android.view.View
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
    private lateinit var view: View
    /** What the map is told is covered, top and bottom: it centres in the rest. */
    private var covered = PaddingValues()
    private val map: MapSlot = { h, riders, places, trails, padding, longPress, tap ->
        handle = h
        covered = padding
        FakeMap(h, riders, places, trails, padding, longPress, tap)
    }

    private fun show(state: RideUiState) {
        compose.mainClock.autoAdvance = false
        compose.setContent { view = LocalView.current; ConvoyTheme { RideContent(state, Fake.settings, NoActions(), map) } }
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
        compose.onNodeWithTag("center_me").assertContentDescriptionEquals("Show me")
        noWords()
    }

    /** The map's middle, where the crosshair puts me, is the middle of what can be seen: from [top] down to the panel's words. Google's logo stays out of the fade above those. */
    private fun middleOfWhatShows(top: Dp) {
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        val panel = compose.onNodeWithTag("ride_panel", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val mapBottom = screen.bottom - covered.calculateBottomPadding()
        assertEquals(((top + panel.top) / 2).value, ((covered.calculateTopPadding() + mapBottom) / 2).value, 3f)
        assertTrue("the logo, above $mapBottom, is clear of the fade", mapBottom <= panel.top - FADE_OVER_MAP + 1.dp)
    }

    @Test fun `during a ride, the map's middle is the middle of what can be seen`() {
        show(Fake.riding)
        middleOfWhatShows(top = 64.dp) // under the clock
    }

    @Test fun `before a ride too, under the clock and the words below it`() {
        show(Fake.notRiding)
        // A clock as tall as on a phone with a hole for the camera: 52 dp. There's none in tests by itself.
        compose.runOnUiThread {
            val clock = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 156, 0, 0)).build()
            ViewCompat.dispatchApplyWindowInsets(view.rootView, clock)
            Snapshot.sendApplyNotifications()
        }
        compose.mainClock.advanceTimeBy(900)
        compose.waitForIdle() // laid out again, and only then is the map told
        compose.mainClock.advanceTimeBy(300)
        val words = compose.onNodeWithTag("settings", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("the clock is there: $words", words.top >= 52.dp)
        middleOfWhatShows(top = words.bottom)
    }

    @Test fun `before a ride, while my place isn't known yet, the same crosshair finds me`() {
        show(Fake.notRiding.copy(me = null))
        compose.onNodeWithTag("center_me").assertContentDescriptionEquals("Find me")
        noWords()
    }
}
