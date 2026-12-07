package app.convoy

import kotlin.math.max
import kotlin.math.min

/** A likely crash: when the jolt happened (on the detector's clock) and how hard it was. */
data class Crash(val at: Long, val peakG: Double)

/**
 * Spots a likely crash: a hard jolt while riding, then nobody moving. Pure logic with no Android:
 * the ride service feeds it the accelerometer and GPS speed, and starts the countdown when [check]
 * returns a crash.
 *
 * - A pothole is a jolt followed by riding on: once the phone is moving again at [MOVING_AGAIN_MS],
 *   the jolt is forgotten.
 * - A phone knocked over at a standstill isn't a crash: the jolt only counts if the rider was doing at
 *   least [MIN_SPEED_MS] just before it.
 * - What's left (a hard jolt at speed, then [STILL_FOR_MS] without riding on) starts a countdown the
 *   rider can cancel, so a false alarm costs one tap.
 *
 * These numbers are a starting point: a real crash and real roads are the only true test. The strongest
 * jolt of each ride is kept ([strongestG]) so the threshold can be tuned from real rides.
 */
class CrashDetector(
    /** A jolt at least this hard (in g) counts as an impact. */
    val impactG: Double = DEFAULT_IMPACT_G,
) {
    companion object {
        const val DEFAULT_IMPACT_G = 6.0
        /** Riding at least this fast (25 km/h) shortly before the jolt. */
        const val MIN_SPEED_MS = 25 / 3.6
        /** How far back "shortly before" looks. */
        const val RECENT_MS = 10_000L
        /** Riding on at this speed (10 km/h) after the jolt means it wasn't a crash. */
        const val MOVING_AGAIN_MS = 10 / 3.6
        /** Speed right after a crash is still momentum (sliding, the bike rolling on): ignore it this long. */
        const val SETTLE_MS = 3_000L
        /** No riding on for this long after the jolt: a likely crash. */
        const val STILL_FOR_MS = 20_000L
        /** After a detection, don't detect again for a while. */
        const val QUIET_MS = 2 * 60_000L
        const val G = 9.81

        /**
         * The impact threshold for a phone whose accelerometer reads up to [sensorMaxMs2]. Some only reach
         * 4 g: they'd never report 6 g, so for them a reading close to their maximum counts.
         */
        fun thresholdFor(sensorMaxMs2: Float): Double =
            if (sensorMaxMs2 <= 0f) DEFAULT_IMPACT_G else min(DEFAULT_IMPACT_G, 0.95 * sensorMaxMs2 / G)
    }

    private class Pending(val at: Long, var peakG: Double)

    private val speeds = ArrayDeque<Pair<Long, Double>>()
    private var pending: Pending? = null
    private var quietUntil = 0L

    /** The hardest jolt seen so far, in g. */
    var strongestG = 0.0
        private set

    fun onAcceleration(g: Double, at: Long) {
        strongestG = max(strongestG, g)
        pending?.let {
            if (at - it.at < 1_000) it.peakG = max(it.peakG, g) // the same impact, still ringing
            return
        }
        if (g < impactG || at < quietUntil) return
        val wasRiding = speeds.any { (t, v) -> at - t in 0..RECENT_MS && v >= MIN_SPEED_MS }
        if (wasRiding) pending = Pending(at, g)
    }

    /** GPS speed in m/s. */
    fun onSpeed(speedMs: Double, at: Long) {
        speeds.addLast(at to speedMs)
        while (speeds.isNotEmpty() && at - speeds.first().first > 30_000) speeds.removeFirst()
        val p = pending ?: return
        if (at - p.at > SETTLE_MS && speedMs >= MOVING_AGAIN_MS) pending = null // rode on: a pothole
    }

    /** A crash, once, when a jolt at speed has been followed by [STILL_FOR_MS] without riding on. */
    fun check(now: Long): Crash? {
        val p = pending ?: return null
        if (now - p.at < STILL_FOR_MS) return null
        pending = null
        quietUntil = now + QUIET_MS
        return Crash(p.at, p.peakG)
    }
}
