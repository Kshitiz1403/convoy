package app.convoy

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Turn up the volume for halts" in Settings. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h1900dp-xxhdpi") // tall: no scrolling
class LoudHaltsSettingTest {
    @get:Rule val compose = createComposeRule()

    private val did = mutableListOf<String>()
    private val actions = object : NoActions() {
        override fun setLoudHalts(on: Boolean) { did += "loud $on" }
    }

    private fun show(settings: SettingsUiState) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(Fake.riding, settings, actions, FakeMap, initialPage = RidePage.SETTINGS) } }
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun `on until the rider turns it off`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(Prefs(context).loudHalts)
        Prefs(context).loudHalts = false
        assertFalse(Prefs(context).loudHalts)
    }

    @Test fun `turning it off`() {
        show(Fake.settings)
        compose.onNodeWithText("Your volume comes back afterwards.", substring = true).assertExists()
        compose.onNodeWithText("Turn up the volume for halts").performClick()
        assertEquals(listOf("loud false"), did)
    }

    @Test fun `when off, says what you could miss`() {
        show(Fake.settings.copy(loudHalts = false))
        compose.onNodeWithText("not even for an SOS", substring = true).assertExists()
        compose.onNodeWithText("Turn up the volume for halts").performClick()
        assertEquals(listOf("loud true"), did)
    }
}
