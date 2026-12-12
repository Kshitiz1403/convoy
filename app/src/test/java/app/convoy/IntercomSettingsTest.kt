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

/** Halt from the intercom: the setting, and the countdown on the ride screen. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h1900dp-xxhdpi") // tall: no scrolling in Settings
class IntercomSettingsTest {
    @get:Rule val compose = createComposeRule()

    private val did = mutableListOf<String>()
    private val actions = object : NoActions() {
        override fun setIntercomHalt(on: Boolean) { did += "intercom $on" }
        override fun allowMediaAccess() { did += "allow" }
        override fun openAppSettings() { did += "app settings" }
        override fun cancelHaltCountdown() { did += "cancel" }
    }

    private fun show(state: RideUiState = Fake.riding, settings: SettingsUiState = Fake.settings, page: RidePage = RidePage.SETTINGS) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, settings, actions, FakeMap, initialPage = page) } }
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun `off by default - just the switch, and turning it on`() {
        show()
        compose.onNodeWithTag("intercom_info").assertDoesNotExist()
        compose.onNodeWithTag("allow_media").assertDoesNotExist()
        compose.onNodeWithText("Halt from your intercom (beta)").performClick()
        assertEquals(listOf("intercom true"), did)
    }

    @Test fun `on without access - says why, and how to get past Android's restriction`() {
        show(settings = Fake.settings.copy(intercomHalt = true, mediaAccess = false))
        compose.onNodeWithText("Convoy is set up not to receive any", substring = true).assertExists()
        compose.onNodeWithTag("allow_media").performClick()
        compose.onNodeWithTag("restricted_setting").performClick()
        assertEquals(listOf("allow", "app settings"), did)
    }

    @Test fun `on with access - how to use it`() {
        show(settings = Fake.settings.copy(intercomHalt = true))
        compose.onNodeWithTag("intercom_info").assertExists()
        compose.onNodeWithTag("allow_media").assertDoesNotExist()
    }

    @Test fun `shows the latest presses it noticed`() {
        show(settings = Fake.settings.copy(intercomHalt = true, intercomLatest = "pause, then play after 1.1 s"))
        compose.onNodeWithText("Latest noticed: pause, then play after 1.1 s.", substring = true).assertExists()
    }

    @Test fun `the countdown shows on the map, and Cancel stops it`() {
        show(Fake.riding.copy(haltSecondsLeft = 4), page = RidePage.MAP)
        compose.onNodeWithText("4").assertExists()
        compose.onNodeWithTag("halt_countdown_cancel").performClick()
        assertEquals(listOf("cancel"), did)
    }

    @Test fun `no countdown, no card`() {
        show(page = RidePage.MAP)
        compose.onNodeWithTag("halt_countdown").assertDoesNotExist()
    }
}
