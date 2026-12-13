package app.convoy

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max

/** One point of a rider's path. */
data class TrailPoint(val lat: Double, val lng: Double, val ts: Long)

/** A rider's recent path: one or more segments (a dead zone splits it, rather than drawing a straight line across). */
typealias Trail = List<List<TrailPoint>>

/**
 * Builds each rider's recent path from the positions this phone receives. Pure logic, unit-tested.
 *
 * Nothing extra goes to the database: every phone already gets everyone's position every few seconds
 * while they ride, so each phone draws the trails itself (riders on older versions included). The
 * catch is that a trail starts when this phone started receiving, and ends when Convoy is closed.
 */
class TrailRecorder(
    /** Closer than this to the last point is GPS wobble, or standing still. */
    private val minStepM: Double = 20.0,
    /** No position for this long, and far away when one comes: a new segment rather than a straight line. */
    private val gapMs: Long = 2 * 60_000L,
    private val gapM: Double = 1_000.0,
    /** Faster than this (250 km/h) between two points is a GPS jump, not riding: no line across it either. */
    private val maxSpeedMs: Double = 250 / 3.6,
    /** How much of each path to keep. */
    private val keepMs: Long = 3 * 60 * 60_000L,
) {
    private val trails = mutableMapOf<String, MutableList<MutableList<TrailPoint>>>()

    /** A rider's position update. The same update arriving twice, or a backward one, is ignored. True if it was added. */
    fun add(uid: String, lat: Double, lng: Double, ts: Long): Boolean {
        val segments = trails.getOrPut(uid) { mutableListOf() }
        val last = segments.lastOrNull()?.lastOrNull()
        if (last != null) {
            if (ts <= last.ts) return false
            val step = Geo.distanceM(last.lat, last.lng, lat, lng)
            if (step < minStepM) return false
            val jumped = step / ((ts - last.ts) / 1000.0) > maxSpeedMs
            if ((ts - last.ts > gapMs && step > gapM) || jumped) segments += mutableListOf<TrailPoint>()
        }
        if (segments.isEmpty()) segments += mutableListOf<TrailPoint>()
        segments.last() += TrailPoint(lat, lng, ts)
        if (keepMs != Long.MAX_VALUE) trim(segments, ts)
        return true
    }

    /** Everyone's trails, as they stand. */
    fun trails(): Map<String, Trail> = trails.mapValues { (_, segments) -> segments.map { it.toList() } }

    fun clear() = trails.clear()

    private fun trim(segments: MutableList<MutableList<TrailPoint>>, now: Long) {
        for (s in segments) s.removeAll { now - it.ts > keepMs }
        segments.removeAll { it.isEmpty() }
    }
}

/** Making paths smaller to keep, without changing how they look. Pure logic, unit-tested. */
object Trails {
    /** Just the shape of a route, for a card or a thumbnail: finer than you could see in a drawing of it. */
    fun shape(route: List<TrailPoint>): List<TrailPoint> {
        if (route.size < 3) return route
        val across = Geo.distanceM(route.minOf { it.lat }, route.minOf { it.lng }, route.maxOf { it.lat }, route.maxOf { it.lng })
        var tolerance = max(across / 500, 5.0)
        var shape = simplify(route, tolerance)
        while (shape.size > MAX_SHAPE) { // a day going round and round
            tolerance *= 2
            shape = simplify(route, tolerance)
        }
        return shape
    }

    private const val MAX_SHAPE = 1_000

    /**
     * The same path with fewer points: straights keep only their ends, bends keep their shape, and no
     * dropped point was further than [toleranceM] from the line that's left (Douglas-Peucker).
     */
    fun simplify(path: List<TrailPoint>, toleranceM: Double): List<TrailPoint> {
        if (path.size < 3) return path
        val keep = BooleanArray(path.size)
        keep[0] = true
        keep[path.lastIndex] = true
        // A list of stretches still to look at, not recursion: a long ride could go thousands deep.
        val todo = ArrayDeque<Pair<Int, Int>>()
        todo += 0 to path.lastIndex
        while (todo.isNotEmpty()) {
            val (from, to) = todo.removeLast()
            var farthest = -1
            var off = toleranceM
            for (i in from + 1 until to) {
                val d = distanceToLineM(path[i], path[from], path[to])
                if (d > off) {
                    off = d
                    farthest = i
                }
            }
            if (farthest < 0) continue
            keep[farthest] = true
            todo += from to farthest
            todo += farthest to to
        }
        return path.filterIndexed { i, _ -> keep[i] }
    }

    /** How far [p] is from the straight line between [a] and [b]. Flat: fine over the length of a ride. */
    private fun distanceToLineM(p: TrailPoint, a: TrailPoint, b: TrailPoint): Double {
        val mPerLat = 111_195.0
        val mPerLng = mPerLat * cos(Math.toRadians(a.lat))
        val bx = (b.lng - a.lng) * mPerLng
        val by = (b.lat - a.lat) * mPerLat
        val px = (p.lng - a.lng) * mPerLng
        val py = (p.lat - a.lat) * mPerLat
        val length2 = bx * bx + by * by
        val along = if (length2 == 0.0) 0.0 else ((px * bx + py * by) / length2).coerceIn(0.0, 1.0)
        return hypot(px - along * bx, py - along * by)
    }
}
