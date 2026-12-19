package app.convoy

import android.app.Application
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

/** The crash countdown in Convoy, and the setting that turns detection on. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class CrashCountdownTest {
    @get:Rule val compose = createComposeRule()

    private val did = mutableListOf<String>()
    private val actions = object : NoActions() {
        override fun crashOk() { did += "ok" }
        override fun crashSosNow() { did += "sos" }
        override fun setCrashDetection(on: Boolean) { did += "detection $on" }
    }

    private fun show(state: RideUiState, settings: SettingsUiState = Fake.settings, page: RidePage = RidePage.MAP) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, settings, actions, FakeMap, initialPage = page) } }
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun `the countdown covers the screen, and I'm OK stops it`() {
        show(Fake.riding.copy(crashSecondsLeft = 23))
        compose.onNodeWithText("23").assertExists()
        compose.onNodeWithTag("crash_ok").performClick()
        assertEquals(listOf("ok"), did)
    }

    @Test fun `Send SOS now skips the wait`() {
        show(Fake.riding.copy(crashSecondsLeft = 23))
        compose.onNodeWithTag("crash_sos_now").performClick()
        assertEquals(listOf("sos"), did)
    }

    @Test fun `it covers Settings too`() {
        show(Fake.riding.copy(crashSecondsLeft = 9), page = RidePage.SETTINGS)
        compose.onNodeWithTag("crash_ok").assertExists()
    }

    @Test fun `no countdown, nothing shown`() {
        show(Fake.riding)
        compose.onNodeWithTag("crash_countdown").assertDoesNotExist()
    }

    @Config(qualifiers = "w411dp-h1900dp-xxhdpi") // tall: no scrolling in Settings
    @Test fun `the setting turns it on, and then says what counts as a crash`() {
        show(Fake.riding, page = RidePage.SETTINGS)
        compose.onNodeWithTag("crash_detection_info").assertDoesNotExist()
        compose.onNodeWithText("Crash detection (beta)").performClick()
        assertEquals(listOf("detection true"), did)
    }

    @Test fun `with detection on, Settings shows the threshold and the latest ride's strongest jolt`() {
        show(Fake.riding, Fake.settings.copy(crashDetection = true, strongestJoltG = 3.4, crashThresholdG = 6.0), page = RidePage.SETTINGS)
        compose.onNodeWithText("6.0 g or more", substring = true).assertExists()
        compose.onNodeWithText("Strongest jolt on your latest ride: 3.4 g", substring = true).assertExists()
    }
}
