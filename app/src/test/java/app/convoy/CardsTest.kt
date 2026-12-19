package app.convoy

import android.app.Application
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
        val card = compose.onNodeWithTag("card").getUnclippedBoundsInRoot()
        assertEquals((card.bottom - card.top).value, padding.calculateBottomPadding().value, 1f)
        tap("card_close")
        gone()
        assertTrue("pin" !in markers)
        assertTrue("the panel's again", padding.calculateBottomPadding() != card.bottom - card.top)
        assertEquals(emptyList<String>(), did)
    }

    /** It ended up underneath the card otherwise. */
    @Test fun `the map centres on a dropped pin once the card is there, at the same zoom`() {
        show(null)
        compose.runOnUiThread { longPress(18.7, 73.5); Snapshot.sendApplyNotifications() }
        settle()
        val card = compose.onNodeWithTag("card").getUnclippedBoundsInRoot()
        val (zoom, covered) = centred.single()
        assertEquals(null, zoom)
        assertEquals((card.bottom - card.top).value, covered, 1f)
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
        for (tag in listOf("place_card", "place_navigate", "place_show", "place_remove")) {
            val b = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue("$tag at $b", b.top >= 0.dp && b.bottom <= 914.dp)
        }
    }
}
