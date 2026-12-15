package app.convoy

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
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

/** Stops on the ride screen: where to next in the panel, and the route page. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h1500dp-xxhdpi") // tall: no scrolling
class RouteScreenTest {
    @get:Rule val compose = createComposeRule()

    private val did = mutableListOf<String>()
    private val actions = object : NoActions() {
        override fun navigate(lat: Double, lng: Double) { did += "go ${state.stops.firstOrNull { it.lat == lat }?.id ?: "dest"}" }
        override fun setPlace(kind: PlaceKind, place: Place) { did += "$kind ${place.label}" }
        override fun removePlace(place: RoutePlace) { did += "remove ${place.id}" }
        override fun orderStops(ids: List<String>) { did += "order $ids" }
        override fun skipPlace(place: RoutePlace, skip: Boolean) { did += "skip ${place.id} $skip" }
        override fun newSearch() = SearchSession(google = null, fallback = FakeSource(answer = { Fake.osmResults }))
    }
    private var state by mutableStateOf(Fake.onTheWay)

    private fun show(s: RideUiState, dialog: RideDialog? = null, page: RidePage = RidePage.MAP) {
        state = s
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, Fake.settings, actions, FakeMap, dialog, page) } }
        settle()
    }
    private fun settle() = compose.mainClock.advanceTimeBy(700)
    private fun change(to: (RideUiState) -> RideUiState) {
        compose.runOnUiThread { state = to(state); Snapshot.sendApplyNotifications() }
        settle()
    }
    private fun tap(tag: String) { compose.onNodeWithTag(tag).performClick(); settle() }
    private fun exists(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).assertExists()
    private fun none(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).assertDoesNotExist()

    @Test fun `on the way - Go to the next stop, and when I'm at the destination by way of all of them`() {
        show(Fake.onTheWay)
        compose.onNodeWithTag("eta_stop1", useUnmergedTree = true).assertTextContains("12 min", substring = true)
        // 12 + 32 + 21 + 15 minutes
        compose.onNodeWithTag("eta_dest", useUnmergedTree = true).assertTextContains("1 h 20 min", substring = true).assertTextContains("58 km", substring = true)
        none("go_dest")
        tap("go_stop1")
        assertEquals(listOf("go s1"), did)
    }

    @Test fun `at a stop - who's missing, and Go for the next one`() {
        show(Fake.atBreakfast)
        compose.onNodeWithText("You're here · waiting for Ravi").assertExists()
        compose.onNodeWithText("At stop 1 · 14 min").assertExists() // Meera, who'd otherwise be "stopped", in red
        none("go_stop1")
        tap("go_stop2")
        assertEquals(listOf("go s2"), did)
        change { it.copy(visits = mapOf("s1" to it.visits.getValue("s1") + ("ravi" to Visit(Fake.NOW)))) }
        compose.onNodeWithText("You're here · everyone's here").assertExists()
        change { it.copy(connected = false) }
        compose.onNodeWithText("You're here").assertExists()
    }

    @Test fun `the last stop done, it's the destination's turn`() {
        val done = Visit(Fake.NOW - 60_000, Fake.NOW - 30_000)
        show(Fake.onTheWay.copy(visits = Fake.stops.associate { it.id to mapOf("asha" to done) }))
        none("route")
        tap("go_dest")
        assertEquals(listOf("go dest"), did)
    }

    @Test fun `the route page moves stops, but not ones somebody has been to`() {
        show(Fake.atBreakfast)
        tap("route")
        exists("route_page")
        none("earlier_1")
        compose.onNodeWithTag("earlier_2").assertIsNotEnabled()
        compose.onNodeWithTag("later_2").assertIsEnabled()
        compose.onNodeWithTag("later_3").assertIsNotEnabled()
        tap("later_2")
        tap("earlier_3")
        assertEquals(listOf("order [s1, s3, s2]", "order [s1, s3, s2]"), did)
    }

    @Test fun `a stop added from the route page leads back to it`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        tap("add_stop")
        exists("search_page")
        tap("back")
        exists("route_page")
    }

    @Test fun `a dropped pin can be a stop`() {
        show(Fake.onTheWay, dialog = RideDialog.Pin(Place(18.7, 73.5, "Tea stall")))
        tap("pin_stop")
        assertEquals(listOf("STOP Tea stall"), did)
        none("route_page")
    }

    @Test fun `nine stops is the most`() {
        val nine = (1..9).map { Fake.fuel.copy(id = "n$it", order = it.toDouble(), lat = 18.6 + it / 100.0) }
        show(Fake.onTheWay.copy(stops = nine), dialog = RideDialog.Pin(Place(18.7, 73.5, "Tea stall")))
        compose.onNodeWithTag("pin_stop").assertIsNotEnabled()
        compose.onNodeWithText("9 stops is the most").assertExists()
    }

    @Test fun `skip one just for me, and take it back`() {
        show(Fake.onTheWay, dialog = RideDialog.PlaceMenu("s1"))
        tap("place_skip")
        assertEquals(listOf("skip s1 true"), did)
        change { it.copy(visits = mapOf("s1" to mapOf("asha" to Visit(left = Fake.NOW)))) }
        exists("go_stop2")
        tap("route")
        compose.onNodeWithText("Skipped").assertExists()
        tap("route_stop1")
        tap("place_unskip")
        assertEquals(listOf("skip s1 true", "skip s1 false"), did)
    }

    @Test fun `a stop taken off the route while its card is open closes the card`() {
        show(Fake.onTheWay, dialog = RideDialog.PlaceMenu("s1"))
        exists("place_remove")
        change { it.copy(stops = listOf(Fake.fuel, Fake.view)) }
        none("place_remove")
    }

    @Test fun `remove one for everyone`() {
        show(Fake.onTheWay, dialog = RideDialog.PlaceMenu("s2"))
        tap("place_remove")
        assertEquals("asks first", emptyList<String>(), did)
        compose.onNodeWithText("Tap again").assertExists()
        tap("place_remove")
        assertEquals(listOf("remove s2"), did)
        none("card")
    }

    @Test fun `thinking twice about removing one`() {
        show(Fake.onTheWay, dialog = RideDialog.PlaceMenu("s2"))
        tap("place_remove")
        compose.mainClock.advanceTimeBy(5_000)
        tap("place_remove")
        assertEquals(emptyList<String>(), did)
    }
}
