package app.convoy

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Runs for the duration of a ride: shares GPS position, and watches the group to raise alerts
 * (halts, riders stopping or falling behind, new destination/regroup point).
 * A foreground service, so Android keeps it alive while Google Maps is in front or the screen is off.
 */
class RideService : Service() {
    companion object {
        private const val TAG = "Convoy"
        private const val ACTION_START = "app.convoy.action.START"
        private const val ACTION_STOP = "app.convoy.action.STOP"
        private const val ACTION_HALT = "app.convoy.action.HALT"
        /** Halts sent slightly before the ride started still alert (e.g. you started late). */
        private const val GRACE_MS = 2 * 60_000L

        fun start(context: Context) {
            Ride.prefs.rideActive = true
            ContextCompat.startForegroundService(
                context, Intent(context, RideService::class.java).setAction(ACTION_START)
            )
        }

        fun stop(context: Context) {
            Ride.prefs.rideActive = false
            context.startService(Intent(context, RideService::class.java).setAction(ACTION_STOP))
        }
    }

    private lateinit var fused: FusedLocationProviderClient
    private var scope: CoroutineScope? = null
    private var alerts: Alerts? = null
    private var bubble: HaltBubble? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var running = false
    private var startedAt = 0L

    /** Where we last "settled"; time spent within STILL_RADIUS_M of it counts as stopped. */
    private var anchor: Location? = null

    private val gapArmed = mutableMapOf<String, Boolean>()
    private val stopAnnounced = mutableMapOf<String, Long>()
    private val placeSeen = mutableMapOf<PlaceKind, Long>()
    private val acksAnnounced = mutableSetOf<String>()
    private val cancelAnnounced = mutableSetOf<String>()

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let(::onLocation)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        fused = LocationServices.getFusedLocationProviderClient(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                endRide()
                return START_NOT_STICKY
            }
            ACTION_HALT -> if (running) Ride.sendHalt(Reason.HALT)
            // ACTION_START, or a null intent when Android restarts us after killing the process.
            else -> if (!beginRide()) {
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun beginRide(): Boolean {
        if (running) return true
        // startForegroundService() obliges us to call startForeground() promptly, even if we then bail.
        try {
            ServiceCompat.startForeground(
                this, Notifs.RIDE_ID, rideNotification("Starting…"),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
        } catch (e: Exception) {
            Log.w(TAG, "startForeground failed", e)
            return false
        }
        if (!Ride.prefs.rideActive || Ride.groupCode.value == null || !hasLocationPermission()) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            return false
        }

        running = true
        startedAt = Ride.now()
        Ride.rideActive.value = true
        Ride.setRiding(true)
        requestLocationUpdates()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Convoy:ride")
            .apply { acquire(12 * 60 * 60_000L) }

        alerts = Alerts(this)
        bubble = HaltBubble(this, onHalt = { Ride.sendHalt(Reason.HALT) }, onOpen = ::openApp)

        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = s
        s.launch { Ride.halts.collect { onHalts(it) } }
        s.launch { Ride.acks.collect { onAcks() } }
        s.launch { Ride.dest.collect { onPlace(PlaceKind.DEST, it) } }
        s.launch { Ride.regroup.collect { onPlace(PlaceKind.REGROUP, it) } }
        s.launch {
            combine(AppVisibility.foreground, Ride.bubbleEnabled) { fg, on -> on && !fg }
                .collect { show -> if (show) bubble?.show() else bubble?.hide() }
        }
        s.launch {
            while (isActive) {
                checkRiders()
                updateRideNotification()
                delay(5_000)
            }
        }
        Log.i(TAG, "ride started")
        return true
    }

    private fun endRide() {
        if (running) Ride.setRiding(false)
        Ride.prefs.rideActive = false
        cleanup()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cleanup() {
        running = false
        Ride.rideActive.value = false
        fused.removeLocationUpdates(locationCallback)
        scope?.cancel()
        scope = null
        bubble?.hide()
        bubble = null
        alerts?.shutdown()
        alerts = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        anchor = null
    }

    // --- location ---

    private fun hasLocationPermission() = ContextCompat.checkSelfPermission(
        this, Manifest.permission.ACCESS_FINE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission") // checked in beginRide()
    private fun requestLocationUpdates() {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3_000L)
            .setMinUpdateIntervalMillis(2_000L)
            .build()
        fused.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
    }

    private fun onLocation(loc: Location) {
        Ride.myLocation.value = loc
        // Ignore poor fixes for stop detection so GPS jitter doesn't look like movement.
        if (loc.accuracy <= 50f) {
            val a = anchor
            if (a == null || a.distanceTo(loc) > Thresholds.STILL_RADIUS_M) anchor = loc
        }
        Ride.publishLocation(loc, stillSince = anchor?.time ?: loc.time, battery = batteryPercent())
    }

    private fun batteryPercent(): Int? = getSystemService(BatteryManager::class.java)
        ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        ?.takeIf { it in 0..100 }

    // --- alerts ---

    private fun onHalts(list: List<Halt>) {
        val a = alerts ?: return
        val me = Ride.uid.value
        for (h in list.sortedBy { it.ts }) {
            val recent = h.ts >= startedAt - GRACE_MS
            if (Ride.handledHalts.add(h.id)) {
                if (!recent || h.cancelled) continue
                if (h.uid == me) {
                    val queued = if (Ride.connected.value) "" else " No signal: it will go out when you're back online."
                    a.confirm("${h.reason.label} call sent.$queued")
                    continue
                }
                Ride.ack(h.id)
                val where = Geo.spoken(Ride.myLocation.value, h.lat, h.lng)
                a.alarm("${h.reason.spoken(h.name)} $where", urgent = h.reason == Reason.SOS)
                a.notify(
                    "${h.reason.emoji} ${h.name}: ${h.reason.label}",
                    Geo.describe(Ride.myLocation.value, h.lat, h.lng) ?: "Tap to open Convoy",
                )
            } else if (h.cancelled && recent && h.uid != me && cancelAnnounced.add(h.id)) {
                a.confirm("${h.name} cancelled the ${h.reason.label.lowercase()} call.")
            }
        }
    }

    /** Tell the rider who called a halt as each friend's phone receives it. */
    private fun onAcks() {
        val me = Ride.uid.value ?: return
        val acks = Ride.acks.value
        for (h in Ride.halts.value) {
            if (h.uid != me || h.ts < startedAt - GRACE_MS) continue
            for (uid in acks[h.id]?.keys.orEmpty()) {
                if (uid == me || !acksAnnounced.add("${h.id}/$uid")) continue
                alerts?.say("${Ride.riders.value[uid]?.name ?: "Someone"} got it.")
            }
        }
    }

    private fun onPlace(kind: PlaceKind, p: Place?) {
        if (p == null) {
            placeSeen.remove(kind)
            return
        }
        val previous = placeSeen.put(kind, p.ts)
        if (previous == p.ts || p.ts < startedAt || p.by == Ride.uid.value) return
        val by = p.byName ?: "the group"
        alerts?.chime("New ${kind.spoken} from $by: ${p.label}. ${Geo.spoken(Ride.myLocation.value, p.lat, p.lng)}")
        alerts?.notify("New ${kind.spoken}: ${p.label}", "Set by $by. Open Convoy to navigate.")
    }

    /** Runs every few seconds: has anyone stopped for a while, or drifted far away? */
    private fun checkRiders() {
        val me = Ride.myLocation.value ?: return
        val myId = Ride.uid.value
        val now = Ride.now()
        val iAmMoving = me.hasSpeed() && me.speed > 5f && now - me.time < 30_000
        for (r in Ride.riders.value.values) {
            if (r.uid == myId || !r.riding || r.lat == null || r.lng == null) continue
            if (now - r.ts > Thresholds.STALE_MS) continue
            val d = Geo.distanceM(me.latitude, me.longitude, r.lat, r.lng)

            // Only alert about a gap after they've been close, so a friend still on the way
            // to the meeting point doesn't set it off.
            if (d < Thresholds.GAP_REARM_M) {
                gapArmed[r.uid] = true
            } else if (d > Thresholds.GAP_ALERT_M && gapArmed[r.uid] == true) {
                gapArmed[r.uid] = false
                alerts?.chime("${r.name} is ${Geo.spoken(me, r.lat, r.lng)}")
                alerts?.notify("${r.name} is far from you", Geo.describe(me, r.lat, r.lng) ?: "")
            }

            // Stopped while I'm still riding: maybe a breakdown or a fall. Once per stop.
            val since = r.stillSince
            if (since != null && iAmMoving && now - since > Thresholds.STOPPED_ALERT_MS &&
                stopAnnounced[r.uid] != since
            ) {
                stopAnnounced[r.uid] = since
                val mins = (now - since) / 60_000
                alerts?.alarm(
                    "${r.name} has been stopped for $mins minutes, ${Geo.spoken(me, r.lat, r.lng)}",
                    urgent = false,
                )
                alerts?.notify("${r.name} has stopped", "$mins min · ${Geo.describe(me, r.lat, r.lng) ?: ""}")
            }
        }
    }

    // --- notification ---

    private fun updateRideNotification() {
        getSystemService(NotificationManager::class.java)
            .notify(Notifs.RIDE_ID, rideNotification(groupSummary()))
    }

    private fun groupSummary(): String {
        val me = Ride.myLocation.value
        val myId = Ride.uid.value
        val now = Ride.now()
        val others = Ride.riders.value.values.filter { it.uid != myId && it.riding }
        if (others.isEmpty()) return "No one else is riding yet"
        return others.joinToString(" · ") { r ->
            if (now - r.ts > Thresholds.STALE_MS) "${r.name}: no signal"
            else Geo.describe(me, r.lat, r.lng)?.let { "${r.name} $it" } ?: r.name
        }
    }

    private fun rideNotification(text: String): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val halt = PendingIntent.getService(
            this, 1, Intent(this, RideService::class.java).setAction(ACTION_HALT), flags
        )
        val stop = PendingIntent.getService(
            this, 2, Intent(this, RideService::class.java).setAction(ACTION_STOP), flags
        )
        return NotificationCompat.Builder(this, Notifs.CH_RIDE)
            .setSmallIcon(R.drawable.ic_stat_convoy)
            .setContentTitle("Riding · group ${Ride.groupCode.value ?: ""}")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, "🛑 HALT", halt)
            .addAction(0, "End ride", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun openApp() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        )
    }
}
