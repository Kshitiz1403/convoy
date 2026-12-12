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
 */
class Alerts(context: Context) {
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
                releaseFocusSoon()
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

    /** Loud: for halts and riders who've stopped. */
    fun alarm(spoken: String, urgent: Boolean) {
        val toneMs = if (urgent) 3500 else 1800
        vibrate(
            if (urgent) longArrayOf(0, 800, 200, 800, 200, 800, 200, 800)
            else longArrayOf(0, 500, 200, 500, 200, 500)
        )
        playTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, toneMs)
        handler.postDelayed({ say(spoken) }, toneMs + 200L)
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

    fun notify(title: String, text: String) {
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, Notifs.CH_ALERTS)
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
            ctx.getSystemService(NotificationManager::class.java).notify(notificationId++, n)
        } catch (_: SecurityException) {
            // Notifications not allowed; sound and speech still work.
        }
    }

    fun shutdown() {
        closed = true
        handler.removeCallbacksAndMessages(null)
        tts.stop()
        tts.shutdown()
        audio.abandonAudioFocusRequest(focus)
    }

    private fun releaseFocusSoon() {
        handler.postDelayed({ if (!tts.isSpeaking) audio.abandonAudioFocusRequest(focus) }, 300)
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
