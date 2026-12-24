package app.convoy

import android.app.Application
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The cards at the bottom of the screen, about a place or a friend on the map. */
@RunWith(RobolectricTestRunner::class)
// Real text measurement (the default fakes it, so nothing would ever wrap).
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class CardsTest {
    @get:Rule val compose = createComposeRule()

    private val name = CompletableDeferred<String?>()
    private val did = mutableListOf<String>()
    private val actions = object : NoActions() {
        override suspend fun placeName(lat: Double, lng: Double) = name.await()
        override fun setPlace(kind: PlaceKind, place: Place) { did += "$kind ${place.label}" }
        override fun newTrip(dest: Place) { did += "new trip to ${dest.label}" }
    }
    private var padding = PaddingValues()
    private var markers = emptyList<String>()
    private var longPress: (Double, Double) -> Unit = { _, _ -> }
    /** Where the map was told to go, and how much of it was covered then. */
    private val centred = mutableListOf<Pair<Double?, Float>>()
    private val map: MapSlot = { handle, _, places, _, p, onLongPress, _ ->
        padding = p
        markers = places.map { it.id }
        longPress = onLongPress
        DisposableEffect(handle) {
            handle.attach(handle, focus = { _, _, zoom -> centred += zoom to padding.calculateBottomPadding().value }, fit = {}, center = { null }, show = {})
            onDispose { }
        }
    }

    private fun show(dialog: RideDialog?, state: RideUiState = Fake.riding, page: RidePage = RidePage.MAP) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, Fake.settings, actions, map, dialog, page) } }
        settle()
    }
    private fun settle() = compose.mainClock.advanceTimeBy(700)
    private fun tap(tag: String) { compose.onNodeWithTag(tag).performClick(); settle() }
    private fun gone() = compose.onNodeWithTag("card").assertDoesNotExist()
    /** From the card's top down: during a ride Halt is below it. */
    private fun covered() = compose.onRoot().getUnclippedBoundsInRoot().bottom - top("card")
    private fun top(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().top

    private val dropped = RideDialog.Pin(Place(18.7, 73.5, DROPPED_PIN))

    /** It caused mis-taps once. */
    @Test fun `the buttons don't move when the place's name arrives, however long it is`() {
        show(dropped)
        compose.onNodeWithTag("pin_title").assertTextEquals("Finding the place name…")
        val before = listOf("pin_dest", "pin_stop", "pin_regroup").map(::top)
        name.complete("Mahatma Society Club, Anandnagar, Kothrud, Pune, Maharashtra 411051, India")
        settle()
        compose.onNodeWithText("Mahatma Society", substring = true).assertExists()
        assertEquals(before, listOf("pin_dest", "pin_stop", "pin_regroup").map(::top))
        tap("pin_stop")
        assertTrue(did.single().startsWith("STOP Mahatma Society"))
        gone()
    }

    @Test fun `the picked place is on the map, clear of its card, until it's decided`() {
        show(dropped)
        assertTrue("pin" in markers)
        val covered = covered()
        assertEquals(covered.value, padding.calculateBottomPadding().value, 1f)
        tap("card_close")
        gone()
        assertTrue("pin" !in markers)
        assertTrue("the panel's again", padding.calculateBottomPadding() != covered)
        assertEquals(emptyList<String>(), did)
    }

    /** It ended up underneath the card otherwise. */
    @Test fun `the map centres on a dropped pin once the card is there, at the same zoom`() {
        show(null)
        compose.runOnUiThread { longPress(18.7, 73.5); Snapshot.sendApplyNotifications() }
        settle()
        val (zoom, bottom) = centred.single()
        assertEquals(null, zoom)
        assertEquals(covered().value, bottom, 1f)
    }

    @Test fun `what's offered depends on whether there's a destination`() {
        show(dropped, Fake.notRiding)
        compose.onNodeWithText("Where you're all heading").assertExists()
        compose.onNodeWithText("Somewhere on the way").assertExists()
    }

    @Test fun `with a destination it says what each one does to it`() {
        show(dropped)
        compose.onNodeWithText("Instead of Lonavala").assertExists()
        compose.onNodeWithText("On the way to Lonavala").assertExists()
    }

    // --- somewhere else than where the group was going ---

    private val fort = Place(18.366, 73.755, "Sinhagad Fort, Thoptewadi")

    @Test fun `another destination asks about the stops, and keeps them`() {
        show(RideDialog.Pin(fort), Fake.onTheWay)
        tap("pin_dest")
        assertEquals("asks first", emptyList<String>(), did)
        compose.onNodeWithText("Instead of Lonavala").assertExists()
        compose.onNodeWithText("Keep 3 stops").assertExists()
        // A name with a comma of its own would read as two stops.
        compose.onNodeWithText("The same ride. Cafe Goodluck, Shell and Karla Caves viewpoint stay on the way.").assertExists()
        compose.onNodeWithText("Meera and Ravi are riding and hear it at once.").assertExists()
        tap("pin_keep")
        assertEquals(listOf("DEST ${fort.label}"), did)
        gone()
    }

    @Test fun `or drops them, for a new trip`() {
        show(RideDialog.Pin(fort, asDest = true), Fake.onTheWay.copy(rideActive = false, riders = Fake.notRiding.riders))
        compose.onNodeWithTag("pin_dest").assertDoesNotExist() // it was looked for as that
        compose.onNodeWithText("Friends get an alert and a Go button.").assertExists()
        tap("pin_drop")
        assertEquals(listOf("new trip to ${fort.label}"), did)
        gone()
    }

    @Test fun `a double tap on Destination doesn't drop anything`() = doubleTapKeeps()

    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun `nor on a small phone`() = doubleTapKeeps()

    private fun doubleTapKeeps() {
        show(RideDialog.Pin(fort), Fake.onTheWay)
        val b = compose.onNodeWithTag("pin_dest").getUnclippedBoundsInRoot()
        tap("pin_dest")
        val drop = compose.onNodeWithTag("pin_drop").getUnclippedBoundsInRoot()
        assertTrue("$b is clear of $drop", b.bottom <= drop.top)
    }

    @Test fun `ending the ride at one of its stops, that one isn't kept or dropped`() {
        show(RideDialog.Pin(Fake.view.copy(lat = Fake.view.lat + 0.0005), asDest = true), Fake.onTheWay) // 55 m off
        compose.onNodeWithText("Keep 2 stops").assertExists()
        compose.onNodeWithText("The same ride. Cafe Goodluck and Shell stay on the way.").assertExists()
    }

    @Test fun `stops everyone has been to aren't asked about`() {
        val been = listOf("asha", "ravi", "meera").associateWith { Visit(Fake.NOW - 3_000_000, Fake.NOW - 2_000_000) }
        show(RideDialog.Pin(fort, asDest = true), Fake.onTheWay.copy(visits = mapOf("s1" to been, "s2" to been)))
        compose.onNodeWithText("Keep the stop").assertExists()
        compose.onNodeWithText("The same ride. Karla Caves viewpoint stays on the way.").assertExists()
        compose.onNodeWithText("A new trip. It goes for everyone.").assertExists()
    }

    @Test fun `without stops there's one button, and one for the first destination`() {
        show(RideDialog.Pin(fort, asDest = true), Fake.riding)
        compose.onNodeWithTag("pin_keep").assertDoesNotExist()
        compose.onNodeWithText("Change for all").assertExists()
        tap("pin_change")
        assertEquals(listOf("DEST ${fort.label}"), did)
    }

    @Test fun `the first destination, with stops there already`() {
        show(RideDialog.Pin(fort, asDest = true), Fake.onTheWay.copy(dest = null))
        compose.onNodeWithText("Instead of", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Set for all").assertExists()
    }

    @Test fun `without a signal nothing can be changed`() {
        show(RideDialog.Pin(fort, asDest = true), Fake.onTheWay.copy(connected = false))
        for (tag in listOf("pin_keep", "pin_drop")) compose.onNodeWithTag(tag).assertIsNotEnabled()
        compose.onNodeWithText("No signal. The route can change once it's back.").assertExists()
        assertEquals(emptyList<String>(), did)
    }

    @Test fun `a tap beside it dismisses it`() {
        show(RideDialog.PlaceMenu("dest"))
        compose.onNodeWithTag("card_beside").performTouchInput { down(androidx.compose.ui.geometry.Offset(200f, 400f)); up() }
        settle()
        gone()
    }

    @Test fun `a swipe down dismisses it, a swipe up doesn't`() {
        show(RideDialog.Rider("ravi"))
        compose.onNodeWithTag("rider_card").performTouchInput { swipeUp() }
        settle()
        compose.onNodeWithTag("card").assertExists()
        compose.onNodeWithTag("card").performTouchInput { swipeDown(startY = 40f, endY = 500f) }
        settle()
        gone()
    }

    @Test fun `a second tap while it goes does nothing`() {
        show(dropped)
        name.complete("Tea stall")
        settle()
        compose.onNodeWithTag("pin_stop").performClick()
        compose.mainClock.advanceTimeBy(48)
        compose.onNodeWithTag("pin_stop").performClick()
        settle()
        assertEquals(listOf("STOP Tea stall"), did)
    }

    @Test fun `it fits a small phone, with everyone's times`() {
        show(RideDialog.PlaceMenu("dest"), Fake.riding.copy(times = Fake.times, riders = Fake.riders + Fake.extraRiders))
        for (tag in listOf("place_card", "place_navigate", "place_show", "place_change", "route_clear")) {
            val b = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue("$tag at $b", b.top >= 0.dp && b.bottom <= 914.dp)
        }
    }
}
