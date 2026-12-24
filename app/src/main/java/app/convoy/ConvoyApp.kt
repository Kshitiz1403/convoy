package app.convoy

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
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
        Towns.init(filesDir)
        PastRides.init( // before [Ride], which starts it
            filesDir, groupNow = Prefs(this).groupCode, myName = { Ride.prefs.name }, mileage = Ride::mileage, onRidden = { Ride.addRidden(it) },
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
    /** One invite at a time from each group: a newer one replaces it. */
    const val INVITE_ID = 2
    /** The next place on the route, with Go. */
    const val NEXT_ID = 3
    private const val CH_SOS = "sos"
    /** A friend's SOS while I'm not riding: one for each. A number only, as a service's notification can't have a tag. */
    fun sosId(haltId: String) = 1_000_000 + (haltId.hashCode() and 0xFFFFFF)

    private const val BLACK = 0xFF000000.toInt()
    private const val RED = 0xFFD3221A.toInt()

    /** Every notification starts here. The colour is the circle behind the arrow: black, and red only for a halt, an SOS or a crash. */
    fun builder(context: Context, channel: String, halt: Boolean = false): NotificationCompat.Builder =
        NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_stat_convoy).setColor(if (halt) RED else BLACK)

    /**
     * "Asha started a ride", with Join, which opens Convoy with that group and starts your ride. One for each group.
     * [group]: what it's called, if there's more than one it could be.
     */
    fun showInvite(context: Context, invite: Invite, group: String? = null) {
        // The address keeps the groups apart: Android takes two that differ only in their extras for the same one.
        fun activity(what: Int, action: String) = PendingIntent.getActivity(
            context, what,
            Intent(context, MainActivity::class.java).setAction(action).setData(Uri.fromParts("convoy", invite.code, null))
                .putExtra(MainActivity.EXTRA_CODE, invite.code)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val join = activity(10, MainActivity.ACTION_JOIN_RIDE)
        val open = activity(11, MainActivity.ACTION_GROUP)
        val n = builder(context, CH_INVITES)
            .setContentTitle("${invite.name} started a ride")
            .setContentText(if (group == null) "Join to share your location and hear halts." else "In $group. Join to share your location.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(0, "Join", join)
            .setTimeoutAfter(RideInvites.MAX_AGE_MS)
            .build()
        try {
            context.getSystemService(NotificationManager::class.java).notify(invite.code, INVITE_ID, n)
        } catch (_: SecurityException) {
            // Notifications not allowed: nothing to show.
        }
    }

    /**
     * A friend's SOS on a phone without a ride running, with [SosSiren]. Stays until it's dealt with. False if Android
     * won't let it be shown. [code] is the group it's from and [group] what that's called, if there's more than one it could
     * be. [say]: how to sound the alarm instead of with the siren, for a ride with another group.
     */
    fun showSos(context: Context, h: Halt, number: String?, code: String? = null, group: String? = null, say: (() -> Unit)? = null): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled() || nm.getNotificationChannel(CH_SOS)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        // The same push can come twice, and "cancelled" can overtake the SOS itself: then there's nothing to sound.
        nm.activeNotifications.firstOrNull { it.id == sosId(h.id) }?.let { return it.notification.channelId == CH_SOS }
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        // One of each per SOS: two friends' mustn't get each other's number.
        fun activity(what: Int, intent: Intent) =
            PendingIntent.getActivity(context, h.id.hashCode() * 4 + what, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
        fun button(what: Int, next: Intent) = activity(what, SosButtonActivity.intent(context, next))
        val help = Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_HELP)
            .putExtra(MainActivity.EXTRA_UID, h.uid).putExtra(MainActivity.EXTRA_CODE, code).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val n = builder(context, CH_SOS, halt = true)
            .setContentTitle(h.headline())
            .setContentText((if (group == null) "" else "In $group. ") + "Tap for where ${h.name} is, 112 and medical details.")
            .setStyle(NotificationCompat.BigTextStyle()) // all of it, once it's pulled open
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setColorized(true)
            .setWhen(h.ts).setShowWhen(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setAutoCancel(true)
            .setContentIntent(activity(0, help))
            .apply {
                if (number != null) addAction(0, "Call ${h.name}", button(1, PhoneCalls.intent(context, number)))
                if (h.lat != null && h.lng != null) addAction(0, "Navigate", button(2, Nav.intent(context, h.lat, h.lng)))
            }
            .build()
        return try {
            if (say == null) SosAlarmService.alarm(context, sosId(h.id), n)
            else {
                nm.notify(sosId(h.id), n)
                say()
            }
            true
        } catch (_: SecurityException) {
            false
        }
    }

    /** Takes the alarm's place, also if it was swiped away: they may be on their way. */
    fun showSosCancelled(context: Context, h: Halt) {
        val open = PendingIntent.getActivity(context, 13, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = builder(context, CH_INVITES)
            .setContentTitle("${h.name} cancelled the SOS")
            .setContentText("Give them a ring if you're not sure.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .setTimeoutAfter(Thresholds.SOS_VISIBLE_MS)
            .build()
        SosSiren.stop()
        try {
            context.getSystemService(NotificationManager::class.java).notify(sosId(h.id), n)
        } catch (_: SecurityException) {
            // Notifications not allowed: nothing to show.
        }
    }

    fun clearSos(context: Context, id: String) {
        SosSiren.stop() // first: a running service's notification can't be taken away
        context.getSystemService(NotificationManager::class.java).cancel(sosId(id))
    }

    /** Riding now, or joining: every invite is answered. */
    fun clearInvites(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.activeNotifications.filter { it.id == INVITE_ID }.forEach { nm.cancel(it.tag, INVITE_ID) }
    }

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_RIDE, "Ride in progress", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while Convoy is sharing your location"
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERTS, "Halts and group alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Halts, riders stopping or falling behind, new destinations"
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
        nm.createNotificationChannel(
            NotificationChannel(CH_SOS, "A friend's SOS", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "When a friend sends an SOS and you're not riding. Sounds like an alarm, also when the phone is on silent."
                setSound(null, null) // [SosSiren]
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
    }
}
