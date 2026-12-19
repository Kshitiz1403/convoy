package app.convoy

import android.app.Application
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Navigating to a friend: tap their chip or their marker, then Navigate. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w360dp-h640dp-xhdpi") // the smallest phone there is
class RiderCardTest {
    @get:Rule val compose = createComposeRule()

    private val navigatedTo = mutableListOf<Pair<Double, Double>>()
    private val focused = mutableListOf<Pair<Double, Double>>()
    private val actions = object : NoActions() {
        override fun navigate(lat: Double, lng: Double) { navigatedTo += lat to lng }
    }

    /** A map that records where it centres and hands out its marker-tap callback. */
    private var tapMarker: (String) -> Unit = {}
    private val map: MapSlot = { handle, _, _, _, _, _, onTap ->
        tapMarker = onTap
        DisposableEffect(handle) {
            val owner = Any()
            handle.attach(owner, focus = { lat, lng, _ -> focused += lat to lng }, fit = {}, center = { null }, show = {})
            onDispose { handle.detach(owner) }
        }
    }

    private fun show(state: RideUiState = Fake.riding) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, Fake.settings, actions, map) } }
        settle()
    }

    private fun settle() = compose.mainClock.advanceTimeBy(500)

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        settle()
    }

    /** A marker tap, as the map reports it. A change from the test thread needs telling Compose about. */
    private fun tapOnMap(id: String) {
        compose.runOnIdle { tapMarker(id) }
        Snapshot.sendApplyNotifications()
        settle()
    }

    private val ravi = Fake.riders.getValue("ravi")

    @Test fun `tapping a friend centres on them and opens their card, and Navigate goes to them`() {
        show()
        tapOnMap("ravi")
        assertEquals(listOf(ravi.lat!! to ravi.lng!!), focused)
        compose.onNodeWithTag("rider_card").assertExists()
        tap("rider_navigate")
        assertTrue("It won't follow them" in org.robolectric.shadows.ShadowToast.getTextOfLatestToast()) // Ravi is riding at 48 km/h
        assertEquals(listOf(ravi.lat!! to ravi.lng!!), navigatedTo)
        compose.onNodeWithTag("rider_card").assertDoesNotExist()
    }

    @Test fun `Close just closes`() {
        show()
        tapOnMap("ravi")
        tap("card_close")
        compose.onNodeWithTag("rider_card").assertDoesNotExist()
        assertEquals(emptyList<Pair<Double, Double>>(), navigatedTo)
    }

    @Test fun `tapping a friend's marker opens their card`() {
        show()
        tapOnMap("meera")
        compose.onNodeWithTag("rider_card").assertTextEquals("Meera")
        compose.onNodeWithText("Battery 14%", substring = true).assertExists() // only the card shows battery
    }

    @Test fun `tapping the destination marker opens its menu, my marker and halts do nothing`() {
        show(Fake.riding.copy(halts = listOf(Fake.haltFromRavi)))
        tapOnMap("asha")
        compose.onNodeWithTag("rider_card").assertDoesNotExist()
        tapOnMap("halt-${Fake.haltFromRavi.id}")
        compose.onNodeWithTag("rider_card").assertDoesNotExist()
        tapOnMap("dest")
        compose.onNodeWithTag("place_navigate").assertExists()
    }

    @Test fun `a friend with no location yet can't be navigated to`() {
        show(Fake.notRiding.copy(riders = Fake.riders + ("ravi" to ravi.copy(lat = null, lng = null, ts = 0))))
        tapOnMap("ravi")
        compose.onNodeWithText("location isn't known yet", substring = true).assertExists()
        compose.onNodeWithTag("rider_navigate").assertIsNotEnabled()
    }

    @Test fun `a friend who isn't riding shows how old their location is`() {
        val away = ravi.copy(riding = false, ts = Fake.NOW - 3 * 3_600_000L)
        show(Fake.riding.copy(riders = Fake.riders + ("ravi" to away)))
        tapOnMap("ravi")
        compose.onNodeWithText("Not riding, seen 3 h 0 min ago", substring = true).assertExists()
        tap("rider_navigate")
        assertEquals(listOf(ravi.lat!! to ravi.lng!!), navigatedTo)
    }
}
