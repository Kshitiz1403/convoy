package app.convoy

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val MIN = 60_000L

/** Using less battery: how often to ask for a position and to share it, and when not to hold back. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h2600dp-xxhdpi") // tall: no scrolling
class PowerTest {
    @get:Rule val compose = createComposeRule()

    private val now = 1_765_000_000_000L
    private fun pace(still: Long, sinceMoved: Long = still, low: Boolean = false, crash: Boolean = false, saving: Boolean = true) =
        Power.pace(saving, still, sinceMoved, low, crash)

    // --- in beta: nothing changes until it's turned on ---

    @Test fun `off, every position is asked for and shared, parked or nearly empty`() {
        for (still in listOf(0L, 30 * MIN)) for (low in listOf(false, true)) {
            assertEquals(Pace.RIDING, pace(still, low = low, saving = false))
        }
        for (watched in listOf(true, false)) for (low in listOf(true, false)) {
            assertEquals(0L, Power.shareEveryMs(false, Pace.RIDING, watched, low))
        }
        assertFalse(Power.low(saving = false, was = false, percent = 5, charging = false))
        assertFalse("turned off while low", Power.low(saving = false, was = true, percent = 5, charging = false))
    }

    @Test fun `off until the rider turns it on`() {
        val prefs = Prefs(ApplicationProvider.getApplicationContext<Context>())
        assertFalse(prefs.savePower)
        prefs.savePower = true
        assertTrue(Prefs(ApplicationProvider.getApplicationContext<Context>()).savePower)
    }

    @Test fun `the switch in Settings`() {
        val did = mutableListOf<Boolean>()
        settings(null, object : NoActions() { override fun setSavePower(on: Boolean) { did += on } })
        compose.onNodeWithText("Save battery (beta)").performClick()
        assertEquals(listOf(true), did)
    }

    // --- how often to look where I am ---

    @Test fun `parked after two minutes in one spot, not at a red light`() {
        assertEquals(Pace.RIDING, pace(0))
        assertEquals(Pace.RIDING, pace(2 * MIN - 1))
        assertEquals(Pace.PARKED, pace(2 * MIN))
        assertEquals("with crash detection too", Pace.PARKED, pace(2 * MIN, crash = true))
    }

    @Test fun `moved, or picked up, it looks properly for a minute`() {
        assertEquals(Pace.RIDING, pace(still = 30 * MIN, sinceMoved = 5_000))
        assertEquals(Pace.PARKED, pace(still = 31 * MIN, sinceMoved = MIN))
    }

    @Test fun `nearly empty it looks less often, unless crash detection needs it`() {
        assertEquals(Pace.LAST_BIT, pace(0, low = true))
        assertEquals(Pace.RIDING, pace(0, low = true, crash = true))
        assertEquals(Pace.PARKED, pace(5 * MIN, low = true))
    }

    /** A jolt only counts with a speed from shortly before it. */
    @Test fun `with crash detection on, riding always has a speed recent enough for it`() {
        for (low in listOf(false, true)) {
            assertTrue(pace(0, low = low, crash = true).everyMs * 2 < CrashDetector.RECENT_MS)
        }
    }

    @Test fun `low at 15 percent until it's charging or back at 20`() {
        assertFalse(Power.low(saving = true, was = false, percent = 16, charging = false))
        assertTrue(Power.low(saving = true, was = false, percent = 15, charging = false))
        assertTrue(Power.low(saving = true, was = true, percent = 19, charging = false))
        assertFalse(Power.low(saving = true, was = true, percent = 20, charging = false))
        assertFalse(Power.low(saving = true, was = true, percent = 9, charging = true))
        assertFalse(Power.low(saving = true, was = false, percent = null, charging = false))
    }

    // --- how often to tell the others ---

    private fun ravi(looking: Boolean?, riding: Boolean = true, age: Long = 0) =
        Rider("ravi", "Ravi", 18.5, 73.8, 10.0, 80, now - age, null, riding, looking = looking)
    private fun watched(vararg r: Rider) = Power.watched(r.associateBy { it.uid } + ("me" to ravi(true).copy(uid = "me")), "me", now)

    @Test fun `somebody looking at the map gets every position`() {
        assertFalse("me looking doesn't count", watched())
        assertFalse(watched(ravi(looking = false)))
        assertTrue(watched(ravi(looking = true)))
        assertTrue("from home as well", watched(ravi(looking = true, riding = false, age = 60 * MIN)))
        assertTrue(watched(ravi(false), ravi(true).copy(uid = "meera")))
    }

    @Test fun `older versions don't say, so on a ride they count as looking`() {
        assertTrue(watched(ravi(looking = null)))
        assertFalse("not on a ride", watched(ravi(looking = null, riding = false)))
        assertFalse("without signal there's nothing to see", watched(ravi(looking = null, age = 5 * MIN)))
    }

    @Test fun `every position, or every 20 seconds if nobody's looking`() {
        assertEquals(0L, Power.shareEveryMs(true, Pace.RIDING, watched = true, lowBattery = false))
        assertEquals(20_000L, Power.shareEveryMs(true, Pace.RIDING, watched = false, lowBattery = false))
        assertEquals(30_000L, Power.shareEveryMs(true, Pace.RIDING, watched = true, lowBattery = true))
        assertEquals(30_000L, Power.shareEveryMs(true, Pace.LAST_BIT, watched = true, lowBattery = true))
    }

    /** Friends see "no signal" once a position is this old. */
    @Test fun `never so rarely that friends think there's no signal`() {
        for (pace in Pace.entries) for (watched in listOf(true, false)) for (low in listOf(true, false)) {
            val oldest = pace.everyMs + Power.shareEveryMs(true, pace, watched, low)
            assertTrue("$pace: $oldest", oldest * 3 / 2 < Thresholds.STALE_MS)
        }
    }

    @Test fun `parked, each position is shared`() {
        assertTrue(Power.shareEveryMs(true, Pace.PARKED, watched = false, lowBattery = false) < Pace.PARKED.everyMs)
    }

    // --- what a ride used ---

    @Test fun `what the latest ride used`() {
        assertEquals("12% in 1 h 40 min", Power.used(96, 84, 100 * MIN))
        assertNull("was on a charger", Power.used(null, 84, 100 * MIN))
        assertNull("charged meanwhile", Power.used(80, 84, 100 * MIN))
        assertNull("too short to say anything", Power.used(96, 95, 5 * MIN))
        val prefs = Prefs(ApplicationProvider.getApplicationContext<Context>())
        assertNull(prefs.lastRideBattery)
        prefs.lastRideBattery = "12% in 1 h 40 min"
        assertEquals("12% in 1 h 40 min", prefs.lastRideBattery)
    }

    private fun settings(battery: String?, actions: RideActions = NoActions()) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ConvoyTheme { RideContent(Fake.notRiding, Fake.settings.copy(lastRideBattery = battery), actions, FakeMap, initialPage = RidePage.SETTINGS) }
        }
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun `shown in Settings`() {
        settings("12% in 1 h 40 min")
        compose.onNodeWithText("Your latest ride used 12% in 1 h 40 min").assertExists()
    }

    @Test fun `unless it isn't known`() {
        settings(null)
        compose.onNodeWithText("Your latest ride used", substring = true).assertDoesNotExist()
    }
}
