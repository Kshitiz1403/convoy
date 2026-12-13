package app.convoy

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/** A location shared from Google Maps or WhatsApp: finding it, and offering it to the group. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class SharedPlaceTest {
    @get:Rule val compose = createComposeRule()

    private val address = "Shaniwar Wada, Shaniwar Peth, Pune, Maharashtra 411011, India"
    private val wada = Suggestion("g1", "Shaniwar Wada", "Shaniwar Peth, Pune, Maharashtra, India", 400.0, fromGoogle = true)
    private val wadaPlace = Place(18.5195, 73.8553, "Shaniwar Wada, Shaniwar Peth, Pune, Maharashtra, India")
    private val history = SearchHistory.inMemory()

    private fun google(vararg results: Suggestion) = FakeSource(google = true, answer = { results.toList() }, coordinates = { wadaPlace })
    private fun session(google: FakeSource, follow: suspend (String) -> String? = { null }) =
        SearchSession(google, FakeSource(), history, followLink = follow)

    // --- finding it ---

    @Test fun `a shared place is looked up by its name and address`() = runBlocking {
        val google = google(wada)
        val found = session(google) { "https://www.google.com/maps/place/${address.replace(" ", "+")}/data=!4m2" }.locate("https://maps.app.goo.gl/nb9t", Fake.me)
        assertEquals(Located.Here(wadaPlace), found)
        assertEquals(listOf(address), google.asked)
        assertEquals("kept in recent places", listOf(wadaPlace.label), history.all().map { it.place.label })
    }

    @Test fun `a dropped pin costs no search`() = runBlocking {
        val google = google(wada)
        assertEquals(Located.Here(Place(18.53, 73.84, DROPPED_PIN)), session(google).locate("geo:18.53,73.84", Fake.me))
        assertTrue(google.asked.isEmpty())
    }

    @Test fun `not clearly the same place - the rider picks`() = runBlocking {
        val otherBranch = wada.copy(subtitle = "MG Road, Pune, Maharashtra, India")
        assertEquals(Located.Search(address), session(google(otherBranch)).locate(address, Fake.me))
        assertEquals("a different name", Located.Search(address), session(google(wada.copy(title = "Shaniwar Wada Parking"))).locate(address, Fake.me))
        assertEquals("nothing found", Located.Search(address), session(google()).locate(address, Fake.me))
        assertEquals("just a name", Located.Search("Shaniwar Wada"), session(google(wada)).locate("Shaniwar Wada", Fake.me))
    }

    @Test fun `says what went wrong`() = runBlocking {
        fun problem(l: Located) = (l as Located.Problem).message
        assertTrue(problem(session(google()) { throw IOException("offline") }.locate("https://maps.app.goo.gl/nb9t", null)).contains("Check your connection"))
        assertTrue(problem(session(google()) { null }.locate("https://maps.app.goo.gl/gone", null)).contains("doesn't say where"))
        assertTrue(problem(session(google()).locate("https://example.com", null)).contains("no location"))
    }

    // --- on the ride screen ---

    private val did = mutableListOf<String>()
    private var shared by mutableStateOf<String?>("geo:18.53,73.84")
    private val answer = CompletableDeferred<Located>()
    private val actions = object : NoActions() {
        override suspend fun locate(shared: String): Located { did += "locate $shared"; return answer.await() }
        override fun dismissShared() { shared = null }
        override fun setPlace(kind: PlaceKind, place: Place) { did += "$kind ${place.label}" }
        override fun newSearch() = session(google(wada))
    }

    private fun show(page: RidePage = RidePage.MAP) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(Fake.riding.copy(shared = shared), Fake.settings, actions, FakeMap, initialPage = page) } }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun answer(l: Located) {
        answer.complete(l)
        compose.mainClock.advanceTimeBy(1_500)
    }

    @Test fun `it's offered as destination or regroup point, even from Settings`() {
        show(page = RidePage.SETTINGS)
        compose.onNodeWithTag("opening_shared").assertExists()
        answer(Located.Here(wadaPlace))
        compose.onNodeWithTag("opening_shared").assertDoesNotExist()
        compose.onNodeWithTag("settings_page").assertDoesNotExist()
        compose.onNodeWithTag("pin_dest").performClick()
        assertEquals(listOf("locate geo:18.53,73.84", "DEST ${wadaPlace.label}"), did)
    }

    @Test fun `several could be it - opens the search with them`() {
        show()
        answer(Located.Search("Shaniwar Wada"))
        compose.onNodeWithTag("search_page").assertExists()
        compose.onNodeWithTag("result_g1").assertExists()
    }

    @Test fun `a problem is shown until tapped`() {
        show()
        answer(Located.Problem("There's no location in what you shared."))
        compose.onNodeWithText("There's no location", substring = true).performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("There's no location", substring = true).assertDoesNotExist()
    }

    // --- pasted into the search box ---

    @Test fun `pasting a link in search opens the place`() {
        val picked = mutableListOf<Place>()
        val google = google(wada)
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { SearchScreen(Fake.me, session(google), onPick = { picked += it }, onBack = {}, autoFocus = false) } }
        compose.onNodeWithTag("search_input").performTextInput("https://maps.google.com/?q=18.52,73.85")
        compose.mainClock.advanceTimeBy(1_500)
        assertEquals(listOf(Place(18.52, 73.85, DROPPED_PIN)), picked)
        assertTrue("the link itself isn't searched for", google.asked.isEmpty())
    }

    @Test fun `pasting a link to a place it isn't sure of searches for the name`() {
        val google = google(wada.copy(title = "Shaniwar Wada Parking"))
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ConvoyTheme {
                SearchScreen(
                    Fake.me, session(google) { "https://www.google.com/maps/place/Shaniwar+Wada,+Pune/data=!4m2" },
                    onPick = {}, onBack = {}, autoFocus = false,
                )
            }
        }
        compose.onNodeWithTag("search_input").performTextInput("https://maps.app.goo.gl/nb9t")
        compose.mainClock.advanceTimeBy(2_500)
        compose.onNodeWithTag("result_g1").assertExists()
        assertEquals("Shaniwar Wada, Pune", google.asked.last())
    }
}
