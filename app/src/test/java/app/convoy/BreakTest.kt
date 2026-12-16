package app.convoy

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val MIN = 60_000L

/** The break reminder: how long they've been on the road, when it speaks up, and its setting. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h1900dp-xxhdpi") // tall: no scrolling
class BreakTest {
    @get:Rule val compose = createComposeRule()

    private val t0 = 1_765_000_000_000L
    private var now = t0
    private var km = 0.0
    private var r = RideRecorder(t0)

    private fun fix(speed: Double, accuracy: Float = 5f, offM: Double = 0.0) =
        r.onFix(18.0 + (km + offM / 1000) / 111.195, 73.8, speed, accuracy, now)

    /** 54 km/h, a fix every 10 seconds. */
    private fun ride(minutes: Int) = repeat(minutes * 6) { now += 10_000; km += 0.15; fix(15.0) }
    private fun stop(minutes: Int, accuracy: Float = 5f, offM: Double = 0.0) = repeat(minutes * 6) { now += 10_000; fix(0.0, accuracy, offM) }
    private fun road() = r.onTheRoadMs(now)?.let { it / MIN }

    // --- how long ---

    @Test fun `counts from setting off, short stops included`() {
        assertEquals(0L, road())
        ride(30)
        stop(5) // petrol
        ride(25)
        assertEquals(60L, road())
    }

    @Test fun `ten minutes in one place is a break, and starts it over`() {
        ride(60)
        stop(12)
        assertNull("having one", road())
        ride(20)
        assertEquals(19L, road()) // from when they'd gone a little way
    }

    @Test fun `walking around at the stop is still a break`() {
        ride(60)
        for (i in 1..12) stop(1, offM = if (i % 2 == 0) 80.0 else 0.0)
        assertNull(road())
    }

    @Test fun `indoors, with only poor fixes, too`() {
        ride(60)
        stop(1)
        stop(12, accuracy = 60f, offM = 150.0)
        assertNull(road())
        ride(10)
        assertEquals(9L, road())
    }

    @Test fun `no fixes for a while and then somewhere else isn't a break`() {
        ride(60)
        now += 12 * MIN // a long tunnel
        km += 10
        ride(10)
        assertEquals(82L, road())
    }

    @Test fun `one wild fix doesn't end a break`() {
        ride(60)
        stop(6)
        now += 1_000
        r.onFix(18.9, 73.8, null, 5f, now)
        stop(6)
        assertNull(road())
    }

    @Test fun `waiting for the others before setting off isn't riding`() {
        stop(25)
        ride(30)
        assertEquals(29L, road())
    }

    @Test fun `it survives Android restarting Convoy`() {
        ride(60)
        stop(12)
        ride(20)
        r = RideRecorder.fromJson(r.toJson())!!
        assertEquals(19L, road())
        ride(10)
        assertEquals(29L, road())
        stop(6)
        r = RideRecorder.fromJson(r.toJson())!!
        stop(6)
        assertNull(road())
    }

    // --- speaking up ---

    private val engine = AlertEngine(t0)
    private val every = 120 * MIN
    private fun check(min: Int?, speed: Float = 15f, route: Route = Route(), everyMs: Long = every): AlertAction.Chime? {
        val at = t0 + (min ?: 0) * MIN
        return engine.checkBreak(min?.let { it * MIN }, everyMs, route, "me", Fix(18.0, 73.8, speed, 0f, at), at).singleOrNull() as AlertAction.Chime?
    }

    @Test fun `once when it's time, then every half hour`() {
        assertNull(check(119))
        assertEquals("You've been on the road for 2 hours without a break. Time to stop for one?", check(120)?.spoken)
        assertNull(check(121))
        assertNull(check(149))
        assertEquals("You've been on the road for 2 and a half hours without a break. Time to stop for one?", check(150)?.spoken)
        assertEquals("2½ h without a break", AlertEngine(t0).checkBreak(150 * MIN, every, Route(), "me", Fix(18.0, 73.8, 15f, 0f, t0), t0).map { (it as AlertAction.Chime).title }.single())
    }

    @Test fun `not while standing still, but once riding on`() {
        assertNull(check(125, speed = 0f))
        assertTrue(check(126) != null)
    }

    @Test fun `after a break it starts over`() {
        assertTrue(check(120) != null)
        assertNull(check(null))
        assertNull(check(30))
        assertTrue(check(120) != null)
    }

    @Test fun `off means off`() = assertNull(check(500, everyMs = 0))

    @Test fun `the next stop is as good a place as any`() {
        val tea = Place(18.0 + 12 / 111.195, 73.8, "Garden Cafe", id = "a", order = 1.0)
        val end = Place(19.0, 73.8, "Lonavala")
        val c = check(120, route = Route.of(end, null, listOf(tea), emptyMap(), t0))
        assertEquals("You've been on the road for 2 hours without a break. Next stop: Garden Cafe, 12.0 kilometers ahead of you.", c?.spoken)
        assertEquals("Next stop: Garden Cafe", c?.text)
        assertTrue("the destination isn't a break", AlertEngine(t0).checkBreak(every, every, Route.of(end, null, emptyList(), emptyMap(), t0), "me", Fix(18.0, 73.8, 15f, 0f, t0), t0)
            .let { (it.single() as AlertAction.Chime).spoken.endsWith("Time to stop for one?") })
    }

    @Test fun `times read naturally`() {
        assertEquals(listOf("1 h", "1½ h", "2 h", "3 h"), BreakText.CHOICES.map { BreakText.hours(it * MIN) })
        assertEquals(listOf("an hour", "one and a half hours", "2 hours", "3 hours"), BreakText.CHOICES.map { BreakText.spoken(it * MIN) })
    }

    // --- the setting ---

    private val did = mutableListOf<String>()
    private fun show(everyMin: Int) {
        compose.mainClock.autoAdvance = false
        val actions = object : NoActions() { override fun setBreakEvery(minutes: Int) { did += "every $minutes" } }
        compose.setContent { ConvoyTheme { RideContent(Fake.riding, Fake.settings.copy(breakEveryMin = everyMin), actions, FakeMap, initialPage = RidePage.SETTINGS) } }
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun `every two hours until the rider picks something else`() {
        assertEquals(120, Prefs(ApplicationProvider.getApplicationContext<Context>()).breakEveryMin)
        show(120)
        compose.onNodeWithTag("break_120").assertIsSelected()
        compose.onNodeWithTag("break_90").performClick()
        compose.onNodeWithText("Break reminder").performClick()
        assertEquals(listOf("every 90", "every 0"), did)
    }

    @Test fun `switched off there's nothing to pick`() {
        show(0)
        compose.onNodeWithTag("break_120").assertDoesNotExist()
        compose.onNodeWithText("Break reminder").performClick()
        assertEquals(listOf("every 120"), did)
    }
}
