package app.convoy

import android.app.Application
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import kotlin.math.cos
import kotlin.math.sin

/** Past rides on this phone: recording a ride, getting it to the group's server, and keeping up with everyone else's. */
@RunWith(RobolectricTestRunner::class) // for real JSON
@Config(application = Application::class, sdk = [36])
class PastRidesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val t0 = 1_765_000_000_000L
    private lateinit var logFile: File

    @Before fun files() {
        logFile = File(tmp.root, "log")
    }

    @After fun done() {
        PastRides.stop()
        PastRides.open.value = null
    }

    /** About 111 m north per step, every 5 seconds. */
    private fun RideLog.ride(uid: String, name: String, steps: IntRange, lng: Double = 73.8) {
        for (i in steps) add(uid, name, 18.5 + i * 0.001, lng, t0 + i * 5_000L)
    }

    private fun colour(uid: String) = when (uid) {
        RideLog.ME, "asha" -> "#1E88E5"
        "ravi" -> "#E53935"
        else -> "#43A047"
    }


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
        RideLog(logFile, t0).apply { group = "K7QX2M"; ride("ravi", "Ravi", 0..3); save() }
        logFile.appendText("at\travi\t18.50")
        RideLog(logFile, t0).apply {
            assertEquals(listOf("Ravi"), friends())
            ride("ravi", "Ravi", 4..6)
            save()
        }
        val again = RideLog(logFile, t0)
        assertEquals("K7QX2M", again.group)
        val trail = again.trails(::colour).single().trail.single()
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

    @Test fun `a very long ride is no problem, and its shape stays small enough for the server`() {
        val long = (0..50_000).map { TrailPoint(18.5 + it * 0.0005, 73.8 + 0.002 * sin(it / 3.0), t0 + it) }
        assertTrue(Trails.simplify(long, 8.0).size > 10_000)
        val laps = (0..50_000).map { TrailPoint(18.5 + 0.1 * sin(it / 5.0), 73.8 + 0.1 * cos(it / 5.0), t0 + it * 1_000L) }
        for (route in listOf(long, laps)) {
            val shape = Trails.shape(route)
            assertTrue("${shape.size} points", shape.size <= 1_000)
            assertTrue(PathCode.encode(listOf(shape), t0).length < 50_000)
        }
    }

    // --- to the server and back ---

    /** A server with or without signal. [parts] and [trails] are what it has. */
    private class FakeServer : RideServer {
        val parts = mutableMapOf<String, RidePart>()
        val trails = mutableMapOf<String, String>()
        val calls = mutableListOf<String>()
        var refuse = false
        var refuseNames = false
        var refuseTrips = false
        var clock = 1_800_000_000_000L
        var watchedSince = -1L
        private var signal = CompletableDeferred(Unit)
        private var watcher: ((List<RidePart>) -> Unit)? = null
        private var watched: String? = null

        fun signal(on: Boolean) { if (on) signal.complete(Unit) else signal = CompletableDeferred() }

        fun has(group: String, part: RidePart, trail: String? = null) {
            parts["$group/${part.id}"] = part.copy(changedAt = ++clock)
            if (trail != null) trails["$group/${part.id}"] = trail
            tell(group)
        }

        private fun tell(group: String) {
            if (group == watched) watcher?.invoke(parts.filterKeys { it.startsWith("$group/") }.values.filter { it.changedAt >= watchedSince })
        }

        override fun watch(group: String, since: Long, onParts: (List<RidePart>) -> Unit): () -> Unit {
            watchedSince = since
            watcher = onParts
            watched = group
            val online = signal
            CoroutineScope(Dispatchers.Main).launch { online.await(); if (watcher === onParts) tell(group) }
            return { watcher = null }
        }

        override suspend fun save(group: String, part: RidePart, trail: String) {
            calls += "save ${part.id}"
            signal.await()
            if (refuse) throw IOException("permission denied")
            val title = part.title?.copy(ts = clock + 1) ?: parts["$group/${part.id}"]?.title
            has(group, RidePart.from(part.fields())!!.copy(title = title, trip = parts["$group/${part.id}"]?.trip), trail)
        }

        override suspend fun rename(group: String, partId: String, by: String, text: String) {
            if (refuseNames) throw IOException("no")
            calls += "rename $partId to '$text' by $by"
            signal.await()
            has(group, parts.getValue("$group/$partId").copy(title = RideTitle(text, clock + 1)))
        }

        override suspend fun trips(group: String, by: String, trips: Map<String, TripTag>, named: Set<String>) {
            if (refuseTrips) throw IOException("no")
            calls += "trips ${trips.size}"
            signal.await()
            // The rules want the name there if it isn't sent along; else it's gone.
            if (named.any { parts.getValue("$group/$it").title == null }) throw IOException("permission denied")
            val ts = clock + 1
            for ((id, tag) in trips) parts.getValue("$group/$id").let { parts["$group/$id"] = it.copy(title = it.title.takeIf { id in named }, trip = tag.copy(ts = ts), changedAt = ++clock) }
            tell(group)
        }

        /** As a Convoy from before there were trips does it. */
        fun oldRename(group: String, partId: String, text: String) =
            has(group, parts.getValue("$group/$partId").copy(title = RideTitle(text, clock + 1), trip = null))

        override suspend fun odometer(group: String, partId: String, start: Int?, end: Int?) {
            calls += "odometer $start $end"
            signal.await()
            has(group, parts.getValue("$group/$partId").copy(odoStart = start, odoEnd = end))
        }

        override suspend fun trail(group: String, partId: String): String? {
            calls += "trail $partId"
            if (!signal.isCompleted) throw IOException("offline")
            return trails["$group/$partId"]
        }
    }

    private val server = FakeServer()
    private val rides get() = PastRides.rides.value.orEmpty()
    private val titles get() = rides.map { it.title }

    /** My bike's, as filled in on the fuel card. */
    private var mileage: Double? = null

    private fun open(group: String? = "K7QX2M", uid: String = "asha") {
        settle() // what was being written
        PastRides.init(tmp.root, groupNow = group, myName = { "Asha" }, server = server, mileage = { mileage })
        if (group != null) PastRides.start(group, uid)
        until("loaded") { group == null || PastRides.rides.value != null }
    }

    /** Files are read and written off the main thread. */
    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!done() && System.currentTimeMillis() < end) settle(1)
        assertTrue(what, done())
    }

    private fun settle(times: Int = 10) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(10)
    }

    private fun route(from: Long, lat: Double = 18.5) =
        (0..20).map { TrailPoint(Math.round((lat + it * 0.001) * 1e5) / 1e5, 73.8, from + it * 60_000L) }

    private fun part(uid: String, name: String, at: Long = t0, km: Double = 12.0, with: List<String> = emptyList(), place: String? = null) = RidePart(
        uid, name,
        RideSummary(at, at + 1_200_000, km * 1000, 1_000_000, 200_000, 20.0, listOf(route(at).first(), route(at).last()), 1, with), place,
    )

    /** A ride that just ended on this phone, with Ravi seen for part of the way. */
    private fun ended(km: Double = 12.0): String {
        val mine = part("asha", "Asha", km = km, with = listOf("Ravi")).copy(saved = false)
        PastRides.add(
            MyRide(mine, "K7QX2M"),
            listOf(
                RiderTrail(RideLog.ME, "Asha", "#1E88E5", true, listOf(route(t0))),
                RiderTrail("ravi", "Ravi", "#E53935", false, listOf(route(t0, 18.501).take(5)), TrailSource.SEEN),
            ),
        )
        return mine.id
    }

    private fun trails(id: String): List<RideTrails> {
        val got = mutableListOf<RideTrails>()
        val job = CoroutineScope(Dispatchers.Main).launch { PastRides.trails(id, ::colour).collect { got += it } }
        until("trails") { job.isCompleted }
        return got
    }

    @Test fun `a ride goes to the server when it ends, with the full trail`() {
        open()
        val id = ended()
        until("saved") { !rides.single().waiting }
        assertEquals(listOf(route(t0)), PathCode.decode(server.trails.getValue("K7QX2M/$id"), t0))
        assertEquals("Ravi's is for his phone to send", 1, server.trails.size)
        open() // Convoy opened again
        settle()
        assertEquals("sent once", listOf("save $id"), server.calls)
        assertFalse(rides.single().waiting)
    }

    @Test fun `without signal it waits, and closing Convoy meanwhile loses nothing`() {
        open()
        server.signal(false)
        val id = ended()
        settle()
        assertTrue(rides.single().waiting)
        server.signal(true)
        until("saved") { !rides.single().waiting }
        assertTrue("K7QX2M/$id" in server.parts)
    }

    @Test fun `if the server refuses, it's tried again next time`() {
        open()
        server.refuse = true
        ended()
        settle()
        assertTrue(rides.single().waiting)
        server.refuse = false
        open()
        until("saved") { !rides.single().waiting }
    }

    // --- odometer readings ---

    private val reading get() = rides.first().me?.let { it.odoStart to it.odoEnd }
    private fun onServer(id: String) = server.parts.getValue("K7QX2M/$id").let { it.odoStart to it.odoEnd }

    @Test fun `a reading from the start goes along with the ride, the one after it follows`() {
        open()
        val mine = part("asha", "Asha").copy(saved = false, odoStart = 24_318)
        PastRides.add(MyRide(mine, "K7QX2M"), emptyList())
        until("saved") { !rides.single().waiting }
        assertEquals(24_318 to null, onServer(mine.id))
        PastRides.setOdometer(mine.id, 24_318, 24_330)
        assertEquals("shown at once", 24_318 to 24_330, reading)
        until("sent") { onServer(mine.id) == 24_318 to 24_330 }
        open()
        settle()
        assertEquals(24_318 to 24_330, reading)
        assertEquals("not sent again", listOf("save ${mine.id}", "odometer 24318 24330"), server.calls)
    }

    @Test fun `without signal a reading waits, also if Convoy is closed`() {
        open()
        val id = ended()
        until("saved") { !rides.single().waiting }
        server.signal(false)
        PastRides.setOdometer(id, 100, 112)
        settle()
        assertEquals(100 to 112, reading)
        assertFalse("the ride itself isn't waiting", rides.single().waiting)
        open()
        assertEquals(100 to 112, reading)
        server.signal(true)
        until("sent") { onServer(id) == 100 to 112 }
    }

    @Test fun `changed again while it's being sent, the last one counts`() {
        open()
        server.signal(false)
        val id = ended()
        settle()
        PastRides.setOdometer(id, 100, 111) // the ride itself is on its way without it
        server.signal(true)
        until("after the ride") { onServer(id) == 100 to 111 }
        server.signal(false)
        PastRides.setOdometer(id, 100, 112)
        settle()
        PastRides.setOdometer(id, 100, 113)
        server.signal(true)
        until("the last one") { onServer(id) == 100 to 113 }
        assertEquals(100 to 113, reading)
    }

    @Test fun `a reading can be taken away, and a friend's name for the ride stays`() {
        open()
        val id = ended()
        until("saved") { !rides.single().waiting }
        PastRides.setOdometer(id, 100, 112)
        until("sent") { onServer(id) == 100 to 112 }
        server.has("K7QX2M", server.parts.getValue("K7QX2M/$id").copy(title = RideTitle("Ravi's name", server.clock + 5)))
        until("renamed") { titles == listOf("Ravi's name") }
        PastRides.setOdometer(id, null, null)
        until("gone") { onServer(id) == null to null }
        assertEquals(null to null, reading)
        assertEquals(listOf("Ravi's name"), titles)
    }

    @Test fun `friends' readings come along, and only mine can be changed`() {
        val ravis = part("ravi", "Ravi", t0 - 86_400_000).copy(odoStart = 7_000, odoEnd = 7_012)
        server.has("K7QX2M", ravis)
        open()
        until("his ride") { rides.size == 1 }
        assertEquals(7_000, rides.single().riders.single().odoStart)
        PastRides.setOdometer(ravis.id, 1, 2)
        settle()
        assertEquals(7_000 to 7_012, onServer(ravis.id))
    }

    @Test fun `a ride in two parts - before the first, after the last`() {
        open()
        val one = part("asha", "Asha").copy(saved = false)
        val two = part("asha", "Asha", t0 + 600_000).copy(saved = false)
        PastRides.add(MyRide(one, "K7QX2M"), emptyList())
        PastRides.add(MyRide(two, "K7QX2M"), emptyList())
        until("one ride") { rides.size == 1 && !rides.single().waiting }
        PastRides.setOdometer(two.id, 500, 524)
        until("sent") { onServer(one.id) == 500 to null && onServer(two.id) == null to 524 }
        assertEquals(500 to 524, reading)
    }

    @Test fun `a throwaway is neither kept nor sent`() {
        open()
        ended(km = 0.02)
        settle()
        assertEquals(emptyList<PastRide>(), rides)
        assertEquals(emptyList<String>(), server.calls)
    }

    @Test fun `friends' rides show up, with or without me`() {
        server.has("K7QX2M", part("ravi", "Ravi", t0 - 86_400_000, place = "Lavasa"))
        open()
        until("his old ride") { titles == listOf("Lavasa") }
        assertNull(rides.single().me)
        ended()
        server.has("K7QX2M", part("ravi", "Ravi", t0 + 60_000, place = "Khadakwasla")) // his phone saves ours
        until("one ride of two") { rides.first().riders.size == 2 }
        assertEquals(listOf("Khadakwasla", "Lavasa"), titles)
    }

    @Test fun `a friend's own trail replaces what this phone saw of them, and stays for when there's no signal`() {
        open()
        val id = ended()
        until("saved") { !rides.single().waiting }
        val seen = trails(id).single().riders.single { it.name == "Ravi" }
        assertEquals(TrailSource.SEEN, seen.source)
        assertTrue(note(rides.single(), listOf(seen))!!.startsWith("Ravi hasn't saved this ride yet"))

        val his = part("ravi", "Ravi", t0 + 60_000)
        server.has("K7QX2M", his, PathCode.encode(listOf(route(t0 + 60_000, 18.501)), t0 + 60_000))
        until("his part") { rides.single().riders.size == 2 }
        val (first, then) = trails(id)
        assertFalse("shows what there is meanwhile", first.complete)
        assertEquals(2, first.riders.size)
        val ravi = then.riders.single { it.name == "Ravi" }
        assertEquals(TrailSource.OWN, ravi.source)
        assertEquals("his colour stays", "#E53935", ravi.color)
        assertEquals(21, ravi.trail.single().size)
        assertNull(note(rides.single(), then.riders))

        server.signal(false)
        open()
        assertEquals("from the phone", 21, trails(id).single().riders.single { it.name == "Ravi" }.trail.single().size)
        assertEquals("asked for once", 1, server.calls.count { it == "trail ${his.id}" })
    }

    @Test fun `without signal, a trail this phone never had is only an outline`() {
        server.has("K7QX2M", part("ravi", "Ravi"), PathCode.encode(listOf(route(t0)), t0))
        open()
        until("his ride") { rides.size == 1 }
        server.signal(false)
        val last = trails(rides.single().id).last()
        assertTrue(last.complete)
        assertEquals(TrailSource.ROUGH, last.riders.single().source)
        assertEquals(2, last.riders.single().trail.single().size)
        assertTrue(note(rides.single(), last.riders)!!.startsWith("No signal"))
    }

    @Test fun `renaming is for everyone, and a friend's later name wins`() {
        open()
        val id = ended()
        until("saved") { !rides.single().waiting }
        PastRides.rename(id, "  Monsoon run ")
        assertEquals("at once", listOf("Monsoon run"), titles)
        until("sent") { server.parts.getValue("K7QX2M/$id").title?.text == "Monsoon run" }
        settle()
        server.has("K7QX2M", server.parts.getValue("K7QX2M/$id").copy(title = RideTitle("Ravi's name", System.currentTimeMillis() + 1_000)))
        server.clock = maxOf(server.clock, System.currentTimeMillis() + 2_000)
        until("his name") { titles == listOf("Ravi's name") }
        PastRides.rename(id, " ")
        until("Convoy's own") { server.parts.getValue("K7QX2M/$id").title?.text == "" }
        assertEquals(listOf(RideNames.day(t0)), titles)
    }

    @Test fun `a name given without signal is kept and sent later, after the ride itself`() {
        open()
        server.signal(false)
        val id = ended()
        PastRides.rename(id, "Monsoon run")
        settle()
        assertEquals(listOf("Monsoon run"), titles)
        assertFalse(server.calls.any { it.startsWith("rename") })
        server.signal(true)
        until("both there") { server.parts["K7QX2M/$id"]?.title?.text == "Monsoon run" }
        settle()
        open()
        settle()
        assertEquals("sent once", 1, server.calls.count { it.startsWith("rename") })
        assertEquals(listOf("Monsoon run"), titles)
    }

    @Test fun `a name given without signal survives closing Convoy`() {
        server.has("K7QX2M", part("ravi", "Ravi"))
        open()
        until("his ride") { rides.size == 1 }
        server.refuseNames = true
        PastRides.rename(rides.single().id, "Monsoon run")
        settle()
        open()
        assertEquals(listOf("Monsoon run"), titles)
        server.refuseNames = false
        open()
        until("sent") { server.parts.values.single().title?.text == "Monsoon run" }
    }

    @Test fun `only asks for what's new since last time, with a day to spare`() {
        server.has("K7QX2M", part("ravi", "Ravi"))
        open()
        assertEquals("the first time, everything", 0L, server.watchedSince)
        until("his ride") { rides.size == 1 }
        open()
        assertEquals(server.clock - 86_400_000, server.watchedSince)
        server.signal(false)
        open()
        assertEquals("the rest is on the phone", 1, rides.size)
    }

    @Test fun `a ride belongs to the group it was ridden with, also after joining another`() {
        open()
        server.refuse = true
        val id = ended()
        settle()
        server.refuse = false
        open(group = "P4WN8Q")
        assertEquals("still in my list", 1, rides.size)
        until("saved") { !rides.single().waiting }
        assertEquals(setOf("K7QX2M/$id"), server.parts.keys)
        PastRides.rename(id, "Old friends")
        until("renamed for them") { server.parts.getValue("K7QX2M/$id").title?.text == "Old friends" }
        assertEquals(listOf("Old friends"), titles)
    }

    @Test fun `after a reinstall, rejoining the group brings the rides back`() {
        open()
        val id = ended()
        until("saved") { !rides.single().waiting }
        settle()
        File(tmp.root, "rides").deleteRecursively()
        File(tmp.root, "groups").deleteRecursively()
        open(uid = "new-id")
        until("back") { rides.size == 1 }
        assertEquals("that was me", "Asha", rides.single().me?.name)
        assertEquals(21, trails(id).last().riders.single().trail.single().size)
    }

    // --- rides from older versions ---

    /** As 0.19.0 wrote them. */
    private fun from0190(at: Long, autoName: String, name: String? = null) {
        val dir = File(tmp.root, "rides").apply { mkdirs() }
        val end = at + 1_200_000
        val own = if (name != null) ""","name":"$name"""" else ""
        File(dir, "$at.json").writeText(
            """{"startedAt":$at,"endedAt":$end,"distanceM":12000.5,"movingMs":1000000,"stoppedMs":200000,"topSpeedMs":20,""" +
                """"route":[[18.5,73.8,$at],[18.52,73.8,$end]],"halts":1,"with":["Ravi"],"autoName":"$autoName"$own}"""
        )
        File(dir, "$at.trails").writeText(
            """[{"uid":"me","name":"Asha","color":"#1E88E5","me":true,"trail":[[[18.5,73.8,$at],[18.51,73.81,${at + 600_000}],[18.52,73.8,$end]]]},""" +
                """{"uid":"ravi","name":"Ravi","color":"#E53935","me":false,"trail":[[[18.5,73.8,$at],[18.51,73.8,${at + 600_000}]]]}]"""
        )
    }

    @Test fun `rides kept by 0_19_0 go to the group too`() {
        val next = t0 + 86_400_000
        from0190(t0, "Lonavala", name = "Monsoon run")
        from0190(next, RideNames.day(next))
        open()
        assertEquals(listOf(RideNames.day(next), "Monsoon run"), titles)
        until("saved") { rides.none { it.waiting } }
        val part = server.parts.getValue("K7QX2M/${t0}_asha")
        assertEquals("Asha", part.name)
        assertEquals("Lonavala", part.place)
        assertEquals("Monsoon run", part.title?.text)
        assertNull("the day isn't a place", server.parts.getValue("K7QX2M/${next}_asha").place)
        assertEquals(3, PathCode.decode(server.trails.getValue("K7QX2M/${t0}_asha"), t0).single().size)
        assertEquals(listOf("Asha", "Ravi"), trails("${t0}_asha").last().riders.map { it.name })
    }

    @Test fun `rides from a group I've left aren't given to the next one`() {
        from0190(t0, "Lonavala")
        open(group = null)
        open(group = "P4WN8Q")
        settle()
        assertEquals(listOf("Lonavala"), titles)
        assertEquals(emptyMap<String, RidePart>(), server.parts)
        assertFalse("nothing to wait for", rides.single().waiting)
    }

    // --- several groups ---

    /** A name can be on anyone's part of the ride. */
    private fun named(title: String) = server.parts.any { (key, p) -> key.startsWith("K7QX2M/") && p.title?.text == title }

    /** A ride with Ravi in K7QX2M that everyone has, one there without me, and then my other group is opened. */
    private fun thenAnotherGroup(): String {
        open()
        val id = ended()
        server.has("K7QX2M", part("ravi", "Ravi"), PathCode.encode(listOf(route(t0, 18.501)), t0))
        server.has("K7QX2M", part("ravi", "Ravi", at = t0 - 90_000_000))
        until("everyone's") { rides.size == 2 && rides.first().riders.size == 2 && rides.none { it.waiting } }
        open(group = "P4WN8Q")
        return id
    }

    @Test fun `a ride with my other group stays on the list, with everyone who was there`() {
        val id = thenAnotherGroup()
        assertEquals("the one I wasn't on is for when that group is open", listOf(id), rides.map { it.id })
        assertEquals(listOf("Asha", "Ravi"), rides.single().riders.map { it.name })
        assertEquals("K7QX2M", rides.single().group)
        val all = trails(id).last()
        assertTrue(all.complete)
        assertEquals("Ravi's full trail, from that group", listOf("Asha" to 21, "Ravi" to 21), all.riders.map { it.name to it.trail.single().size })
        open()
        assertEquals(2, rides.size)
        assertEquals("nothing was sent to the wrong group", emptyList<String>(), server.parts.keys.filter { it.startsWith("P4WN8Q") })
    }

    @Test fun `a new name for it reaches that group, and isn't sent again later`() {
        val id = thenAnotherGroup()
        PastRides.rename(id, "Monsoon run")
        assertEquals("shown at once", listOf("Monsoon run"), titles)
        until("told them") { named("Monsoon run") }
        settle()
        server.has("K7QX2M", server.parts.getValue("K7QX2M/$id").copy(title = RideTitle("Ravi's name", server.clock + 1_000)))
        open()
        until("his is newer") { rides.first().title == "Ravi's name" }
        settle()
        assertEquals(1, server.calls.count { it.startsWith("rename") })
    }

    @Test fun `without signal the new name waits until that group is open again`() {
        val id = thenAnotherGroup()
        server.refuseNames = true
        PastRides.rename(id, "Monsoon run")
        settle()
        open(group = "P4WN8Q")
        assertEquals("kept meanwhile", listOf("Monsoon run"), titles)
        server.refuseNames = false
        open()
        until("told them") { named("Monsoon run") }
    }

    // --- trips ---

    private val trips get() = Tours.of(rides)
    private val dayMs = 86_400_000L

    /** Three days with Ravi, who also rode a fourth without me. */
    private fun tour() {
        for (d in 0..2) {
            server.has("K7QX2M", part("asha", "Asha", t0 + d * dayMs, with = listOf("Ravi")))
            server.has("K7QX2M", part("ravi", "Ravi", t0 + d * dayMs + 60_000))
        }
        server.has("K7QX2M", part("ravi", "Ravi", t0 + 3 * dayMs))
    }

    @Test fun `a trip is there at once, and then for everyone, on every part of its rides`() {
        tour()
        open()
        until("their rides") { rides.size == 4 }
        val id = PastRides.saveTrip(null, rides.takeLast(3).map { it.id }, " Ladakh ")
        assertEquals("at once", listOf("Ladakh"), trips.map { it.name })
        assertEquals(id, trips.single().id)
        assertEquals("Asha", trips.single().by)
        until("sent") { server.parts.values.count { it.trip?.name == "Ladakh" } == 6 }
        settle()
        assertEquals(listOf("trips 6"), server.calls)
        assertEquals("the names of its rides stay", 0, server.parts.values.count { it.title != null })
        open(uid = "ravi") // a friend's phone, or mine another day
        assertEquals(3, trips.single().rides.size)
        settle()
        assertEquals("not sent again", listOf("trips 6"), server.calls)
    }

    @Test fun `a ride with a name keeps it in a trip, and a new name leaves the trip alone`() {
        tour()
        open()
        until("their rides") { rides.size == 4 }
        val named = rides.last()
        PastRides.rename(named.id, "To Jispa")
        until("sent") { server.parts.values.any { it.title?.text == "To Jispa" } }
        PastRides.saveTrip(null, rides.takeLast(3).map { it.id }, "Ladakh")
        until("a trip") { server.parts.values.count { it.trip != null } == 6 }
        settle()
        assertEquals("To Jispa", rides.last().title)
        PastRides.rename(named.id, "To Jispa in the rain")
        until("renamed") { server.parts.values.any { it.title?.text == "To Jispa in the rain" } }
        settle()
        assertEquals(3, trips.single().rides.size)
        assertEquals("To Jispa in the rain", trips.single().rides.first().title)
    }

    @Test fun `named and put in a trip without signal, both get there`() {
        tour()
        open()
        until("their rides") { rides.size == 4 }
        server.signal(false)
        PastRides.rename(rides.last().id, "To Jispa")
        PastRides.saveTrip(null, rides.takeLast(3).map { it.id }, "Ladakh")
        settle()
        assertEquals("To Jispa", trips.single().rides.first().title)
        server.signal(true)
        until("sent") { server.parts.values.count { it.trip != null } == 6 && server.parts.values.any { it.title?.text == "To Jispa" } }
        settle()
        assertEquals("To Jispa", trips.single().rides.first().title)
    }

    @Test fun `a trip made without signal survives closing Convoy, and takes a ride along that isn't saved yet`() {
        tour()
        open()
        until("their rides") { rides.size == 4 }
        server.signal(false)
        val last = part("asha", "Asha", t0 + 4 * dayMs).copy(saved = false)
        PastRides.add(MyRide(last, "K7QX2M"), emptyList())
        PastRides.saveTrip(null, rides.map { it.id }, "Ladakh")
        settle()
        open()
        assertEquals(5, trips.single().rides.size)
        server.signal(true)
        until("everything there") { server.parts.values.count { it.trip?.name == "Ladakh" } == 8 }
        settle()
        assertEquals(5, trips.single().rides.size)
    }

    @Test fun `if the server refuses a trip, it's tried again next time`() {
        tour()
        open()
        until("their rides") { rides.size == 4 }
        server.refuseTrips = true
        PastRides.saveTrip(null, rides.map { it.id }, "Ladakh")
        settle()
        assertEquals(1, trips.size)
        server.refuseTrips = false
        open()
        until("sent") { server.parts.values.count { it.trip != null } == 7 }
    }

    @Test fun `other days, another name, and split up again`() {
        tour()
        open()
        until("their rides") { rides.size == 4 }
        val days = rides.map { it.id }.reversed()
        val id = PastRides.saveTrip(null, days.take(3), "Ladakh")
        until("sent") { server.parts.values.count { it.trip != null } == 6 }
        server.calls.clear()
        assertEquals("the same one", id, PastRides.saveTrip(id, days.drop(1), "Ladakh"))
        assertEquals(days.drop(1), trips.single().rides.map { it.id })
        until("only what changed") { server.calls == listOf("trips 3") }
        settle()
        PastRides.saveTrip(id, days.drop(1), "Ladakh 2025")
        assertEquals("Ladakh 2025", trips.single().name)
        assertEquals("made by whoever made it", "Asha", trips.single().by)
        settle()
        PastRides.saveTrip(id, emptyList(), "")
        assertEquals(emptyList<Trip>(), trips)
        until("for everyone") { server.parts.values.none { it.trip?.id == id } }
        settle()
        assertEquals("the rides are still there", 4, rides.size)
    }

    @Test fun `changed again while it's being sent, the last trip counts`() {
        tour()
        open()
        until("their rides") { rides.size == 4 }
        server.signal(false)
        val id = PastRides.saveTrip(null, rides.map { it.id }, "Ladakh")
        settle()
        PastRides.saveTrip(id, rides.map { it.id }, "Leh and back")
        settle()
        server.signal(true)
        until("the last name") { server.parts.values.all { it.trip?.name == "Leh and back" } }
        settle()
        assertEquals("Leh and back", trips.single().name)
    }

    @Test fun `a friend's trip shows up, and their later changes`() {
        tour()
        open()
        until("their rides") { rides.size == 4 }
        fun tell(tag: TripTag, days: IntRange) = server.parts.toList().filter { (_, p) -> ((p.summary.startedAt - t0) / dayMs).toInt() in days }
            .forEach { (_, p) -> server.has("K7QX2M", p.copy(trip = tag)) }
        tell(TripTag("x", "Ravi's trip", "Ravi", server.clock + 1), 0..3)
        until("his trip") { trips.map { it.name } == listOf("Ravi's trip") }
        tell(TripTag("", "", "", server.clock + 1), 3..3)
        until("a day less") { trips.single().rides.size == 3 }
    }

    @Test fun `a friend's older Convoy renames a ride of a trip, and it stays in it`() {
        tour()
        open()
        until("their rides") { rides.size == 4 }
        PastRides.saveTrip(null, rides.takeLast(3).map { it.id }, "Ladakh")
        until("sent") { server.parts.values.count { it.trip != null } == 6 }
        settle()
        val ravis = rides.last().riders.last().parts.single().id
        server.oldRename("K7QX2M", ravis, "Rohtang")
        until("his name") { rides.last().title == "Rohtang" }
        assertEquals(3, trips.single().rides.size)
    }

    @Test fun `a trip with my other group, with the days I missed, and changed from here`() {
        tour()
        open()
        until("their rides") { rides.size == 4 }
        val id = PastRides.saveTrip(null, rides.map { it.id }, "Ladakh")
        until("sent") { server.parts.values.count { it.trip != null } == 7 }
        settle()
        open(group = "P4WN8Q")
        assertEquals("also the one without me", 4, trips.single().rides.size)
        assertEquals("K7QX2M", trips.single().group)
        PastRides.saveTrip(id, trips.single().rides.map { it.id }, "Leh")
        until("told them") { server.parts.values.all { it.trip?.name == "Leh" } }
        settle()
        server.calls.clear()
        open(group = "P4WN8Q")
        assertEquals("Leh", trips.single().name)
        open()
        settle()
        assertEquals("not sent again", emptyList<String>(), server.calls)
        assertEquals("nothing went to the wrong group", emptyList<String>(), server.parts.keys.filter { it.startsWith("P4WN8Q") })
    }

    @Test fun `rides with no group can be a trip too, kept on this phone`() {
        for (d in 0..1) RideStore(File(tmp.root, "rides")).save(MyRide(part("asha", "Asha", t0 + d * dayMs).copy(saved = false), ""), emptyList())
        open()
        assertEquals(2, rides.size)
        PastRides.saveTrip(null, rides.map { it.id }, "Goa")
        settle()
        open()
        assertEquals("Goa", trips.single().name)
        assertEquals("nobody's told", emptyList<String>(), server.calls)
    }

    @Test fun `after updating from a version without trips, everything is asked for once more`() {
        tour()
        open()
        until("their rides") { rides.size == 4 }
        settle()
        // What 0.48 kept: the rides, without a word about trips.
        val file = File(tmp.root, "groups/K7QX2M.json")
        file.writeText(org.json.JSONObject(file.readText()).apply { remove("trips"); remove("beforeTrips") }.toString())
        server.parts.keys.toList().forEach { k -> server.parts[k] = server.parts.getValue(k).copy(trip = TripTag("x", "Ravi's trip", "Ravi", 5)) }
        server.signal(false)
        open()
        assertEquals("the rest is there meanwhile", 4, rides.size)
        settle()
        server.signal(true)
        until("his trip") { trips.map { it.name } == listOf("Ravi's trip") }
        assertEquals(0L, server.watchedSince)
        settle()
        open()
        assertTrue("only the once", server.watchedSince > 0)
        assertEquals(1, trips.size)
    }

    @Test fun `the one ride kept before 0_19_0 comes along, unless it went nowhere`() {
        fun last(distance: Double) = File(tmp.root, "last_ride.json").writeText(
            """{"startedAt":$t0,"endedAt":${t0 + 60_000},"distanceM":$distance,"movingMs":1,"stoppedMs":2,"topSpeedMs":3.5,""" +
                """"route":[[18.5,73.8,$t0],[18.52,73.8,${t0 + 60_000}]],"halts":0,"with":[]}"""
        )
        last(0.0)
        open()
        assertEquals(emptyList<PastRide>(), rides)
        assertFalse(File(tmp.root, "last_ride.json").exists())
        last(3_000.0)
        open()
        until("saved") { rides.size == 1 && !rides.single().waiting }
        assertEquals("only its outline was kept", 2, PathCode.decode(server.trails.getValue("K7QX2M/${t0}_asha"), t0).single().size)
    }

    @Test fun `a damaged file doesn't hide the rest`() {
        from0190(t0, "Lonavala")
        File(tmp.root, "rides/123.json").writeText("""{"startedAt": 12""")
        File(tmp.root, "groups").mkdirs()
        File(tmp.root, "groups/K7QX2M.json").writeText("""{"parts": [""")
        open()
        assertEquals(listOf("Lonavala"), titles)
    }

    // --- rides nobody ended ---

    /** What's on the phone after it died mid-ride: 2.2 km with Ravi, in 100 seconds. */
    private fun unfinished(startedAt: Long) {
        val files = RideInProgress(tmp.root)
        val r = RideRecorder(startedAt)
        val log = files.log(startedAt)
        log.group = "K7QX2M"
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
        open()
        val justNow = System.currentTimeMillis() - 10 * 60_000
        unfinished(justNow)
        PastRides.keepUnfinished(::colour)
        assertEquals("may be picked up again", 0, rides.size)

        PastRides.keepUnfinished(::colour, force = true)
        val ride = rides.single()
        assertEquals(justNow + 100_000, ride.shown.summary.endedAt)
        assertEquals(2_220.0, ride.shown.summary.distanceM, 10.0)
        assertEquals(listOf("Ravi"), ride.others)
        assertNull("done with", RideInProgress(tmp.root).recorder())
        until("and saved") { "K7QX2M/${justNow}_asha" in server.parts }
    }

    // --- fuel ---

    @Test fun `the mileage goes along with the ride, and a new one later leaves it alone`() {
        mileage = 38.0
        open()
        val at = System.currentTimeMillis() - 60 * 60_000
        unfinished(at)
        PastRides.keepUnfinished(::colour)
        until("saved") { !rides.single().waiting }
        assertEquals(38.0, server.parts.getValue("K7QX2M/${at}_asha").kmPerLitre!!, 0.0)
        mileage = 30.0
        open()
        settle()
        assertEquals("2.2 km", 2.22 / 38, rides.single().me!!.fuel!!.litres, 0.001)
    }

    @Test fun `without a mileage a ride has no fuel, and a friend's comes with theirs`() {
        open()
        ended()
        server.has("K7QX2M", part("ravi", "Ravi").copy(kmPerLitre = 30.0))
        until("both") { rides.singleOrNull()?.riders?.size == 2 }
        assertNull(rides.single().me!!.fuel)
        assertEquals(0.4, rides.single().riders.single { !it.me }.fuel!!.litres, 0.001)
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
