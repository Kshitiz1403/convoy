package app.convoy

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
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

    // --- dragging stops into another order ---

    /** Puts a finger on [tag] and moves it [rows] rows down (or up), a little at a time. */
    private fun drag(tag: String, rows: Float, holdFirst: Boolean = false, letGo: Boolean = true) {
        val node = compose.onNodeWithTag(tag)
        node.performTouchInput { down(center) }
        if (holdFirst) compose.mainClock.advanceTimeBy(700)
        val steps = 24
        repeat(steps) {
            node.performTouchInput { moveBy(Offset(0f, rows * 72.dp.toPx() / steps)) }
            compose.mainClock.advanceTimeBy(32)
        }
        if (letGo) letGo(tag)
    }
    private fun letGo(tag: String) {
        compose.onNodeWithTag(tag).performTouchInput { up() }
        settle()
    }
    private fun top(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().top.value
    private val rows get() = listOf("s1", "s2", "s3").sortedBy { top("drag_$it") }

    @Test fun `drag a stop down by its handle`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        assertEquals(listOf("s1", "s2", "s3"), rows)
        drag("drag_s1", 1.1f)
        assertEquals(listOf("order [s2, s1, s3]"), did)
        assertEquals("stays there until it's saved", listOf("s2", "s1", "s3"), rows)
    }

    @Test fun `and up, past several at once`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        drag("drag_s3", -2.2f)
        assertEquals(listOf("order [s3, s1, s2]"), did)
        assertEquals(listOf("s3", "s1", "s2"), rows)
    }

    @Test fun `holding the row works as well as the handle`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        drag("route_stop2", 1.1f, holdFirst = true)
        assertEquals(listOf("order [s1, s3, s2]"), did)
        none("card") // it's not a tap
    }

    @Test fun `it follows the finger, with the numbers as they'd be`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        val from = top("drag_s1")
        drag("drag_s1", 1.1f, letGo = false)
        assertEquals(from + 1.1f * 72, top("drag_s1"), 2f)
        exists("route_stop1")
        compose.onNodeWithTag("route_stop1").assertTextContains("Shell, Somatane Phata")
        compose.onNodeWithTag("route_stop2").assertTextContains("Cafe Goodluck")
        assertEquals("nothing saved yet", emptyList<String>(), did)
        letGo("drag_s1")
        assertEquals(1, did.size)
    }

    @Test fun `put back where it was, nothing changes`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        drag("drag_s1", 1.1f, letGo = false)
        repeat(24) {
            compose.onNodeWithTag("drag_s1").performTouchInput { moveBy(Offset(0f, -1.1f * 72.dp.toPx() / 24)) }
            compose.mainClock.advanceTimeBy(32)
        }
        letGo("drag_s1")
        assertEquals(emptyList<String>(), did)
        assertEquals(listOf("s1", "s2", "s3"), rows)
    }

    @Test fun `only among the stops - not past the destination, nor one somebody has been to`() {
        show(Fake.atBreakfast, page = RidePage.ROUTE)
        none("drag_s1")
        none("drag_dest")
        drag("drag_s2", -2f)
        assertEquals(emptyList<String>(), did)
        drag("drag_s2", 3f)
        assertEquals(listOf("order [s1, s3, s2]"), did)
    }

    @Test fun `a single stop can't be dragged anywhere`() {
        show(Fake.onTheWay.copy(stops = listOf(Fake.fuel)), page = RidePage.ROUTE)
        none("drag_s2")
        compose.onNodeWithText("Drag a stop", substring = true).assertDoesNotExist()
    }

    @Test fun `saved, the new order is the route's`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        drag("drag_s1", 1.1f)
        change { it.copy(stops = listOf(Fake.breakfast.copy(order = 2.0), Fake.fuel.copy(order = 1.0), Fake.view)) }
        assertEquals(listOf("s2", "s1", "s3"), rows)
        drag("drag_s1", 1.1f)
        assertEquals("order [s2, s3, s1]", did.last())
    }

    @Test fun `a friend taking the stop off the route while it's dragged ends that`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        drag("drag_s1", 0.8f, letGo = false)
        change { it.copy(stops = listOf(Fake.fuel, Fake.view)) }
        none("drag_s1")
        compose.onRoot().performTouchInput { up() }
        settle()
        assertEquals(emptyList<String>(), did)
        drag("drag_s2", 1.1f)
        assertEquals(listOf("order [s3, s2]"), did)
    }

    @Config(qualifiers = "w411dp-h640dp-xxhdpi")
    @Test fun `a long list scrolls along`() {
        val nine = (1..9).map { Fake.fuel.copy(id = "n$it", label = "Place $it", order = it.toDouble(), lat = 18.6 + it / 100.0) }
        show(Fake.onTheWay.copy(stops = nine), page = RidePage.ROUTE)
        drag("drag_n1", 6f, letGo = false) // to the bottom edge of what's shown
        compose.mainClock.advanceTimeBy(3_000)
        letGo("drag_n1")
        assertEquals(listOf("order [n2, n3, n4, n5, n6, n7, n8, n9, n1]"), did)
    }

    @Test fun `interrupted, say by a call, it goes back`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        drag("drag_s1", 1.1f, letGo = false)
        compose.onNodeWithTag("drag_s1").performTouchInput { cancel() }
        settle()
        assertEquals(emptyList<String>(), did)
        assertEquals(listOf("s1", "s2", "s3"), rows)
    }

    @Test fun `just touching the handle changes nothing`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        tap("drag_s2")
        assertEquals(emptyList<String>(), did)
        none("card")
    }

    @Test fun `without dragging, for screen readers`() {
        show(Fake.atBreakfast, page = RidePage.ROUTE)
        val actions = compose.onNodeWithTag("route_stop2").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Move later"), actions.map { it.label })
        compose.runOnUiThread { actions.single().action() }
        settle()
        assertEquals(listOf("order [s1, s3, s2]"), did)
    }

    @Test fun `an old regroup point isn't on the route page`() {
        show(Fake.onTheWay.copy(regroup = Fake.regroup), page = RidePage.ROUTE)
        exists("route_regroup")
        change { it.copy(regroup = Fake.regroup.copy(ts = Fake.NOW - 13 * 3_600_000L)) }
        none("route_regroup")
        compose.onNodeWithText("Skipped").assertDoesNotExist()
        exists("route_stop1")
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
