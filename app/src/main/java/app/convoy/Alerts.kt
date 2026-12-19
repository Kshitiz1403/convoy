package app.convoy

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * Gets a rider's attention without them touching the phone: alarm tone, vibration, and spoken
 * messages. Speech uses the navigation-guidance audio channel, so it goes to a Bluetooth helmet
 * headset when one is connected and ducks music.
 *
 * Alarms and the halt countdown must be heard: they pause the music and turn the volume up ([Loudness],
 * unless the rider turned that off: [turnUp]) until they're over. Everything else keeps the rider's volume.
 */
class Alerts(context: Context, private val turnUp: () -> Boolean = { true }) {
    private val ctx = context.applicationContext
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val speechAttrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(speechAttrs)
        .build()
    private companion object {
        /** Music fades out this long when asked to stop. */
        const val MUSIC_STOPS_MS = 300L
        /** If the speech engine never reports back, the volume still goes down again. */
        const val GIVE_UP_MS = 30_000L
    }

    /** For alarms: music stops rather than playing on quietly, or turning up would turn it up too. */
    private val alarmFocus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(speechAttrs)
        .build()
    private val loudness = Loudness(audio)
    private var alarming = false
    /** Alarms whose tone is still playing, with the sentence to come. */
    private var tones = 0
    private var countingDown = false
    private val giveUp = Runnable {
        tones = 0
        speaking = 0
        countingDown = false
        settle()
    }

    private var ready = false
    private var closed = false
    private val pending = ArrayDeque<String>()
    private var utterance = 0
    /** Sentences handed to the speech engine and not finished yet. */
    private var speaking = 0
    private var notificationId = 100
    private val tts: TextToSpeech = TextToSpeech(ctx) { status -> handler.post { onTtsInit(status) } }

    private fun onTtsInit(status: Int) {
        if (status != TextToSpeech.SUCCESS || closed) return
        tts.language = Locale.getDefault().takeIf { it.language == "en" } ?: Locale.US
        tts.setAudioAttributes(speechAttrs)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = finished()
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finished()
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finished()
            private fun finished() {
                handler.post { speaking = (speaking - 1).coerceAtLeast(0) }
                handler.postDelayed(::settle, 300)
            }
        })
        ready = true
        while (pending.isNotEmpty()) say(pending.removeFirst())
    }

    fun say(text: String) {
        if (closed) return
        if (!ready) {
            pending.addLast(text)
            return
        }
        audio.requestAudioFocus(focus)
        if (tts.speak(text, TextToSpeech.QUEUE_ADD, null, "convoy-${utterance++}") == TextToSpeech.SUCCESS) speaking++
    }

    /** Says this instead of finishing the current sentence, unless something else is waiting to be said. */
    fun cutIn(spoken: String) {
        if (ready && speaking == 1) tts.stop()
        confirm(spoken)
    }

    /** Waits until Convoy has nothing left to say (no wait on a phone that can't speak). */
    suspend fun awaitQuiet() {
        withTimeoutOrNull(10_000) { while (speaking > 0) delay(50) }
    }

    /** A countdown's last seconds. On the media channel, so it's in the helmet, not from the phone's speaker. */
    fun tick() = playTone(ToneGenerator.TONE_PROP_BEEP, 100, AudioManager.STREAM_MUSIC)

    /** Starts a halt countdown: loud from this sentence until [countdownOver]. */
    fun countdown(spoken: String) {
        countingDown = true
        loudly { confirm(spoken) }
    }

    fun countdownOver() {
        if (!countingDown) return
        countingDown = false
        settle()
    }

    /** Stops the music, turns up (if the rider wants that), then runs [block]. [settle] undoes it. */
    private fun loudly(block: () -> Unit) {
        val wait = if (audio.isMusicActive) MUSIC_STOPS_MS else 0
        audio.requestAudioFocus(alarmFocus)
        handler.removeCallbacks(giveUp)
        handler.postDelayed(giveUp, GIVE_UP_MS)
        handler.postDelayed({
            if (alarming || countingDown) { // not over already
                if (turnUp()) loudness.raise()
                block()
            }
        }, wait)
    }

    /** Once an alarm or countdown is over: volume back down, then the music back on. */
    private fun settle() {
        if (speaking == 0 && tones == 0) alarming = false
        if (!alarming && !countingDown) {
            handler.removeCallbacks(giveUp)
            loudness.restore()
            audio.abandonAudioFocusRequest(alarmFocus)
        }
        if (speaking == 0) audio.abandonAudioFocusRequest(focus)
    }

    /** Loud: for halts and riders who've stopped. */
    fun alarm(spoken: String, urgent: Boolean) {
        val toneMs = if (urgent) 3500 else 1800
        vibrate(
            if (urgent) longArrayOf(0, 800, 200, 800, 200, 800, 200, 800)
            else longArrayOf(0, 500, 200, 500, 200, 500)
        )
        alarming = true
        tones++
        loudly {
            playTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, toneMs)
            handler.postDelayed({
                tones = (tones - 1).coerceAtLeast(0)
                say(spoken)
                if (speaking == 0) settle() // this phone can't speak
            }, toneMs + 200L)
        }
    }

    /** Softer: for information like a new destination or someone falling behind. */
    fun chime(spoken: String) {
        vibrate(longArrayOf(0, 250, 150, 250))
        playTone(ToneGenerator.TONE_PROP_ACK, 400)
        handler.postDelayed({ say(spoken) }, 600)
    }

    /** Feedback for the rider who just did something. */
    fun confirm(spoken: String) {
        vibrate(longArrayOf(0, 120, 80, 120))
        say(spoken)
    }

    /** Alerts about the road and who's where: out of date once you've stopped. */
    private val passing = mutableListOf<Int>()

    /** Makes room for where to next: Android 16 bundles whatever else of Convoy's is there with it. */
    fun clearPassing() {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        passing.forEach(nm::cancel)
        passing.clear()
    }

    /**
     * With Convoy on screen it's all there already, and popping up would only cover it: then it goes to the shade quietly.
     * By channel, as Android 16 pops up the bundle it makes of an app's notifications, even if each of them is silent.
     */
    private fun channel() = if (AppVisibility.foreground.value) Notifs.CH_RIDE else Notifs.CH_ALERTS

    /** [lasting]: somebody needs something, so it isn't cleared by [clearPassing]. [opens]: an action for [MainActivity]. */
    fun notify(title: String, text: String, lasting: Boolean, opens: String? = null) {
        val open = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java).setAction(opens).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, channel())
            .setSmallIcon(R.drawable.ic_stat_convoy)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setAutoCancel(true)
            .setContentIntent(open)
            .setTimeoutAfter(Thresholds.HALT_VISIBLE_MS)
            .build()
        try {
            if (!lasting) passing += notificationId
            ctx.getSystemService(NotificationManager::class.java).notify(notificationId++, n)
        } catch (_: SecurityException) {
            // Notifications not allowed; sound and speech still work.
        }
    }

    private var prompt: NextPrompt? = null

    /**
     * Where to next, with a Go button that opens the directions: stays until it's answered, the rider swipes it
     * away, or there's nothing to say ([p] null). Posted again only when it says something new.
     */
    fun promptNext(p: NextPrompt?) {
        if (p == prompt) return
        prompt = p
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (p == null) {
            nm.cancel(Notifs.NEXT_ID)
            return
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val go = PendingIntent.getActivity(ctx, 12, Nav.intent(ctx, p.go.place.lat, p.go.place.lng).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
        val n = NotificationCompat.Builder(ctx, channel())
            .setSmallIcon(R.drawable.ic_stat_convoy)
            .setContentTitle(p.title)
            .setContentText(p.text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setOnlyAlertOnce(true)
            // Android bundles an app's notifications, which would hide Go; before Android 16 not the ongoing ones.
            // Swiping still removes it.
            .setOngoing(true)
            .setGroup("next")
            .setContentIntent(open)
            .addAction(R.drawable.ic_navigation, "Go", go)
            .build()
        try {
            nm.notify(Notifs.NEXT_ID, n)
        } catch (_: SecurityException) {
            // Notifications not allowed: Convoy itself shows the same.
        }
    }

    fun shutdown() {
        closed = true
        promptNext(null)
        handler.removeCallbacksAndMessages(null)
        tts.stop()
        tts.shutdown()
        giveUp.run()
    }

    /** The default is the alarm stream: loud, and normally still allowed in Do Not Disturb. */
    private fun playTone(tone: Int, ms: Int, stream: Int = AudioManager.STREAM_ALARM) {
        val tg = try {
            ToneGenerator(stream, ToneGenerator.MAX_VOLUME)
        } catch (_: RuntimeException) {
            return
        }
        tg.startTone(tone, ms)
        handler.postDelayed({ tg.release() }, ms + 300L)
    }

    private fun vibrate(pattern: LongArray) {
        val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
            ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Vibrator::class.java)
        }
        vibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
    }
}
