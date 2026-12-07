package app.convoy

import android.app.Application
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The ride summary: adding up a ride from noisy GPS, how it reads, and the screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // drawing the shareable image needs real graphics
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class RideSummaryTest {
    @get:Rule val compose = createComposeRule()

    private val t0 = 1_765_000_000_000L
    /** Riding north: about 33 m every 3 s, 40 km/h. */
    private fun RideRecorder.ride(fromStep: Int, steps: Int, startAt: Long, speed: Double = 11.1) {
        for (i in 0..steps) onFix(18.5 + (fromStep + i) * 0.0003, 73.8, speed, 5f, startAt + i * 3_000L)
    }

    // --- adding up ---

    @Test fun `a steady ride - distance, riding time and top speed`() {
        val r = RideRecorder(t0)
        r.ride(0, 10, t0)
        val s = r.summary(t0 + 30_000)
        assertEquals(333.0, s.distanceM, 5.0)
        assertEquals(30_000L, s.movingMs)
        assertEquals("40 km/h", RideText.speed(s.topSpeedMs))
    }

    @Test fun `standing still, GPS wobble adds no distance and counts as stopped`() {
        val r = RideRecorder(t0)
        r.ride(0, 5, t0)
        val wobble = listOf(0.00005, -0.00008, 0.00010, -0.00004, 0.00007, 0.0)
        wobble.forEachIndexed { i, d -> r.onFix(18.5 + 5 * 0.0003 + d, 73.8 + d, 0.3, 8f, t0 + 15_000 + (i + 1) * 10_000L) }
        val s = r.summary(t0 + 75_000)
        assertEquals(167.0, s.distanceM, 5.0)
        assertEquals(15_000L, s.movingMs)
        assertEquals(60_000L, s.stoppedMs)
    }

    @Test fun `a single speed spike isn't the top speed`() {
        val r = RideRecorder(t0)
        r.ride(0, 3, t0)
        r.onFix(18.5 + 4 * 0.0003, 73.8, 45.0, 5f, t0 + 12_000) // one reading of 162 km/h
        r.ride(5, 3, t0 + 15_000)
        assertEquals("40 km/h", RideText.speed(r.summary(t0 + 24_000).topSpeedMs))
    }

    @Test fun `poor fixes and impossible jumps are ignored`() {
        val r = RideRecorder(t0)
        r.ride(0, 3, t0)
        r.onFix(18.6, 73.9, 11.0, 80f, t0 + 10_000)    // 80 m accuracy
        r.onFix(18.9, 73.8, null, 5f, t0 + 11_000)     // 40 km in a second
        r.ride(4, 3, t0 + 12_000)
        assertEquals(233.0, r.summary(t0 + 21_000).distanceM, 5.0)
    }

    @Test fun `a long gap between fixes counts as stopped, not riding`() {
        val r = RideRecorder(t0)
        r.ride(0, 2, t0)
        r.onFix(18.5 + 3 * 0.0003, 73.8, 11.1, 5f, t0 + 6_000 + 5 * 60_000) // GPS silent for 5 minutes
        val s = r.summary(t0 + 6_000 + 5 * 60_000)
        assertEquals(6_000L, s.movingMs)
    }

    @Test fun `average speed is while moving`() {
        val s = RideSummary(t0, t0 + 2 * 3_600_000, distanceM = 60_000.0, movingMs = 3_600_000, stoppedMs = 3_600_000, topSpeedMs = 25.0, route = emptyList())
        assertEquals(60, (s.averageSpeedMs * 3.6).toInt())
    }

    @Test fun `a test start-and-stop is too short for a summary`() {
        assertTrue(RideSummary(t0, t0 + 60_000, 120.0, 30_000, 30_000, 5.0, emptyList()).trivial)
        assertFalse(RideSummary(t0, t0 + 60_000, 2_000.0, 60_000, 0, 30.0, emptyList()).trivial)
        assertFalse("a long wait counts too", RideSummary(t0, t0 + 20 * 60_000, 0.0, 0, 20 * 60_000, 0.0, emptyList()).trivial)
    }

    @Test fun `the route is thinned to about one point per 100 m, ending where you ended`() {
        val r = RideRecorder(t0)
        r.ride(0, 30, t0) // ~1 km in 33 m steps
        val route = r.summary(t0 + 90_000).route
        assertTrue(route.size in 9..13)
        assertEquals(18.5 + 30 * 0.0003, route.last().lat, 1e-9)
    }

    @Test fun `a ride in progress survives being stored, and carries on`() {
        val r = RideRecorder(t0)
        r.ride(0, 5, t0)
        val back = RideRecorder.fromJson(r.toJson())!!
        back.ride(6, 4, t0 + 18_000)
        r.ride(6, 4, t0 + 18_000)
        assertEquals(r.summary(t0 + 30_000), back.summary(t0 + 30_000))
        assertNull(RideRecorder.fromJson("not json"))
    }

    @Test fun `a summary survives being stored`() {
        val s = RideSummary(t0, t0 + 1000, 1.5, 1, 2, 3.0, listOf(TrailPoint(18.5, 73.8, t0)), halts = 2, with = listOf("Meera", "Ravi"))
        assertEquals(s, RideSummary.fromJson(s.toJson()))
    }

    // --- how it reads ---

    @Test fun `numbers read naturally`() {
        assertEquals("850 m", RideText.distance(850.0))
        assertEquals("42.3 km", RideText.distance(42_310.0))
        assertEquals("142 km", RideText.distance(142_310.0))
        assertEquals("40 s", RideText.duration(40_000L))
        assertEquals("45 min", RideText.duration(45 * 60_000L))
        assertEquals("3 h 5 min", RideText.duration(185 * 60_000L))
        assertEquals("98 km/h", RideText.speed(27.3))
    }

    @Test fun `who came along and how many halts`() {
        fun s(with: List<String>, halts: Int) = RideSummary(t0, t0, 0.0, 0, 0, 0.0, emptyList(), halts, with)
        assertEquals("With Ravi · 1 halt", RideText.company(s(listOf("Ravi"), 1)))
        assertEquals("With Kabir, Meera and Ravi · 3 halts", RideText.company(s(listOf("Kabir", "Meera", "Ravi"), 3)))
        assertNull(RideText.company(s(emptyList(), 0)))
    }

    // --- the screen ---

    @Test fun `the summary shows the ride, shares it as an image, and closes`() {
        var shared: ImageBitmap? = null
        var closed = false
        compose.setContent { ConvoyTheme { RideSummaryScreen(Fake.rideSummary, onShare = { shared = it }, onClose = { closed = true }) } }
        compose.onNodeWithTag("ride_distance").assertExists()
        compose.onNodeWithText("With Meera and Ravi · 2 halts").assertExists()
        compose.onRoot().captureToImage() // on the PC nothing is drawn until asked; a phone draws the card anyway
        compose.onNodeWithTag("share_ride").performClick()
        compose.waitUntil(5_000) { shared != null }
        assertTrue("an image of the card", shared!!.width > 500 && shared!!.height > 500)
        compose.onNodeWithTag("back").performClick()
        assertTrue(closed)
    }

    @Test fun `a finished ride's summary covers the map`() {
        compose.setContent { ConvoyTheme { RideContent(Fake.notRiding.copy(summary = Fake.rideSummary), Fake.settings, NoActions(), FakeMap) } }
        compose.onNodeWithTag("ride_summary").assertExists()
    }

    @Test fun `Settings can open the last ride again`() {
        var opened = 0
        val actions = object : NoActions() { override fun openLastRide() { opened++ } }
        compose.setContent {
            ConvoyTheme { RideContent(Fake.notRiding, Fake.settings.copy(lastRide = Fake.rideSummary), actions, FakeMap, initialPage = RidePage.SETTINGS) }
        }
        compose.onNodeWithTag("last_ride").performScrollTo().performClick()
        assertEquals(1, opened)
    }
}
