package app.convoy

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The bike's real mileage, from one full tank to the next. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class FillUpsTest {
    private val t0 = 1_765_000_000_000L
    private val hour = 3_600_000L

    private fun full(hours: Int, km: Int, litres: Double? = null, odo: Int? = null) = FillUp(t0 + hours * hour, km * 1000.0, full = true, litres, odo)
    private fun some(hours: Int, km: Int, litres: Double?) = FillUp(t0 + hours * hour, km * 1000.0, full = false, litres)
    private fun all(vararg f: FillUp) = f.fold(emptyList<FillUp>()) { list, new -> FillUps.add(list, new) }

    @Test fun `from one full tank to the next - the kilometres by what went in`() {
        val m = FillUps.measure(all(full(0, 1_000), full(30, 1_312, 8.2)))!!
        assertEquals(Measured(312.0, 8.2, byOdometer = false), m)
        assertEquals(38.0, m.kmPerLitre, 0.0)
    }

    @Test fun `what went in on the way counts too`() =
        assertEquals(Measured(400.0, 10.0, false), FillUps.measure(all(full(0, 0), some(5, 150, 3.0), full(30, 400, 7.0))))

    @Test fun `nothing to tell without how much went in, or across a fill-up Convoy doesn't know about`() {
        assertNull(FillUps.measure(emptyList()))
        assertNull("only one full tank", FillUps.measure(all(full(0, 0, 9.0))))
        assertNull(FillUps.measure(all(full(0, 0), full(30, 312))))
        assertNull(FillUps.measure(all(full(0, 0), some(5, 150, null), full(30, 400, 7.0))))
        assertNull(FillUps.measure(FillUps.add(FillUps.lost(all(full(0, 0)), t0 + hour, 0.0), full(30, 400, 7.0))))
        assertNull("the tank isn't full", FillUps.measure(all(full(0, 0), some(30, 312, 8.2))))
        assertEquals("nothing to lose yet", emptyList<FillUp>(), FillUps.lost(emptyList(), t0, 0.0))
    }

    @Test fun `too short for a good number, it goes on from the full tank before that`() {
        val short = all(full(0, 0), full(5, 60, 1.6))
        assertNull(FillUps.measure(short))
        assertEquals("over both", Measured(150.0, 4.0, false, tanks = 2), FillUps.measure(FillUps.add(short, full(10, 150, 2.4))))
        assertNull("but not past one that isn't known", FillUps.measure(all(full(0, 0), full(5, 60), full(10, 150, 2.4))))
    }

    @Test fun `a long one is measured by itself, not with the ones before`() =
        assertEquals(Measured(200.0, 5.0, false), FillUps.measure(all(full(0, 0), full(10, 300, 10.0), full(20, 500, 5.0))))

    @Test fun `with both odometer readings, also what was ridden without Convoy`() {
        assertEquals(Measured(380.0, 10.0, true), FillUps.measure(all(full(0, 0, odo = 24_000), full(30, 312, 10.0, odo = 24_380))))
        assertEquals("one isn't enough", Measured(312.0, 10.0, false), FillUps.measure(all(full(0, 0), full(30, 312, 10.0, odo = 24_380))))
        assertEquals("less than before: a slip", Measured(312.0, 10.0, false), FillUps.measure(all(full(0, 0, odo = 24_000), full(30, 312, 10.0, odo = 2_438))))
    }

    @Test fun `a reading a little before or after filling up tells what it was then`() {
        val setOff = Odometer(24_000, 0.0, at = t0)
        val before = FillUps.add(emptyList(), full(2, 80), setOff)
        assertEquals("80 km into the ride", 24_080, before.single().odoKm)
        val after = FillUps.read(all(full(0, 80)), Odometer(24_085, 85_000.0, at = t0 + hour))
        assertEquals(24_080, after.single().odoKm)
        assertNull("days ago: they may have ridden since", FillUps.add(emptyList(), full(48, 80), setOff).single().odoKm)
        assertEquals("what was typed stays", 24_099, FillUps.read(all(full(0, 80, odo = 24_099)), Odometer(24_085, 85_000.0, t0 + hour)).single().odoKm)
        assertEquals(emptyList<FillUp>(), FillUps.read(emptyList(), setOff))
    }

    @Test fun `asked only when it leads somewhere`() {
        assertFalse("the first one", FillUps.worthAsking(all(full(0, 0)), odometer = true))
        assertTrue(FillUps.worthAsking(all(full(0, 0), full(30, 312)), odometer = false))
        assertTrue(FillUps.worthAsking(all(full(0, 0), some(5, 150, 3.0), full(30, 312)), odometer = false))
        assertFalse("something unknown went in", FillUps.worthAsking(all(full(0, 0), some(5, 150, null), full(30, 312)), odometer = false))
        assertFalse("not ridden with Convoy at all", FillUps.worthAsking(all(full(0, 0), full(30, 5)), odometer = false))
        assertTrue("but the odometer may know", FillUps.worthAsking(all(full(0, 0), full(30, 5)), odometer = true))
        assertFalse("answered already", FillUps.worthAsking(all(full(0, 0), full(30, 312, 8.2)), odometer = false))
    }

    @Test fun `the answer goes with the last full tank`() {
        val asked = all(full(0, 0, odo = 24_000), full(30, 312))
        assertEquals(Measured(380.0, 10.0, true), FillUps.measure(FillUps.answered(asked, 10.0, 24_380)))
        assertEquals(Measured(312.0, 8.2, false), FillUps.measure(FillUps.answered(asked, 8.2, null)))
        val some = all(some(0, 0, 3.0))
        assertEquals("there's none", some, FillUps.answered(some, 8.2, null))
    }

    @Test fun `telling it twice at the same pump is one fill-up`() {
        val one = all(full(0, 0), full(30, 312, 8.2))
        val twice = FillUps.add(one, FillUp(t0 + 30 * hour + 60_000, 312_000.0, full = true))
        assertEquals(2, twice.size)
        assertEquals("and keeps the litres", 8.2, twice.last().litres!!, 0.0)
        assertEquals("next week it's another one", 3, FillUps.add(one, full(200, 312)).size)
    }

    @Test fun `before the litres are in, how far it's been`() {
        val asked = all(full(0, 0, odo = 24_000), some(5, 150, 3.0), full(30, 312))
        assertEquals(Since(t0, 312.0, false, 1), FillUps.since(asked))
        assertEquals("with what the odometer says now", Since(t0, 380.0, true, 1), FillUps.since(asked, 24_380))
        assertEquals("too short, but that's how far", Since(t0, 60.0, false, 1), FillUps.since(all(full(0, 0), full(5, 60))))
        assertNull(FillUps.since(all(full(0, 0))))
    }

    @Test fun `more than a third off is doubted, and what no bike does is refused`() {
        fun m(kmPerLitre: Double) = Measured(kmPerLitre * 10, 10.0, false)
        assertEquals(listOf(true, false, false, false, true), listOf(27.0, 28.0, 42.0, 56.0, 57.0).map { m(it).doubtful(before = 42.0) })
        assertTrue(m(400.0).doubtful(390.0) && !m(400.0).possible)
    }

    @Test fun `from the pump to the fuel range, and it's still there after a restart`() {
        val app = RuntimeEnvironment.getApplication()
        fun restart() = Ride.init(app)
        restart()
        Ride.setFuelOn(true)
        Ride.prefs.kmPerLitre = 42f
        Ride.prefs.tankLitres = 13f
        assertEquals(42.0, Ride.mileage()!!, 0.01)
        Ride.noteFuel(546.0, full = true)
        // Ten days and 312 km later. (The first one is moved back: a second one within the hour is the same one.)
        Ride.prefs.fillUps = Ride.fillUps.value.map { it.copy(at = it.at - 240 * hour) }
        Ride.addRidden(312_000.0)
        restart()
        Ride.noteFuel(546.0, full = true)
        assertTrue(FillUps.worthAsking(Ride.fillUps.value, odometer = false))
        Ride.noteLitres(8.2, odoKm = 24_642)
        assertEquals("it's a reading like any other", 24_642, Ride.prefs.odometer?.readingKm)
        val measured = FillUps.measure(Ride.fillUps.value)!!
        assertEquals("nothing changes by itself", 546.0, Ride.fuelLeftKm()!!, 0.01)
        Ride.useMileage(measured.kmPerLitre)
        restart()
        assertEquals("the tank just filled, too", 13 * 38.0, Ride.fuelLeftKm()!!, 0.01)
        assertEquals(38.0, Ride.mileage()!!, 0.01)
        assertTrue(Ride.prefs.mileageMeasured)
        assertEquals(24_642, Ride.fillUps.value.last().odoKm)

        // Turned off for a while: whatever went in then isn't known.
        Ride.setFuelOn(false)
        assertNull("not kept with rides either", Ride.mileage())
        Ride.setFuelOn(true)
        Ride.addRidden(300_000.0)
        Ride.noteFuel(494.0, full = true)
        assertFalse(FillUps.worthAsking(Ride.fillUps.value, odometer = true))
    }

    @Test fun `kept on the phone, the last few`() {
        val some = all(full(0, 0, odo = 24_000), some(5, 150, 3.5), some(6, 160, null), full(30, 312, 8.2))
        assertEquals(some, FillUps.parse(FillUps.toJson(some)))
        assertEquals(emptyList<FillUp>(), FillUps.parse(null))
        assertEquals(emptyList<FillUp>(), FillUps.parse("{"))
        assertEquals(12, (0..30).fold(emptyList<FillUp>()) { l, i -> FillUps.add(l, full(i * 30, i * 300, 8.0)) }.size)
    }
}
