package app.convoy

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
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

    /** Too short to be worth a summary: a test start and stop, or riding round the block. */
    val trivial: Boolean get() = distanceM < MIN_DISTANCE_M && endedAt - startedAt < MIN_DURATION_MS

    fun toJson(): String = JSONObject()
        .put("startedAt", startedAt).put("endedAt", endedAt).put("distanceM", distanceM)
        .put("movingMs", movingMs).put("stoppedMs", stoppedMs).put("topSpeedMs", topSpeedMs)
        .put("route", routeJson(route)).put("halts", halts).put("with", JSONArray(with))
        .toString()

    companion object {
        const val MIN_DISTANCE_M = 500.0
        const val MIN_DURATION_MS = 5 * 60_000L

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
    private var distanceM = 0.0
    private var movingMs = 0L
    private var topSpeedMs = 0.0
    private var lastAt = startedAt
    private var last: TrailPoint? = null
    private var lastSpeed = 0.0
    private val route = mutableListOf<TrailPoint>()

    fun onFix(lat: Double, lng: Double, speedMs: Double?, accuracyM: Float?, at: Long) {
        if (at <= lastAt && last != null) return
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
        return RideSummary(startedAt, endedAt, distanceM, moving, total - moving, topSpeedMs, path, halts, with)
    }

    /** The ride so far, kept on the phone so it survives Android restarting Convoy mid-ride. */
    fun toJson(): String = JSONObject()
        .put("startedAt", startedAt).put("distanceM", distanceM).put("movingMs", movingMs).put("topSpeedMs", topSpeedMs)
        .put("lastAt", lastAt).put("lastSpeed", lastSpeed).put("route", routeJson(route))
        .apply { last?.let { put("last", routeJson(listOf(it))) } }
        .toString()

    companion object {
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
            }
        }.getOrNull()
    }
}

/** The last ride's summary, and the ride in progress, in Convoy's private files (nothing leaves the phone). */
object RideFiles {
    private fun last(ctx: Context) = File(ctx.filesDir, "last_ride.json")
    private fun current(ctx: Context) = File(ctx.filesDir, "ride_in_progress.json")

    fun saveLast(ctx: Context, s: RideSummary) = last(ctx).writeText(s.toJson())
    fun lastRide(ctx: Context): RideSummary? = last(ctx).takeIf { it.exists() }?.let { RideSummary.fromJson(it.readText()) }

    fun saveInProgress(ctx: Context, r: RideRecorder) = current(ctx).writeText(r.toJson())
    fun inProgress(ctx: Context): RideRecorder? = current(ctx).takeIf { it.exists() }?.let { RideRecorder.fromJson(it.readText()) }
    fun clearInProgress(ctx: Context) { current(ctx).delete() }
}
