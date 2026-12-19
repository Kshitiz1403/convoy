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

/** Ride trails, two-wheeler routing, arrival times, the floating halt and louder halts: always on, so no switches. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h1900dp-xxhdpi") // tall: no scrolling
class AlwaysOnTest {
    @get:Rule val compose = createComposeRule()

    private val did = mutableListOf<String>()
    private val actions = object : NoActions() {
        override fun openOverlaySettings() { did += "overlay" }
    }

    private fun show(settings: SettingsUiState) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(Fake.riding, settings, actions, FakeMap, initialPage = RidePage.SETTINGS) } }
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun `Settings has no switches for them`() {
        show(Fake.settings)
        for (title in listOf("Ride trails", "Two-wheeler routing", "Arrival times", "Floating Halt", "Louder for halts")) {
            compose.onNodeWithText(title).assertDoesNotExist()
        }
    }

    @Test fun `it still says what arrival times send`() {
        show(Fake.settings)
        compose.onNodeWithText("Google gets your positions, without names", substring = true).assertExists()
    }

    @Test fun `the floating halt asks for its permission until it has it`() {
        show(Fake.settings.copy(canOverlay = false))
        compose.onNodeWithText("Floating Halt").assertExists()
        compose.onNodeWithTag("allow_overlay").performClick()
        assertEquals(listOf("overlay"), did)
    }
}
