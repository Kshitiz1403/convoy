package app.convoy

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.google.android.gms.maps.MapsInitializer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.maplibre.android.MapLibre

class ConvoyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifs.createChannels(this)
        AppVisibility.init()
        MapLibre.getInstance(this)
        PastRides.init( // before [Ride], which starts it
            filesDir, groupNow = Prefs(this).groupCode, myName = { Ride.prefs.name }, onRidden = { Ride.addRidden(it) },
        )
        Ride.init(this)
        Usage.init(filesDir)
        MapChoice.init(Ride.prefs)
        ThemeChoice.init(Ride.prefs)
        if (MapChoice.googleAvailable) {
            // The latest Google Maps renderer is needed for the dark map; falls back to legacy if unavailable.
            MapsInitializer.initialize(this, MapsInitializer.Renderer.LATEST) { Diag.log("maps renderer: $it") }
            GoogleSearch.init(this, BuildConfig.MAPS_API_KEY)
            PinNames.init(this, BuildConfig.MAPS_API_KEY)
            Roads.init(this, BuildConfig.MAPS_API_KEY)
        }
    }
}

/** Whether any Convoy screen is visible; the floating HALT bubble only shows when it isn't. */
object AppVisibility {
    private val _foreground = MutableStateFlow(false)
    val foreground: StateFlow<Boolean> = _foreground.asStateFlow()

    fun init() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { _foreground.value = true }
            override fun onStop(owner: LifecycleOwner) { _foreground.value = false }
        })
    }
}

object Notifs {
    const val CH_RIDE = "ride"
    const val CH_ALERTS = "alerts"
    const val CH_INVITES = "invites"
    const val RIDE_ID = 1
    /** One invite at a time: a newer one replaces it. */
    const val INVITE_ID = 2
    /** The next place on the route, with Go. */
    const val NEXT_ID = 3

    /** "Kshitiz started a ride · Join". Join opens Convoy and starts your ride. */
    fun showInvite(context: Context, invite: Invite) {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val join = PendingIntent.getActivity(
            context, 10,
            Intent(context, MainActivity::class.java)
                .setAction(MainActivity.ACTION_JOIN_RIDE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            flags,
        )
        val open = PendingIntent.getActivity(context, 11, Intent(context, MainActivity::class.java), flags)
        val n = NotificationCompat.Builder(context, CH_INVITES)
            .setSmallIcon(R.drawable.ic_stat_convoy)
            .setContentTitle("${invite.name} started a ride")
            .setContentText("Join to share your location and get halt calls.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(R.drawable.ic_play_arrow, "Join", join)
            .setTimeoutAfter(RideInvites.MAX_AGE_MS)
            .build()
        try {
            context.getSystemService(NotificationManager::class.java).notify(INVITE_ID, n)
        } catch (_: SecurityException) {
            // Notifications not allowed: nothing to show.
        }
    }

    fun clearInvite(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(INVITE_ID)

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_RIDE, "Ride in progress", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while Convoy is sharing your location"
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERTS, "Halts & group alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Halt calls, riders stopping or falling behind, new destinations"
                // Convoy plays its own alarm tone and speech, so the notification itself stays quiet.
                setSound(null, null)
                enableVibration(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_INVITES, "Ride invites", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "When a friend starts a ride, with a button to join them"
            }
        )
    }
}
