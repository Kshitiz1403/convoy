package app.convoy

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every card that can be open during a ride, with a lot to show, what it starts with, and what it's there for. */
internal enum class CardOverHalt(val dialog: RideDialog, val title: String, val main: String, val state: RideUiState = Fake.onTheWay) {
    FRIEND(RideDialog.Rider("ravi"), "rider_card", "rider_navigate", Fake.onTheWay.copy(numbers = mapOf("ravi" to FriendNumber("+919876543210", pickedAs = "Ravi Kumar Office")))),
    FRIEND_STOPPED(RideDialog.Rider("meera"), "rider_card", "rider_navigate"),
    PLACE(RideDialog.PlaceMenu("dest"), "place_card", "place_navigate", Fake.onTheWay.copy(times = Fake.times, riders = Fake.riders + Fake.extraRiders)),
    PICKED(RideDialog.Pin(Place(18.75, 73.41, "Highway Food Court, Lonavala")), "pin_title", "pin_dest"),
    PICKED_STOPS(RideDialog.Pin(Place(18.366, 73.755, "Sinhagad Fort, Thoptewadi"), asDest = true), "pin_title", "pin_keep"),
    PICKED_DEST(RideDialog.Pin(Place(18.366, 73.755, "Sinhagad Fort, Thoptewadi"), asDest = true), "pin_title", "pin_change", Fake.riding.copy(stops = emptyList())),
    FUEL(RideDialog.Fuel, "fuel_card", "fuel_full", Fake.filled),
    FUEL_FIRST(RideDialog.Fuel, "fuel_card", "fuel_save"),
    LITRES(RideDialog.FilledUp, "filled_up_card", "fuel_took_save", Fake.filled),
    MILEAGE(RideDialog.RealMileage(Measured(172.0, 8.2, byOdometer = false), before = 42.0, wasMeasured = false), "mileage_card", "mileage_keep", Fake.filled),
    ODOMETER(RideDialog.Odometer, "odo_start_card", "odo_save", Fake.onTheWay.copy(odometerNow = 24_318)),
    CALL(RideDialog.SpeedDial, "call_friends", "phone_mine", Fake.onTheWay.copy(riders = Fake.riders + Fake.extraRiders)),
    SHARE(RideDialog.Share, "share_card", "share_group", Fake.onTheWay.copy(familyOn = true)),
    END(RideDialog.EndRide, "end_card", "confirm_end", Fake.onTheWay.copy(familyOn = true));

    /** Not words to tap, which are as high as they need to be. */
    val isBar get() = this != PICKED && this != PICKED_STOPS && this != CALL
}

/** During a ride Halt is always there: a card ends above it, and it neither moves nor changes when one comes or goes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xhdpi")
class HaltOverCardsTest {
    @get:Rule val compose = createComposeRule()

    private val did = mutableListOf<String>()
    private val actions = object : NoActions() {
        override fun halt(reason: Reason) { did += "halt $reason" }
        override fun noteOdometer(km: Int?) { did += "odometer $km" }
        override fun navigate(lat: Double, lng: Double) { did += "navigate" }
        override fun endRide() { did += "end ride" }
        override fun dismissLink() { did += "no other group" }
    }
    private val settings = Fake.settings.copy(fuel = true, odometer = true)
    private var state by mutableStateOf(Fake.onTheWay)
    private var dialog by mutableStateOf<RideDialog?>(null)
    /** Counts up for a fresh screen: which card is open is its own business after that. */
    private var fresh by mutableStateOf(0)

    private fun show(s: RideUiState, d: RideDialog?, page: RidePage = RidePage.MAP) {
        state = s
        dialog = d
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { key(fresh) { RideContent(state, settings, actions, FakeMap, dialog, page) } } }
        settle()
    }
    private fun settle(ms: Long = 700) = compose.mainClock.advanceTimeBy(ms)
    private fun change(to: () -> Unit) = compose.runOnUiThread { to(); Snapshot.sendApplyNotifications() }
    private fun next(c: CardOverHalt) { change { state = c.state; dialog = c.dialog; fresh++ }; settle() }
    private fun box(tag: String): DpRect = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
    private val screen get() = compose.onRoot().getUnclippedBoundsInRoot()
    private fun gone(tag: String) = compose.onNodeWithTag(tag).assertDoesNotExist()
    /** What's really to be seen a little inside Halt's left edge: not what's drawn there, but under a card. */
    private fun colour(/** Rather than Halt itself, what's this far above it. */ above: Dp? = null): Int = compose.onRoot().captureToImage().asAndroidBitmap().let { b ->
        val h = box("halt")
        val px = b.width / screen.right.value
        b.getPixel(((h.left.value + 30) * px).toInt(), ((h.top.value + (above?.let { -it.value } ?: (h.height.value / 2))) * px).toInt())
    }

    private fun everyCard() {
        show(Fake.onTheWay, null)
        val halt = box("halt")
        assertTrue(halt.height >= 76.dp)
        for (c in CardOverHalt.entries) {
            next(c)
            assertEquals("$c: it hasn't moved", halt, box("halt"))
            val card = box("card")
            assertEquals("$c: the card ends where Halt starts", halt.top.value, card.bottom.value, 1f)
            assertTrue("$c: its title and X are on the screen", box(c.title).top >= 0.dp && box("card_close").top >= 0.dp)
            val main = box(c.main)
            assertTrue("$c: its button is whole, ${main.height}", main.height >= 60.dp)
            if (c.isBar) assertTrue("$c: lower than Halt, ${main.height}", main.height < halt.height)
            val gap = if (screen.height < 740.dp) 20f else 32f
            assertTrue("$c: well away from Halt, ${halt.top - main.bottom}", (halt.top - main.bottom).value >= gap - 1)
            if (c.isBar) assertEquals("$c: and no more than that", gap, (halt.top - main.bottom).value, 1f)
            did.clear()
            compose.onNodeWithTag("halt").performClick()
            settle()
            assertEquals("$c: one tap", if (c == CardOverHalt.ODOMETER) listOf("odometer null", "halt HALT") else listOf("halt HALT"), did)
            gone("card")
        }
    }

    @Test fun `every card ends above Halt, which works at once`() = everyCard()

    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun `on a small phone too`() = everyCard()

    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    @Test fun `and with large text`() = everyCard()

    @Test fun `it's red all along while a card comes and goes`() {
        show(Fake.onTheWay, null)
        val halt = box("halt")
        val red = colour()
        assertEquals("it's Halt's colour", Ink.of(dark = false, alarm = false).halt.toArgb(), red)
        change { state = Fake.filled; dialog = RideDialog.Fuel; fresh++ }
        fun watch(what: String) = repeat(14) {
            settle(32)
            assertEquals("$what, ${it * 32} ms", red, colour())
            assertEquals(halt, box("halt"))
        }
        watch("the card comes")
        compose.onNodeWithTag("card_close").performClick()
        watch("it goes")
        gone("card")
        // Pulled down it goes behind Halt, not over it.
        change { fresh++ }
        settle()
        compose.onNodeWithTag("card").performTouchInput { down(topCenter.copy(y = 300f)); moveBy(Offset(0f, 150f)); moveBy(Offset(0f, 120f)) }
        settle(32)
        assertEquals("while it's pulled", red, colour())
    }

    @Test fun `while a card slides away Halt works, and the card's own buttons don't`() {
        show(Fake.onTheWay, RideDialog.Rider("ravi"))
        compose.onNodeWithTag("rider_navigate").performClick()
        settle(48)
        compose.onNodeWithTag("rider_navigate").performClick()
        compose.onNodeWithTag("halt").performClick()
        settle()
        assertEquals(listOf("navigate", "halt HALT"), did)
    }

    @Test fun `during a friend's halt the card is red too, and only Halt is white`() {
        show(Fake.onTheWay.copy(halts = listOf(Fake.haltFromRavi)), null)
        val halt = box("halt")
        change { dialog = RideDialog.EndRide; fresh++ }
        settle()
        assertEquals(halt, box("halt"))
        assertEquals(halt.top.value, box("card").bottom.value, 1f)
        val red = Ink.of(dark = false, alarm = true)
        assertEquals(red.halt.toArgb(), colour())
        assertEquals("right above it", red.land.toArgb(), colour(above = 8.dp))
        assertEquals("the card's own button", red.tint.toArgb(), colour(above = 40.dp))
        // Put away: everything is as it was.
        change { state = Fake.onTheWay }
        settle()
        val white = Ink.of(dark = false, alarm = false)
        assertEquals(listOf(white.halt, white.land, white.tint).map { it.toArgb() }, listOf(colour(), colour(above = 8.dp), colour(above = 40.dp)))
    }

    @Test fun `typing, the card sits on the keyboard, and it's back above Halt after that`() {
        lateinit var view: android.view.View
        state = CardOverHalt.LITRES.state
        dialog = CardOverHalt.LITRES.dialog
        compose.mainClock.autoAdvance = false
        compose.setContent { view = LocalView.current; ConvoyTheme { RideContent(state, settings, actions, FakeMap, dialog) } }
        settle()
        val halt = box("halt")
        fun save() = box("fuel_took_save").bottom.value
        val without = save()
        assertEquals(halt.top.value - 32, without, 1f)
        fun keyboard(high: Dp) {
            val px = (high.value * view.resources.displayMetrics.density).toInt()
            compose.runOnUiThread {
                ViewCompat.dispatchApplyWindowInsets(view, WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px)).build())
                Snapshot.sendApplyNotifications()
            }
            settle()
        }
        keyboard(300.dp)
        assertEquals("right on the keyboard", screen.bottom.value - 300 - 16, save(), 1f)
        assertEquals("Halt is under it, where it was", halt, box("halt"))
        // On its way down, lower than the card: the card has arrived.
        keyboard(60.dp)
        assertEquals(without, save(), 1f)
        keyboard(0.dp)
        assertEquals(without, save(), 1f)
    }

    @Test fun `the second tap of a double tap on End ride doesn't end it`() {
        show(Fake.onTheWay, null)
        change { dialog = RideDialog.EndRide; fresh++ }
        settle(200)
        compose.onNodeWithTag("confirm_end").performClick()
        settle(300)
        assertEquals(emptyList<String>(), did)
        compose.onNodeWithTag("confirm_end").performClick()
        settle()
        assertEquals(listOf("end ride"), did)
    }

    @Test fun `asked to switch groups, Halt leaves me in mine`() {
        show(Fake.onTheWay.copy(linkedCode = "AB23CD"), null)
        assertEquals(box("halt").top.value, box("card").bottom.value, 1f)
        compose.onNodeWithTag("halt").performClick()
        assertEquals(listOf("no other group", "halt HALT"), did)
    }

    /** It ended in "Call 112" there, and two red buttons on top of each other are no good to anyone. */
    @Test fun `the help card has the whole screen`() {
        show(Fake.onTheWay, RideDialog.Helping("ravi"))
        assertEquals(screen.bottom, box("card").bottom)
        assertTrue(box("help_112").top >= box("halt").top - 1.dp)
    }

    @Test fun `before a ride there's no Halt, so the card goes all the way down`() {
        show(Fake.onTheWay.copy(rideActive = false), RideDialog.PlaceMenu("dest"))
        assertEquals(screen.bottom, box("card").bottom)
    }

    @Test fun `over the route page the card goes all the way down`() {
        show(Fake.onTheWay, RideDialog.PlaceMenu("dest"), RidePage.ROUTE)
        assertEquals(screen.bottom, box("card").bottom)
    }

    @Config(qualifiers = "w800dp-h360dp-land-xhdpi")
    @Test fun `on a phone held sideways a card needs all the room there is`() {
        show(Fake.onTheWay, RideDialog.EndRide)
        assertEquals(screen.bottom, box("card").bottom)
        assertTrue(box("confirm_end").height >= 60.dp)
    }

    /** The panel stayed away with it: no number, no Talk, no Halt. */
    @Test fun `a card that goes by itself brings the panel back`() {
        show(Fake.onTheWay, null)
        val before = compose.onRoot().captureToImage().asAndroidBitmap()
        val number = compose.onNodeWithTag("big", useUnmergedTree = true).getUnclippedBoundsInRoot()
        fun dark(b: android.graphics.Bitmap): Int {
            val px = b.width / screen.right.value
            var n = 0
            for (x in (number.left.value * px).toInt() until (number.right.value * px).toInt() step 2) for (y in (number.top.value * px).toInt() until (number.bottom.value * px).toInt() step 2)
                if (b.getPixel(x, y) and 0xff < 0x40) n++
            return n
        }
        change { dialog = RideDialog.Rider("ravi"); fresh++ }
        settle()
        change { state = state.copy(riders = state.riders - "ravi") }
        settle()
        gone("card")
        assertEquals(dark(before).toDouble(), dark(compose.onRoot().captureToImage().asAndroidBitmap()).toDouble(), dark(before) * 0.05)
    }
}
