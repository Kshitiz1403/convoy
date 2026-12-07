package app.convoy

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

    /** A rider's position update. The same update arriving twice, or a backward one, is ignored. */
    fun add(uid: String, lat: Double, lng: Double, ts: Long) {
        val segments = trails.getOrPut(uid) { mutableListOf() }
        val last = segments.lastOrNull()?.lastOrNull()
        if (last != null) {
            if (ts <= last.ts) return
            val step = Geo.distanceM(last.lat, last.lng, lat, lng)
            if (step < minStepM) return
            val jumped = step / ((ts - last.ts) / 1000.0) > maxSpeedMs
            if ((ts - last.ts > gapMs && step > gapM) || jumped) segments += mutableListOf<TrailPoint>()
        }
        if (segments.isEmpty()) segments += mutableListOf<TrailPoint>()
        segments.last() += TrailPoint(lat, lng, ts)
        trim(segments, ts)
    }

    /** Everyone's trails, as they stand. */
    fun trails(): Map<String, Trail> = trails.mapValues { (_, segments) -> segments.map { it.toList() } }

    fun clear() = trails.clear()

    private fun trim(segments: MutableList<MutableList<TrailPoint>>, now: Long) {
        for (s in segments) s.removeAll { now - it.ts > keepMs }
        segments.removeAll { it.isEmpty() }
    }
}
