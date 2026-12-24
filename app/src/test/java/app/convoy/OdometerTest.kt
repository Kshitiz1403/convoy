package app.convoy

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick

import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Odometer readings: what it should say by now, asking for it around a ride, and on a past ride's page. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h1200dp-xxhdpi")
class OdometerTest {
    @get:Rule val compose = createComposeRule()

    // --- what it should say ---

    @Test fun `the last reading plus what's been ridden since`() {
        val o = Odometer(readingKm = 24_318, atRiddenM = 1_000_000.0)
        assertEquals(24_318, o.expectedKm(1_000_000.0))
        assertEquals(24_401, o.expectedKm(1_083_200.0))
        assertEquals("never less", 24_318, o.expectedKm(0.0))
    }

    @Test fun `it's remembered with everything ridden so far`() {
        val prefs = Prefs(ApplicationProvider.getApplicationContext<Context>())
        assertFalse("off until the rider wants it", prefs.odometerOn)
        assertNull(prefs.odometer)
        prefs.riddenM += 83_200.4
        prefs.riddenM += 12_000.0
        assertEquals(95_200.0, prefs.riddenM, 1.0)
        prefs.odometer = Odometer(124_318, prefs.riddenM)
        prefs.riddenM += 10_400.0
        assertEquals(124_328, prefs.odometer?.expectedKm(prefs.riddenM))
        prefs.odometer = null
        assertNull(prefs.odometer)
    }

    @Test fun `written the way people read it`() {
        assertEquals("24,318 to 24,401", OdometerText.range(24_318, 24_401))
        assertEquals("24,318 at the start", OdometerText.range(24_318, null))
        assertEquals("24,401 at the end", OdometerText.range(null, 24_401))
        assertNull(OdometerText.range(null, null))
        assertEquals(24_318, OdometerText.parse("24,318 km"))
        assertNull(OdometerText.parse(" "))
    }

    @Test fun `slips are pointed out, but not what GPS and a bike always differ by`() {
        assertNotNull(OdometerText.problem(24_318, 24_301))
        assertNull(OdometerText.problem(24_318, 24_318))
        assertNull(OdometerText.problem(null, 24_301))
        assertNull(OdometerText.doubt(24_318, 24_401, 80_000.0))
        assertNull("a few km on a short ride", OdometerText.doubt(100, 106, 2_000.0))
        assertEquals("That makes 903 km. Convoy measured 83.0 km.", OdometerText.doubt(24_318, 25_221, 83_000.0))
    }

    @Test fun `the start survives Android restarting Convoy mid-ride`() {
        val r = RideRecorder(1_000).apply { odoStart = 24_318 }
        assertEquals(24_318, RideRecorder.fromJson(r.toJson())!!.odoStart)
        assertNull(RideRecorder.fromJson(RideRecorder(1_000).toJson())!!.odoStart)
    }

    // --- asking ---

    private val did = mutableListOf<String>()
    private var state by mutableStateOf(Fake.riding)
    private var settings by mutableStateOf(Fake.settings.copy(odometer = true))
    private val actions = object : NoActions() {
        override fun noteOdometer(km: Int?) { did += "start $km" }
        override fun setRideOdometer(rideId: String, start: Int?, end: Int?) { did += "ride $start $end" }
        override fun setOdometer(on: Boolean) { did += "asking $on" }
    }
    private fun show(s: RideUiState, page: RidePage = RidePage.MAP) {
        state = s
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, settings, actions, FakeMap, initialPage = page) } }
        settle()
    }
    private fun settle() = compose.mainClock.advanceTimeBy(900)
    private fun tap(tag: String) { compose.onNodeWithTag(tag, useUnmergedTree = true).performClick(); settle() }
    /** The rest of a ride's numbers; [says] is one of them. */
    private fun more(says: String? = null) { tap("ride_more"); says?.let { compose.onNodeWithText(it).assertExists() } }
    private fun type(tag: String, text: String) { compose.onNodeWithTag(tag).performTextReplacement(text); settle() }
    private fun typed(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun change(to: () -> Unit) {
        compose.runOnUiThread { to(); Snapshot.sendApplyNotifications() }
        settle()
    }

    @Test fun `as a ride starts, with the number filled in`() {
        show(Fake.riding.copy(odometerNow = 24_318))
        compose.onNodeWithTag("odo_start_card").assertDoesNotExist()
        change { state = state.copy(askOdometer = true) }
        assertEquals("24318", typed("odo_start"))
        compose.onNodeWithText("Filled in from your last reading", substring = true).assertExists()
        tap("odo_save")
        assertEquals(listOf("start 24318"), did)
        compose.onNodeWithTag("odo_start_card").assertDoesNotExist()
    }

    @Test fun `the first time there's nothing to fill in`() {
        show(Fake.riding.copy(askOdometer = true))
        assertEquals("", typed("odo_start"))
        compose.onNodeWithTag("odo_save").assertIsNotEnabled()
        type("odo_start", "24x18") // not a number: ignored
        assertEquals("", typed("odo_start"))
        type("odo_start", "24318")
        tap("odo_save")
        assertEquals(listOf("start 24318"), did)
    }

    @Test fun `not this time`() {
        show(Fake.riding.copy(askOdometer = true))
        tap("odo_skip")
        assertEquals(listOf("start null"), did)
        compose.onNodeWithTag("odo_start_card").assertDoesNotExist()
    }

    @Test fun `closing it any other way counts as not this time`() {
        show(Fake.riding.copy(askOdometer = true))
        tap("card_close")
        assertEquals(listOf("start null"), did)
    }

    // --- on the ride's page ---

    /** My latest ride, 42.3 km, with Ravi and Meera. */
    private fun withReadings(start: Int?, end: Int?): RideUiState {
        val ride = Fake.ride
        val parts = ride.riders.flatMap { it.parts }.map { if (it.uid == "asha") it.copy(odoStart = start, odoEnd = end) else it.copy(odoStart = 7_000, odoEnd = 7_043) }
        val rides = GroupRides.of(parts, "asha", "Asha")
        return Fake.notRiding.copy(pastRides = rides, openRide = rides.single().id)
    }
    private fun justEnded(start: Int?) = withReadings(start, null).let { it.copy(endedRide = it.openRide) }

    @Test fun `after a ride, the end is worked out and only needs a look`() {
        show(justEnded(24_318))
        assertEquals("24318" to "24360", typed("odo_start") to typed("odo_end"))
        compose.onNodeWithTag("odo_note").assertTextContains("Convoy's guess", substring = true)
        tap("odo_save")
        assertEquals(listOf("ride 24318 24360"), did)
        compose.onNodeWithTag("odo_card").assertDoesNotExist()
    }

    @Test fun `with no reading at the start, the end is what it should say now`() {
        show(justEnded(null).copy(odometerNow = 24_361))
        assertEquals("" to "24361", typed("odo_start") to typed("odo_end"))
        tap("odo_save")
        assertEquals(listOf("ride null 24361"), did)
    }

    @Test fun `a ride picked from the list doesn't ask, and neither does one that has it already`() {
        show(withReadings(24_318, null))
        compose.onNodeWithTag("odo_card").assertDoesNotExist()
        more("24,318 at the start")
        change { state = withReadings(24_318, 24_360).let { it.copy(endedRide = it.openRide) } }
        compose.onNodeWithTag("odo_card").assertDoesNotExist()
        tap("card_close")
        more("24,318 to 24,360")
    }

    @Test fun `not asked unless the rider wants that, but there's a way in`() {
        settings = Fake.settings
        show(justEnded(null))
        compose.onNodeWithTag("odo_card").assertDoesNotExist()
        more("Add")
        tap("ride_odometer")
        assertEquals("an old ride's isn't guessed at", "", typed("odo_end"))
        tap("odo_asking")
        type("odo_start", "24318")
        type("odo_end", "24360")
        tap("odo_save")
        assertEquals(listOf("asking true", "ride 24318 24360"), did)
    }

    @Test fun `an end below the start can't be saved, a doubtful one can`() {
        show(withReadings(24_318, 24_360))
        more()
        tap("ride_odometer")
        compose.onNodeWithTag("odo_save").assertIsNotEnabled() // nothing to save yet
        type("odo_end", "2436")
        compose.onNodeWithTag("odo_note").assertTextContains("less than at the start", substring = true)
        compose.onNodeWithTag("odo_save").assertIsNotEnabled()
        type("odo_end", "25360")
        compose.onNodeWithTag("odo_note").assertTextContains("Convoy measured 42.3 km", substring = true)
        compose.onNodeWithTag("odo_save").assertIsEnabled()
    }

    @Test fun `a friend's is there to see, not to change`() {
        show(withReadings(24_318, 24_360))
        tap("trail_Ravi")
        more()
        compose.onNodeWithText("7,000 to 7,043").assertExists()
        tap("ride_odometer")
        compose.onNodeWithTag("odo_card").assertDoesNotExist()
    }

    @Test fun `rides from before a reinstall can't be changed`() {
        show(withReadings(null, null).copy(myId = "asha2", myName = "Asha"))
        more()
        compose.onNodeWithTag("ride_odometer").assertDoesNotExist()
    }

    @Config(qualifiers = "w411dp-h2400dp-xxhdpi") // tall: no scrolling
    @Test fun `the setting`() {
        settings = Fake.settings
        show(Fake.notRiding, RidePage.SETTINGS)
        compose.onNodeWithText("Odometer readings").performClick()
        assertEquals(listOf("asking true"), did)
    }
}
