package app.convoy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Telling a crash from a pothole, a dropped phone at a standstill, and an ordinary bump. */
class CrashDetectorTest {
    private val d = CrashDetector(impactG = 6.0)
    private val kmh = { v: Double -> v / 3.6 }

    /** Riding at [speedKmh] with a GPS fix every 3 s, from [from] to [to]. */
    private fun ride(from: Long, to: Long, speedKmh: Double) {
        var t = from
        while (t <= to) {
            d.onSpeed(kmh(speedKmh), t)
            t += 3_000
        }
    }

    @Test fun `a hard jolt at speed, then no movement, is a crash once`() {
        ride(0, 30_000, 60.0)
        d.onAcceleration(9.5, 31_000)
        ride(33_000, 70_000, 0.0)
        assertNull("not before 20 seconds", d.check(31_000 + 19_000))
        assertNotNull(d.check(31_000 + 20_000))
        assertNull("reported once", d.check(31_000 + 25_000))
    }

    @Test fun `the crash carries the peak of the impact`() {
        ride(0, 30_000, 60.0)
        d.onAcceleration(7.0, 31_000)
        d.onAcceleration(12.0, 31_200) // same impact, still ringing
        d.onAcceleration(2.0, 31_400)
        ride(33_000, 60_000, 0.0)
        assertEquals(Crash(31_000, 12.0), d.check(52_000))
    }

    @Test fun `a pothole is a jolt followed by riding on`() {
        ride(0, 30_000, 60.0)
        d.onAcceleration(8.0, 31_000)
        ride(33_000, 70_000, 45.0)
        assertNull(d.check(60_000))
    }

    @Test fun `still moving for a moment after the impact (sliding) doesn't cancel it`() {
        ride(0, 30_000, 60.0)
        d.onAcceleration(9.0, 31_000)
        d.onSpeed(kmh(30.0), 32_500)  // within 3 s: momentum
        ride(35_000, 60_000, 0.0)
        assertNotNull(d.check(52_000))
    }

    @Test fun `a phone knocked over at a standstill isn't a crash`() {
        ride(0, 30_000, 0.0)
        d.onAcceleration(10.0, 31_000)
        ride(33_000, 60_000, 0.0)
        assertNull(d.check(60_000))
    }

    @Test fun `riding fast more than 10 seconds before doesn't count`() {
        ride(0, 10_000, 60.0)
        ride(13_000, 30_000, 5.0) // slowed to a crawl well before the jolt
        d.onAcceleration(9.0, 31_000)
        ride(33_000, 60_000, 0.0)
        assertNull(d.check(60_000))
    }

    @Test fun `ordinary bumps aren't impacts, but the strongest is remembered`() {
        ride(0, 30_000, 60.0)
        d.onAcceleration(3.2, 31_000)
        d.onAcceleration(5.9, 32_000)
        ride(33_000, 60_000, 0.0)
        assertNull(d.check(60_000))
        assertEquals(5.9, d.strongestG, 0.001)
    }

    @Test fun `no GPS at all after the jolt still counts as not riding on`() {
        ride(0, 30_000, 60.0)
        d.onAcceleration(9.0, 31_000)
        assertNotNull(d.check(51_000))
    }

    @Test fun `after a detection it stays quiet for two minutes`() {
        ride(0, 30_000, 60.0)
        d.onAcceleration(9.0, 31_000)
        assertNotNull(d.check(51_000))
        ride(52_000, 90_000, 60.0)
        d.onAcceleration(9.0, 91_000)
        assertNull(d.check(120_000))
    }

    @Test fun `a phone whose sensor tops out at 4 g treats a near-maximum reading as an impact`() {
        assertEquals(3.8, CrashDetector.thresholdFor(4 * 9.81f), 0.01)
        assertEquals(6.0, CrashDetector.thresholdFor(16 * 9.81f), 0.001)
        assertEquals("unknown range", 6.0, CrashDetector.thresholdFor(0f), 0.001)
    }
}
