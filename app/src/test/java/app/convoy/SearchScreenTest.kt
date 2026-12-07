package app.convoy

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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

    private val lonavala = Suggestion("g1", "Lonavala", "Maharashtra, India", 49_600.0, fromGoogle = true)
    private val history = SearchHistory.inMemory()

    private fun show(google: FakeSource, onPick: (Place) -> Unit = {}) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ConvoyTheme {
                SearchScreen(
                    near = Fix(18.52, 73.85),
                    session = SearchSession(google, FakeSource(), history = history),
                    onPick = onPick, onBack = {}, autoFocus = false,
                )
            }
        }
    }

    // --- recent places ---

    private val lonavalaPlace = Place(18.7546, 73.4062, "Lonavala, Maharashtra, India")

    @Test fun `a picked place is offered again before typing, and picking it costs no search`() {
        val google = FakeSource(google = true)
        history.add(lonavalaPlace, fromGoogle = true)
        val picked = mutableListOf<Place>()
        show(google) { picked += it }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("recent_0").assertIsDisplayed()
        compose.onNodeWithText("Lonavala").assertIsDisplayed()

        compose.onNodeWithTag("recent_0").performClick()
        compose.mainClock.advanceTimeBy(500)
        assertEquals(listOf(lonavalaPlace), picked)
        assertEquals("no suggestions asked for", emptyList<String>(), google.asked)
        assertEquals("no coordinates fetched", emptyList<String>(), google.resolved)
    }

    @Test fun `picking a search result remembers it`() {
        val google = FakeSource(google = true, answer = { listOf(lonavala) }, coordinates = { lonavalaPlace })
        show(google)
        compose.onNodeWithTag("search_input").performTextInput("lonavala")
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag("result_g1").performClick()
        compose.mainClock.advanceTimeBy(500)
        assertEquals(listOf(Recent(lonavalaPlace, fromGoogle = true, savedAt = history.all().single().savedAt)), history.all())
    }

    @Test fun `typing shows a matching recent first, and the same place isn't listed twice`() {
        val google = FakeSource(google = true, answer = { listOf(lonavala) })
        history.add(lonavalaPlace, fromGoogle = true)
        show(google)
        compose.onNodeWithTag("search_input").performTextInput("lona")
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithTag("recent_0").assertIsDisplayed() // before the search has even been sent
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(listOf("lona"), google.asked)
        compose.onNodeWithTag("result_g1").assertDoesNotExist() // Google's Lonavala is the recent one
    }

    @Test fun `a recent can be removed`() {
        history.add(lonavalaPlace, fromGoogle = true)
        show(FakeSource(google = true))
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("forget_0").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("recent_0").assertDoesNotExist()
        assertEquals(emptyList<Recent>(), history.all())
    }

    @Test fun `searches once typing pauses, for the full text`() {
        val google = FakeSource(google = true, answer = { listOf(lonavala) })
        show(google)
        val field = compose.onNodeWithTag("search_input")
        field.performTextInput("lon")
        compose.mainClock.advanceTimeBy(150)
        field.performTextInput("avala")          // still typing: the first search never fires
        compose.mainClock.advanceTimeBy(150)
        assertEquals(emptyList<String>(), google.asked)

        compose.mainClock.advanceTimeBy(600)     // typing paused
        assertEquals(listOf("lonavala"), google.asked)
        compose.onNodeWithText("Lonavala").assertIsDisplayed()
    }

    @Test fun `two letters are too few for Google`() {
        val google = FakeSource(google = true, answer = { listOf(lonavala) })
        show(google)
        compose.onNodeWithTag("search_input").performTextInput("lo")
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(emptyList<String>(), google.asked)
    }

    @Test fun `picking a Google result fetches its coordinates and hands over the place`() {
        val google = FakeSource(google = true, answer = { listOf(lonavala) }, coordinates = { Place(18.7546, 73.4062, "Lonavala, Maharashtra, India") })
        val picked = mutableListOf<Place>()
        show(google) { picked += it }
        compose.onNodeWithTag("search_input").performTextInput("lonavala")
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag("result_g1").performClick()
        compose.mainClock.advanceTimeBy(500)

        assertEquals(listOf("g1"), google.resolved)
        assertEquals(listOf(Place(18.7546, 73.4062, "Lonavala, Maharashtra, India")), picked)
    }
}
