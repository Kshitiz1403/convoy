package app.convoy

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioTrack
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.IntentCompat

/**
 * Android only tells an app whether music is playing or paused if it has notification access, so there has
 * to be a listener to allow. Convoy doesn't want the notifications: the manifest turns every kind off, and
 * this disconnects as soon as Android connects it. Seeing the music still works.
 */
class MediaAccess : NotificationListenerService() {
    override fun onListenerConnected() = requestUnbind()

    companion object {
        fun allowed(context: Context) = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
    }
}

/**
 * The play/pause button of a Bluetooth helmet intercom, during a ride (opt-in). Android gives the button to
 * the app that last played music, so there are two ways a press reaches Convoy:
 *
 * - A music app is open: Convoy watches it pause and play ([PausePlay]) and leaves the button alone.
 * - None is: Convoy takes the button itself ([ButtonPresses]).
 *
 * During a halt countdown ([hold] to [letGo]) it silences the music and takes the button, so that any press
 * cancels and the music then carries on where it was. Taking the button while the rider's own music is
 * paused would leave their music app's play button dead afterwards, so it doesn't do that.
 *
 * Everything runs on the main thread. Never logs what's playing or in which app: logs go to Crashlytics.
 */
class IntercomButtons(
    context: Context,
    /** Pause, then play. The answer to it is [hold]. */
    private val onHalt: () -> Unit,
    /** A press between [hold] and [letGo]. */
    private val onPress: () -> Unit,
    /** One press on its own, with no music app open. */
    private val onAsk: () -> Unit,
) {
    companion object {
        /** Playing, or loading the next song. */
        internal fun isPlaying(state: Int?): Boolean = state != null && state !in SILENT

        /**
         * Whether this is music the rider has going, so the button should stay with it. Other apps keep a media
         * session around with nothing in it: the Google app does, and so does Android 13's Bluetooth service.
         * [hasPlayed]: during this ride. Some music apps say "stopped" when they're only paused.
         */
        internal fun isOpen(state: Int?, hasPlayed: Boolean): Boolean =
            hasPlayed || isPlaying(state) || state == PlaybackState.STATE_PAUSED

        /** A music app gets this long to go quiet by itself before Convoy presses pause in it. */
        private const val QUIET_WAIT_MS = 1_000L
        /** ...and this long to start again by itself before Convoy presses play in it. */
        private const val RESUME_WAIT_MS = 1_500L
        /** After a countdown, the music starting again isn't the rider's doing. */
        private const val AFTERMATH_MS = 3_000L

        /** Sounds that make a music app pause for a moment: calls, alarms, notifications, directions, assistants. */
        private val INTERRUPTING = setOf(
            AudioAttributes.USAGE_VOICE_COMMUNICATION, AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING,
            AudioAttributes.USAGE_ALARM, AudioAttributes.USAGE_NOTIFICATION, AudioAttributes.USAGE_NOTIFICATION_RINGTONE,
            AudioAttributes.USAGE_NOTIFICATION_EVENT, AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY,
            AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, AudioAttributes.USAGE_ASSISTANT,
        )
        private val SILENT = setOf(
            PlaybackState.STATE_NONE, PlaybackState.STATE_STOPPED, PlaybackState.STATE_PAUSED, PlaybackState.STATE_ERROR,
        )
        private val PLAY_PAUSE_KEYS = setOf(
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK,
        )
    }

    private val ctx = context.applicationContext
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val sessions = ctx.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(ctx, MediaAccess::class.java)
    private val handler = Handler(Looper.getMainLooper())

    private var running = false
    private val players = mutableMapOf<MediaSession.Token, Player>()
    private var interrupting = 0
    private var otherSoundAt: Long? = null
    private var button: MediaSession? = null
    private val presses = ButtonPresses()

    /** The music the gesture came from, and what it should go back to doing. */
    private class Music(val player: Player, val wasPlaying: Boolean)
    private var gestureFrom: Music? = null

    private var holding = false
    private var held: Music? = null
    /** The held music has gone quiet, so if it plays now, the rider pressed play. */
    private var heldIsQuiet = false
    private var quietUntil = 0L

    private fun now() = SystemClock.elapsedRealtime()

    private val onSessions = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }

    private val onSounds = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
            val n = configs.count { it.audioAttributes.usage in INTERRUPTING }
            if (n != interrupting) otherSoundAt = now()
            interrupting = n
        }
    }

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        // Lost for good: something started playing, so the rider pressed play somewhere. (Convoy's own
        // speech only borrows it.)
        .setOnAudioFocusChangeListener({ if (it == AudioManager.AUDIOFOCUS_LOSS && holding) onPress() }, handler)
        .build()

    /** False if Android doesn't let Convoy see the music (see [MediaAccess]). */
    fun start(): Boolean {
        if (running) return true
        if (!MediaAccess.allowed(ctx)) return false
        val open = try {
            sessions.addOnActiveSessionsChangedListener(onSessions, listener, handler)
            sessions.getActiveSessions(listener)
        } catch (_: SecurityException) {
            return false
        }
        running = true
        audio.registerAudioPlaybackCallback(onSounds, handler)
        interrupting = audio.activePlaybackConfigurations.count { it.audioAttributes.usage in INTERRUPTING }
        follow(open, atStart = true)
        Diag.log("intercom halt on: ${players.values.count { it.open }} music app(s) open")
        return true
    }

    fun stop() {
        if (!running) return
        running = false
        letGo()
        releaseButton()
        audio.unregisterAudioPlaybackCallback(onSounds)
        sessions.removeOnActiveSessionsChangedListener(onSessions)
        players.values.forEach { it.controller.unregisterCallback(it) }
        players.clear()
        gestureFrom = null
        Diag.log("intercom halt off")
    }

    private fun follow(open: List<MediaController>, atStart: Boolean = false) {
        if (!running) return
        val music = open.filter { it.packageName != ctx.packageName }
        val tokens = music.map { it.sessionToken }.toSet()
        players.entries.removeAll { (token, p) ->
            (token !in tokens).also { gone -> if (gone) p.controller.unregisterCallback(p) }
        }
        for (c in music) if (c.sessionToken !in players) {
            players[c.sessionToken] = Player(c, atStart).also { c.registerCallback(it, handler) }
        }
        tidy()
    }

    /**
     * Takes the button when no music app would get it, so it also works without music. Called every few
     * seconds. It stops a press from starting a closed music app, which the setting says.
     */
    fun tidy() {
        if (!running || holding || button != null || now() < quietUntil || audio.mode != AudioManager.MODE_NORMAL) return
        // Never while music plays: its app would lose the button.
        if (audio.isMusicActive || players.values.any { it.playing }) return
        val nobody = players.values.none { it.open } ||
            // Open, but the button has stopped reaching it.
            (Build.VERSION.SDK_INT >= 33 && runCatching { sessions.mediaKeyEventSessionPackageName }.getOrNull() == "")
        if (nobody) takeButton()
    }

    /** One music app. */
    private inner class Player(val controller: MediaController, atStart: Boolean) : MediaController.Callback() {
        private val gesture = PausePlay()
        var playing = isPlaying(controller.playbackState)
            private set
        private var hasPlayed = playing
        val open get() = isOpen(controller.playbackState?.state, hasPlayed)

        init {
            gesture.onTrack(track(controller.metadata))
            // One that opens during the ride and is already playing was started by a press.
            if (atStart) gesture.reset(playing) else {
                gesture.reset(false)
                onPlaybackStateChanged(controller.playbackState)
            }
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) = gesture.onTrack(track(metadata))

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            playing = isPlaying(state)
            if (playing) hasPlayed = true
            if (holding) {
                gesture.reset(playing)
                if (held?.player === this) {
                    if (!playing) heldIsQuiet = true else if (heldIsQuiet) onPress()
                }
                return
            }
            if (playing) releaseButton() // Android has given it to this app already
            if (now() < quietUntil) return gesture.reset(playing)
            gesture.onState(playing, position(state), now())
            handler.postDelayed(::check, PausePlay.SETTLE_MS + 50)
        }

        private fun check() {
            if (!running || holding) return
            val g = gesture.check(now(), otherSoundAt) ?: return
            val why = if (audio.mode != AudioManager.MODE_NORMAL) "you were on a call" else g.why?.text
            note("${if (g.wasPlaying) "pause, then play" else "play, then pause"} after ${"%.1f".format(g.gapMs / 1000f)} s", why)
            if (why != null) return
            gestureFrom = Music(this, g.wasPlaying)
            onHalt()
            gestureFrom = null
        }

        fun forget() = gesture.reset(playing)

        /**
         * The same press the intercom would send. Not transportControls: a music app may ignore those from an
         * app it doesn't know, and Android doesn't let it look Convoy up.
         */
        fun press(key: Int) {
            val at = SystemClock.uptimeMillis()
            controller.dispatchMediaButtonEvent(KeyEvent(at, at, KeyEvent.ACTION_DOWN, key, 0))
            controller.dispatchMediaButtonEvent(KeyEvent(at, at, KeyEvent.ACTION_UP, key, 0))
        }
    }

    private fun isPlaying(s: PlaybackState?): Boolean = isPlaying(s?.state)

    private fun position(s: PlaybackState?): Long = s?.position ?: -1

    private fun track(m: MediaMetadata?): String? = m?.let {
        listOf(MediaMetadata.METADATA_KEY_MEDIA_ID, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_ARTIST)
            .joinToString("|") { key -> it.getString(key).orEmpty() }
            .takeIf { t -> t != "||" }
    }

    // --- the countdown ---

    /** Convoy is about to stop the music itself, or has just let it go on: that's nobody pressing pause and play. */
    fun notAPress() {
        quietUntil = now() + AFTERMATH_MS
        players.values.forEach { it.forget() }
    }

    /** Silences the music and takes the button, until [letGo]. */
    fun hold() {
        holding = true
        val music = gestureFrom
        held = music
        heldIsQuiet = music?.player?.playing == false
        // The rider's own music was paused: it keeps the button. A press starts it, which counts too.
        if (music == null || !music.wasPlaying) return
        audio.requestAudioFocus(focus)
        silence(music, since = now())
    }

    private fun silence(music: Music, since: Long) {
        if (!holding || held !== music) return
        val quiet = !music.player.playing
        if (!quiet && now() - since < QUIET_WAIT_MS) {
            handler.postDelayed({ silence(music, since) }, 50)
            return
        }
        if (!quiet) music.player.press(KeyEvent.KEYCODE_MEDIA_PAUSE) // it plays on regardless of others
        takeButton()
    }

    /** Ends [hold]: the music goes back to what it was doing. */
    fun letGo() {
        if (!holding) return
        holding = false
        quietUntil = now() + AFTERMATH_MS
        players.values.forEach { it.forget() }
        audio.abandonAudioFocusRequest(focus)
        val music = held ?: return
        held = null
        val player = music.player
        if (!music.wasPlaying) {
            // The press that cancelled started it.
            if (isPlaying(player.controller.playbackState)) player.press(KeyEvent.KEYCODE_MEDIA_PAUSE)
            return
        }
        releaseButton()
        handler.postDelayed({
            if (audio.mode == AudioManager.MODE_NORMAL && !isPlaying(player.controller.playbackState)) {
                player.press(KeyEvent.KEYCODE_MEDIA_PLAY)
            }
        }, RESUME_WAIT_MS)
    }

    // --- the button ---

    /** Makes Convoy the app that last "played music" (a blink of silence), which is who gets the button. */
    private fun takeButton() {
        if (button != null) return
        val s = MediaSession(ctx, "Convoy")
        s.setCallback(object : MediaSession.Callback() {
            override fun onMediaButtonEvent(intent: Intent): Boolean {
                val key = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                if (key != null && key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) onKey(key.keyCode)
                return true
            }
        }, handler)
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)
                .setState(PlaybackState.STATE_PAUSED, 0, 1f)
                .build()
        )
        s.isActive = true
        button = s
        playSilence()
    }

    private fun releaseButton() {
        button?.release()
        button = null
    }

    private fun onKey(code: Int) {
        if (holding) return onPress()
        if (code !in PLAY_PAUSE_KEYS) return
        if (presses.onPress(now())) {
            note("two presses, no music playing")
            onHalt()
        } else {
            handler.postDelayed({
                if (running && !holding && presses.wasAlone(now())) {
                    note("one press, no music playing")
                    onAsk()
                }
            }, PausePlay.MAX_GAP_MS + 50)
        }
    }

    /** Keeps the latest presses for Settings: every intercom is different, and this shows what one does. */
    private fun note(presses: String, ignored: String? = null) {
        val text = presses + if (ignored != null) " (no halt: $ignored)" else ""
        Diag.log("intercom: $text")
        Ride.prefs.intercomLatest = text
    }

    private fun playSilence() = bestEffort {
        val rate = 44_100
        val samples = ShortArray(rate / 5)
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            )
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
        t.write(samples, 0, samples.size)
        t.play()
        handler.postDelayed({ t.release() }, 400)
    }
}
