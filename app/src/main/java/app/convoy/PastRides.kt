package app.convoy

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToLong

/** A finished ride, kept on this phone. */
data class PastRide(
    val summary: RideSummary,
    /** What Convoy called it: where you went, or when it was. */
    val autoName: String,
    /** What the rider called it, if they renamed it. */
    val name: String? = null,
) {
    val id: Long get() = summary.startedAt
    val title: String get() = name ?: autoName
}

/** One rider's path over a past ride, with their name and colour as they were then. */
data class RiderTrail(val uid: String, val name: String, val color: String, val me: Boolean, val trail: Trail)

/**
 * Everyone's path over the whole ride in progress, for the past rides. The trails on the live map only
 * go back 3 hours and end with the app; these are written to [file] as they grow, so they survive
 * Android restarting Convoy, or a flat battery. Opening an existing file carries on where it stopped.
 *
 * Like the live trails, they're built from the positions this phone receives: nothing extra is sent.
 */
class RideLog(private val file: File, private val startedAt: Long) {
    /** Splits sooner than the live trails do: positions come every few seconds, so this much is a stretch we missed. */
    private val recorder = TrailRecorder(gapMs = 45_000L, gapM = 500.0, keepMs = Long.MAX_VALUE)
    private val names = linkedMapOf<String, String>()
    private val unsaved = StringBuilder()

    init {
        // A line cut short (the phone died while writing it) is skipped.
        if (file.exists()) file.forEachLine { line ->
            bestEffort {
                val f = line.split('\t')
                when (f[0]) {
                    "name" -> names[f[1]] = f[2]
                    "at" -> recorder.add(f[1], f[2].toDouble(), f[3].toDouble(), f[4].toLong())
                }
            }
        }
    }

    /** A rider's position. From before the ride (where a friend was last week), it isn't part of it. */
    fun add(uid: String, name: String, lat: Double, lng: Double, ts: Long) {
        if (ts < startedAt) return
        if (names[uid] != name) {
            names[uid] = name
            unsaved.append("name\t$uid\t${name.replace(Regex("\\s"), " ")}\n")
        }
        if (recorder.add(uid, lat, lng, ts)) {
            unsaved.append(String.format(Locale.US, "at\t%s\t%.6f\t%.6f\t%d\n", uid, lat, lng, ts))
        }
    }

    /** Writes what's new since the last time. */
    fun save() {
        if (unsaved.isEmpty()) return
        file.appendText(unsaved.toString())
        unsaved.clear()
    }

    /** The friends who rode along. */
    fun friends(): List<String> = names.filterKeys { it != ME }.values.distinct().sorted()

    /**
     * Everyone's path, mine first, thinned out for keeping. Someone who never moved has none. [color] is
     * a rider's colour on the live map, unless someone else on this ride already has it.
     */
    fun trails(color: (uid: String) -> String): List<RiderTrail> {
        val taken = mutableSetOf<String>()
        return recorder.trails()
            .map { (uid, trail) ->
                val kept = trail.map { Trails.simplify(it, KEEP_WITHIN_M) }.filter { it.size >= 2 }
                RiderTrail(uid, names[uid] ?: "?", color(uid), uid == ME, kept)
            }
            .filter { it.trail.isNotEmpty() }
            .sortedWith(compareBy({ !it.me }, { it.name }))
            .map { t -> if (taken.add(t.color)) t else t.copy(color = PALETTE.firstOrNull(taken::add) ?: t.color) }
    }

    companion object {
        /** My own path, whatever my id in the group is. */
        const val ME = "me"
        private const val KEEP_WITHIN_M = 8.0
    }
}

/** What to call a ride until the rider renames it. */
object RideNames {
    private const val REACHED_M = 1_000.0

    /** The last place the group set that this ride got to ("Lonavala"), or when it was ("Sunday morning ride"). */
    fun auto(startedAt: Long, route: List<TrailPoint>, places: List<Place>, zone: TimeZone = TimeZone.getDefault()): String =
        places.lastOrNull { p ->
            p.label != DROPPED_PIN && p.label.isNotBlank() && route.any { Geo.distanceM(it.lat, it.lng, p.lat, p.lng) <= REACHED_M }
        }?.label?.substringBefore(",")?.trim() ?: whenItWas(startedAt, zone)

    private fun whenItWas(at: Long, zone: TimeZone): String {
        val c = Calendar.getInstance(zone, Locale.ENGLISH).apply { timeInMillis = at }
        val day = c.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.LONG, Locale.ENGLISH)
        val part = when (c.get(Calendar.HOUR_OF_DAY)) {
            in 4..11 -> "morning"
            in 12..16 -> "afternoon"
            in 17..20 -> "evening"
            else -> "night"
        }
        return "$day $part ride"
    }
}

/**
 * Past rides as files: for each, `<id>.json` (what it came to, its name and its shape, for the list) and
 * `<id>.trails` (everyone's path, read only when the ride is opened). Nothing leaves the phone.
 */
class RideStore(private val dir: File) {
    /** Newest first. A damaged file is skipped rather than hiding the rest. */
    fun all(): List<PastRide> = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        .mapNotNull { f -> runCatching { read(f.readText()) }.getOrNull() }
        .sortedByDescending { it.id }

    fun save(ride: PastRide, trails: List<RiderTrail>) {
        dir.mkdirs()
        // The trails first: a ride in the list always has them.
        if (trails.isNotEmpty()) replace(trailsFile(ride.id), trailsJson(trails))
        replace(rideFile(ride.id), json(ride))
    }

    fun update(ride: PastRide) = replace(rideFile(ride.id), json(ride))

    fun trails(id: Long): List<RiderTrail> =
        runCatching { readTrails(trailsFile(id).readText()) }.getOrDefault(emptyList())

    fun delete(id: Long) {
        rideFile(id).delete()
        trailsFile(id).delete()
    }

    private fun rideFile(id: Long) = File(dir, "$id.json")
    private fun trailsFile(id: Long) = File(dir, "$id.trails")

    /** Never leaves half a file behind, even if the phone dies while writing. */
    private fun replace(file: File, text: String) {
        val new = File(dir, file.name + ".new")
        new.writeText(text)
        Files.move(new.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun json(r: PastRide): String = JSONObject(r.summary.toJson())
        .put("autoName", r.autoName).putOpt("name", r.name).toString()

    private fun read(text: String): PastRide? {
        val o = JSONObject(text)
        val s = RideSummary.fromJson(text) ?: return null
        return PastRide(s, o.getString("autoName"), o.optString("name").ifBlank { null })
    }

    private fun trailsJson(trails: List<RiderTrail>): String = JSONArray().apply {
        for (t in trails) put(
            JSONObject().put("uid", t.uid).put("name", t.name).put("color", t.color).put("me", t.me)
                .put("trail", JSONArray().apply { t.trail.forEach { put(routeJson(it.map(::rounded))) } })
        )
    }.toString()

    /** To a metre or so: enough to draw, and half the size. */
    private fun rounded(p: TrailPoint) = p.copy(lat = (p.lat * 1e5).roundToLong() / 1e5, lng = (p.lng * 1e5).roundToLong() / 1e5)

    private fun readTrails(text: String): List<RiderTrail> {
        val a = JSONArray(text)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val segments = o.getJSONArray("trail")
            RiderTrail(
                o.getString("uid"), o.getString("name"), o.getString("color"), o.getBoolean("me"),
                (0 until segments.length()).map { routeFrom(segments.getJSONArray(it)) },
            )
        }
    }
}

/** The ride being recorded, in Convoy's private files, until it's a past ride. */
class RideInProgress(private val dir: File) {
    private val recorderFile get() = File(dir, "ride_in_progress.json")
    private val logFile get() = File(dir, "ride_in_progress.trails")

    fun recorder(): RideRecorder? = recorderFile.takeIf { it.exists() }?.let { RideRecorder.fromJson(it.readText()) }
    fun log(startedAt: Long) = RideLog(logFile, startedAt)
    fun save(r: RideRecorder) = recorderFile.writeText(r.toJson())

    fun clear() {
        recorderFile.delete()
        logFile.delete()
    }
}

/** The rides kept on this phone, live for the screens. */
object PastRides {
    /** An unfinished ride picked up again within this long is the same ride (Android or a phone maker killed Convoy). */
    const val SAME_RIDE_MS = 30 * 60_000L

    private lateinit var store: RideStore
    private lateinit var inProgress: RideInProgress
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** One thing at a time, so a rename can't overtake the save before it. */
    private val disk = Dispatchers.IO.limitedParallelism(1)

    private val _rides = MutableStateFlow<List<PastRide>?>(null)
    /** Newest first; null until they've been read. */
    val rides: StateFlow<List<PastRide>?> = _rides.asStateFlow()

    /** The ride being looked at: one picked from the list, or the one that just ended. */
    val open = MutableStateFlow<Long?>(null)

    fun init(context: Context) {
        store = RideStore(File(context.filesDir, "rides"))
        inProgress = RideInProgress(context.filesDir)
        scope.launch {
            val saved = withContext(disk) {
                bestEffort { importLastRide(File(context.filesDir, "last_ride.json"), store) }
                store.all()
            }
            // A ride may have ended while they were being read.
            _rides.value = merge(_rides.value.orEmpty(), saved)
        }
    }

    /**
     * Keeps a ride that ended now. Written before this returns: Android may stop Convoy right after a ride.
     * False for a throwaway (started and ended without going anywhere): that isn't kept.
     */
    fun add(ride: PastRide, trails: List<RiderTrail>): Boolean {
        if (ride.summary.trivial) return false
        store.save(ride, trails)
        _rides.value = merge(listOf(ride), _rides.value.orEmpty())
        return true
    }

    /** A blank name goes back to Convoy's own. */
    fun rename(id: Long, name: String) {
        val ride = _rides.value?.firstOrNull { it.id == id } ?: return
        val renamed = ride.copy(name = name.trim().ifEmpty { null }?.takeIf { it != ride.autoName })
        _rides.value = _rides.value?.map { if (it.id == id) renamed else it }
        scope.launch(disk) {
            try {
                store.update(renamed)
            } catch (e: Exception) {
                Diag.error("couldn't rename the ride", e)
            }
        }
    }

    fun delete(id: Long) {
        if (open.value == id) open.value = null
        _rides.value = _rides.value?.filter { it.id != id }
        scope.launch(disk) { store.delete(id) }
    }

    suspend fun trails(id: Long): List<RiderTrail> = withContext(disk) { store.trails(id) }

    /**
     * A ride nobody ended (the phone died, or Convoy was killed for good) is a past ride too, up to
     * where it got. Called when no ride is running.
     */
    fun keepUnfinished(myName: String, color: (String) -> String, force: Boolean = false) {
        bestEffort {
            val r = inProgress.recorder() ?: return
            if (!force && System.currentTimeMillis() - r.lastAt < SAME_RIDE_MS) return
            finish(r, inProgress.log(r.startedAt), r.lastAt, halts = 0, places = emptyList(), myName, color)
                .let { (ride, trails) -> if (add(ride, trails)) Diag.log("kept a ride that was never ended") }
            inProgress.clear()
        }
    }

    private fun merge(a: List<PastRide>, b: List<PastRide>) = (a + b).distinctBy { it.id }.sortedByDescending { it.id }

    /** Puts a ride together from what was recorded. */
    fun finish(
        r: RideRecorder, log: RideLog, endedAt: Long, halts: Int, places: List<Place>, myName: String, color: (String) -> String,
    ): Pair<PastRide, List<RiderTrail>> {
        val s = r.summary(endedAt, halts, log.friends())
        val trails = log.trails(color).map { if (it.me) it.copy(name = myName) else it }
        // The name needs the route as it was; the list and the card only its shape.
        val name = RideNames.auto(s.startedAt, s.route, places)
        return PastRide(s.copy(route = Trails.shape(s.route)), name) to trails
    }

    /** Up to 0.18.0 only the last ride was kept, with just your own route. A throwaway isn't worth bringing along. */
    internal fun importLastRide(file: File, store: RideStore) {
        if (!file.exists()) return
        val s = RideSummary.fromJson(file.readText())
        if (s != null && !s.trivial) {
            store.save(PastRide(s.copy(route = Trails.shape(s.route)), RideNames.auto(s.startedAt, s.route, emptyList())), emptyList())
        }
        file.delete()
    }
}
