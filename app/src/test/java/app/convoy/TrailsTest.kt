package app.convoy

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ride trails: building each rider's path, and what the ride screen hands the map. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class TrailsTest {
    @get:Rule val compose = createComposeRule()

    private val t0 = 1_765_000_000_000L
    /** About 111 m north per 0.001 degree. */
    private fun north(steps: Int) = 18.500 + steps * 0.001

    // --- recording ---

    @Test fun `a ride becomes a path, one point per move`() {
        val r = TrailRecorder()
        for (i in 0..4) r.add("ravi", north(i), 73.8, t0 + i * 3_000L)
        assertEquals(5, r.trails().getValue("ravi").single().size)
    }

    @Test fun `standing still or GPS wobble adds nothing, nor does the same update twice`() {
        val r = TrailRecorder()
        r.add("ravi", 18.5, 73.8, t0)
        r.add("ravi", 18.50005, 73.8, t0 + 3_000)   // ~5 m
        r.add("ravi", 18.5, 73.8, t0 + 6_000)
        r.add("ravi", north(1), 73.8, t0 + 9_000)
        r.add("ravi", north(1), 73.8, t0 + 9_000)    // the same update arriving again
        assertEquals(2, r.trails().getValue("ravi").single().size)
    }

    @Test fun `a dead zone starts a new segment instead of a straight line across`() {
        val r = TrailRecorder()
        r.add("ravi", north(0), 73.8, t0)
        r.add("ravi", north(1), 73.8, t0 + 3_000)
        r.add("ravi", north(30), 73.8, t0 + 10 * 60_000)  // 3 km later, 10 minutes later
        r.add("ravi", north(31), 73.8, t0 + 10 * 60_000 + 3_000)
        assertEquals(listOf(2, 2), r.trails().getValue("ravi").map { it.size })
    }

    @Test fun `a GPS jump starts a new segment too`() {
        val r = TrailRecorder()
        r.add("ravi", north(0), 73.8, t0)
        r.add("ravi", north(1), 73.8, t0 + 3_000)
        r.add("ravi", north(12), 73.8, t0 + 6_000)  // 1.2 km in 3 seconds
        r.add("ravi", north(13), 73.8, t0 + 9_000)
        assertEquals(listOf(2, 2), r.trails().getValue("ravi").map { it.size })
    }

    @Test fun `riding on after a short pause keeps one line`() {
        val r = TrailRecorder()
        r.add("ravi", north(0), 73.8, t0)
        r.add("ravi", north(2), 73.8, t0 + 5 * 60_000) // 5 minutes at a red light, then 200 m on
        assertEquals(1, r.trails().getValue("ravi").size)
    }

    @Test fun `only the last three hours are kept`() {
        val r = TrailRecorder()
        r.add("ravi", north(0), 73.8, t0)
        r.add("ravi", north(1), 73.8, t0 + 60_000)
        r.add("ravi", north(2), 73.8, t0 + 3 * 60 * 60_000L + 30_000)
        assertEquals(listOf(north(1), north(2)), r.trails().getValue("ravi").flatten().map { it.lat })
    }

    @Test fun `each rider has their own path`() {
        val r = TrailRecorder()
        r.add("ravi", north(0), 73.8, t0)
        r.add("asha", north(0), 73.9, t0)
        assertEquals(setOf("ravi", "asha"), r.trails().keys)
    }

    // --- on the map ---

    private var drawn: List<MapTrail> = emptyList()
    private val map: MapSlot = { _, _, _, trails, _, _, _ -> drawn = trails }

    private fun path(vararg steps: Int) = listOf(steps.map { TrailPoint(north(it), 73.8, t0) })

    private fun show(state: RideUiState, settings: SettingsUiState = Fake.settings) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, settings, NoActions(), map) } }
        compose.mainClock.advanceTimeBy(200)
    }

    @Test fun `everyone's trail is drawn, mine the darkest and on top, and one who stopped riding faded`() {
        val riders = Fake.riders + ("meera" to Fake.riders.getValue("meera").copy(riding = false))
        show(Fake.riding.copy(riders = riders, trails = mapOf("ravi" to path(0, 1), "meera" to path(2, 3), "asha" to path(4, 5))))
        val byId = drawn.associateBy { it.id }
        assertEquals(setOf("ravi", "meera", "asha"), byId.keys)
        assertEquals("asha", drawn.last().id)
        assertEquals(1.0, byId.getValue("asha").opacity, 0.001)
        assertEquals(0.3, byId.getValue("ravi").opacity, 0.001)
        assertEquals(0.15, byId.getValue("meera").opacity, 0.001)
    }

    @Test fun `someone who left the group has no trail`() {
        show(Fake.riding.copy(trails = mapOf("gone" to path(0, 1))))
        assertEquals(emptyList<MapTrail>(), drawn)
    }

    @Test fun `trails can be turned off`() {
        show(Fake.riding.copy(trails = mapOf("ravi" to path(0, 1))), Fake.settings.copy(showTrails = false))
        assertEquals(emptyList<MapTrail>(), drawn)
    }
}
