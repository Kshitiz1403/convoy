package app.convoy

/**
 * How hard the phone works during a ride. Pure logic, unit-tested; the ride service does what it says.
 *
 * In beta: with [Prefs.savePower] off, every position is asked for and shared as it always was.
 * What must never wait stays as it is: halts, an SOS and road calls go out and come in at once, at any pace.
 */
enum class Pace(
    /** Ask for a position this often. */
    val everyMs: Long,
    /** Take one this often if another app (Google Maps) is asking anyway: those cost nothing. */
    val atMostEveryMs: Long,
) {
    RIDING(3_000, 2_000),
    /** The phone is about to run out: being reachable for longer beats being exact. */
    LAST_BIT(10_000, 5_000),
    /** Standing still. The motion sensor, which takes next to no power, tells when to go on. */
    PARKED(30_000, 5_000),
}

object Power {
    /** In one spot for this long is parked: longer than most red lights. */
    const val PARKED_AFTER_MS = 2 * 60_000L
    /** The phone was moved: look properly for this long, whether that was riding off or just picking it up. */
    const val LOOK_AGAIN_MS = 60_000L
    /** Riding, whatever the position says: this fast isn't GPS drift. */
    const val MOVING_MS = 3.0

    private const val LOW_PERCENT = 15
    private const val FINE_AGAIN_PERCENT = 20

    /** Friends see me this old at most while none of them is looking; alerts about me work with minutes, not seconds. */
    private const val UNWATCHED_MS = 20_000L
    private const val LAST_BIT_MS = 30_000L
    private const val PARKED_MS = 25_000L

    /**
     * @param saving the rider turned saving power on; all of these do nothing without it
     * @param stillMs how long they've been in one spot
     * @param sinceMovedMs since they were last seen or felt moving
     * @param crashDetection it's on: that only counts a jolt with a speed from the last [CrashDetector.RECENT_MS], so
     *   while riding it needs every fix, however low the battery
     */
    fun pace(saving: Boolean, stillMs: Long, sinceMovedMs: Long, lowBattery: Boolean, crashDetection: Boolean): Pace = when {
        !saving -> Pace.RIDING
        stillMs >= PARKED_AFTER_MS && sinceMovedMs >= LOOK_AGAIN_MS -> Pace.PARKED
        lowBattery && !crashDetection -> Pace.LAST_BIT
        else -> Pace.RIDING
    }

    /** Low until it's charging, or clearly up again. */
    fun low(saving: Boolean, was: Boolean, percent: Int?, charging: Boolean): Boolean = when {
        !saving || charging || percent == null -> false
        was -> percent < FINE_AGAIN_PERCENT
        else -> percent <= LOW_PERCENT
    }

    /** Is a friend looking at the map? Those on versions before 0.26.0 don't say, so while they ride they might be. */
    fun watched(riders: Map<String, Rider>, myId: String?, now: Long): Boolean = riders.values.any { r ->
        val ridingNow = r.riding && now - r.ts <= Thresholds.STALE_MS
        r.uid != myId && (r.looking == true || r.looking == null && ridingNow)
    }

    /** How long to wait between telling the group where I am. Every time keeps the phone's radio on all ride long. */
    fun shareEveryMs(saving: Boolean, pace: Pace, watched: Boolean, lowBattery: Boolean): Long = when {
        !saving -> 0
        pace == Pace.PARKED -> PARKED_MS
        lowBattery -> LAST_BIT_MS
        watched -> 0
        else -> UNWATCHED_MS
    }

    /** "12% in 1 h 40 min", for a ride that wasn't on the charger. */
    fun used(fromPercent: Int?, toPercent: Int?, ms: Long): String? {
        if (fromPercent == null || toPercent == null || toPercent > fromPercent || ms < 10 * 60_000L) return null
        return "${fromPercent - toPercent}% in ${RideText.duration(ms)}"
    }
}
