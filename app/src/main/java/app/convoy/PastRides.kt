package app.convoy

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import kotlin.math.roundToLong

/** One rider's path over a past ride, with their name and colour. */
data class RiderTrail(
    val uid: String, val name: String, val color: String, val me: Boolean, val trail: Trail,
    val source: TrailSource = TrailSource.OWN,
)

enum class TrailSource {
    /** Recorded by their own phone: complete. */
    OWN,
    /** What this phone saw of them, because theirs hasn't saved the ride (yet). */
    SEEN,
    /** Only an outline: the full one is on the server, and there's no signal. */
    ROUGH,
}

/** Everyone's trails on a ride: what's on the phone first, then again once the rest has come ([complete]). */
data class RideTrails(val riders: List<RiderTrail>, val complete: Boolean)

/** A ride recorded on this phone, and what's left to do with it. */
data class MyRide(
    val part: RidePart,
    /** The group it was ridden with. Null in files from 0.19.0, which didn't keep it; blank if that can't be known any more. */
    val group: String?,
    /** The odometer readings changed after the ride was saved, and the server doesn't have that yet. */
    val odoWaiting: Boolean = false,
) {
    val startedAt: Long get() = part.summary.startedAt
}

/**
 * Everyone's path over the whole ride in progress, for the past rides. The trails on the live map only
 * go back 3 hours and end with the app; these are written to [file] as they grow, so they survive
 * Android restarting Convoy, or a flat battery. Opening an existing file carries on where it stopped.
 *
 * Mine is what this phone saves for the group. Friends' are from the positions it receives, and only
 * stand in until their own phones have saved theirs.
 */
class RideLog(private val file: File, private val startedAt: Long) {
    /** Splits sooner than the live trails do: positions come every few seconds, so this much is a stretch we missed. */
    private val recorder = TrailRecorder(gapMs = 45_000L, gapM = 500.0, keepMs = Long.MAX_VALUE)
    private val names = linkedMapOf<String, String>()
    private val unsaved = StringBuilder()

    /** The group this ride is with. */
    var group: String? = null
        set(code) {
            if (code != null && code != field) unsaved.append("group\t$code\n")
            field = code ?: field
        }

    init {
        // A line cut short (the phone died while writing it) is skipped.
        if (file.exists()) file.forEachLine { line ->
            bestEffort {
                val f = line.split('\t')
                when (f[0]) {
                    "name" -> names[f[1]] = f[2]
                    "at" -> recorder.add(f[1], f[2].toDouble(), f[3].toDouble(), f[4].toLong())
                    "group" -> group = f[1]
                }
            }
        }
        unsaved.clear()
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

    /** Everyone's path, thinned out for keeping. Someone who never moved has none. [color] is a rider's colour on the live map. */
    fun trails(color: (uid: String) -> String): List<RiderTrail> = recorder.trails()
        .map { (uid, trail) ->
            val kept = trail.map { Trails.simplify(it, KEEP_WITHIN_M) }.filter { it.size >= 2 }
            RiderTrail(uid, names[uid] ?: "?", color(uid), uid == ME, kept, if (uid == ME) TrailSource.OWN else TrailSource.SEEN)
        }
        .filter { it.trail.isNotEmpty() }
        .inOrder()

    companion object {
        /** My own path, whatever my id in the group is. */
        const val ME = "me"
        private const val KEEP_WITHIN_M = 8.0
    }
}

/** Me first, then by name, and no two in the same colour. */
internal fun List<RiderTrail>.inOrder(): List<RiderTrail> {
    val taken = mutableSetOf<String>()
    return sortedWith(compareBy({ !it.me }, { it.name.lowercase() }))
        .map { t -> if (taken.add(t.color)) t else t.copy(color = PALETTE.firstOrNull(taken::add) ?: t.color) }
}

/** Never leaves half a file behind, even if the phone dies while writing. */
internal fun File.replace(text: String) {
    parentFile?.mkdirs()
    val new = File(parentFile, "$name.new")
    new.writeText(text)
    Files.move(new.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}

private fun JSONObject.toMap(): Map<String, Any?> = keys().asSequence().associateWith { key ->
    when (val v = get(key)) {
        is JSONObject -> v.toMap()
        is JSONArray -> (0 until v.length()).map { v.get(it) }
        JSONObject.NULL -> null
        else -> v
    }
}

private fun RidePart.toJson(): JSONObject = JSONObject(fields()).put("changedAt", changedAt)
    .apply {
        if (title != null || trip != null) put(
            "title", JSONObject().put("text", title?.text.orEmpty()).put("ts", title?.ts ?: 0).putOpt("trip", trip?.toJson()),
        )
    }

private fun TripTag.toJson() = JSONObject().put("id", id).put("name", name).put("by", by).put("ts", ts)

/**
 * The rides recorded on this phone, as files: for each, `<id>.json` (my part) and `<id>.trails` (everyone's
 * path as this phone recorded it). They wait here for signal, and stay as the phone's own copy.
 */
class RideStore(private val dir: File) {
    /** Newest first. A damaged file is skipped rather than hiding the rest. */
    fun all(): List<MyRide> = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        .mapNotNull { f -> runCatching { read(f.readText()) }.getOrNull() }
        .sortedByDescending { it.startedAt }

    fun save(ride: MyRide, trails: List<RiderTrail>) {
        // The trails first: a ride in the list always has them.
        if (trails.isNotEmpty()) File(dir, "${ride.startedAt}.trails").replace(trailsJson(trails))
        update(ride)
    }

    fun update(ride: MyRide) = File(dir, "${ride.startedAt}.json").replace(
        ride.part.toJson().putOpt("group", ride.group).put("saved", ride.part.saved).put("odoWaiting", ride.odoWaiting).toString()
    )

    fun trails(startedAt: Long): List<RiderTrail> =
        runCatching { readTrails(File(dir, "$startedAt.trails").readText()) }.getOrDefault(emptyList())

    private fun read(text: String): MyRide? {
        val o = JSONObject(text)
        if (o.has("shape")) {
            val part = RidePart.from(o.toMap()) ?: return null
            return MyRide(part.copy(saved = o.optBoolean("saved")), if (o.has("group")) o.getString("group") else null, o.optBoolean("odoWaiting"))
        }
        // From 0.19.0: the rider's id and name and the group weren't kept ([PastRides] fills them in).
        val s = RideSummary.fromJson(text) ?: return null
        return MyRide(
            RidePart(
                uid = "", name = "", s,
                place = o.optString("autoName").takeUnless { it.isBlank() || it == RideNames.day(s.startedAt) },
                title = o.optString("name").ifBlank { null }?.let { RideTitle(it, s.endedAt) },
                saved = false,
            ),
            group = null,
        )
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
            val me = o.getBoolean("me")
            RiderTrail(
                o.getString("uid"), o.getString("name"), o.getString("color"), me,
                (0 until segments.length()).map { routeFrom(segments.getJSONArray(it)) },
                if (me) TrailSource.OWN else TrailSource.SEEN,
            )
        }
    }
}

/** What's known of the group's rides, kept on the phone: for opening them without signal, and only asking for what's new. */
class GroupStore(private val dir: File) {
    /** [names] and [trips]: names given to rides, and trips they were put in, that the server doesn't have yet, by part. */
    data class Known(
        val parts: List<RidePart> = emptyList(), val names: Map<String, RideTitle> = emptyMap(), val trips: Map<String, TripTag> = emptyMap(),
        /** Written by a version that didn't know about trips, so [parts] may be in one without saying so. */
        val beforeTrips: Boolean = false,
    )

    fun read(group: String): Known = runCatching {
        val o = JSONObject(File(dir, "$group.json").readText())
        val parts = o.getJSONArray("parts")
        val names = o.getJSONObject("names")
        Known(
            (0 until parts.length()).mapNotNull { RidePart.from(parts.getJSONObject(it).toMap()) },
            names.keys().asSequence().associateWith { id -> names.getJSONObject(id).let { RideTitle(it.getString("text"), it.getLong("ts")) } },
            o.optJSONObject("trips")?.let { trips ->
                trips.keys().asSequence().associateWith { id ->
                    trips.getJSONObject(id).let { TripTag(it.getString("id"), it.getString("name"), it.getString("by"), it.getLong("ts")) }
                }
            }.orEmpty(),
            beforeTrips = !o.has("trips") || o.optBoolean("beforeTrips"),
        )
    }.getOrDefault(Known())

    fun write(group: String, known: Known) = File(dir, "$group.json").replace(
        JSONObject()
            .put("parts", JSONArray().apply { known.parts.forEach { put(it.toJson()) } })
            .put("names", JSONObject().apply { known.names.forEach { (id, t) -> put(id, JSONObject().put("text", t.text).put("ts", t.ts)) } })
            .put("trips", JSONObject().apply { known.trips.forEach { (id, t) -> put(id, t.toJson()) } })
            .put("beforeTrips", known.beforeTrips)
            .toString()
    )

    /** Every group whose rides this phone has seen. */
    fun codes(): List<String> = dir.listFiles().orEmpty().filter { it.isFile && it.extension == "json" }.map { it.nameWithoutExtension }

    fun trail(group: String, partId: String): String? = File(dir, "$group/$partId").takeIf { it.exists() }?.readText()
    fun keepTrail(group: String, partId: String, path: String) = File(dir, "$group/$partId").replace(path)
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

/**
 * The group's past rides, live for the screens. They're kept on the server ([RideServer]); this phone
 * holds its own rides until they're there, and a copy of the rest for when there's no signal.
 */
object PastRides {
    /** An unfinished ride picked up again within this long is the same ride (Android or a phone maker killed Convoy). */
    const val SAME_RIDE_MS = 30 * 60_000L

    /** Ask again for changes this recent: a name given without signal gets this phone's idea of the server's time. */
    private const val OVERLAP_MS = 24 * 60 * 60_000L
    private const val TRAIL_TIMEOUT_MS = 15_000L

    private lateinit var store: RideStore
    private lateinit var groups: GroupStore
    private lateinit var inProgress: RideInProgress
    private lateinit var server: RideServer
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** One thing at a time, so a later write can't be overtaken by an earlier one. */
    private val disk = Dispatchers.IO.limitedParallelism(1)

    // All of this on the main thread.
    private var loaded = CompletableDeferred<Unit>()
    private var mine: List<MyRide> = emptyList()
    private var group: String? = null
    private var me: String? = null
    private var myName: () -> String = { "" }
    private var parts: Map<String, RidePart> = emptyMap()
    private var names: Map<String, RideTitle> = emptyMap()
    private var trips: Map<String, TripTag> = emptyMap()
    private var beforeTrips = false
    /** The rides of groups that aren't open, as this phone last saw them. */
    private var others: Map<String, GroupStore.Known> = emptyMap()
    private var sending = mutableSetOf<String>()
    private var stopWatching: () -> Unit = {}

    private val _rides = MutableStateFlow<List<PastRide>?>(null)
    /** Newest first; null until they've been read. */
    val rides: StateFlow<List<PastRide>?> = _rides.asStateFlow()

    /** The ride being looked at, by one of its parts: one picked from the list, or the one that just ended. */
    val open = MutableStateFlow<String?>(null)

    /** The trip being looked at. One of its rides may be open on top of it. */
    val openTrip = MutableStateFlow<String?>(null)

    /** The ride that just ended, until the rider has been asked for the odometer or closed it. */
    val ended = MutableStateFlow<String?>(null)

    private var onRidden: (Double) -> Unit = {}
    private var mileage: () -> Double? = { null }

    /**
     * @param mileage my bike's, in km per litre, for the fuel a ride took; null if it's not to be kept with my rides
     * @param groupNow the group this phone is in. Rides from 0.19.0, which didn't keep theirs, were with that one.
     * @param onRidden told how many metres a ride came to that nobody ended, once it has been dealt with
     */
    fun init(
        filesDir: File, groupNow: String?, myName: () -> String, server: RideServer = FirebaseRides, mileage: () -> Double? = { null },
        onRidden: (Double) -> Unit = {},
    ) {
        this.onRidden = onRidden
        this.mileage = mileage
        stop()
        scope.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        sending = mutableSetOf()
        store = RideStore(File(filesDir, "rides"))
        groups = GroupStore(File(filesDir, "groups"))
        inProgress = RideInProgress(filesDir)
        this.server = server
        this.myName = myName
        mine = emptyList()
        _rides.value = null
        val loading = CompletableDeferred<Unit>().also { loaded = it }
        scope.launch {
            val saved = withContext(disk) {
                bestEffort { importLastRide(File(filesDir, "last_ride.json"), store) }
                store.all().map { r ->
                    // "": ridden with a group this phone has since left, so nobody's to have.
                    if (r.group != null) r else r.copy(group = groupNow ?: "").also { bestEffort { store.update(it) } }
                }
            }
            mine = merge(mine, saved) // a ride may have ended while they were being read
            loading.complete(Unit)
        }
    }

    /** In a group, signed in as [uid]: show its rides, keep up with new ones, and send it what it doesn't have yet. */
    fun start(code: String, uid: String) {
        stop()
        group = code
        me = uid
        val loading = loaded
        scope.launch {
            loading.await()
            val (known, away) = withContext(disk) { groups.read(code) to (groups.codes() - code).associateWith(groups::read) }
            if (group != code || loaded !== loading) return@launch
            // Recorded before there was an id, or by 0.19.0.
            mine = mine.map { r ->
                if (r.part.saved || r.part.uid == uid) r else r.copy(part = r.part.copy(uid = uid, name = r.part.name.ifEmpty { myName() }))
            }
            parts = known.parts.associateBy { it.id }
            names = known.names
            trips = known.trips
            beforeTrips = known.beforeTrips
            others = away
            publish()
            // Updated from a version without trips: what it left out of the rides it kept has to be asked for once.
            val since = if (beforeTrips) 0 else ((parts.values.maxOfOrNull { it.changedAt } ?: 0) - OVERLAP_MS).coerceAtLeast(0)
            stopWatching = server.watch(code, since) { changed -> if (group == code) onChanged(code, changed) }
            send()
        }
    }

    fun stop() {
        stopWatching()
        stopWatching = {}
        group = null
        parts = emptyMap()
        names = emptyMap()
        trips = emptyMap()
        beforeTrips = false
        others = emptyMap()
    }

    private fun onChanged(code: String, changed: List<RidePart>) {
        if (beforeTrips && changed.isNotEmpty()) {
            beforeTrips = false
            keepKnown(code)
        }
        // Firebase also reports my own writes before the server has them: those aren't there yet.
        val news = changed.filter { it.id !in sending && it != parts[it.id] && it.changedAt >= (parts[it.id]?.changedAt ?: 0) }
        if (news.isEmpty()) return
        parts = parts + news.associateBy { it.id }
        Diag.log("past rides: ${news.size} new or changed")
        keepKnown(code)
        publish()
    }

    private fun keepKnown(code: String) {
        val known = GroupStore.Known(parts.values.toList(), names, trips, beforeTrips)
        scope.launch(disk) { bestEffort { groups.write(code, known) } }
    }

    /**
     * What everyone in this group saved, plus my own that aren't there yet. The rides I was on with another group are mine too:
     * they stay on the list, with everyone this phone knows was there, and with the days I missed of a trip I was on.
     */
    private fun publish() {
        val ours = mine.associateBy { it.part.id }
        fun ridesOf(code: String, saved: Map<String, RidePart>, names: Map<String, RideTitle>, trips: Map<String, TripTag>): List<PastRide> {
            // With no group to send it to, it isn't waiting for anything.
            val unsent = mine.filter { it.part.id !in saved && it.group.orEmpty() == code }.map { if (code.isEmpty()) it.part.copy(saved = true) else it.part }
            val known = (saved.values + unsent).map { p ->
                names[p.id]?.takeIf { it.ts >= (p.title?.ts ?: 0) }?.let { p.copy(title = it) } ?: p
            }.map { p ->
                trips[p.id]?.takeIf { it.ts >= (p.trip?.ts ?: 0) }?.let { p.copy(trip = it) } ?: p
            }.map { p ->
                // Only this phone changes my readings, so it's the one to ask.
                ours[p.id]?.let { p.copy(odoStart = it.part.odoStart, odoEnd = it.part.odoEnd) } ?: p
            }
            return GroupRides.of(known, me, myName()).map { it.copy(group = code) }
        }
        val here = group.orEmpty()
        val elsewhere = (others.keys + mine.map { it.group.orEmpty() }) - here
        _rides.value = (
            ridesOf(here, parts, names, trips) + elsewhere.flatMap { g ->
                val known = others[g] ?: GroupStore.Known()
                val theirs = ridesOf(g, known.parts.associateBy { it.id }, known.names, known.trips)
                val myTrips = theirs.filter { it.me != null }.mapNotNull { it.trip?.id }.toSet()
                theirs.filter { it.me != null || it.trip?.id in myTrips }
            }
            ).sortedByDescending { it.startedAt }
    }

    /**
     * Keeps a ride that ended now, and sends it to the group. It's on the phone before this returns: Android
     * may stop Convoy right after a ride. False for a throwaway (started and ended without going anywhere).
     */
    fun add(ride: MyRide, trails: List<RiderTrail>): Boolean {
        if (ride.part.summary.trivial) return false
        store.save(ride, trails)
        mine = merge(listOf(ride), mine)
        if (group != null && loaded.isCompleted) {
            publish()
            send()
        }
        return true
    }

    /** Sends the group what it doesn't have yet. Without signal it waits; if Convoy is closed meanwhile, the next start sends it. */
    private fun send() {
        val sending = sending
        for (r in mine) {
            val to = r.group
            if (r.part.saved || to.isNullOrEmpty() || r.part.uid.isEmpty() || !sending.add(r.part.id)) continue
            scope.launch {
                try {
                    val trail = withContext(disk) { store.trails(r.startedAt) }.firstOrNull { it.me }?.trail ?: listOf(r.part.summary.route)
                    server.save(to, r.part, PathCode.encode(trail, r.startedAt))
                    Diag.log("ride saved for the group")
                    // As it is now: it may have been renamed meanwhile, or got an odometer reading.
                    mine = mine.map {
                        if (it.startedAt != r.startedAt) it
                        else it.copy(part = it.part.copy(saved = true), odoWaiting = !it.part.sameReadings(r.part))
                    }
                    val saved = mine.first { it.startedAt == r.startedAt }
                    withContext(disk) { bestEffort { store.update(saved) } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Diag.error("couldn't save the ride for the group", e)
                } finally {
                    sending -= r.part.id
                }
                if (group != null) publish()
                sendNames()
                sendTrips(to)
                sendReadings()
            }
        }
        sendNames()
        sendTrips()
        sendReadings()
    }

    private fun RidePart.sameReadings(other: RidePart) = odoStart == other.odoStart && odoEnd == other.odoEnd

    /** Notes what my odometer said before and after one of my rides; null for what isn't known. */
    fun setOdometer(rideId: String, start: Int?, end: Int?) {
        val theirs = find(rideId)?.me?.parts ?: return
        val first = theirs.first().id
        val last = theirs.last().id
        val ids = theirs.map { it.id }
        val changed = mutableListOf<MyRide>()
        mine = mine.map { r ->
            if (r.part.id !in ids) return@map r
            val part = r.part.copy(odoStart = start.takeIf { r.part.id == first }, odoEnd = end.takeIf { r.part.id == last })
            if (part.sameReadings(r.part)) r else r.copy(part = part, odoWaiting = part.saved).also { changed += it }
        }
        if (changed.isEmpty()) return
        publish()
        scope.launch(disk) { for (r in changed) bestEffort { store.update(r) } }
        sendReadings()
    }

    private fun sendReadings() {
        val sending = sending
        for (r in mine) {
            val to = r.group
            if (!r.part.saved || !r.odoWaiting || to.isNullOrEmpty() || !sending.add("odo ${r.part.id}")) continue
            scope.launch {
                var sent = false
                try {
                    server.odometer(to, r.part.id, r.part.odoStart, r.part.odoEnd)
                    sent = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Diag.error("couldn't save the odometer reading", e)
                } finally {
                    sending -= "odo ${r.part.id}"
                }
                if (!sent) return@launch
                val now = mine.firstOrNull { it.startedAt == r.startedAt } ?: return@launch
                val saved = now.copy(odoWaiting = !now.part.sameReadings(r.part)) // changed again meanwhile
                mine = mine.map { if (it.startedAt == r.startedAt) saved else it }
                withContext(disk) { bestEffort { store.update(saved) } }
                if (saved.odoWaiting) sendReadings()
            }
        }
    }

    /** Renames a ride for everyone. A blank name goes back to Convoy's own. */
    fun rename(rideId: String, name: String) {
        val code = group ?: return
        val ride = find(rideId) ?: return
        val text = name.trim().takeIf { it != ride.autoName }.orEmpty()
        if (text.ifEmpty { ride.autoName } == ride.title) return
        // Through a part the server has, if there is one. The latest name on any of its parts counts.
        val all = ride.riders.flatMap { it.parts }
        val title = RideTitle(text, Ride.now().coerceAtLeast((all.maxOfOrNull { it.title?.ts ?: 0 } ?: 0) + 1))
        if (ride.group.orEmpty() != code) {
            renameElsewhere(ride, title)
            return
        }
        val part = all.firstOrNull { it.id in parts } ?: all.first()
        names = names + (part.id to title)
        keepKnown(code)
        publish()
        sendNames()
    }

    /** A ride with a group that isn't open: renamed here, and for them if there's signal, or else when that group is opened. */
    private fun renameElsewhere(ride: PastRide, title: RideTitle) {
        val code = ride.group.orEmpty()
        val known = others[code]
        val all = ride.riders.flatMap { it.parts }
        val theirs = all.firstOrNull { p -> known?.parts.orEmpty().any { it.id == p.id } }
        val my = mine.firstOrNull { ride.has(it.part.id) }
        val renamed = my?.takeIf { theirs == null }?.let { it.copy(part = it.part.copy(title = title)) }
        if (known != null && theirs != null) others = others + (code to known.copy(names = known.names + (theirs.id to title)))
        if (renamed != null) mine = mine.map { if (it.startedAt == renamed.startedAt) renamed else it }
        publish()
        val now = others[code]
        val by = me
        scope.launch {
            withContext(disk) {
                bestEffort { if (renamed != null) store.update(renamed) }
                bestEffort { if (theirs != null && now != null) groups.write(code, now) }
            }
            val part = theirs ?: my?.part?.takeIf { it.saved } ?: return@launch
            if (code.isEmpty()) return@launch
            try {
                server.rename(code, part.id, if (theirs != null) by ?: return@launch else part.uid, title.text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.error("couldn't rename the ride", e)
                return@launch
            }
            // They have it, so it mustn't be sent again: somebody may have found a better name by then.
            val then = others[code]?.takeIf { it.names[part.id] == title } ?: return@launch
            val told = then.copy(parts = then.parts.map { if (it.id == part.id) it.copy(title = title) else it }, names = then.names - part.id)
            others = others + (code to told)
            withContext(disk) { bestEffort { groups.write(code, told) } }
        }
    }

    private fun sendNames() {
        val code = group ?: return
        val by = me ?: return
        val sending = sending
        for ((id, title) in names) {
            val there = id in parts || mine.any { it.part.id == id && it.part.saved }
            if (!there || !sending.add("name $id")) continue
            scope.launch {
                var sent = false
                try {
                    server.rename(code, id, by, title.text)
                    sent = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Diag.error("couldn't rename the ride", e)
                } finally {
                    sending -= "name $id"
                }
                if (!sent || group != code) return@launch
                // Until the server's version comes back round, what I called it is on the part itself.
                parts[id]?.let { p -> if ((p.title?.ts ?: 0) < title.ts) parts = parts + (id to p.copy(title = title)) }
                if (names[id] == title) names = names - id else sendNames() // renamed again meanwhile
                keepKnown(code)
                publish()
            }
        }
    }

    /**
     * Makes trip [id] (null: a new one) out of these rides, for everyone: the ones that aren't among them any more are taken out of
     * it, so none at all splits it up. Returns its id. The rides themselves don't change.
     */
    fun saveTrip(id: String?, rideIds: List<String>, name: String): String {
        val all = _rides.value.orEmpty()
        val was = all.filter { id != null && it.trip?.id == id }
        val into = all.filter { r -> rideIds.any(r::has) }
        val trip = id ?: "${Ride.now()}_${me.orEmpty()}"
        val ts = Ride.now().coerceAtLeast(((was + into).maxOfOrNull { it.trip?.ts ?: 0 } ?: 0) + 1)
        val tag = TripTag(trip, name.trim(), was.firstNotNullOfOrNull { it.trip?.by } ?: myName(), ts)
        val tags = into.filter { r -> r.trip?.let { it.id == trip && it.name == tag.name } != true }.map { it to tag } +
            was.filter { r -> r !in into }.map { it to TripTag("", "", "", ts) }
        // On every part of a ride: a friend's older Convoy takes it off the one it renames.
        for ((code, rides) in tags.groupBy { (ride, _) -> ride.group.orEmpty() }) {
            val theirs = rides.flatMap { (ride, t) -> ride.riders.flatMap { it.parts }.map { it.id to t } }.toMap()
            if (code == group) {
                trips = trips + theirs
                keepKnown(code)
            } else {
                others = others + (code to (others[code] ?: GroupStore.Known()).let { it.copy(trips = it.trips + theirs) })
                keepOther(code)
            }
        }
        publish()
        tags.map { it.first.group.orEmpty() }.distinct().forEach(::sendTrips)
        return trip
    }

    private fun keepOther(code: String) {
        val known = others[code] ?: return
        scope.launch(disk) { bestEffort { groups.write(code, known) } }
    }

    /** Tells a group which trips its rides are in, all at once. Without signal it waits, or until that group is opened again. */
    private fun sendTrips(code: String? = group) {
        val by = me ?: return
        if (code.isNullOrEmpty()) return // nobody to tell
        val sending = sending
        val known = if (code == group) parts else others[code]?.parts.orEmpty().associateBy { it.id }
        val all = if (code == group) trips else others[code]?.trips.orEmpty()
        val there = all.filterKeys { id -> id in known || mine.any { it.part.id == id && it.part.saved } }
        if (there.isEmpty() || !sending.add("trips $code")) return
        // Also a name that's still on its way there: it gets there first.
        val waiting = if (code == group) names else others[code]?.names.orEmpty()
        val named = there.keys.filter { id -> known[id]?.title != null || id in waiting || mine.any { it.part.id == id && it.part.title != null } }.toSet()
        scope.launch {
            var sent = false
            try {
                server.trips(code, by, there, named)
                sent = true
                Diag.log("past rides: ${there.size} parts told their trip")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.error("couldn't save the trip", e)
            } finally {
                sending -= "trips $code"
            }
            if (!sent) return@launch
            fun told(p: RidePart) = there[p.id]?.takeIf { it.ts > (p.trip?.ts ?: 0) }?.let { p.copy(trip = it) } ?: p
            if (code == group) {
                parts = parts.mapValues { (_, p) -> told(p) }
                trips = trips.filter { (id, t) -> there[id] != t } // changed again meanwhile
                keepKnown(code)
            } else others[code]?.let { k ->
                others = others + (code to k.copy(parts = k.parts.map(::told), trips = k.trips.filter { (id, t) -> there[id] != t }))
                keepOther(code)
            }
            if (group != null) publish()
            if ((if (code == group) trips else others[code]?.trips.orEmpty()).any { it.key in there }) sendTrips(code)
        }
    }

    private fun find(rideId: String): PastRide? = _rides.value?.firstOrNull { it.has(rideId) }

    /** Everyone's trail on a ride: what this phone has straight away, then again with the rest from the server. */
    fun trails(rideId: String, color: (uid: String) -> String): Flow<RideTrails> = flow {
        val ride = find(rideId) ?: return@flow
        val code = ride.group.orEmpty().ifEmpty { null }
        val saved = if (code == group) parts.keys else others[code]?.parts.orEmpty().map { it.id }.toSet()
        val recorded = mine.filter { m -> ride.has(m.part.id) }.map { it.startedAt }
            .flatMap { at -> withContext(disk) { store.trails(at) }.map { at to it } }
        val full = mutableMapOf<String, Trail>()
        for (p in ride.riders.flatMap { it.parts }) {
            val own = recorded.firstOrNull { (at, t) -> t.me && at == p.summary.startedAt && ride.me?.uid == p.uid }?.second?.trail
            val kept = own ?: code?.let { c -> withContext(disk) { runCatching { groups.trail(c, p.id)?.let { PathCode.decode(it, p.summary.startedAt) } }.getOrNull() } }
            if (kept != null) full[p.id] = kept
        }
        val missing = ride.riders.flatMap { it.parts }.filter { it.id !in full && it.id in saved }
        emit(RideTrails(drawn(ride, full, recorded.map { it.second }, color), complete = missing.isEmpty() || code == null))
        if (missing.isEmpty() || code == null) return@flow
        for (p in missing) {
            try {
                val path = withTimeout(TRAIL_TIMEOUT_MS) { server.trail(code, p.id) } ?: continue
                full[p.id] = withContext(Dispatchers.Default) { PathCode.decode(path, p.summary.startedAt) }
                withContext(disk) { bestEffort { groups.keepTrail(code, p.id, path) } }
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e // the page was closed
                Diag.log("past rides: no trail (${e.javaClass.simpleName})")
                break // no signal: the others won't come either
            }
        }
        emit(RideTrails(drawn(ride, full, recorded.map { it.second }, color), complete = true))
    }

    private fun drawn(ride: PastRide, full: Map<String, Trail>, recorded: List<RiderTrail>, color: (String) -> String): List<RiderTrail> {
        val seen = recorded.filter { !it.me }.groupBy { it.uid }
            .mapValues { (_, t) -> t.first().copy(trail = t.flatMap { it.trail }) }
        val saved = ride.riders.mapNotNull { r ->
            val known = r.parts.mapNotNull { full[it.id] }
            // Their own, or what this phone saw of them, or else just the outline.
            val (trail, source) = when {
                known.size == r.parts.size -> known.flatten() to TrailSource.OWN
                seen[r.uid] != null -> seen.getValue(r.uid).trail to TrailSource.ROUGH
                else -> r.parts.map { it.summary.route } to TrailSource.ROUGH
            }
            val lines = trail.filter { it.size >= 2 }
            val was = if (r.me) recorded.firstOrNull { it.me }?.color else seen[r.uid]?.color
            if (lines.isEmpty()) null else RiderTrail(r.uid, r.name, was ?: color(r.uid), r.me, lines, source)
        }
        return (saved + seen.values.filter { s -> s.trail.any { it.size >= 2 } && ride.riders.none { it.uid == s.uid } }).inOrder()
    }

    /**
     * A ride nobody ended (the phone died, or Convoy was killed for good) is a past ride too, up to
     * where it got. Called when no ride is running.
     */
    fun keepUnfinished(color: (String) -> String, force: Boolean = false) {
        bestEffort {
            val r = inProgress.recorder() ?: return
            if (!force && System.currentTimeMillis() - r.lastAt < SAME_RIDE_MS) return
            val log = inProgress.log(r.startedAt).apply { if (group == null) group = PastRides.group }
            val (ride, trails) = finish(r, log, r.lastAt, halts = 0, places = emptyList(), color)
            if (add(ride, trails)) Diag.log("kept a ride that was never ended")
            inProgress.clear()
            onRidden(r.distanceM)
            Usage.ridden(r.lastAt - r.startedAt, r.distanceM)
        }
    }

    private fun merge(a: List<MyRide>, b: List<MyRide>) = (a + b).distinctBy { it.startedAt }.sortedByDescending { it.startedAt }

    /** Puts a ride together from what was recorded. */
    fun finish(
        r: RideRecorder, log: RideLog, endedAt: Long, halts: Int, places: List<Place>, color: (String) -> String,
    ): Pair<MyRide, List<RiderTrail>> {
        val name = myName()
        val s = r.summary(endedAt, halts, log.friends())
        val trails = log.trails(color).map { if (it.me) it.copy(name = name) else it }
        // The place needs the route as it was; the list and the card only its shape.
        val part = RidePart(
            me.orEmpty(), name, s.copy(route = Trails.shape(s.route)), RideNames.place(s.route, places), saved = false, odoStart = r.odoStart,
            kmPerLitre = mileage()?.takeIf { it in FuelUsed.MILEAGES },
        )
        return MyRide(part, log.group ?: group) to trails
    }

    /** Up to 0.18.0 only the last ride was kept, with just your own route. A throwaway isn't worth bringing along. */
    internal fun importLastRide(file: File, store: RideStore) {
        if (!file.exists()) return
        val s = RideSummary.fromJson(file.readText())
        if (s != null && !s.trivial) {
            store.save(MyRide(RidePart("", "", s.copy(route = Trails.shape(s.route)), saved = false), group = null), emptyList())
        }
        file.delete()
    }
}
