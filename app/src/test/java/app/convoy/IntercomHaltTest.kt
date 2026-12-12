package app.convoy

import android.media.session.PlaybackState
import app.convoy.PausePlay.Gesture
import app.convoy.PausePlay.NotIt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Telling "pause, then play" on the intercom from everything else that stops and starts music. Times in ms. */
class IntercomHaltTest {
    private val music = PausePlay().apply {
        onTrack("song 1")
        reset(playing = true)
    }

    private fun pausePlay(gap: Long, second: Long = 60_000) {
        music.onState(false, 60_000, at = 10_000)
        music.onState(true, second, at = 10_000 + gap)
    }

    private fun checkAfter(gap: Long, otherSoundAt: Long? = null) = music.check(now = 10_000 + gap + 450, otherSoundAt)

    @Test fun `pause, then play a second later`() {
        pausePlay(1_000)
        assertEquals(Gesture(wasPlaying = true, gapMs = 1_000), checkAfter(1_000))
        assertNull("reported once", checkAfter(1_000))
    }

    @Test fun `play, then pause, when the music was paused`() {
        music.reset(playing = false)
        music.onState(true, 60_000, at = 10_000)
        music.onState(false, 61_000, at = 11_000)
        assertEquals(Gesture(wasPlaying = false, gapMs = 1_000), checkAfter(1_000))
    }

    @Test fun `waits for things to settle first`() {
        pausePlay(1_000)
        assertNull(music.check(now = 11_100, otherSoundAt = null))
        assertEquals(Gesture(true, 1_000), checkAfter(1_000))
    }

    @Test fun `a single pause, or a long one, is just a pause`() {
        music.onState(false, 60_000, at = 10_000)
        assertNull(checkAfter(5_000))
        music.onState(true, 60_000, at = 15_000)
        assertNull(checkAfter(5_000))
    }

    @Test fun `quicker than a hand can press is the music app's own doing`() {
        pausePlay(100)
        assertNull(checkAfter(100))
    }

    @Test fun `three presses aren't it`() {
        pausePlay(1_000)
        music.onState(false, 60_000, at = 11_300)
        assertNull(music.check(now = 12_000, otherSoundAt = null))
    }

    @Test fun `repeated state updates don't count as presses`() {
        music.onState(true, 50_000, at = 9_000)
        pausePlay(1_000)
        music.onState(true, 60_100, at = 11_200) // still playing
        assertEquals(Gesture(true, 1_000), checkAfter(1_000))
    }

    @Test fun `the next song isn't it, even if its title arrives late`() {
        pausePlay(800, second = 0)
        music.onTrack("song 2")
        assertEquals(NotIt.NEW_SONG, checkAfter(800)?.why)
    }

    @Test fun `a music app that doesn't name its songs - a new one starts from the beginning`() {
        music.onTrack(null)
        pausePlay(800, second = 0)
        assertEquals(NotIt.NEW_SONG, checkAfter(800)?.why)
    }

    @Test fun `near the start of a song it still works`() {
        music.onState(false, 1_200, at = 10_000)
        music.onState(true, 1_200, at = 11_000)
        assertEquals(Gesture(true, 1_000), checkAfter(1_000))
    }

    @Test fun `directions or a notification pausing the music isn't it`() {
        pausePlay(2_000)
        assertEquals("spoken just after the pause", NotIt.OTHER_SOUND, checkAfter(2_000, otherSoundAt = 10_300)?.why)
        pausePlay(2_000)
        assertEquals("just before it", NotIt.OTHER_SOUND, checkAfter(2_000, otherSoundAt = 9_500)?.why)
    }

    @Test fun `pressing right after an alarm made the music restart still works`() {
        val alarmOver = 9_900L
        music.reset(playing = false)
        music.onState(true, 60_000, at = 10_000) // the alarm is over: the music restarts by itself
        music.onState(false, 62_000, at = 12_000) // the rider: pause...
        assertEquals(NotIt.OTHER_SOUND, music.check(now = 12_450, otherSoundAt = alarmOver)?.why)
        music.onState(true, 62_000, at = 13_000) // ...then play
        assertEquals(Gesture(wasPlaying = true, gapMs = 1_000), music.check(now = 13_450, otherSoundAt = alarmOver))
    }

    @Test fun `directions spoken a while ago don't matter`() {
        pausePlay(1_000)
        assertEquals(Gesture(true, 1_000), checkAfter(1_000, otherSoundAt = 8_000))
    }

    @Test fun `the first thing it hears isn't a press`() {
        val fresh = PausePlay()
        fresh.onState(true, 0, at = 9_500)
        fresh.onState(false, 500, at = 10_000)
        assertNull(fresh.check(now = 10_500, otherSoundAt = null))
    }

    // --- no music app open: the presses themselves ---

    @Test fun `an app that holds a media session without any music isn't an open music app`() {
        fun open(state: Int?, hasPlayed: Boolean = false) = IntercomButtons.isOpen(state, hasPlayed)
        assertFalse("the Google app", open(PlaybackState.STATE_NONE))
        assertFalse("Android 13's Bluetooth service", open(PlaybackState.STATE_ERROR))
        assertFalse("says nothing at all", open(null))
        assertFalse("opened, but nothing played yet", open(PlaybackState.STATE_STOPPED))
        assertTrue(open(PlaybackState.STATE_PLAYING))
        assertTrue("between songs", open(PlaybackState.STATE_BUFFERING))
        assertTrue(open(PlaybackState.STATE_PAUSED))
        assertTrue("says stopped when the rider paused it", open(PlaybackState.STATE_STOPPED, hasPlayed = true))
    }

    @Test fun `two presses call a halt, one on its own asks where everyone is`() {
        val b = ButtonPresses()
        assertFalse(b.onPress(1_000))
        assertFalse("too early to tell", b.wasAlone(2_000))
        assertTrue(b.onPress(2_000))
        assertFalse("that was a pair", b.wasAlone(6_000))

        assertFalse(b.onPress(10_000))
        assertTrue(b.wasAlone(12_600))
        assertFalse("once", b.wasAlone(12_700))
        assertFalse("too late for a pair", b.onPress(13_000))
    }

    @Test fun `one press sent twice by the intercom is one press`() {
        val b = ButtonPresses()
        assertFalse(b.onPress(1_000))
        assertFalse(b.onPress(1_080))
        assertTrue(b.wasAlone(4_000))
    }

    // --- "Where is everyone?" ---

    @Test fun `says where each friend is`() {
        assertEquals(
            "Meera: stopped, 1.4 kilometers ahead of you. Ravi: 1.1 kilometers behind you.",
            WhereIsEveryone.spoken(Fake.riders.values, "asha", Fake.me, Fake.NOW),
        )
    }

    @Test fun `no signal, not riding, or nobody there`() {
        val lost = Fake.riders.getValue("ravi").copy(ts = Fake.NOW - 5 * 60_000)
        val home = Fake.riders.getValue("meera").copy(riding = false)
        assertEquals("Ravi: no signal.", WhereIsEveryone.spoken(listOf(lost, home), "asha", Fake.me, Fake.NOW))
        assertEquals("No one else is riding yet.", WhereIsEveryone.spoken(listOf(home), "asha", Fake.me, Fake.NOW))
        assertEquals(
            "Ravi: position unknown.",
            WhereIsEveryone.spoken(listOf(Fake.riders.getValue("ravi")), "asha", me = null, Fake.NOW),
        )
    }
}
