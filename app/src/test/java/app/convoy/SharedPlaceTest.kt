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

    private val link = "https://maps.app.goo.gl/nb9t"
    private val leadsTo = "https://www.google.com/maps/place/Shaniwar+Wada,+Shaniwar+Peth,+Pune,+Maharashtra+411011,+India/" +
        "data=!4m2!3m1!1s0x3bc2c1e2226b7b11:0xa4bb8106175ca68b?utm_source=mstt_1"
    private val wadaId = "ChIJEXtrIuLBwjsRi6ZcFwaBu6Q"
    private val wada = Suggestion("g1", "Shaniwar Wada", "Shaniwar Peth, Pune, Maharashtra, India", 400.0, fromGoogle = true)
    private val wadaPlace = Place(18.5195, 73.8553, "Shaniwar Wada, Shaniwar Peth, Pune")
    private val history = SearchHistory.inMemory()

    private fun google() = FakeSource(
        google = true, answer = { listOf(wada) }, coordinates = { s -> Place(18.5195, 73.8553, s.label).takeIf { s.id == wadaId } },
    )
    private fun session(google: FakeSource? = google(), follow: suspend (String) -> String? = { leadsTo }) =
        SearchSession(google, FakeSource(), history, followLink = follow)

    // --- finding it ---

    @Test fun `a shared place is found by Google's own id, without searching`() = runBlocking {
        val google = google()
        assertEquals(Located.Here(wadaPlace), session(google).locate(link, title = "Shaniwar Wada"))
        assertEquals(listOf(wadaId), google.resolved)
        assertTrue(google.asked.isEmpty())
        assertEquals("kept in recent places", listOf(wadaPlace.label), history.all().map { it.place.label })
    }

    @Test fun `a dropped pin costs no request`() = runBlocking {
        val google = google()
        assertEquals(Located.Here(Place(18.53, 73.84, DROPPED_PIN)), session(google).locate("geo:18.53,73.84"))
        assertTrue(google.resolved.isEmpty())
    }

    @Test fun `when Google can't say, or isn't set up, the rider picks from a search`() = runBlocking {
        val failing = FakeSource(google = true, coordinates = { throw IOException("quota") })
        assertEquals(Located.Search("Shaniwar Wada, Shaniwar Peth, Pune"), session(failing).locate(link))
        assertEquals(Located.Search("Shaniwar Wada, Shaniwar Peth, Pune"), session(google = null).locate(link))
        assertEquals("just an address", Located.Search("Hotel Sunny, Lonavala"), session().locate("Hotel Sunny, Lonavala"))
    }

    @Test fun `says what went wrong`() = runBlocking {
        fun problem(l: Located) = (l as Located.Problem).message
        assertTrue(problem(session { throw IOException("offline") }.locate(link)).contains("Check your connection"))
        assertTrue(problem(session { null }.locate(link)).contains("doesn't say where"))
        assertTrue(problem(session().locate("https://example.com")).contains("no location"))
    }

    // --- on the ride screen ---

    private val did = mutableListOf<String>()
    private var shared by mutableStateOf<SharedText?>(SharedText("geo:18.53,73.84"))
    private val answer = CompletableDeferred<Located>()
    private val actions = object : NoActions() {
        override suspend fun locate(shared: SharedText): Located { did += "locate ${shared.text}"; return answer.await() }
        override fun dismissShared() { shared = null }
        override fun setPlace(kind: PlaceKind, place: Place) { did += "$kind ${place.label}" }
        override fun newSearch() = session()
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

    @Test fun `a problem is shown until it's put away`() {
        show()
        answer(Located.Problem("There's no location in what you shared."))
        compose.onNodeWithText("There's no location", substring = true).assertExists()
        compose.onNodeWithTag("shared_problem_hide").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("There's no location", substring = true).assertDoesNotExist()
    }

    // --- pasted into the search box ---

    private fun paste(text: String, session: SearchSession, onPick: (Place) -> Unit = {}) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { SearchScreen(Fake.me, session, onPick = onPick, onBack = {}, autoFocus = false) } }
        compose.onNodeWithTag("search_input").performTextInput(text)
        compose.mainClock.advanceTimeBy(2_500)
    }

    @Test fun `pasting a link in search opens the place`() {
        val picked = mutableListOf<Place>()
        val google = google()
        paste("Shaniwar Wada $link", session(google)) { picked += it }
        assertEquals(listOf(wadaPlace), picked)
        assertTrue("the link itself isn't searched for", google.asked.isEmpty())
    }

    @Test fun `pasting a link to an address searches for it`() {
        val google = google()
        paste("https://maps.google.com/maps?q=Shaniwar+Wada,+Pune", session(google))
        compose.onNodeWithTag("result_g1").assertExists()
        assertEquals(listOf("Shaniwar Wada, Pune"), google.asked)
    }
}
