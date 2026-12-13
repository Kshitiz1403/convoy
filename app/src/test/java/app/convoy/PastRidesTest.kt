package app.convoy

import android.app.Application
import android.os.Looper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.TimeZone
import kotlin.math.cos
import kotlin.math.sin

/** Past rides: recording everyone's path, naming a ride, and keeping it on the phone. */
@RunWith(RobolectricTestRunner::class) // for real JSON
@Config(application = Application::class, sdk = [36])
class PastRidesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val t0 = 1_765_000_000_000L
    private lateinit var logFile: File
    private lateinit var dir: File

    @Before fun files() {
        logFile = File(tmp.root, "log")
        dir = File(tmp.root, "rides")
    }

    /** About 111 m north per step, every 5 seconds. */
    private fun RideLog.ride(uid: String, name: String, steps: IntRange, lng: Double = 73.8) {
        for (i in steps) add(uid, name, 18.5 + i * 0.001, lng, t0 + i * 5_000L)
    }

    private fun colour(uid: String) = when (uid) {
        RideLog.ME -> "#1E88E5"
        "ravi" -> "#E53935"
        else -> "#43A047"
    }

    private fun summary(start: Long = t0, km: Double = 42.0, with: List<String> = listOf("Ravi")) = RideSummary(
        start, start + 3_600_000, km * 1000, 3_000_000, 600_000, 20.0,
        listOf(TrailPoint(18.5, 73.8, start), TrailPoint(18.6, 73.7, start + 3_600_000)), halts = 1, with = with,
    )

    // --- recording ---

    @Test fun `everyone's path over the whole ride, mine first`() {
        val log = RideLog(logFile, t0)
        log.ride("ravi", "Ravi", 0..3)
        log.ride(RideLog.ME, "Asha", 0..5)
        val trails = log.trails(::colour)
        assertEquals(listOf("Asha", "Ravi"), trails.map { it.name })
        assertEquals(listOf(true, false), trails.map { it.me })
        assertEquals(listOf("#1E88E5", "#E53935"), trails.map { it.color })
        assertEquals(18.503, trails[1].trail.single().last().lat, 1e-6)
        assertEquals(listOf("Ravi"), log.friends())
    }

    @Test fun `a long ride is kept from its start, unlike the live trails`() {
        val log = RideLog(logFile, t0)
        log.add("ravi", "Ravi", 18.5, 73.8, t0)
        log.add("ravi", "Ravi", 18.501, 73.8, t0 + 5_000)
        log.add("ravi", "Ravi", 19.5, 73.8, t0 + 9 * 3_600_000L)
        log.add("ravi", "Ravi", 19.501, 73.8, t0 + 9 * 3_600_000L + 5_000)
        assertEquals(2, log.trails(::colour).single().trail.size)
    }

    @Test fun `a minute without signal is a gap, a minute at a red light isn't`() {
        val log = RideLog(logFile, t0)
        log.ride("ravi", "Ravi", 0..3)
        log.add("ravi", "Ravi", 18.5035, 73.8, t0 + 75_000)  // 55 m on, after a minute
        log.add("ravi", "Ravi", 18.512, 73.8, t0 + 135_000)  // 950 m on, after another
        log.add("ravi", "Ravi", 18.513, 73.8, t0 + 140_000)
        assertEquals(listOf(18.5 to 18.5035, 18.512 to 18.513), log.trails(::colour).single().trail.map { it.first().lat to it.last().lat })
    }

    @Test fun `a friend's position from before the ride isn't part of it`() {
        val log = RideLog(logFile, t0)
        log.add("ravi", "Ravi", 19.9, 74.9, t0 - 60_000)
        assertEquals(emptyList<String>(), log.friends())
        log.ride("ravi", "Ravi", 0..2)
        assertEquals(18.5, log.trails(::colour).single().trail.single().first().lat, 1e-6)
    }

    @Test fun `someone who never moved rode along but has no trail`() {
        val log = RideLog(logFile, t0)
        repeat(5) { log.add("ravi", "Ravi", 18.5, 73.8, t0 + it * 5_000L) }
        assertEquals(emptyList<RiderTrail>(), log.trails(::colour))
        assertEquals(listOf("Ravi"), log.friends())
    }

    @Test fun `carries on after Android restarts Convoy, even if a line was cut short`() {
        RideLog(logFile, t0).apply { ride("ravi", "Ravi", 0..3); save() }
        logFile.appendText("at\travi\t18.50")
        RideLog(logFile, t0).apply {
            assertEquals(listOf("Ravi"), friends())
            ride("ravi", "Ravi", 4..6)
            save()
        }
        val trail = RideLog(logFile, t0).trails(::colour).single().trail.single()
        assertEquals(18.5, trail.first().lat, 1e-6)
        assertEquals(18.506, trail.last().lat, 1e-6)
    }

    @Test fun `only what's new is written each time`() {
        val log = RideLog(logFile, t0)
        log.ride("ravi", "Ravi", 0..3)
        log.save()
        val size = logFile.length()
        log.save()
        assertEquals(size, logFile.length())
        log.ride("ravi", "Ravi", 4..4)
        log.save()
        assertTrue(logFile.length() - size in 1..60)
    }

    @Test fun `two riders never share a colour on a ride`() {
        val log = RideLog(logFile, t0)
        log.ride(RideLog.ME, "Asha", 0..2)
        log.ride("ravi", "Ravi", 0..2)
        log.ride("meera", "Meera", 0..2)
        assertEquals(3, log.trails { "#1E88E5" }.map { it.color }.toSet().size)
    }

    // --- making paths smaller ---

    @Test fun `a straight road keeps its ends, a bend its shape`() {
        val straight = (0..100).map { TrailPoint(18.5 + it * 0.001, 73.8, t0 + it) }
        assertEquals(2, Trails.simplify(straight, 8.0).size)
        val bend = (0..200).map { TrailPoint(18.5 + 0.01 * sin(it / 64.0), 73.8 + 0.01 * cos(it / 64.0), t0 + it) } // 1 km radius
        val kept = Trails.simplify(bend, 8.0)
        assertTrue("${kept.size} points", kept.size in 10..60)
        assertEquals(bend.first(), kept.first())
        assertEquals(bend.last(), kept.last())
        // Nothing dropped was far from what's left: past the two ends of a stretch by no more than the line is off.
        fun m(a: TrailPoint, b: TrailPoint) = Geo.distanceM(a.lat, a.lng, b.lat, b.lng)
        for (p in bend) {
            val detour = kept.zipWithNext().minOf { (a, b) -> m(a, p) + m(p, b) - m(a, b) }
            assertTrue("$detour m", detour < 8.0)
        }
    }

    @Test fun `there and back on the same road keeps the turning point`() {
        val there = (0..50).map { TrailPoint(18.5 + it * 0.001, 73.8, t0 + it) }
        val back = (49 downTo 0).map { TrailPoint(18.5 + it * 0.001, 73.8, t0 + 100 - it) }
        assertEquals(listOf(18.5, 18.55, 18.5), Trails.simplify(there + back, 8.0).map { Math.round(it.lat * 1000) / 1000.0 })
    }

    @Test fun `a very long ride is no problem`() {
        val long = (0..50_000).map { TrailPoint(18.5 + it * 0.0005, 73.8 + 0.002 * sin(it / 3.0), t0 + it) }
        assertTrue(Trails.simplify(long, 8.0).size > 10_000)
        assertTrue("just the shape", Trails.shape(long).size < 1_000)
    }

    // --- names ---

    private val ist = TimeZone.getTimeZone("Asia/Kolkata")
    private val route = listOf(TrailPoint(18.52, 73.85, t0), TrailPoint(18.75, 73.41, t0 + 1))

    @Test fun `named after the place the group set, if the ride got there`() {
        val lonavala = Place(18.752, 73.412, "Lonavala, Maharashtra, India")
        val mahabaleshwar = Place(17.92, 73.66, "Mahabaleshwar, Maharashtra")
        assertEquals("Lonavala", RideNames.auto(t0, route, listOf(lonavala, mahabaleshwar), ist))
        assertEquals("never got there", "Saturday morning ride", RideNames.auto(t0, route, listOf(mahabaleshwar), ist))
        assertEquals("nobody named it", "Saturday morning ride", RideNames.auto(t0, route, listOf(lonavala.copy(label = DROPPED_PIN)), ist))
    }

    @Test fun `otherwise after when it was`() {
        fun at(hours: Int) = RideNames.auto(t0 + hours * 3_600_000L, route, emptyList(), ist) // t0 is Saturday 11:16 AM
        assertEquals("Saturday morning ride", at(0))
        assertEquals("Saturday afternoon ride", at(4))
        assertEquals("Saturday evening ride", at(8))
        assertEquals("Saturday night ride", at(11))
        assertEquals("Sunday morning ride", at(18))
    }

    // --- on the phone ---

    @Test fun `a ride survives being stored, trails and all`() {
        val store = RideStore(dir)
        val trails = listOf(
            RiderTrail(RideLog.ME, "Asha", "#1E88E5", true, listOf(listOf(TrailPoint(18.5, 73.8, t0), TrailPoint(18.6, 73.7, t0 + 5)))),
            RiderTrail(
                "ravi", "Ravi", "#E53935", false,
                listOf(
                    listOf(TrailPoint(18.51, 73.8, t0), TrailPoint(18.52, 73.7, t0 + 5)),
                    listOf(TrailPoint(18.6, 73.7, t0 + 9), TrailPoint(18.61, 73.7, t0 + 10)),
                ),
            ),
        )
        val ride = PastRide(summary(), "Lonavala")
        store.save(ride, trails)
        assertEquals(listOf(ride), store.all())
        assertEquals(trails, store.trails(ride.id))
    }

    @Test fun `newest first, and a damaged one doesn't hide the rest`() {
        val store = RideStore(dir)
        for (day in listOf(2, 0, 1)) store.save(PastRide(summary(t0 + day * 86_400_000L), "day $day"), emptyList())
        File(dir, "123.json").writeText("""{"startedAt": 12""")
        assertEquals(listOf("day 2", "day 1", "day 0"), store.all().map { it.title })
        assertEquals("no trails kept for it", emptyList<RiderTrail>(), store.trails(t0))
    }

    @Test fun `renamed and deleted`() {
        val store = RideStore(dir)
        val ride = PastRide(summary(), "Lonavala")
        val mine = RiderTrail(RideLog.ME, "Asha", "#1E88E5", true, listOf(listOf(TrailPoint(18.5, 73.8, t0), TrailPoint(18.6, 73.7, t0))))
        store.save(ride, listOf(mine))
        store.update(ride.copy(name = "Breakfast \"run\""))
        assertEquals("Breakfast \"run\"", store.all().single().title)
        assertEquals("the trails stay", 1, store.trails(ride.id).size)
        store.delete(ride.id)
        assertEquals(emptyList<PastRide>(), store.all())
        assertEquals("no files left", 0, dir.list()!!.size)
    }

    @Test fun `the one ride kept by older versions comes along, unless it went nowhere`() {
        val store = RideStore(dir)
        val last = File(tmp.root, "last_ride.json")
        PastRides.importLastRide(last, store) // none
        last.writeText(summary(km = 0.0).toJson())
        PastRides.importLastRide(last, store)
        assertEquals(emptyList<PastRide>(), store.all())
        assertFalse(last.exists())
        last.writeText(summary().toJson())
        PastRides.importLastRide(last, store)
        assertEquals(summary(), store.all().single().summary)
        assertFalse(last.exists())
    }

    // --- the app's own list ---

    private val app get() = RuntimeEnvironment.getApplication()

    private fun start() {
        PastRides.init(app)
        settle()
    }

    /** Files are read and written off the main thread, one thing at a time: wait for what's been asked for. */
    private fun settle() {
        runBlocking { PastRides.trails(0) }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun onPhone(): List<PastRide> {
        settle()
        return RideStore(File(app.filesDir, "rides")).all()
    }

    @Test fun `throwaways aren't kept, renames and deletes reach the files`() {
        start()
        val before = PastRides.rides.value!!.size
        assertFalse(PastRides.add(PastRide(summary(t0 + 1, km = 0.02), "nowhere"), emptyList()))
        assertTrue(PastRides.add(PastRide(summary(t0 + 2), "Lonavala"), emptyList()))
        assertEquals(before + 1, PastRides.rides.value!!.size)
        fun title() = onPhone().firstOrNull { it.id == t0 + 2 }?.title

        PastRides.rename(t0 + 2, "  Monsoon run ")
        assertEquals("Monsoon run", title())
        PastRides.rename(t0 + 2, " ")
        assertNull(PastRides.rides.value!!.first { it.id == t0 + 2 }.name)
        assertEquals("Lonavala", title())

        PastRides.open.value = t0 + 2
        PastRides.delete(t0 + 2)
        assertNull("not shown any more", PastRides.open.value)
        assertTrue(onPhone().none { it.id == t0 + 2 })
    }

    /** What's on the phone after it died mid-ride: 2.2 km with Ravi, in 100 seconds. */
    private fun unfinished(startedAt: Long) {
        val files = RideInProgress(app.filesDir)
        val r = RideRecorder(startedAt)
        val log = files.log(startedAt)
        for (i in 0..20) {
            val at = startedAt + i * 5_000L
            r.onFix(18.5 + i * 0.001, 73.8, 22.0, 5f, at)
            log.add(RideLog.ME, "Asha", 18.5 + i * 0.001, 73.8, at)
            log.add("ravi", "Ravi", 18.499 + i * 0.001, 73.8, at)
        }
        files.save(r)
        log.save()
    }

    @Test fun `a ride the phone died on is kept up to where it got, but not while it may still go on`() {
        start()
        val justNow = System.currentTimeMillis() - 10 * 60_000
        unfinished(justNow)
        PastRides.keepUnfinished("Asha", ::colour)
        assertTrue("may be picked up again", onPhone().none { it.id == justNow })

        PastRides.keepUnfinished("Asha", ::colour, force = true)
        val ride = onPhone().single { it.id == justNow }
        assertEquals(justNow + 100_000, ride.summary.endedAt)
        assertEquals(2_220.0, ride.summary.distanceM, 10.0)
        assertEquals(listOf("Ravi"), ride.summary.with)
        assertEquals(listOf("Asha", "Ravi"), RideStore(File(app.filesDir, "rides")).trails(justNow).map { it.name })
        assertNull("done with", RideInProgress(app.filesDir).recorder())
    }

    // --- opening the map on a ride ---

    @Test fun `the map opens on the whole ride`() {
        val pune = TrailPoint(18.52, 73.85, t0)
        val lonavala = TrailPoint(18.75, 73.41, t0)
        val s = MapStart.around(listOf(pune, lonavala), widthDp = 331.0, heightDp = 400.0)!!
        assertEquals(18.635, s.lat, 0.001)
        assertEquals(73.63, s.lng, 1e-9)
        // 0.44 degrees across 331 dp, where 360 degrees would be 256 dp x 2^zoom.
        assertEquals(331.0, 0.44 / 360 * 256 * Math.pow(2.0, s.zoom), 0.5)
        assertEquals("not closer than street level", 16.0, MapStart.around(listOf(pune), 331.0, 400.0)!!.zoom, 0.0)
        assertNull(MapStart.around(emptyList(), 331.0, 400.0))
    }
}
