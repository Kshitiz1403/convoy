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
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.location.Location
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * Runs for the duration of a ride: shares GPS position, feeds group updates to [AlertEngine],
 * and carries out the alerts it decides on.
 * A foreground service, so Android keeps it alive while Google Maps is in front or the screen is off.
 */
class RideService : Service() {
    companion object {
        private const val ACTION_START = "app.convoy.action.START"
        private const val ACTION_STOP = "app.convoy.action.STOP"
        private const val ACTION_HALT = "app.convoy.action.HALT"
        private const val ACTION_CRASH_OK = "app.convoy.action.CRASH_OK"
        private const val ACTION_CRASH_SOS = "app.convoy.action.CRASH_SOS"
        private const val ACTION_CANCEL_HALT = "app.convoy.action.CANCEL_HALT"
        private const val CRASH_COUNTDOWN_S = 30
        private const val HALT_COUNTDOWN_S = 5
        private const val CRASH_NOTIFICATION_ID = 7
        private const val CANCEL_TAG = ":cancelled"
        private const val PROMPT_AFTER_LEAVING_MS = 5 * 60_000L
        /** A change of the route comes in parts, all within this. */
        private const val ROUTE_SETTLES_MS = 2_000L
        /** Not "one hundred and twelve". */
        private const val EMERGENCY_SPOKEN = "1 1 2"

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

        /** "I'm OK" during a crash countdown: no SOS. */
        fun crashOk(context: Context) {
            context.startService(Intent(context, RideService::class.java).setAction(ACTION_CRASH_OK))
        }

        /** Skip the rest of the crash countdown and send the SOS. */
        fun crashSosNow(context: Context) {
            context.startService(Intent(context, RideService::class.java).setAction(ACTION_CRASH_SOS))
        }

        /** Stop a halt called from the intercom while it's still counting down. */
        fun cancelHaltCountdown(context: Context) {
            context.startService(Intent(context, RideService::class.java).setAction(ACTION_CANCEL_HALT))
        }
    }

    private lateinit var fused: FusedLocationProviderClient
    private var scope: CoroutineScope? = null
    private var engine: AlertEngine? = null
    private var alerts: Alerts? = null
    /** Plays what friends say ([Talk]). */
    private var voices: VoicePlayer? = null
    private var bubble: HaltBubble? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var running = false

    // Crash detection: only while a ride runs, and only when turned on in Settings.
    private var crashDetector: CrashDetector? = null
    private var crashOverlay: CrashOverlay? = null
    private var crashCountdown: Job? = null

    // Halt from the intercom: only while a ride runs, and only when turned on in Settings.
    private var intercom: IntercomButtons? = null
    private var haltCountdown: Job? = null

    // For the past rides: this phone's ride, added up fix by fix, everyone's path, and where the group was headed.
    private var recorder: RideRecorder? = null
    private val destinations = mutableListOf<Place>()
    private val stopsSeen = mutableMapOf<String, Place>()
    private var ticks = 0

    // The route: notices when this rider gets to the group's places and leaves them, and leads to the next one.
    private var stopWatch = StopWatch()
    /** Until when the notification for the next place stays, once they're riding again. */
    private var promptUntil = 0L

    // SOS by text, from this phone's SIM: to my own contacts, and to friends whose phone doesn't confirm it in time.
    private var sosTexting: SosTexting? = null
    private var outbox: SmsOutbox? = null
    /** Who each texted SOS went to (by SOS id), so a cancellation reaches the same people. */
    private var textedTo: Map<String, List<SosContact>>
        get() = Ride.prefs.sosTextedTo
        set(v) { Ride.prefs.sosTextedTo = v }
    private val accelListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val (x, y, z) = e.values
            crashDetector?.onAcceleration(sqrt(x * x + y * y + z * z) / CrashDetector.G, SystemClock.elapsedRealtime())
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    /** Where we last "settled"; time spent within STILL_RADIUS_M of it counts as stopped. */
    private var anchor: Location? = null

    // Saving power: see [Power].
    private var pace = Pace.RIDING
    private var movedAt = 0L
    private var sharedAt = 0L
    private var lowBattery = false
    /** The battery when this ride began; null if it has been on a charger since, or that's not known. */
    private var batteryAtStart: Int? = null
    private var batteryReadAt = 0L
    private var notificationText = ""
    private val motion = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent?) {
            movedAt = System.currentTimeMillis()
            updatePace()
        }
    }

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
            ACTION_CRASH_OK -> crashOk()
            ACTION_CRASH_SOS -> crashSosNow()
            ACTION_CANCEL_HALT -> cancelHaltCountdown()
            // ACTION_START, or a null intent when Android restarts us after killing the process.
            else -> if (!beginRide(userStarted = intent?.action == ACTION_START)) {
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

    /** [userStarted]: the rider tapped Start or Join (not Android restarting the service). */
    private fun beginRide(userStarted: Boolean): Boolean {
        if (running) return true
        // startForegroundService() obliges us to call startForeground() promptly, even if we then bail.
        try {
            ServiceCompat.startForeground(
                this, Notifs.RIDE_ID, rideNotification("Starting…"),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
        } catch (e: Exception) {
            Diag.error("startForeground failed", e)
            return false
        }
        if (!Ride.prefs.rideActive || Ride.groupCode.value == null || !hasLocationPermission()) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            return false
        }

        running = true
        pace = Pace.RIDING
        movedAt = 0
        sharedAt = 0
        lowBattery = false
        batteryAtStart = batteryPercent().takeIf { !charging() }
        batteryReadAt = System.currentTimeMillis()
        val e = AlertEngine(startedAt = Ride.now(), handledHalts = Ride.handledHalts)
        engine = e
        Ride.rideActive.value = true
        // First one out invites the rest (the Cloud Function pushes it to their phones).
        if (userStarted && RideInvites.shouldAnnounce(Ride.riders.value, Ride.uid.value, Ride.now())) {
            Ride.announceRide()
            Diag.log("ride invite sent to the group")
        }
        Ride.setRiding(true)
        Notifs.clearInvites(this) // riding now: any invite is answered
        requestLocationUpdates()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Convoy:ride")
            .apply { acquire(12 * 60 * 60_000L) }

        alerts = Alerts(this)
        beginRecording(userStarted)
        sosTexting = SosTexting(startedAt = Ride.now())
        outbox = SmsOutbox(
            this,
            onAllSent = { tag ->
                Diag.log("SOS texts sent")
                textedTo[tag]?.let { showTexted(tag, "Texted ${SosText.who(it)}") }
                alerts?.say(if (tag.endsWith(CANCEL_TAG)) "Texted that your SOS is cancelled." else "Your SOS has been texted.")
            },
            onFirstFailure = { alerts?.say("No mobile network. Convoy will keep trying to text your SOS.") },
        )
        bubble = HaltBubble(
            this, onHalt = { Ride.sendHalt(Reason.HALT) }, onOpen = ::openApp, onCancelCountdown = ::cancelHaltCountdown,
        )

        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = s
        Talk.onSent = { online ->
            if (online) alerts?.tick() else alerts?.say("No signal. It goes out if you're back online soon.")
        }
        voices = alerts?.let { VoicePlayer(this, it) }
        s.launch {
            Ride.talkOn.collectLatest { on ->
                if (on) {
                    Talk.listen(this@RideService)
                    voices?.run()
                } else Talk.stop()
            }
        }
        s.launch { Talk.state.collect { intercom?.notAPress() } }
        s.launch {
            Ride.halts.collect { perform(e.onHalts(it, Ride.uid.value, myFix(), Ride.connected.value)) }
        }
        s.launch {
            // Loud in the helmet, like one from this ride's group. What to do about it is on the notification.
            Ride.sosElsewhere.collect { h ->
                if (h.cancelled) alerts?.say("${h.name} cancelled the SOS.")
                else {
                    voices?.interrupt()
                    alerts?.alarm("${h.spoken()} That's in another group.", urgent = true)
                }
            }
        }
        s.launch {
            Ride.calls.collect { perform(e.onCalls(it, Ride.uid.value, myFix(), Ride.connected.value, Ride.now())) }
        }
        s.launch {
            Ride.acks.collect { perform(e.onAcks(Ride.halts.value, it, Ride.riders.value, Ride.uid.value)) }
        }
        s.launch {
            Ride.dest.collect { if (it != null) destinations += it }
        }
        s.launch { Ride.regroup.collect { perform(e.onPlace(PlaceKind.REGROUP, it, Ride.uid.value, myFix())) } }
        s.launch {
            Ride.stops.collect { stops -> for (p in stops) stopsSeen[p.id] = p }
        }
        s.launch {
            // A new destination can take the stops with it. They're heard of one after the other, and said as one thing.
            combine(Ride.dest, Ride.stops) { _, _ -> Ride.now() - Ride.routeChangedAt < 3_000 }.collectLatest { mine ->
                delay(ROUTE_SETTLES_MS)
                perform(e.onRoute(Ride.route(), Ride.uid.value, myFix(), mine))
            }
        }
        s.launch {
            Ride.visits.collect { perform(e.onVisits(Ride.route(), Ride.riders.value, Ride.uid.value, Ride.now())) }
        }
        s.launch {
            Ride.odoStart.collect {
                recorder?.odoStart = it
                saveRecording()
            }
        }
        s.launch { Ride.crashDetection.collect { on -> if (on) startCrashDetection() else stopCrashDetection() } }
        s.launch { Ride.intercomHalt.collect { checkIntercom() } }
        s.launch {
            Ride.savePower.collect {
                checkBattery()
                updatePace()
            }
        }
        s.launch {
            // Over other apps, whenever Convoy itself isn't on screen.
            AppVisibility.foreground.collect { fg -> if (fg) bubble?.hide() else bubble?.show() }
        }
        s.launch {
            while (isActive) {
                val route = Ride.route()
                perform(e.checkRiders(Ride.riders.value, Ride.uid.value, myFix(), Ride.now(), route.places))
                updatePrompt(route)
                if (Ride.fuelOn.value) {
                    val askedFor = Ride.halts.value.any { it.reason == Reason.FUEL && !it.cancelled && Ride.now() - it.ts < 30 * 60_000L }
                    perform(e.checkFuel(Ride.fuel.value, Ride.riddenM.value, anchor?.time, askedFor, System.currentTimeMillis()))
                    perform(e.checkFriendsFuel(Ride.riders.value, Ride.uid.value, Ride.now()))
                }
                recorder?.let { r ->
                    perform(e.checkBreak(r.onTheRoadMs(System.currentTimeMillis()), Ride.prefs.breakEveryMin * 60_000L, route, Ride.uid.value, myFix(), Ride.now()))
                }
                sosTexting?.let { s ->
                    for (due in s.due(Ride.halts.value, Ride.uid.value, Ride.now())) textSos(due)
                    for (h in s.cancelledAfterTexting(Ride.halts.value, textedTo.keys)) textSosCancelled(h)
                }
                outbox?.retryDue()
                if (++ticks % 6 == 0) {
                    saveRecording()
                    Talk.tidy()
                }
                crashDetector?.let { d ->
                    d.check(SystemClock.elapsedRealtime())?.let(::onCrash)
                    Ride.prefs.lastRideStrongestG = d.strongestG.toFloat()
                }
                checkIntercom()
                checkBattery()
                updatePace()
                updateRideNotification()
                delay(5_000)
            }
        }
        Diag.log("ride started")
        return true
    }

    private fun endRide() {
        Power.used(batteryAtStart, batteryPercent(), System.currentTimeMillis() - batteryReadAt)?.let {
            Ride.prefs.lastRideBattery = it
            Diag.log("battery used: $it")
        }
        keepRide()
        if (running) {
            Ride.setRiding(false)
            FamilyLink.rideOver()
        }
        Ride.prefs.rideActive = false
        cleanup()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        Diag.log("ride ended")
    }

    private fun cleanup() {
        running = false
        Ride.rideActive.value = false
        fused.removeLocationUpdates(locationCallback)
        waitForMotion(false)
        Ride.lastBitOfBattery.value = false
        notificationText = ""
        Talk.stop()
        Talk.onSent = null
        scope?.cancel()
        scope = null
        voices = null
        engine = null
        bubble?.hide()
        bubble = null
        stopWatch = StopWatch()
        promptUntil = 0
        stopCrashDetection()
        endCrashCountdown()
        endHaltCountdown()
        intercom?.stop()
        intercom = null
        recorder = null
        Ride.rideLog = null
        Ride.odoStart.value = null
        Ride.askOdometer.value = false
        outbox?.close()
        outbox = null
        sosTexting = null
        Ride.sosTexted.value = emptyMap()
        alerts?.shutdown()
        alerts = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        anchor = null
    }

    private fun perform(actions: List<AlertAction>) {
        val a = alerts ?: return
        for (action in actions) {
            Diag.log("alert: $action")
            when (action) {
                is AlertAction.Alarm -> {
                    voices?.interrupt()
                    a.alarm(action.spoken, action.urgent)
                    a.notify(action.title, action.text, lasting = true, halt = action.halt)
                }
                is AlertAction.Chime -> {
                    a.chime(action.spoken)
                    if (action.notify) a.notify(action.title, action.text, lasting = action.fuel, opens = if (action.fuel) MainActivity.ACTION_FUEL else null)
                }
                is AlertAction.Say -> if (action.vibrate) a.confirm(action.spoken) else a.say(action.spoken)
                is AlertAction.Ack -> Ride.ack(action.haltId)
            }
        }
    }

    // --- past rides ---

    /**
     * Android restarting Convoy mid-ride carries on the same ride, and so does tapping Start soon after
     * Convoy was killed. Otherwise Start begins a new one, and what's left of the last is kept first.
     */
    private fun beginRecording(userStarted: Boolean) {
        val now = System.currentTimeMillis()
        val files = RideInProgress(filesDir)
        val unfinished = files.recorder()?.takeIf {
            now - it.lastAt < PastRides.SAME_RIDE_MS || (!userStarted && now - it.startedAt < 12 * 60 * 60_000L)
        }?.takeIf { files.log(it.startedAt).group.let { g -> g == null || g == Ride.groupCode.value } } // that one was with another group
        if (unfinished == null) {
            PastRides.keepUnfinished(::colorOf, force = true)
            files.clear()
            FamilyLink.rideBegins()
            Usage.rideBegun()
        }
        val r = unfinished ?: RideRecorder(now)
        recorder = r
        Ride.riding(r.distanceM)
        Ride.odoStart.value = r.odoStart
        Ride.askOdometer.value = userStarted && unfinished == null && Ride.prefs.odometerOn
        Ride.rideLog = files.log(r.startedAt).apply { if (group == null) group = Ride.groupCode.value }
        destinations.clear()
        stopsSeen.clear()
    }

    private fun saveRecording() {
        bestEffort { recorder?.let(RideInProgress(filesDir)::save) }
        bestEffort { Ride.rideLog?.save() }
    }

    /** The ride is over (the rider ended it): keep it and show it, unless it went nowhere. */
    private fun keepRide() {
        val r = recorder ?: return
        val log = Ride.rideLog ?: return
        val end = System.currentTimeMillis()
        val halts = Ride.halts.value.count { !it.cancelled && it.ts in r.startedAt..end }
        // The destination names the ride if they got there, else the last stop they got to.
        val places = stopsSeen.values.sortedBy { it.order } + destinations
        val (ride, trails) = PastRides.finish(r, log, end, halts, places, ::colorOf)
        val s = ride.part.summary
        Diag.log("ride: ${RideText.distance(s.distanceM)} in ${RideText.duration(s.endedAt - s.startedAt)}, ${trails.size} trail(s)")
        try {
            if (PastRides.add(ride, trails)) {
                PastRides.ended.value = ride.part.id
                PastRides.open.value = ride.part.id
            }
            RideInProgress(filesDir).clear()
            Ride.addRidden(r.distanceM)
            Usage.ridden(end - r.startedAt, r.distanceM)
        } catch (e: Exception) {
            // Storage full, say. What was recorded so far stays, and is tried again later.
            Diag.error("couldn't keep the ride", e)
        }
    }

    /** The colour a rider has on the map now. */
    private fun colorOf(uid: String): String =
        riderColor(if (uid == RideLog.ME) Ride.uid.value ?: uid else uid, Ride.riders.value.keys.sorted())

    // --- the route ---

    private fun checkRoute(loc: Location) {
        val me = Ride.uid.value ?: return
        if (Ride.visits.value == null) return // not known yet where they've been: it would count as arriving again
        val still = anchor?.let { loc.time - it.time } ?: 0L
        val event = stopWatch.onFix(
            Ride.route(), me, loc.latitude, loc.longitude, if (loc.hasSpeed()) loc.speed else null, still,
        ) ?: return
        val now = Ride.now()
        val p = event.place
        when (event) {
            is StopEvent.Reached -> {
                event.leaving?.let { Ride.recordVisit(it, it.visits[me]?.copy(left = now)) }
                for (s in event.skipped) Ride.recordVisit(s, Visit(left = now))
                Ride.recordVisit(p, Visit(at = now))
                alerts?.clearPassing()
            }
            is StopEvent.Left -> Ride.recordVisit(p, p.visits[me]?.copy(left = now))
            is StopEvent.Passed -> Ride.recordVisit(p, Visit(left = now))
        }
        Diag.log("route: ${event.javaClass.simpleName.lowercase()} ${p.kind.key}")
        val route = Ride.route()
        engine?.let { perform(it.onStop(event, route, Ride.riders.value, me, myFix(), Ride.connected.value, now)) }
        promptUntil = if (p.kind == PlaceKind.DEST) 0 else now + PROMPT_AFTER_LEAVING_MS
        updatePrompt(route)
    }

    /** While they're at a stop, and for a few minutes after it. Not at the destination: there's nowhere to send them. */
    private fun updatePrompt(route: Route) {
        val me = Ride.uid.value ?: return
        val now = Ride.now()
        val at = route.at(me)
        val show = if (at != null) at.kind != PlaceKind.DEST else now < promptUntil
        alerts?.promptNext(if (show) NextPrompt.of(route, Ride.riders.value, me, Ride.connected.value, now) else null)
    }

    // --- SOS by text ---

    /** Text my SOS, with its time and my location, to whoever it's due for. */
    private fun textSos(due: SosTextDue) {
        val o = outbox ?: return
        val h = due.sos
        val got = Ride.acks.value[h.id].orEmpty().keys - Ride.uid.value.orEmpty()
        /** Time's up and no friend's phone has it: they should know that, whatever happens with the texts. */
        val nobody = if (due.friends && got.isEmpty()) "Your SOS hasn't reached anyone's phone yet." else null
        if (!Ride.prefs.sosTexts) {
            if (nobody != null) {
                Diag.log("SOS not confirmed by anyone; SOS texts are off")
                alerts?.say("$nobody If you can, call $EMERGENCY_SPOKEN.")
            }
            return
        }
        val already = textedTo[h.id].orEmpty()
        val people = SosText.recipients(
            (if (due.contacts) SosContacts.parse(Ride.prefs.sosContacts) else emptyList()) +
                (if (due.friends) SosText.friends(Ride.riders.value.values, Ride.uid.value, got) else emptyList()),
            Ride.prefs.phone, already,
        )
        when {
            people.isEmpty() -> if (nobody != null && already.isEmpty()) {
                Diag.log("SOS not confirmed by anyone, and no numbers to text")
                alerts?.say("$nobody There are no numbers to text it to. If you can, call $EMERGENCY_SPOKEN.")
            }
            !o.canSend() -> {
                Diag.log("SOS not texted: that isn't allowed")
                alerts?.say("${nobody.orEmpty()} Convoy isn't allowed to send texts.".trim())
            }
            else -> {
                val loc = Ride.myLocation.value
                val body = SosText.message(
                    Ride.prefs.name, h.crash, sosAt = h.ts,
                    lat = loc?.latitude ?: h.lat, lng = loc?.longitude ?: h.lng, fixAt = loc?.time ?: h.ts,
                )
                textedTo += (h.id to already + people)
                showTexted(h.id, "Texting ${SosText.who(already + people)}")
                o.send(h.id, people.map { it.number }, body)
                Diag.log("SOS: texting ${people.size} number(s), ${got.size} phone(s) have it")
                alerts?.confirm("${nobody.orEmpty()} Texting your SOS to ${SosText.who(people)}.".trim())
            }
        }
    }

    private fun showTexted(id: String, text: String) { Ride.sosTexted.value += (id to text) }

    private fun textSosCancelled(h: Halt) {
        val people = textedTo[h.id] ?: return
        textedTo -= h.id
        outbox?.send(h.id + CANCEL_TAG, people.map { it.number }, SosText.cancelled(Ride.prefs.name, at = Ride.now()))
        Diag.log("SOS cancelled after texting: telling ${people.size} number(s)")
    }

    // --- crash detection ---

    private fun startCrashDetection() {
        if (crashDetector != null) return
        val sensors = getSystemService(SensorManager::class.java) ?: return
        val accel = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        val d = CrashDetector(CrashDetector.thresholdFor(accel.maximumRange))
        crashDetector = d
        Ride.prefs.lastRideStrongestG = 0f
        listenForJolts()
        Diag.log("crash detection on: impact ${"%.1f".format(d.impactG)} g")
    }

    /** Not while parked: a crash needs speed. But only if the motion sensor will say when that's over. */
    private fun listenForJolts() {
        val sensors = getSystemService(SensorManager::class.java) ?: return
        sensors.unregisterListener(accelListener)
        val accel = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        val off = pace == Pace.PARKED && sensors.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION) != null
        if (crashDetector != null && !off) sensors.registerListener(accelListener, accel, SensorManager.SENSOR_DELAY_GAME)
    }

    private fun stopCrashDetection() {
        val d = crashDetector ?: return
        getSystemService(SensorManager::class.java)?.unregisterListener(accelListener)
        Ride.prefs.lastRideStrongestG = d.strongestG.toFloat()
        crashDetector = null
    }

    /** A likely crash: count down out loud, with I'm OK on screen, then send an SOS. */
    private fun onCrash(c: Crash) {
        val s = scope ?: return
        Diag.log("crash suspected: ${"%.1f".format(c.peakG)} g, then no movement")
        endHaltCountdown()
        crashCountdown?.cancel()
        crashCountdown = s.launch {
            for (left in CRASH_COUNTDOWN_S downTo 1) {
                Ride.crashCountdown.value = left
                showCrashPrompt(left)
                when (left) {
                    CRASH_COUNTDOWN_S -> alerts?.alarm(
                        "Crash detected. Sending an SOS to your group in $left seconds. Tap I'm OK if you're fine.", urgent = true,
                    )
                    15 -> alerts?.alarm("SOS in $left seconds. Tap I'm OK if you're fine.", urgent = false)
                }
                delay(1_000)
            }
            endCrashCountdown()
            Diag.log("crash SOS sent")
            Ride.sendHalt(Reason.SOS, crash = true)
        }
    }

    private fun crashOk() {
        if (crashCountdown?.isActive != true) return
        endCrashCountdown()
        Diag.log("crash countdown cancelled: rider is OK")
        alerts?.confirm("OK. No SOS sent.")
    }

    private fun crashSosNow() {
        if (crashCountdown?.isActive != true) return
        endCrashCountdown()
        Diag.log("crash SOS sent early by the rider")
        Ride.sendHalt(Reason.SOS, crash = true)
    }

    private fun endCrashCountdown() {
        crashCountdown?.cancel()
        crashCountdown = null
        Ride.crashCountdown.value = null
        crashOverlay?.hide()
        crashOverlay = null
        getSystemService(NotificationManager::class.java).cancel(CRASH_NOTIFICATION_ID)
    }

    /** The countdown where the rider can reach it: over other apps if Convoy isn't in front, and as a notification. */
    private fun showCrashPrompt(secondsLeft: Int) {
        if (AppVisibility.foreground.value) {
            crashOverlay?.hide() // Convoy shows its own, bigger countdown
            crashOverlay = null
        } else {
            val o = crashOverlay ?: CrashOverlay(this, onOk = ::crashOk, onSosNow = ::crashSosNow).also { crashOverlay = it }
            o.show(secondsLeft)
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val ok = PendingIntent.getService(this, 3, Intent(this, RideService::class.java).setAction(ACTION_CRASH_OK), flags)
        val sos = PendingIntent.getService(this, 4, Intent(this, RideService::class.java).setAction(ACTION_CRASH_SOS), flags)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val n = Notifs.builder(this, Notifs.CH_ALERTS, halt = true)
            .setContentTitle("Crash detected")
            .setContentText("$secondsLeft seconds to an SOS to your group")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "I'm OK", ok)
            .addAction(0, "Send SOS now", sos)
            .build()
        try {
            getSystemService(NotificationManager::class.java).notify(CRASH_NOTIFICATION_ID, n)
        } catch (_: SecurityException) {
            // Notifications not allowed: the alarm, speech and the on-screen countdown still work.
        }
    }

    // --- halt from the intercom ---

    /** Starts or stops listening to the intercom's button: the setting or Android's permission may have changed. */
    private fun checkIntercom() {
        if (!Ride.intercomHalt.value || !MediaAccess.allowed(this)) {
            if (intercom != null) endHaltCountdown()
            intercom?.stop()
            intercom = null
            return
        }
        val i = intercom ?: IntercomButtons(
            this, onHalt = ::startHaltCountdown, onPress = ::onIntercomPress,
            onAsk = { alerts?.say(WhereIsEveryone.spoken(Ride.riders.value.values, Ride.uid.value, myFix(), Ride.now())) },
        ).also { intercom = it }
        if (i.start()) i.tidy()
    }

    /** Count down out loud, with the music silent, then call a halt. */
    private fun startHaltCountdown() {
        val s = scope ?: return
        if (haltCountdown?.isActive == true || crashCountdown?.isActive == true) return
        val since = Ride.now()
        // Called by hand meanwhile (the bubble, the app): no second one.
        fun alreadyCalled() = Ride.halts.value.any { it.uid == Ride.uid.value && !it.cancelled && it.ts >= since }
        intercom?.hold()
        Diag.log("halt countdown")
        haltCountdown = s.launch {
            alerts?.countdown("Calling a halt in $HALT_COUNTDOWN_S seconds. Press play to cancel.")
            for (left in HALT_COUNTDOWN_S downTo 1) {
                if (alreadyCalled()) break
                // Always a full 3 seconds to press after hearing how, even if Convoy had other things to say first.
                if (left == 3) alerts?.awaitQuiet()
                Ride.haltCountdown.value = left
                bubble?.countdown(left)
                if (left <= 3) alerts?.tick()
                // The first second is longer: the sentence takes a moment to start.
                delay(if (left == HALT_COUNTDOWN_S) 2_000 else 1_000)
            }
            Ride.haltCountdown.value = null
            bubble?.countdown(null)
            if (!alreadyCalled()) {
                Diag.log("halt sent from the intercom")
                Ride.sendHalt(Reason.HALT)
                Usage.count(Use.INTERCOM_HALT)
            }
            // The music waits for "Halt call sent."
            delay(500)
            alerts?.awaitQuiet()
            alerts?.countdownOver()
            intercom?.letGo()
        }
    }

    /** Any press during the countdown cancels it. After it, the rider just wants the music back. */
    private fun onIntercomPress() {
        if (Ride.haltCountdown.value != null) cancelHaltCountdown() else endHaltCountdown()
    }

    private fun cancelHaltCountdown() {
        if (Ride.haltCountdown.value == null) return
        endHaltCountdown()
        Diag.log("halt countdown cancelled")
        alerts?.cutIn("Halt cancelled.")
    }

    private fun endHaltCountdown() {
        haltCountdown?.cancel()
        haltCountdown = null
        Ride.haltCountdown.value = null
        bubble?.countdown(null)
        alerts?.countdownOver()
        intercom?.letGo()
    }

    // --- location ---

    private fun myFix(): Fix? = Ride.myLocation.value?.toFix()

    private fun hasLocationPermission() = ContextCompat.checkSelfPermission(
        this, Manifest.permission.ACCESS_FINE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission") // checked in beginRide()
    private fun requestLocationUpdates() {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, pace.everyMs)
            .setMinUpdateIntervalMillis(pace.atMostEveryMs)
            .build()
        fused.requestLocationUpdates(request, locationCallback, Looper.getMainLooper()) // replaces the one before
    }

    // --- saving power ---

    private fun updatePace() {
        if (!running) return
        // By the fixes themselves: none at all (a tunnel) isn't standing still.
        val still = (Ride.myLocation.value?.time ?: 0) - (anchor?.time ?: return)
        val new = Power.pace(Ride.savePower.value, still, System.currentTimeMillis() - movedAt, lowBattery, crashDetector != null)
        if (new == pace) return
        pace = new
        Diag.log("pace: ${new.name.lowercase()}")
        if (hasLocationPermission()) requestLocationUpdates()
        waitForMotion(new == Pace.PARKED)
        listenForJolts()
        sharedAt = 0 // tell the group where that was
    }

    /** One trigger each time it's asked for. Phones without this sensor notice by the next fix, half a minute later at most. */
    private fun waitForMotion(on: Boolean) {
        val sensors = getSystemService(SensorManager::class.java) ?: return
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION) ?: return
        sensors.cancelTriggerSensor(motion, sensor)
        if (on) sensors.requestTriggerSensor(motion, sensor)
    }

    private fun charging(): Boolean = getSystemService(BatteryManager::class.java)?.isCharging == true

    private fun checkBattery() {
        val charging = charging()
        if (charging) batteryAtStart = null
        val percent = batteryPercent()
        val low = Power.low(Ride.savePower.value, lowBattery, percent, charging)
        if (low == lowBattery) return
        lowBattery = low
        Ride.lastBitOfBattery.value = low
        if (low) perform(listOf(AlertAction.Say("Your phone is at $percent percent. Convoy is saving power now. Charge it if you can.", vibrate = true)))
    }

    private fun shareLocation(loc: Location) {
        val now = System.currentTimeMillis()
        val watched = Power.watched(Ride.riders.value, Ride.uid.value, Ride.now())
        val everyMs = Power.shareEveryMs(Ride.savePower.value, pace, watched, lowBattery)
        FamilyLink.update(loc, stillSince = anchor?.time, battery = batteryPercent(), everyMs = everyMs)
        if (now - sharedAt < everyMs) return
        sharedAt = now
        Ride.publishLocation(loc, stillSince = anchor?.time ?: loc.time, battery = batteryPercent())
    }

    private fun onLocation(loc: Location) {
        Ride.myLocation.value = loc
        recorder?.onFix(
            loc.latitude, loc.longitude,
            speedMs = if (loc.hasSpeed()) loc.speed.toDouble() else null,
            accuracyM = if (loc.hasAccuracy()) loc.accuracy else null,
            at = loc.time,
        )
        recorder?.let { Ride.riding(it.distanceM) }
        if (loc.accuracy <= 30f) Ride.rideLog?.add(RideLog.ME, Ride.prefs.name, loc.latitude, loc.longitude, loc.time)
        if (loc.hasSpeed()) crashDetector?.onSpeed(loc.speed.toDouble(), SystemClock.elapsedRealtime())
        // Ignore poor fixes for stop detection so GPS jitter doesn't look like movement.
        if (loc.accuracy <= 50f) {
            val a = anchor
            if (a == null || a.distanceTo(loc) > Thresholds.STILL_RADIUS_M) anchor = loc
        }
        if (loc.hasSpeed() && loc.speed >= Power.MOVING_MS) movedAt = System.currentTimeMillis()
        updatePace()
        shareLocation(loc)
        if (loc.accuracy <= 50f) checkRoute(loc)
    }

    private fun batteryPercent(): Int? = getSystemService(BatteryManager::class.java)
        ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        ?.takeIf { it in 0..100 }

    // --- notification ---

    private fun updateRideNotification() {
        val text = groupSummary()
        if (text == notificationText) return
        notificationText = text
        getSystemService(NotificationManager::class.java).notify(Notifs.RIDE_ID, rideNotification(text))
    }

    private fun groupSummary(): String {
        val me = myFix()
        val myId = Ride.uid.value
        val now = Ride.now()
        val others = Ride.riders.value.values.filter { it.uid != myId && it.riding }
        if (others.isEmpty()) return "No one else is riding yet"
        return others.joinToString(", ") { r ->
            if (now - r.ts > Thresholds.STALE_MS) "${r.name} no signal"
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
        return Notifs.builder(this, Notifs.CH_RIDE)
            .setContentTitle(listOfNotNull("Riding", Ride.groupCode.value?.let { "group $it" }).joinToString(", "))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, "Halt", halt)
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
