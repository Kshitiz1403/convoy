package app.convoy

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/** What a ride came to, on this phone: shown when it ends, and shareable as an image. */
data class RideSummary(
    val startedAt: Long,
    val endedAt: Long,
    val distanceM: Double,
    val movingMs: Long,
    val stoppedMs: Long,
    val topSpeedMs: Double,
    /** The route, thinned out to a point every 100 m or so: for drawing its shape. */
    val route: List<TrailPoint>,
    /** Halt calls during the ride (anyone's, not cancelled). */
    val halts: Int = 0,
    /** Friends who rode at the same time. */
    val with: List<String> = emptyList(),
) {
    /** Average while moving, so a long breakfast doesn't drag it down. */
    val averageSpeedMs: Double get() = if (movingMs > 0) distanceM / (movingMs / 1000.0) else 0.0

    /** A throwaway: started and ended without going anywhere (however long that took). Not kept, or shown. */
    val trivial: Boolean get() = distanceM < MIN_DISTANCE_M

    companion object {
        const val MIN_DISTANCE_M = 500.0

        /** As versions up to 0.19.0 kept it. */
        fun fromJson(json: String?): RideSummary? = runCatching {
            val o = JSONObject(json ?: return null)
            RideSummary(
                startedAt = o.getLong("startedAt"), endedAt = o.getLong("endedAt"),
                distanceM = o.getDouble("distanceM"), movingMs = o.getLong("movingMs"), stoppedMs = o.getLong("stoppedMs"),
                topSpeedMs = o.getDouble("topSpeedMs"), route = routeFrom(o.optJSONArray("route")),
                halts = o.optInt("halts"),
                with = o.optJSONArray("with")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
            )
        }.getOrNull()
    }
}

internal fun routeJson(route: List<TrailPoint>) = JSONArray().apply {
    route.forEach { put(JSONArray().put(it.lat).put(it.lng).put(it.ts)) }
}

internal fun routeFrom(a: JSONArray?): List<TrailPoint> =
    if (a == null) emptyList() else (0 until a.length()).map { i -> a.getJSONArray(i).let { TrailPoint(it.getDouble(0), it.getDouble(1), it.getLong(2)) } }

private const val MAX_ACCURACY_M = 30f
private const val MOVING_MS = 2.0              // 7 km/h
private const val JITTER_M = 25.0              // at walking pace, steps shorter than this are GPS wobble
private const val MAX_SPEED_MS = 300 / 3.6     // faster is a GPS glitch
private const val MAX_INTERVAL_MS = 30_000L    // longer between fixes: count it as stopped
private const val ROUTE_STEP_M = 100.0

/**
 * Adds up a ride from this phone's GPS fixes. Pure logic, unit-tested; the ride service feeds it.
 *
 * GPS is noisy, so:
 * - Poor fixes (accuracy worse than 30 m) are skipped.
 * - Standing still, the position wanders by metres: small steps at walking pace don't count as distance.
 * - A single speed spike isn't a top speed: it must hold over two fixes in a row.
 * - A long gap between fixes (GPS off, phone asleep) counts as stopped, not riding.
 */
class RideRecorder(val startedAt: Long) {
    var distanceM = 0.0
        private set
    /** What the odometer said at the start, if the rider noted it. */
    var odoStart: Int? = null
    private var movingMs = 0L
    private var topSpeedMs = 0.0
    /** When the latest fix came. */
    var lastAt = startedAt
        private set
    private var last: TrailPoint? = null
    private var lastSpeed = 0.0
    private val route = mutableListOf<TrailPoint>()
    /** Where they've been since when, until they're well away from it: staying long enough is a break. */
    private var spot: TrailPoint? = null
    private var spotUntil = startedAt
    /** When they set off, at the start or after the latest break. */
    private var setOffAt = startedAt

    /**
     * How long they've been on the road without a break. Null while they're having one. Waiting at a light or filling
     * up is too short to count as one.
     */
    fun onTheRoadMs(now: Long): Long? {
        val here = spot ?: return 0
        return if (spotUntil - here.ts >= BREAK_MS) null else (now - setOffAt).coerceAtLeast(0)
    }

    /**
     * Keeps track of breaks. Poor fixes help here: indoors at lunch there are no others. No fixes at all and then
     * somewhere else (a tunnel) isn't a break.
     */
    private fun trackBreak(lat: Double, lng: Double, speedMs: Double, accuracyM: Float, at: Long) {
        if (at < spotUntil) return
        val here = spot
        if (here != null && speedMs >= RIDING_MS && accuracyM <= MAX_ACCURACY_M && at - here.ts < MIN_STAY_MS) {
            // Still riding: the spot goes along, so that it ends up right where they stop.
            spot = TrailPoint(lat, lng, at)
            spotUntil = at
            return
        }
        val away = if (here == null) 0.0 else Geo.distanceM(here.lat, here.lng, lat, lng)
        if (here != null && away <= SPOT_M + accuracyM) {
            spotUntil = at
            return
        }
        if (accuracyM > MAX_ACCURACY_M || away / ((at - spotUntil).coerceAtLeast(1) / 1000.0) > MAX_SPEED_MS) return
        if (here != null && spotUntil - here.ts >= BREAK_MS) setOffAt = at
        spot = TrailPoint(lat, lng, at)
        spotUntil = at
    }

    fun onFix(lat: Double, lng: Double, speedMs: Double?, accuracyM: Float?, at: Long) {
        if (at <= lastAt && last != null) return
        trackBreak(lat, lng, speedMs ?: 0.0, accuracyM ?: 0f, at)
        if (accuracyM != null && accuracyM > MAX_ACCURACY_M) return
        val prev = last
        val step = prev?.let { Geo.distanceM(it.lat, it.lng, lat, lng) } ?: 0.0
        val dt = at - (prev?.ts ?: at)
        val speed = speedMs ?: if (dt > 0) step / (dt / 1000.0) else 0.0
        if (speed > MAX_SPEED_MS) return

        if (prev != null && dt in 1..MAX_INTERVAL_MS && speed >= MOVING_MS) movingMs += dt
        val wobble = speed < MOVING_MS && step < JITTER_M
        if (prev != null && !wobble && step / (dt.coerceAtLeast(1) / 1000.0) <= MAX_SPEED_MS) distanceM += step
        topSpeedMs = max(topSpeedMs, min(speed, lastSpeed))
        lastSpeed = speed

        if (prev == null || !wobble) last = TrailPoint(lat, lng, at)
        lastAt = at
        val kept = route.lastOrNull()
        if (kept == null || Geo.distanceM(kept.lat, kept.lng, lat, lng) >= ROUTE_STEP_M) route += TrailPoint(lat, lng, at)
    }

    fun summary(endedAt: Long, halts: Int = 0, with: List<String> = emptyList()): RideSummary {
        val total = (endedAt - startedAt).coerceAtLeast(0)
        val moving = movingMs.coerceAtMost(total)
        val last = last
        val path = if (last != null && route.lastOrNull() != last) route + last else route.toList()
        return RideSummary(startedAt, startedAt + total, distanceM, moving, total - moving, topSpeedMs, path, halts, with)
    }

    /** The ride so far, kept on the phone so it survives Android restarting Convoy mid-ride. */
    fun toJson(): String = JSONObject()
        .put("startedAt", startedAt).put("distanceM", distanceM).put("movingMs", movingMs).put("topSpeedMs", topSpeedMs)
        .put("lastAt", lastAt).put("lastSpeed", lastSpeed).put("route", routeJson(route))
        .put("setOffAt", setOffAt).put("spotUntil", spotUntil)
        .apply { last?.let { put("last", routeJson(listOf(it))) } }
        .apply { spot?.let { put("spot", routeJson(listOf(it))) } }
        .apply { odoStart?.let { put("odoStart", it) } }
        .toString()

    companion object {
        /** Staying this long in one place is a break. */
        const val BREAK_MS = 10 * 60_000L
        /** One place: room to walk around at a stop. */
        private const val SPOT_M = 150.0
        private const val RIDING_MS = 5.0
        /** Having stayed this long, a burst of speed (a GPS glitch, moving the bike) doesn't end the stay. */
        private const val MIN_STAY_MS = 2 * 60_000L

        fun fromJson(json: String?): RideRecorder? = runCatching {
            val o = JSONObject(json ?: return null)
            RideRecorder(o.getLong("startedAt")).apply {
                distanceM = o.getDouble("distanceM")
                movingMs = o.getLong("movingMs")
                topSpeedMs = o.getDouble("topSpeedMs")
                lastAt = o.getLong("lastAt")
                lastSpeed = o.getDouble("lastSpeed")
                route += routeFrom(o.getJSONArray("route"))
                last = routeFrom(o.optJSONArray("last")).firstOrNull()
                setOffAt = o.optLong("setOffAt", startedAt)
                spotUntil = o.optLong("spotUntil", startedAt)
                spot = routeFrom(o.optJSONArray("spot")).firstOrNull()
                odoStart = if (o.has("odoStart")) o.getInt("odoStart") else null
            }
        }.getOrNull()
    }
}

