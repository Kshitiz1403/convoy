package app.convoy

/*
 * Calling a halt from a helmet intercom: pause, then play, about a second apart. Pure logic with no
 * Android, so it's unit-tested; IntercomButtons feeds it what the music and the buttons do.
 */

/**
 * Spots "pause, then play" (or "play, then pause") in what one music player does. While music plays,
 * Android gives the intercom's buttons to the music app, so Convoy sees their effect, not the presses.
 *
 * These look similar but aren't it:
 * - Skipping a song: it's loading, not paused, and the song changes.
 * - Directions, a call or a notification pausing the music for a moment: something else started or
 *   stopped making a sound around then.
 * - A pause of more than [MAX_GAP_MS]: just a pause. Less than [MIN_GAP_MS]: no hand is that quick.
 */
class PausePlay {
    companion object {
        /** The second press comes within this long of the first. Some intercoms need a one-second hold per press. */
        const val MAX_GAP_MS = 2_500L
        /** Anything quicker is one press that arrived twice, or the music app's own doing. */
        const val MIN_GAP_MS = 250L
        /** Wait this long after the second press: a new song's title can arrive just after it starts. */
        const val SETTLE_MS = 400L
        /** Another app's sound this close before the first press means it caused the pause. */
        const val OTHER_SOUND_MS = 1_000L
    }

    /** Two presses in time. [why] they aren't the gesture after all, or null if they are. */
    data class Gesture(
        /** The music was playing before (pause, play), not paused (play, pause). */
        val wasPlaying: Boolean,
        val gapMs: Long,
        val why: NotIt? = null,
    )

    enum class NotIt(val text: String) {
        NEW_SONG("the song changed"),
        OTHER_SOUND("something else made a sound just then"),
    }

    private class Press(val at: Long, val track: String?, val positionMs: Long)

    private var playing: Boolean? = null
    private var track: String? = null
    private var last: Press? = null
    private var pair: Pair<Press, Press>? = null

    /** Which song it is: anything that differs between songs. */
    fun onTrack(track: String?) {
        this.track = track
    }

    /** [playing]: playing or about to (loading, skipping), as opposed to paused or stopped. */
    fun onState(playing: Boolean, positionMs: Long, at: Long) {
        val before = this.playing
        this.playing = playing
        if (before == null || before == playing) return
        val press = Press(at, track, positionMs)
        val first = last
        last = press
        // A third press right after the second: not the gesture.
        pair = if (pair == null && first != null && at - first.at in MIN_GAP_MS..MAX_GAP_MS) first to press else null
    }

    /** Forgets earlier presses: what happened meanwhile was Convoy's doing, not the rider's. */
    fun reset(playing: Boolean) {
        this.playing = playing
        last = null
        pair = null
    }

    /**
     * The two presses, once, when they have settled. [otherSoundAt]: when another app last started or
     * stopped making a sound. (Not whether one is: Maps may keep its voice channel open all ride.)
     */
    fun check(now: Long, otherSoundAt: Long?): Gesture? {
        val (first, second) = pair ?: return null
        if (now - second.at < SETTLE_MS) return null
        pair = null
        last = null
        val newSong = (first.track != null && first.track != track) ||
            // A player that doesn't say which song it is: a new one starts from the beginning.
            (second.positionMs in 0..1_500 && first.positionMs > 5_000)
        val why = when {
            newSong -> NotIt.NEW_SONG
            otherSoundAt != null && otherSoundAt >= first.at - OTHER_SOUND_MS -> NotIt.OTHER_SOUND
            else -> null
        }
        // Only one of them may have been a press: music restarting after an alarm, then the rider's pause.
        // That pause can still be the first of a real pair.
        if (why != null) last = second
        return Gesture(wasPlaying = playing == true, gapMs = second.at - first.at, why = why)
    }
}

/** The same two presses when no music app is open and the buttons come straight to Convoy. One press alone means something else. */
class ButtonPresses {
    private var first: Long? = null
    private var latest: Long? = null

    /** True when this is the second press. */
    fun onPress(at: Long): Boolean {
        val bounce = latest?.let { at - it < PausePlay.MIN_GAP_MS } == true // one press, sent twice
        latest = at
        if (bounce) return false
        val second = first?.let { at - it <= PausePlay.MAX_GAP_MS } == true
        first = if (second) null else at
        return second
    }

    /** True, once, when a press was never followed by a second. */
    fun wasAlone(now: Long): Boolean {
        val f = first ?: return false
        if (now - f <= PausePlay.MAX_GAP_MS) return false
        first = null
        return true
    }
}

/** "Where is everyone?", spoken. */
object WhereIsEveryone {
    fun spoken(riders: Collection<Rider>, myId: String?, me: Fix?, now: Long): String {
        val friends = riders.filter { it.uid != myId && it.riding }.sortedBy { it.name }
        if (friends.isEmpty()) return "No one else is riding yet."
        return friends.joinToString(" ") { r ->
            val where = Geo.spoken(me, r.lat, r.lng).ifEmpty { "position unknown." }
            val stoppedMin = r.stillSince?.let { (now - it) / 60_000 } ?: 0
            when {
                now - r.ts > Thresholds.STALE_MS -> "${r.name}: no signal."
                stoppedMin >= 1 -> "${r.name}: stopped, $where"
                else -> "${r.name}: $where"
            }
        }
    }
}
