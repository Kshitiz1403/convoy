package app.convoy

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Type-to-search: one request for what you finished typing, not one per keystroke. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class SearchScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `searches once typing pauses, for the full text`() {
        val asked = mutableListOf<String>()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ConvoyTheme {
                SearchScreen(
                    near = Fix(18.52, 73.85),
                    search = { q -> asked += q; listOf(Place(18.75, 73.41, "Lonavala, Pune, Maharashtra")) },
                    onPick = {}, onBack = {}, autoFocus = false,
                )
            }
        }
        val field = compose.onNodeWithTag("search_input")
        field.performTextInput("lon")
        compose.mainClock.advanceTimeBy(150)
        field.performTextInput("avala")          // still typing: the first search never fires
        compose.mainClock.advanceTimeBy(150)
        assertEquals(emptyList<String>(), asked)

        compose.mainClock.advanceTimeBy(600)     // typing paused
        assertEquals(listOf("lonavala"), asked)
        compose.onNodeWithText("Lonavala").assertIsDisplayed()
    }

    @Test fun `one letter is too short to search`() {
        val asked = mutableListOf<String>()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ConvoyTheme { SearchScreen(null, { q -> asked += q; emptyList() }, {}, {}, autoFocus = false) }
        }
        compose.onNodeWithTag("search_input").performTextInput("l")
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(emptyList<String>(), asked)
    }
}
