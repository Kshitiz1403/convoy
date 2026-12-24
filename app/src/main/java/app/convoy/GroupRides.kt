package app.convoy

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToLong

/*
 * The group's past rides, as pure logic (unit-tested). Each phone saves its own rider's part of a ride
 * to the server when they end it. Phones don't have to agree on anything for that, so it works for
 * someone who started late, ended early, or had no signal at either end. Which parts make up one ride
 * is worked out here, the same way on every phone.
 */

/** One rider's part in a ride: what their phone saves for the group. Their full trail is kept next to it. */
data class RidePart(
    val uid: String,
    val name: String,
    /** Its route is only the shape. */
    val summary: RideSummary,
    /** The place the group set that they got to, if any. */
    val place: String? = null,
    /** What someone in the group called the ride. */
    val title: RideTitle? = null,
    /** Which trip someone in the group put the ride in. */
    val trip: TripTag? = null,
    /** When the server last had something new for it (server clock); 0 if it has never been there. */
    val changedAt: Long = 0,
    /** False while it's only on this phone, waiting for signal. */
    val saved: Boolean = true,
    /** What their bike's odometer said before and after, in km, if they noted it. */
    val odoStart: Int? = null,
    val odoEnd: Int? = null,
    /** Their bike's mileage as Convoy knew it when the ride ended: a better number later doesn't change old rides. */
    val kmPerLitre: Double? = null,
) {
    val id: String get() = id(summary.startedAt, uid)

    /** When they last moved: whoever forgets to end a ride isn't on the next one too. */
    val until: Long get() = summary.route.lastOrNull()?.ts ?: summary.endedAt

    /** As kept in the database, except [title] and [trip], which anyone in the group may set. */
    fun fields(): Map<String, Any> = buildMap {
        put("uid", uid)
        put("name", name)
        put("startedAt", summary.startedAt)
        put("endedAt", summary.endedAt)
        put("distanceM", summary.distanceM.roundToLong())
        put("movingMs", summary.movingMs)
        put("stoppedMs", summary.stoppedMs)
        put("topSpeedMs", (summary.topSpeedMs * 10).roundToLong() / 10.0)
        put("halts", summary.halts)
        if (summary.with.isNotEmpty()) put("with", summary.with)
        place?.let { put("place", it) }
        odoStart?.let { put("odoStart", it) }
        odoEnd?.let { put("odoEnd", it) }
        kmPerLitre?.let { put("kmPerLitre", (it * 10).roundToLong() / 10.0) }
        put("shape", PathCode.encode(listOf(summary.route), summary.startedAt))
    }

    companion object {
        fun id(startedAt: Long, uid: String) = "${startedAt}_$uid"

        /** Null for one this version can't read: it shouldn't hide the others. */
        fun from(fields: Map<*, *>): RidePart? = runCatching {
            fun number(key: String) = fields[key] as? Number
            val startedAt = number("startedAt")!!.toLong()
            RidePart(
                uid = fields["uid"] as String,
                name = fields["name"] as String,
                summary = RideSummary(
                    startedAt, number("endedAt")!!.toLong(), number("distanceM")!!.toDouble(),
                    movingMs = number("movingMs")?.toLong() ?: 0, stoppedMs = number("stoppedMs")?.toLong() ?: 0,
                    topSpeedMs = number("topSpeedMs")?.toDouble() ?: 0.0,
                    route = PathCode.decode(fields["shape"] as String, startedAt).flatten(),
                    halts = number("halts")?.toInt() ?: 0,
                    with = (fields["with"] as? List<*>)?.filterIsInstance<String>().orEmpty(),
                ),
                place = (fields["place"] as? String)?.ifBlank { null },
                // From 0: there's no name, only a trip.
                title = (fields["title"] as? Map<*, *>)?.let { RideTitle(it["text"] as String, (it["ts"] as Number).toLong()) }?.takeIf { it.ts > 0 },
                trip = ((fields["title"] as? Map<*, *>)?.get("trip") as? Map<*, *>)?.let {
                    TripTag(it["id"] as String, it["name"] as String, it["by"] as? String ?: "", (it["ts"] as Number).toLong())
                },
                changedAt = number("changedAt")?.toLong() ?: 0,
                odoStart = number("odoStart")?.toInt(),
                odoEnd = number("odoEnd")?.toInt(),
                kmPerLitre = number("kmPerLitre")?.toDouble()?.takeIf { it in FuelUsed.MILEAGES },
            )
        }.getOrNull()
    }
}

/** A name someone gave a ride. Blank: back to Convoy's own name. The latest one counts. */
data class RideTitle(val text: String, val ts: Long)

/** One rider on a past ride; more than one of their parts if they ended theirs and started again on the way. */
data class RideRider(
    val uid: String, val name: String, val me: Boolean, val summary: RideSummary, val place: String?, val parts: List<RidePart>,
) {
    val odoStart: Int? get() = parts.firstNotNullOfOrNull { it.odoStart }
    val odoEnd: Int? get() = parts.asReversed().firstNotNullOfOrNull { it.odoEnd }
    val fuel: FuelUsed? get() = FuelUsed.of(this)
}

/** A past ride, put together from everyone's parts. */
data class PastRide(
    /** Me first, then by name. */
    val riders: List<RideRider>,
    val myName: String = "",
    /** The group it was with; empty if this phone doesn't know. */
    val group: String? = null,
    /** Where it began and ended, if that has been looked up: only for rides in a trip. */
    val towns: Pair<String?, String?>? = null,
) {
    private val parts get() = riders.flatMap { it.parts }

    val startedAt: Long get() = riders.minOf { it.summary.startedAt }
    val me: RideRider? get() = riders.firstOrNull { it.me }

    /** Whose numbers stand for the ride: mine, or if I wasn't there, whoever rode the furthest. */
    val shown: RideRider get() = me ?: riders.maxBy { it.summary.distanceM }

    val id: String get() = parts.minBy { it.summary.startedAt }.id

    /** A ride gets another id when someone who started earlier is added to it, so look it up by any of its parts. */
    fun has(partId: String) = parts.any { it.id == partId }

    val title: String
        get() = parts.mapNotNull { it.title }.maxByOrNull { it.ts }?.text?.ifBlank { null } ?: autoName

    /** Convoy's own name for it: where it went, or when it was. */
    val autoName: String
        get() {
            val (from, to) = towns ?: (null to null)
            if (from != null && to != null && from != to) return "$from to $to"
            return shown.place ?: riders.firstNotNullOfOrNull { it.place } ?: to ?: RideNames.day(startedAt)
        }

    /** The trip it's in, if any. Someone's latest word on it counts. */
    val trip: TripTag? get() = parts.mapNotNull { it.trip }.maxByOrNull { it.ts }?.takeIf { it.id.isNotEmpty() }

    /** Everyone who was there, also those whose own phone hasn't saved theirs. */
    private val everyone get() = (riders.map { it.name } + shown.summary.with).distinctBy { it.lowercase() }

    val others: List<String>
        get() = everyone.filter { !it.equals(me?.name ?: myName, ignoreCase = true) }.sorted()

    /** I was on it, even if my phone never saved my part. */
    val withMe: Boolean get() = me != null || everyone.any { it.equals(myName, ignoreCase = true) }

    val halts: Int get() = me?.summary?.halts ?: riders.maxOf { it.summary.halts }

    /** My part is still only on this phone. */
    val waiting: Boolean get() = me?.parts.orEmpty().any { !it.saved }
}

object GroupRides {
    /** Riders this close at some point, on at the same time, were on one ride. Otherwise they were just out on the same day. */
    private const val TOGETHER_M = 10_000.0

    /**
     * The rides these parts make up, newest first. [me] is my id. After a reinstall I have a new one, so on
     * rides without it, whoever has my name is me.
     */
    fun of(parts: List<RidePart>, me: String?, myName: String): List<PastRide> {
        val sorted = parts.sortedBy { it.summary.startedAt }
        val ride = IntArray(sorted.size) { it }
        fun root(i: Int): Int = if (ride[i] == i) i else root(ride[i]).also { ride[i] = it }
        for (i in sorted.indices) for (j in i - 1 downTo 0) {
            if (root(i) != root(j) && together(sorted[j], sorted[i])) ride[root(i)] = root(j)
        }
        return sorted.indices.groupBy(::root).values
            .map { group -> ride(group.map { sorted[it] }, me, myName) }
            .sortedByDescending { it.startedAt }
    }

    private fun together(a: RidePart, b: RidePart): Boolean {
        if (a.summary.startedAt > b.until || b.summary.startedAt > a.until) return false
        val one = a.summary.route
        val other = b.summary.route
        if (one.isEmpty() || other.isEmpty()) return true
        return one.any { p ->
            // A degree of latitude is 111 km everywhere: rules most points out without the full sum.
            other.any { q -> abs(p.lat - q.lat) < 0.1 && Geo.distanceM(p.lat, p.lng, q.lat, q.lng) <= TOGETHER_M }
        }
    }

    private fun ride(parts: List<RidePart>, me: String?, myName: String): PastRide {
        val byRider = parts.groupBy { it.uid }
        val mine = if (me in byRider) me
        else byRider.entries.firstOrNull { (_, p) -> myName.isNotBlank() && p.last().name.equals(myName, ignoreCase = true) }?.key
        return PastRide(
            byRider.map { (uid, theirs) ->
                RideRider(uid, theirs.last().name, uid == mine, addUp(theirs), theirs.lastOrNull { it.place != null }?.place, theirs)
            }.sortedWith(compareBy({ !it.me }, { it.name.lowercase() })),
            myName,
        )
    }

    /** One rider's parts as one: the time between them counts as stopped. */
    private fun addUp(parts: List<RidePart>): RideSummary {
        val all = parts.map { it.summary }
        if (all.size == 1) return all.single()
        val start = all.minOf { it.startedAt }
        val end = all.maxOf { it.endedAt }
        val moving = all.sumOf { it.movingMs }
        return RideSummary(
            start, end, all.sumOf { it.distanceM }, moving, (end - start - moving).coerceAtLeast(0), all.maxOf { it.topSpeedMs },
            all.flatMap { it.route }, all.maxOf { it.halts }, all.flatMap { it.with }.distinct().sorted(),
        )
    }
}

/** What to call a ride until someone renames it. */
object RideNames {
    private const val REACHED_M = 1_000.0

    /** The last place the group set that this ride got to: "Lonavala". On a round trip, rather one on the way than "Home". */
    fun place(route: List<TrailPoint>, places: List<Place>): String? {
        fun near(p: Place, at: TrailPoint) = Geo.distanceM(at.lat, at.lng, p.lat, p.lng) <= REACHED_M
        val reached = places.filter { p -> p.label != DROPPED_PIN && p.label.isNotBlank() && route.any { near(p, it) } }
        val named = reached.lastOrNull { !near(it, route.first()) } ?: reached.lastOrNull()
        return named?.label?.substringBefore(",")?.trim()
    }

    /** "Sunday morning ride" */
    fun day(at: Long, zone: TimeZone = TimeZone.getDefault()): String {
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
 * A trail as a short piece of text: about 10 characters a point instead of 35. Google's polyline format
 * with the time added: each point is the difference from the one before, in 1/100,000 degrees (about a
 * metre) and seconds. A space starts a new stretch.
 */
object PathCode {
    fun encode(trail: Trail, startedAt: Long): String = trail.joinToString(" ") { stretch ->
        buildString {
            var lat = 0L
            var lng = 0L
            var at = 0L
            for (p in stretch) {
                val pLat = (p.lat * 1e5).roundToLong()
                val pLng = (p.lng * 1e5).roundToLong()
                val pAt = (p.ts - startedAt) / 1000
                put(pLat - lat)
                put(pLng - lng)
                put(pAt - at)
                lat = pLat
                lng = pLng
                at = pAt
            }
        }
    }

    /** Throws if it isn't one. */
    fun decode(text: String, startedAt: Long): Trail = text.split(' ').filter { it.isNotEmpty() }.map { stretch ->
        val numbers = numbers(stretch)
        require(numbers.size % 3 == 0) { "cut short" }
        var lat = 0L
        var lng = 0L
        var at = 0L
        numbers.chunked(3).map { (dLat, dLng, dAt) ->
            lat += dLat
            lng += dLng
            at += dAt
            TrailPoint(lat / 1e5, lng / 1e5, startedAt + at * 1000)
        }
    }

    /** Five bits a character, smallest first; the sign goes in the lowest bit. */
    private fun StringBuilder.put(value: Long) {
        var v = if (value < 0) (value shl 1).inv() else value shl 1
        while (v >= 0x20) {
            append(((v and 0x1f) or 0x20).toInt().plus(63).toChar())
            v = v shr 5
        }
        append(v.toInt().plus(63).toChar())
    }

    private fun numbers(text: String): List<Long> = buildList {
        var value = 0L
        var shift = 0
        for (c in text) {
            val bits = c.code - 63
            require(bits in 0..63 && shift < 60) { "not a trail" }
            value = value or ((bits and 0x1f).toLong() shl shift)
            shift += 5
            if (bits < 0x20) {
                add(if (value and 1L == 1L) (value shr 1).inv() else value shr 1)
                value = 0
                shift = 0
            }
        }
        require(shift == 0) { "cut short" }
    }
}
