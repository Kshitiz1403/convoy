package app.convoy

import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * The siren for a friend's SOS on a phone without a ride running: half a minute, as an alarm, so also on silent.
 *
 * Not left to the notification: Android 16 bundles an app's notifications and mutes one that joins a bundle, so an SOS
 * was silent if Convoy still had anything else up, such as the invite to the same ride.
 */
object SosSiren {
    private val main = Handler(Looper.getMainLooper())
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var onOver: () -> Unit = {}
    private val over = Runnable { stop() }
    private const val MS = 30_000L

    /** [onOver]: it's finished, or was stopped. On the main thread. */
    fun start(context: Context, onOver: () -> Unit = {}) = main.post {
        end()
        this.onOver = onOver
        bestEffort {
            @Suppress("DEPRECATION") // the new way to get one needs Android 12
            vibrator = context.getSystemService(Vibrator::class.java)?.also {
                it.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 1_500, 500), 0), attributes)
            }
        }
        bestEffort {
            player = MediaPlayer().apply {
                setAudioAttributes(attributes)
                setDataSource(context, Uri.parse("android.resource://${context.packageName}/${R.raw.sos}"))
                prepare()
                start()
            }
        }
        main.postDelayed(over, MS)
        Diag.log("siren on")
    }

    fun stop() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { stop() }
            return
        }
        end()
        val told = onOver
        onOver = {}
        told()
    }

    private fun end() {
        main.removeCallbacks(over)
        if (player != null || vibrator != null) Diag.log("siren off")
        player?.let { bestEffort { it.stop() }; it.release() }
        player = null
        vibrator?.cancel()
        vibrator = null
    }
}

/**
 * Shows the SOS and keeps Convoy running while the siren sounds: after a push, Android would otherwise pause it within
 * seconds. A coloured notification that belongs to a running service is also one that Android 16 leaves out of the
 * bundle, so it pops up whatever else is there.
 */
class SosAlarmService : Service() {
    companion object {
        private var next: Pair<Int, Notification>? = null

        fun alarm(context: Context, id: Int, n: Notification) {
            next = id to n
            try {
                ContextCompat.startForegroundService(context, Intent(context, SosAlarmService::class.java))
            } catch (e: Exception) {
                // Android may refuse, e.g. if the push was held back. The siren then sounds for as long as Convoy is left running.
                Diag.error("no service for the siren", e)
                context.getSystemService(NotificationManager::class.java).notify(id, n)
                SosSiren.start(context.applicationContext)
            }
        }
    }

    private var foreground: Int? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val (id, n) = next ?: run {
            stopSelf()
            return START_NOT_STICKY
        }
        // Another friend's SOS: the first one's notification stays too.
        if (foreground != null && foreground != id) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
        try {
            ServiceCompat.startForeground(this, id, n, if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else 0)
            foreground = id
        } catch (e: Exception) {
            Diag.error("startForeground for the siren failed", e)
            getSystemService(NotificationManager::class.java).notify(id, n)
        }
        SosSiren.start(this) { finish() }
        return START_NOT_STICKY
    }

    /** Android's limit for this kind of service, minutes away. */
    override fun onTimeout(startId: Int) = SosSiren.stop()

    /** The notification stays until it's dealt with. */
    private fun finish() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
        foreground = null
        stopSelf()
    }
}

/**
 * Behind the buttons of an SOS notification: stops the siren, which would go on through the call, and then calls or
 * navigates. Only Convoy can start it (it's not exported), as it calls whatever number it's given.
 */
class SosButtonActivity : Activity() {
    companion object {
        private const val NEXT = "next"
        fun intent(context: Context, next: Intent): Intent = Intent(context, SosButtonActivity::class.java).putExtra(NEXT, next)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SosSiren.stop()
        val next = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(NEXT, Intent::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(NEXT)
        bestEffort { next?.let(::startActivity) }
        finish()
    }
}
