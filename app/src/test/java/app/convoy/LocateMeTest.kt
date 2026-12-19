package app.convoy

import android.app.Application
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Centre on me" used to do nothing until Convoy already knew where you were (e.g. location not allowed). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class LocateMeTest {
    @get:Rule val compose = createComposeRule()

    private val focused = mutableListOf<Pair<Double, Double>>()
    private var locateCalls = 0
    private val actions = object : NoActions() {
        override fun locateMe() { locateCalls++ }
    }

    /** A map that only records where it was asked to centre. */
    private val recordingMap: MapSlot = { handle, _, _, _, _, _, _ ->
        DisposableEffect(handle) {
            touch = { handle.onTouched() }
            val owner = Any()
            handle.attach(owner, focus = { lat, lng, _ -> focused += lat to lng }, fit = {}, center = { null }, show = { focused += it.lat to it.lng })
            onDispose { handle.detach(owner) }
        }
    }

    private var touch: () -> Unit = {}

    private var state by mutableStateOf(Fake.notRiding.copy(me = null))

    private fun show() {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, Fake.settings, actions, recordingMap) } }
        settle()
    }

    /** A few frames: recompose, then run effects. The clock is frozen otherwise (ticking UI never idles). */
    private fun settle() = compose.mainClock.advanceTimeBy(200)

    /** A new location from the test thread: tell Compose it changed, then let it react. */
    private fun update(s: RideUiState) {
        state = s
        Snapshot.sendApplyNotifications()
        settle()
    }

    private fun tapCentre() {
        compose.onNodeWithTag("center_me").performClick()
        settle()
    }

    @Test fun `location unknown - asks for it, then centres once found`() {
        show()
        tapCentre()
        assertEquals("asked to find me", 1, locateCalls)
        assertEquals("nothing to centre on yet", emptyList<Pair<Double, Double>>(), focused)

        update(state.copy(me = Fake.me))
        assertEquals(listOf(Fake.me.lat to Fake.me.lng), focused)

        // Later fixes (riding along) don't keep yanking the map back.
        update(state.copy(me = Fake.me.copy(lat = 18.6)))
        assertEquals(1, focused.size)
    }

    @Test fun `location known - centres straight away`() {
        state = state.copy(me = Fake.me)
        show()
        compose.onNodeWithTag("center_me").assertDoesNotExist() // it's there once the map has been moved
        compose.runOnUiThread { touch(); Snapshot.sendApplyNotifications() }
        settle()
        tapCentre()
        assertEquals(0, locateCalls)
        assertEquals("on me, not between me and friends who aren't riding", listOf(Fake.me.lat to Fake.me.lng), focused)
        compose.onNodeWithTag("center_me").assertDoesNotExist() // it's back
    }

    @Test fun `a fix that arrives without a tap doesn't move the map`() {
        show()
        update(state.copy(me = Fake.me))
        assertEquals(emptyList<Pair<Double, Double>>(), focused)
    }
}
