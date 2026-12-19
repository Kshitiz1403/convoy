package app.convoy

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Before a ride: the same screen as riding, with Start ride where Halt will be, and everything else one tap away. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class InkBeforeTest {
    @get:Rule val compose = createComposeRule()

    private val did = mutableListOf<String>()
    private var state by mutableStateOf(Fake.notRiding)
    private val actions = object : NoActions() {
        override fun startRide() { did += "start" }
        override fun halt(reason: Reason) { did += "halt" }
    }
    private val planned = Fake.onTheWay.copy(rideActive = false, riders = Fake.notRiding.riders)
    private val alone = Fake.notRiding.copy(riders = mapOf("asha" to Fake.riders.getValue("asha")), dest = null, regroup = null, stops = emptyList())

    private fun show(s: RideUiState, settings: SettingsUiState = Fake.settings, page: RidePage = RidePage.MAP, dialog: RideDialog? = null) {
        state = s
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, settings, actions, FakeMap, dialog, page) } }
        settle()
    }
    private fun settle() = compose.mainClock.advanceTimeBy(900)
    private fun change(s: RideUiState) { compose.runOnUiThread { state = s; Snapshot.sendApplyNotifications() }; settle() }
    private fun node(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)
    private fun tap(tag: String) { node(tag).performClick(); settle() }
    private fun shown(vararg tags: String) = tags.forEach { node(it).assertExists() }
    private fun gone(vararg tags: String) = tags.forEach { node(it).assertDoesNotExist() }

    @Test fun `nowhere to go yet - Where to, and a tap searches`() {
        show(alone.copy(riders = Fake.notRiding.riders))
        node("big").assertTextEquals("Where to?")
        node("under").assertTextEquals("Search, or hold the map")
        shown("start_ride", "past_rides", "group_code", "settings", "speed_dial")
        gone("route", "halt", "talk", "more", "fuel", "center_me")
        tap("arrival")
        shown("search_page")
    }

    @Test fun `alone - getting friends here comes first`() {
        show(alone)
        node("under").assertTextEquals("No friends here yet")
        gone("speed_dial")
        tap("invite")
        shown("share_card")
    }

    @Test fun `somewhere to go - its card and the route are one tap away`() {
        show(planned)
        tap("arrival")
        shown("place_card", "place_navigate", "place_add_stop", "place_remove")
        tap("card_close")
        tap("route")
        shown("route_page")
    }

    @Test fun `starting a ride changes what's around the number, not where things are`() {
        show(planned)
        val before = node("start_ride").getUnclippedBoundsInRoot()
        tap("start_ride")
        assertEquals(listOf("start"), did)
        change(Fake.onTheWay)
        val halt = node("halt").getUnclippedBoundsInRoot()
        assertEquals(before.top.value, halt.top.value, 1f)
        assertEquals(before.bottom.value, halt.bottom.value, 1f)
        gone("start_ride", "past_rides", "group_code")
        shown("more", "talk")
    }

    @Test fun `one notice at a time`() {
        show(Fake.notRiding.copy(update = UpdateState.Available(Fake.release), care = listOf(CareState(CareItem.PUC, CareRecord(), CareLevel.SOON, kmLeft = null, daysLeft = 9))))
        shown("update_banner")
        gone("care_banner")
        tap("update_hide")
        gone("update_banner")
        shown("care_banner")
    }

    @Test fun `big enough for gloves, and nothing on top of anything else`() {
        show(planned, Fake.settings.copy(fuel = true))
        val tags = listOf("past_rides", "group_code", "settings", "fuel", "speed_dial", "route", "start_ride")
        val bounds = tags.associateWith { node(it).getUnclippedBoundsInRoot() }
        for ((tag, b) in bounds) assertTrue("$tag is ${b.bottom - b.top} high", b.bottom - b.top >= 56.dp)
        for ((a, x) in bounds) for ((b, y) in bounds) if (a < b) {
            assertTrue("$a is on $b", x.right <= y.left + 1.dp || y.right <= x.left + 1.dp || x.bottom <= y.top + 1.dp || y.bottom <= x.top + 1.dp)
        }
    }

    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    @Test fun `on a small phone with large text everything is still there`() {
        show(planned, Fake.settings.copy(fuel = true))
        for (tag in listOf("past_rides", "group_code", "settings", "fuel", "speed_dial", "route", "start_ride", "arrival")) {
            val b = node(tag).getUnclippedBoundsInRoot()
            assertTrue("$tag at $b", b.left >= 0.dp && b.right <= 360.dp && b.top >= 0.dp && b.bottom <= 640.dp)
        }
    }
}
