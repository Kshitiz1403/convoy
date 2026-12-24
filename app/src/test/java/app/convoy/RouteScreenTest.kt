package app.convoy

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
        override fun newTrip(dest: Place) { did += "new trip to ${dest.label}" }
        override fun clearRoute() { did += "clear" }
        override fun offlineMap(area: OfflineArea) { did += "offline map, ${if (area.whole) "all" else "part"} of it" }
        override fun locateMe() { did += "locate me" }
        override fun orderStops(ids: List<String>) { did += "order $ids" }
        override fun setDragStops(on: Boolean) { did += "drag $on" }
        override fun skipPlace(place: RoutePlace, skip: Boolean) { did += "skip ${place.id} $skip" }
        override fun newSearch() = SearchSession(google = null, fallback = FakeSource(answer = { Fake.osmResults }))
    }
    private var state by mutableStateOf(Fake.onTheWay)

    private fun show(s: RideUiState, dialog: RideDialog? = null, page: RidePage = RidePage.MAP, settings: SettingsUiState = Fake.settings) {
        state = s
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, settings, actions, FakeMap, dialog, page) } }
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

    @Test fun `before a ride - when I'm at the destination by way of all the stops, which are under Route`() {
        show(Fake.onTheWay.copy(rideActive = false))
        // 12 + 32 + 21 + 15 minutes
        compose.onNodeWithTag("big", useUnmergedTree = true).assertTextEquals("1:20")
        says("under", "Lonavala, ${clock(80)}")
        tap("route")
        tap("route_stop1")
        tap("place_navigate")
        assertEquals(listOf("go s1"), did)
    }

    @Test fun `before setting off from a stop`() {
        show(Fake.atBreakfast.copy(rideActive = false))
        compose.onNodeWithText("You're at Cafe Goodluck").assertExists()
        // 32 + 21 + 15 minutes
        compose.onNodeWithTag("big", useUnmergedTree = true).assertTextEquals("1:08")
        tap("route")
        tap("route_stop2")
        tap("place_navigate")
        assertEquals(listOf("go s2"), did)
    }

    // --- fuel for the way there ---

    private val fuelOn = Fake.settings.copy(fuel = true)

    @Test fun `before a ride, how much fuel the way there takes`() {
        val planning = Fake.onTheWay.copy(rideActive = false, kmPerLitre = 38.0)
        show(planning, page = RidePage.ROUTE, settings = fuelOn)
        says("route_total", "with traffic, without stops\nAbout 1.5 litres, 3 there and back")
        change { it.copy(rideActive = true) }
        assertFalse("not during the ride", "litres" in textOf("route_total"))
        change { planning.copy(kmPerLitre = null) }
        assertFalse("without a mileage", "litres" in textOf("route_total"))
    }

    @Test fun `nothing about fuel with the fuel range off`() {
        show(Fake.onTheWay.copy(rideActive = false, kmPerLitre = 38.0), page = RidePage.ROUTE)
        assertFalse("litres" in textOf("route_total"))
    }

    @Test fun `how much there and back is written`() = assertEquals(
        listOf("About 0.8 litres, 1.6 there and back", "About 1 litre, 2 there and back", "About 4.5 litres, 9 there and back", "About 22 litres, 44 there and back", "About 0.1 litres, 0.2 there and back"),
        listOf(30_400.0, 38_000.0, 171_000.0, 840_000.0, 300.0).map { FuelText.way(it, 38.0) },
    )

    @Test fun `the last stop done, it's the destination's turn`() {
        val done = Visit(Fake.NOW - 60_000, Fake.NOW - 30_000)
        show(Fake.onTheWay.copy(rideActive = false, visits = Fake.stops.associate { it.id to mapOf("asha" to done) }))
        tap("arrival")
        tap("place_navigate")
        assertEquals(listOf("go dest"), did)
    }

    /** [minutes] from now, as the phone writes it. */
    private fun clock(minutes: Int): String =
        android.text.format.DateFormat.getTimeFormat(androidx.test.core.app.ApplicationProvider.getApplicationContext()).format(java.util.Date(Fake.NOW + minutes * 60_000L))

    private fun textOf(tag: String) =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].single().text.replace(' ', ' ')
    private fun says(tag: String, text: String) = assertTrue("$tag says ${textOf(tag)}", text in textOf(tag))

    @Test fun `the route page has each stretch by itself, and when I get to its end`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        says("stretch_stop1", "12 min, 5.9 km")
        says("stretch_stop2", "32 min, 23 km")
        says("stretch_stop3", "21 min, 17 km")
        says("stretch_dest", "15 min, 12 km")
        // 12, 44, 65 and 80 minutes from now
        val times = listOf("stop1", "stop2", "stop3", "dest").map { textOf("arrive_$it") }
        assertEquals(listOf(12, 44, 65, 80).map(::clock), times)
        compose.onNode(hasTestTag("big") and hasAnyAncestor(hasTestTag("route_page")), useUnmergedTree = true).assertTextEquals("1:20")
        says("route_total", "58 km, with traffic, without stops")
    }

    @Test fun `from where I am, at a stop, and from the regroup point`() {
        show(Fake.atBreakfast, page = RidePage.ROUTE)
        says("stretch_stop2", "32 min, 23 km")
        says("stretch_stop3", "21 min, 17 km")
        change { Fake.riding.copy(times = Fake.times) }
        says("stretch_dest", "1 h 8 min, 54 km")
    }

    @Test fun `not knowing where I am, the distance from the place before`() {
        show(Fake.onTheWay.copy(times = Times(), me = null), page = RidePage.ROUTE)
        val km = Geo.shortDistance(Geo.distanceM(Fake.breakfast.lat, Fake.breakfast.lng, Fake.fuel.lat, Fake.fuel.lng))
        compose.onNodeWithText("$km from stop 1 in a straight line").assertExists()
        none("route_total")
    }

    @Test fun `a later stop's card says its times go by the ones before`() {
        show(Fake.onTheWay, dialog = RideDialog.PlaceMenu("s3"))
        compose.onNodeWithText("by way of the stops before it", substring = true).assertExists()
    }

    // --- another order, with the arrows ---

    @Test fun `arrows move a stop one place, but not one somebody has been to`() {
        show(Fake.atBreakfast, page = RidePage.ROUTE)
        none("earlier_1")
        none("drag_s2")
        compose.onNodeWithTag("earlier_2").assertIsNotEnabled()
        compose.onNodeWithTag("later_3").assertIsNotEnabled()
        tap("later_2")
        tap("earlier_3")
        assertEquals(listOf("order [s1, s3, s2]", "order [s1, s3, s2]"), did)
    }

    @Test fun `the arrows are big enough for gloves, and one stop's are clear of the next one's`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        val down = compose.onNodeWithTag("later_1").getUnclippedBoundsInRoot()
        val up = compose.onNodeWithTag("earlier_1").getUnclippedBoundsInRoot()
        val next = compose.onNodeWithTag("later_2").getUnclippedBoundsInRoot()
        for (b in listOf(down, up)) assertTrue("$b", b.right - b.left >= 64.dp && b.bottom - b.top >= 64.dp)
        assertTrue("$up $down", up.right <= down.left + 1.dp)
        assertTrue("$down $next", next.top - down.bottom >= 8.dp)
        tap("later_1")
        tap("earlier_2")
        assertEquals(listOf("order [s2, s1, s3]", "order [s2, s1, s3]"), did)
    }

    @Test fun `holding a row doesn't drag it, unless that's on`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        drag("route_stop2", 1.1f, holdFirst = true)
        assertEquals(emptyList<String>(), did)
    }

    @Test fun `drag and drop is switched on right there`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        compose.onNodeWithText("Drag stops instead").performClick()
        settle()
        assertEquals(listOf("drag true"), did)
    }

    @Test fun `and off again, where it says why you might`() {
        show(Fake.onTheWay, page = RidePage.ROUTE, settings = dragging)
        none("later_1")
        exists("drag_s1")
        compose.onNodeWithText("Arrows are easier with gloves on", substring = true).assertExists()
        compose.onNodeWithText("Use arrows instead").performClick()
        settle()
        assertEquals(listOf("drag false"), did)
    }

    @Test fun `arrows until the rider asks for dragging, and it's remembered`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals(false, Prefs(context).dragStops)
        Prefs(context).dragStops = true
        assertEquals(true, Prefs(context).dragStops)
    }

    // --- dragging stops into another order ---

    private val dragging = Fake.settings.copy(dragStops = true)

    /** Puts a finger on [tag] and moves it [rows] rows down (or up), a little at a time. */
    private fun drag(tag: String, rows: Float, holdFirst: Boolean = false, letGo: Boolean = true) {
        val node = compose.onNodeWithTag(tag)
        node.performTouchInput { down(center) }
        if (holdFirst) compose.mainClock.advanceTimeBy(700)
        val steps = 24
        repeat(steps) {
            node.performTouchInput { moveBy(Offset(0f, rows * 76.dp.toPx() / steps)) }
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
        show(Fake.onTheWay, page = RidePage.ROUTE, settings = dragging)
        assertEquals(listOf("s1", "s2", "s3"), rows)
        drag("drag_s1", 1.1f)
        assertEquals(listOf("order [s2, s1, s3]"), did)
        assertEquals("stays there until it's saved", listOf("s2", "s1", "s3"), rows)
    }

    @Test fun `and up, past several at once`() {
        show(Fake.onTheWay, page = RidePage.ROUTE, settings = dragging)
        drag("drag_s3", -2.2f)
        assertEquals(listOf("order [s3, s1, s2]"), did)
        assertEquals(listOf("s3", "s1", "s2"), rows)
    }

    @Test fun `holding the row works as well as the handle`() {
        show(Fake.onTheWay, page = RidePage.ROUTE, settings = dragging)
        drag("route_stop2", 1.1f, holdFirst = true)
        assertEquals(listOf("order [s1, s3, s2]"), did)
        none("card") // it's not a tap
    }

    @Test fun `it follows the finger, with the numbers as they'd be`() {
        show(Fake.onTheWay, page = RidePage.ROUTE, settings = dragging)
        val from = top("drag_s1")
        drag("drag_s1", 1.1f, letGo = false)
        assertEquals(from + 1.1f * 76, top("drag_s1"), 2f)
        exists("route_stop1")
        compose.onNodeWithTag("route_stop1").assertTextContains("Shell, Somatane Phata")
        compose.onNodeWithTag("route_stop2").assertTextContains("Cafe Goodluck")
        assertEquals("nothing saved yet", emptyList<String>(), did)
        letGo("drag_s1")
        assertEquals(1, did.size)
    }

    @Test fun `put back where it was, nothing changes`() {
        show(Fake.onTheWay, page = RidePage.ROUTE, settings = dragging)
        drag("drag_s1", 1.1f, letGo = false)
        repeat(24) {
            compose.onNodeWithTag("drag_s1").performTouchInput { moveBy(Offset(0f, -1.1f * 76.dp.toPx() / 24)) }
            compose.mainClock.advanceTimeBy(32)
        }
        letGo("drag_s1")
        assertEquals(emptyList<String>(), did)
        assertEquals(listOf("s1", "s2", "s3"), rows)
    }

    @Test fun `only among the stops - not past the destination, nor one somebody has been to`() {
        show(Fake.atBreakfast, page = RidePage.ROUTE, settings = dragging)
        none("drag_s1")
        none("drag_dest")
        drag("drag_s2", -2f)
        assertEquals(emptyList<String>(), did)
        drag("drag_s2", 3f)
        assertEquals(listOf("order [s1, s3, s2]"), did)
    }

    @Test fun `a single stop can't be dragged anywhere`() {
        show(Fake.onTheWay.copy(stops = listOf(Fake.fuel)), page = RidePage.ROUTE, settings = dragging)
        none("drag_s2")
        compose.onNodeWithTag("drag_stops").assertDoesNotExist()
    }

    @Test fun `saved, the new order is the route's`() {
        show(Fake.onTheWay, page = RidePage.ROUTE, settings = dragging)
        drag("drag_s1", 1.1f)
        change { it.copy(stops = listOf(Fake.breakfast.copy(order = 2.0), Fake.fuel.copy(order = 1.0), Fake.view)) }
        assertEquals(listOf("s2", "s1", "s3"), rows)
        drag("drag_s1", 1.1f)
        assertEquals("order [s2, s3, s1]", did.last())
    }

    @Test fun `a friend taking the stop off the route while it's dragged ends that`() {
        show(Fake.onTheWay, page = RidePage.ROUTE, settings = dragging)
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
        show(Fake.onTheWay.copy(stops = nine), page = RidePage.ROUTE, settings = dragging)
        drag("drag_n1", 6f, letGo = false) // to the bottom edge of what's shown
        compose.mainClock.advanceTimeBy(3_000)
        letGo("drag_n1")
        assertEquals(listOf("order [n2, n3, n4, n5, n6, n7, n8, n9, n1]"), did)
    }

    @Test fun `interrupted, say by a call, it goes back`() {
        show(Fake.onTheWay, page = RidePage.ROUTE, settings = dragging)
        drag("drag_s1", 1.1f, letGo = false)
        compose.onNodeWithTag("drag_s1").performTouchInput { cancel() }
        settle()
        assertEquals(emptyList<String>(), did)
        assertEquals(listOf("s1", "s2", "s3"), rows)
    }

    @Test fun `just touching the handle changes nothing`() {
        show(Fake.onTheWay, page = RidePage.ROUTE, settings = dragging)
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
        tap("more")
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
        none("place_remove") // a second tap on the same spot doesn't do it
        tap("place_remove_yes")
        assertEquals(listOf("remove s2"), did)
        none("card")
    }

    // --- another destination, or none ---

    /** The first thing the search finds. */
    private fun pick() {
        compose.onNodeWithTag("search_input").performTextInput("lonavala")
        compose.mainClock.advanceTimeBy(2_000)
        tap("result_${Fake.osmResults[1].id}")
    }

    @Test fun `change the destination from its card, and it's back on the map`() {
        show(Fake.onTheWay.copy(rideActive = false, riders = Fake.notRiding.riders))
        tap("arrival")
        none("place_add_stop")
        tap("place_change")
        exists("search_page")
        none("card")
        pick()
        tap("pin_keep")
        assertEquals(listOf("DEST Lonavala railway station, Lonavala, Maharashtra"), did)
        none("route_page")
        none("card")
    }

    @Test fun `or from the route page, and it's back there`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        tap("change_destination")
        pick()
        tap("pin_drop")
        assertEquals(listOf("new trip to Lonavala railway station, Lonavala, Maharashtra"), did)
        exists("route_page")
    }

    @Test fun `looking for a stop after that asks what it's for again`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        tap("change_destination")
        tap("back")
        exists("route_page")
        tap("add_stop")
        pick()
        exists("pin_stop")
        none("pin_keep")
    }

    @Test fun `the number at the top opens the destination`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        tap("route_end")
        exists("place_change")
    }

    @Test fun `clear the whole route, after asking, with the answer at the other end`() {
        show(Fake.onTheWay, page = RidePage.ROUTE)
        val clear = compose.onNodeWithTag("route_clear").getUnclippedBoundsInRoot()
        tap("route_clear")
        assertEquals("asks first", emptyList<String>(), did)
        compose.onNodeWithText("Meera and Ravi are riding there now.").assertExists()
        val yes = compose.onNodeWithTag("route_clear_yes").getUnclippedBoundsInRoot()
        assertTrue("$clear is clear of $yes", yes.right <= clear.left)
        tap("route_clear_yes")
        assertEquals(listOf("clear"), did)
        none("route_page")
    }

    @Test fun `with nothing to drag it's at the left, and the answer isn't`() {
        show(Fake.riding.copy(regroup = null, rideActive = false, riders = Fake.notRiding.riders), page = RidePage.ROUTE)
        none("drag_stops")
        val clear = compose.onNodeWithTag("route_clear").getUnclippedBoundsInRoot()
        tap("route_clear")
        none("route_riding") // nobody is
        val yes = compose.onNodeWithTag("route_clear_yes").getUnclippedBoundsInRoot()
        assertTrue("$clear is clear of $yes", clear.right <= yes.left)
        compose.mainClock.advanceTimeBy(9_000)
        none("route_clear_yes")
        exists("route_clear")
        assertEquals(emptyList<String>(), did)
    }

    @Test fun `clear it from the destination's card`() {
        show(Fake.onTheWay, dialog = RideDialog.PlaceMenu("dest"))
        tap("route_clear")
        says("place_about", "Lonavala and 3 stops go for everyone")
        tap("place_keep")
        none("place_about")
        tap("route_clear")
        tap("route_clear_yes")
        assertEquals(listOf("clear"), did)
        none("card")
    }

    @Test fun `stops without a destination, and nothing at all`() {
        show(Fake.onTheWay.copy(dest = null), page = RidePage.ROUTE)
        compose.onNodeWithText("Not set yet").assertExists()
        tap("set_destination")
        pick()
        tap("pin_change")
        assertEquals("the stops stay", listOf("DEST Lonavala railway station, Lonavala, Maharashtra"), did)
        change { it.copy(dest = null, stops = emptyList()) }
        none("add_stop")
        none("route_clear")
        compose.onNodeWithText("Set a destination").assertExists()
    }

    @Test fun `without a signal the route stays as it is`() {
        show(Fake.onTheWay.copy(connected = false), page = RidePage.ROUTE)
        for (tag in listOf("change_destination", "route_clear")) compose.onNodeWithTag(tag).assertIsNotEnabled()
        compose.onNodeWithText("No signal. The route can change once it's back.").assertExists()
        tap("route_dest")
        for (tag in listOf("place_change", "route_clear")) compose.onNode(hasTestTag(tag) and hasAnyAncestor(hasTestTag("card"))).assertIsNotEnabled()
    }

    @Test fun `thinking twice about removing one`() {
        show(Fake.onTheWay, dialog = RideDialog.PlaceMenu("s2"))
        tap("place_remove")
        tap("place_keep")
        tap("place_remove")
        compose.mainClock.advanceTimeBy(5_000)
        none("place_remove_yes")
        exists("place_remove")
        assertEquals(emptyList<String>(), did)
    }

    private val planning get() = Fake.onTheWay.copy(rideActive = false, riders = Fake.notRiding.riders)

    @Test fun `a map without a signal, before the ride`() {
        show(planning, page = RidePage.ROUTE)
        tap("offline_map")
        exists("offline_card")
        compose.onNodeWithText("Google Maps can then guide you to Lonavala without signal. Convoy itself still needs it.").assertExists()
        compose.onNodeWithText("Check that your whole route is inside the box.", substring = true).assertExists()
        assertEquals(emptyList<String>(), did) // it says what to tap first
        tap("offline_open")
        assertEquals(listOf("offline map, all of it"), did)
        none("offline_card")
        exists("route_page")
    }

    @Test fun `it's only offered when there's one to get`() {
        show(planning, page = RidePage.ROUTE)
        exists("offline_map")
        change { it.copy(rideActive = true) }
        none("offline_map")
        change { planning.copy(hasGoogleMaps = false) }
        none("offline_map")
        change { planning.copy(dest = null) }
        none("offline_map")
        change { planning.copy(stops = emptyList()) }
        exists("offline_map")
        // I'm there.
        change { planning.copy(visits = mapOf(Route.key(PlaceKind.DEST, Fake.dest) to mapOf("asha" to Visit(Fake.NOW - 60_000L)))) }
        none("offline_map")
    }

    @Test fun `too far for one map, it says so`() {
        show(planning.copy(dest = Place(12.9716, 77.5946, "Bengaluru, Karnataka")), page = RidePage.ROUTE)
        tap("offline_map")
        compose.onNodeWithText("Bengaluru is too far for one offline map.", substring = true).assertExists()
        compose.onNodeWithText("Check that your whole route", substring = true).assertDoesNotExist()
        tap("offline_open")
        assertEquals(listOf("offline map, part of it"), did)
    }

    @Test fun `a map can't be downloaded without a signal`() {
        show(planning.copy(connected = false), page = RidePage.ROUTE)
        tap("offline_map")
        compose.onNodeWithTag("offline_open").assertIsNotEnabled()
        compose.onNodeWithText("Downloading needs signal.", substring = true).assertExists()
        change { it.copy(connected = true) }
        tap("offline_open")
        assertEquals(listOf("offline map, all of it"), did)
    }

    @Test fun `a map from where I am needs to know where that is`() {
        show(planning.copy(me = null), page = RidePage.ROUTE)
        tap("offline_map")
        none("offline_open")
        tap("offline_locate")
        assertEquals(listOf("locate me"), did)
        change { it.copy(me = Fake.onTheWay.me) }
        none("offline_locate")
        tap("offline_open")
        assertEquals(listOf("locate me", "offline map, all of it"), did)
    }

    @Test fun `a friend changes or clears the destination meanwhile`() {
        show(planning, page = RidePage.ROUTE)
        tap("offline_map")
        change { it.copy(dest = Place(17.9237, 73.6586, "Mahabaleshwar, Maharashtra")) }
        compose.onNodeWithText("Google Maps can then guide you to Mahabaleshwar", substring = true).assertExists()
        change { it.copy(dest = null) }
        none("offline_card")
    }

    @Test fun `a double tap on it doesn't close the card again`() {
        show(planning, page = RidePage.ROUTE)
        compose.onNodeWithTag("offline_map").performClick()
        compose.mainClock.advanceTimeBy(150)
        compose.onNodeWithTag("card_beside").performTouchInput { down(Offset(width - 60f, 150f)); up() }
        settle()
        exists("offline_card")
        compose.onNodeWithTag("card_beside").performTouchInput { down(Offset(width - 60f, 150f)); up() }
        settle()
        none("offline_card")
    }
}
