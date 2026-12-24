package app.convoy

import android.content.Context
import android.location.Location
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.MutableData
import com.google.firebase.database.Query
import com.google.firebase.database.ServerValue
import com.google.firebase.database.Transaction
import com.google.firebase.database.ValueEventListener
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** A friend from a group that isn't open, and what they called there. */
data class Elsewhere(val code: String, val uid: String, val rider: Rider? = null, val halts: List<Halt> = emptyList())

/**
 * Group state shared by the UI and the ride service, kept in sync with Firebase Realtime Database.
 *
 * Database layout:
 *   groups/{code}/meta                  {createdAt, createdBy}
 *   groups/{code}/riders/{uid}          {name, lat, lng, speed, bearing, battery, ts, stillSince, riding, phone?,
 *                                        version, seen, (which Convoy they have, and when they last opened it)
 *                                        fuelKm?,  about how far their tank still goes
 *                                        looking,  Convoy is in front of them: friends who save power then share every position
 *                                        medical?,  {blood?, notes?, homeName?, homePhone?}: see [Medical]
 *                                        talk}  hears what friends say: see [Talk]
 *   groups/{code}/dest, /regroup        {lat, lng, label, by, byName, ts}
 *   groups/{code}/stops/{id}            {lat, lng, label, by, byName, ts, order}  on the way to the destination
 *   groups/{code}/visits/{place}/{uid}  {at?, left?}  who got to a place and left it when: see [Route]
 *   groups/{code}/events/{id}           {type: "halt", reason, uid, name, lat, lng, ts, cancelled?, crash?}
 *                                       (the Cloud Function pushes an SOS to phones without a ride running)
 *   groups/{code}/calls/{id}            {kind, uid, name, lat, lng, ts, sentAt}  road calls (a separate node:
 *                                       versions before 0.10.0 read every event as a halt)
 *   groups/{code}/acks/{eventId}/{uid}  ts
 *   groups/{code}/talk/{id}             {uid, name, ts, sentAt, ms, audio}  what someone said ([Talk]), for ten minutes
 *   groups/{code}/rides, /trails        past rides: see [FirebaseRides]
 *   usage/{day}/{uid}                   how often each rider uses what: see [FirebaseUsage]
 *   groups/{code}/family                {key, by, byName, ts}  the link family can follow every ride of the group on
 *   live/{key}, follow/{key}            what family sees on a web page, of one ride or of the group: see [FamilyPage]
 *   followOf/{key}                      the group of a lasting link; only the rules read it
 */
object Ride {
    private const val TAG = "Convoy"
    private const val CODE_CHARS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789" // no 0/O, 1/I/L
    private const val HISTORY_MS = 6 * 60 * 60_000L

    lateinit var prefs: Prefs
        private set

    /** Non-null when Firebase isn't usable; the UI shows it instead of the app. */
    var setupError: String? = null
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val db: FirebaseDatabase get() = FirebaseDatabase.getInstance()
    private val auth: FirebaseAuth get() = FirebaseAuth.getInstance()

    private val _uid = MutableStateFlow<String?>(null)
    val uid: StateFlow<String?> = _uid.asStateFlow()
    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError.asStateFlow()
    private val _groupCode = MutableStateFlow<String?>(null)
    /** The group that's open; everything below is about that one. */
    val groupCode: StateFlow<String?> = _groupCode.asStateFlow()
    private val _groups = MutableStateFlow<List<MyGroup>>(emptyList())
    /** Every group I'm in. */
    val groups: StateFlow<List<MyGroup>> = _groups.asStateFlow()
    private val _ridingIn = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    /** Who's on a ride in my other groups, by code, as of the last [lookAround]. */
    val ridingIn: StateFlow<Map<String, List<String>>> = _ridingIn.asStateFlow()
    private val _riders = MutableStateFlow<Map<String, Rider>>(emptyMap())
    val riders: StateFlow<Map<String, Rider>> = _riders.asStateFlow()
    private val _dest = MutableStateFlow<Place?>(null)
    val dest: StateFlow<Place?> = _dest.asStateFlow()
    private val _regroup = MutableStateFlow<Place?>(null)
    val regroup: StateFlow<Place?> = _regroup.asStateFlow()
    /** The stops on the way, in no particular order: [route] sorts them. */
    private val _stops = MutableStateFlow<List<Place>>(emptyList())
    val stops: StateFlow<List<Place>> = _stops.asStateFlow()
    /** Who has been to the group's places, by [Route.key]; null until the server has said. */
    private val _visits = MutableStateFlow<Map<String, Map<String, Visit>>?>(null)
    val visits: StateFlow<Map<String, Map<String, Visit>>?> = _visits.asStateFlow()
    /** Recent halts, newest first. */
    private val _halts = MutableStateFlow<List<Halt>>(emptyList())
    val halts: StateFlow<List<Halt>> = _halts.asStateFlow()
    /** Recent road calls, newest first. */
    private val _calls = MutableStateFlow<List<Call>>(emptyList())
    val calls: StateFlow<List<Call>> = _calls.asStateFlow()
    /** eventId -> (uid -> ack time) */
    private val _acks = MutableStateFlow<Map<String, Map<String, Long>>>(emptyMap())
    val acks: StateFlow<Map<String, Map<String, Long>>> = _acks.asStateFlow()
    /** The link family can follow every ride of this group on, if someone made one. */
    private val _groupLink = MutableStateFlow<GroupLink?>(null)
    val groupLink: StateFlow<GroupLink?> = _groupLink.asStateFlow()
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()
    /** Everyone's recent path, by uid, built on this phone from the positions it receives. */
    private val trailRecorder = TrailRecorder()
    private val _trails = MutableStateFlow<Map<String, Trail>>(emptyMap())
    val trails: StateFlow<Map<String, Trail>> = _trails.asStateFlow()
    private val _crashDetection = MutableStateFlow(false)
    val crashDetection: StateFlow<Boolean> = _crashDetection.asStateFlow()
    private val _savePower = MutableStateFlow(false)
    val savePower: StateFlow<Boolean> = _savePower.asStateFlow()
    private val _talkOn = MutableStateFlow(true)
    val talkOn: StateFlow<Boolean> = _talkOn.asStateFlow()

    /** Who each of my SOS calls is being texted to, by its id: for the card. Written by the ride service. */
    val sosTexted = MutableStateFlow<Map<String, String>>(emptyMap())

    /** A friend whose SOS notification was tapped: show how to help them, until the ride screen has. */
    val helpFor = MutableStateFlow<String?>(null)

    /** An SOS in another of my groups while I'm riding, to be said out loud. The ride service does that. */
    val sosElsewhere = MutableSharedFlow<Halt>(extraBufferCapacity = 8)

    private val _elsewhere = MutableStateFlow<Elsewhere?>(null)
    /** The friend from another group I'm helping during a ride with this one. */
    val elsewhere: StateFlow<Elsewhere?> = _elsewhere.asStateFlow()
    private val lookedAt = mutableListOf<Pair<Query, ValueEventListener>>()

    /** Shows how to help [uid], from group [code]: that group opens, unless there's a ride going on. Then only they are looked up. */
    fun helpIn(code: String?, uid: String) {
        lookAway()
        if (code != null && !openGroup(code) && _groups.value.any { it.code == code }) {
            _elsewhere.value = Elsewhere(code, uid)
            fun look(q: Query, found: Elsewhere.(DataSnapshot) -> Elsewhere) {
                val l = listener { s -> _elsewhere.value = _elsewhere.value?.takeIf { it.code == code && it.uid == uid }?.found(s) }
                q.addValueEventListener(l)
                lookedAt += q to l
            }
            val g = db.getReference("groups/$code")
            look(g.child("riders/$uid")) { copy(rider = if (it.exists()) parseRider(it) else null) } // gone, if they've left since
            look(g.child("events").orderByChild("ts").startAt((now() - HISTORY_MS).toDouble())) { s -> copy(halts = s.children.mapNotNull(::parseHalt).filter { it.uid == uid }) }
        }
        helpFor.value = uid
    }

    /** Done helping them. */
    fun lookAway() {
        lookedAt.forEach { (q, l) -> q.removeEventListener(l) }
        lookedAt.clear()
        _elsewhere.value = null
    }

    private val _intercomHalt = MutableStateFlow(false)
    val intercomHalt: StateFlow<Boolean> = _intercomHalt.asStateFlow()

    /** Written by the ride service (and once by the map screen for an initial position). */
    val myLocation = MutableStateFlow<Location?>(null)
    /** Written by the ride service. */
    val rideActive = MutableStateFlow(false)
    /** Set when the rider tapped Join on an invite; the ride screen starts the ride (asking for permissions if needed). */
    val joinRequested = MutableStateFlow(false)

    /** The phone is about to run out during a ride: the screen may go off. Written by the ride service. */
    val lastBitOfBattery = MutableStateFlow(false)

    /** Seconds left before crash detection sends an SOS, while it counts down. Written by the ride service. */
    val crashCountdown = MutableStateFlow<Int?>(null)

    /** Seconds left before a halt called from the intercom goes out, while it counts down. Written by the ride service. */
    val haltCountdown = MutableStateFlow<Int?>(null)

    /** While a ride runs: keeps everyone's path for the past rides. Set by the ride service, which adds mine itself. */
    var rideLog: RideLog? = null

    /** What the odometer said at the start of the ride in progress, if it was noted. The ride service keeps it with the ride. */
    val odoStart = MutableStateFlow<Int?>(null)

    /** A ride has just started, and the rider wants to be asked for the odometer. */
    val askOdometer = MutableStateFlow(false)

    fun noteOdometer(km: Int) {
        askOdometer.value = false
        readOdometer(Odometer(km, prefs.riddenM, System.currentTimeMillis()))
        odoStart.value = km
    }

    /** The latest reading. It also shows how much of the tank was used without Convoy knowing. */
    fun readOdometer(now: Odometer) {
        setFuel(prefs.fuel?.corrected(prefs.odometer, now))
        prefs.odometer = now
        setFillUps(FillUps.read(_fillUps.value, now))
    }

    /** Every metre ridden with Convoy, the ride in progress included (to 100 m or so). */
    private val _riddenM = MutableStateFlow(0.0)
    val riddenM: StateFlow<Double> = _riddenM.asStateFlow()

    /** The ride service: how far this ride is now. It's only added to [Prefs.riddenM] when it's over ([addRidden]). */
    fun riding(distanceM: Double) {
        val now = prefs.riddenM + distanceM
        if (now - _riddenM.value >= 100 || now < _riddenM.value) _riddenM.value = now
    }

    fun addRidden(distanceM: Double) {
        prefs.riddenM += distanceM
        _riddenM.value = prefs.riddenM
    }

    /** What's in my tank; null if not known. */
    private val _fuel = MutableStateFlow<Fuel?>(null)
    val fuel: StateFlow<Fuel?> = _fuel.asStateFlow()

    private val _fuelOn = MutableStateFlow(false)
    val fuelOn: StateFlow<Boolean> = _fuelOn.asStateFlow()

    /** From a fuel notification: show the fuel card, until the ride screen has. */
    val fuelRequested = MutableStateFlow(false)

    /** What went into the tank lately, for measuring the bike's mileage. */
    private val _fillUps = MutableStateFlow<List<FillUp>>(emptyList())
    val fillUps: StateFlow<List<FillUp>> = _fillUps.asStateFlow()

    private fun setFillUps(v: List<FillUp>) {
        if (v == _fillUps.value) return
        prefs.fillUps = v
        _fillUps.value = v
    }

    /** The tank is good for [rangeKm] now: because it's [full], or [added] litres went in. Neither: it's what they say is in it. */
    fun noteFuel(rangeKm: Double, full: Boolean = false, added: Double? = null) {
        val now = System.currentTimeMillis()
        val at = _riddenM.value
        setFuel(Fuel(rangeKm, at, now))
        setFillUps(
            if (full || added != null) FillUps.add(_fillUps.value, FillUp(now, at, full, added), prefs.odometer)
            else FillUps.lost(_fillUps.value, now, at),
        )
    }

    /** How much the full tank just noted took, and maybe what the odometer says. */
    fun noteLitres(litres: Double, odoKm: Int?) {
        setFillUps(FillUps.answered(_fillUps.value, litres, odoKm))
        if (odoKm != null) readOdometer(Odometer(odoKm, _riddenM.value, System.currentTimeMillis()))
    }

    /** From now on, count with the mileage measured at the pump: also for the tank that was just filled. */
    fun useMileage(kmPerLitre: Double) {
        prefs.kmPerLitre = kmPerLitre.toFloat()
        prefs.mileageMeasured = true
        if (prefs.tankLitres > 0 && _fillUps.value.lastOrNull()?.full == true) setFuel(prefs.fuel?.copy(rangeKm = prefs.tankLitres * kmPerLitre))
    }

    private fun setFuel(v: Fuel?) {
        prefs.fuel = v
        _fuel.value = v
    }

    fun setFuelOn(on: Boolean) {
        prefs.fuelOn = on
        _fuelOn.value = on
        // What goes in meanwhile, Convoy doesn't hear about.
        if (!on) setFillUps(FillUps.lost(_fillUps.value, System.currentTimeMillis(), _riddenM.value))
    }

    /** How far my tank still goes; null if that's not known, or it should have run out. */
    fun fuelLeftKm(): Double? = if (!_fuelOn.value) null else _fuel.value?.leftKm(_riddenM.value)

    /** My bike's mileage, in km per litre: kept with my rides, for the group to see. Null with the fuel range off, or not filled in. */
    fun mileage(): Double? = if (!_fuelOn.value) null else prefs.kmPerLitre.takeIf { it > 0 }?.toDouble()

    /** A group code from a join link the rider opened, until the join screen or the ride screen deals with it. */
    val linkedCode = MutableStateFlow<String?>(null)

    /** A location shared from another app (Google Maps, WhatsApp), as it came, until the ride screen deals with it. */
    val sharedPlace = MutableStateFlow<SharedText?>(null)

    /** The group's places in riding order, and who has been to them. */
    fun route(): Route = Route.of(_dest.value, _regroup.value, _stops.value, _visits.value.orEmpty(), now())

    /** When the rider last changed the route in Convoy themselves: they needn't be told about that. */
    @Volatile var routeChangedAt = 0L
        private set

    /** When everyone gets to the group's places. */
    val etas = EtaBook { from, to ->
        Roads.times(from, to, onGoogleMap = MapChoice.effective.value == MapProvider.GOOGLE)
    }

    /** Asks for the arrival times that are due: yours, and your friends' for the place ([RoutePlace.id]) whose times are being looked at. */
    suspend fun updateEtas(everyoneTo: String?) {
        val me = myLocation.value?.let { Spot(it.latitude, it.longitude) }
        val myId = _uid.value ?: "me"
        val friends = EtaText.travellers(myId, null, _riders.value.values, now())
        etas.update(Trips.of(route(), myId, me, friends, everyoneTo), mode = MapChoice.effective.value, now = now())
    }

    /** Halt ids the service has already reacted to; outlives service restarts within the process. */
    val handledHalts = mutableSetOf<String>()

    @Volatile private var serverOffset = 0L
    /** Current time on the Firebase server clock, so timestamps compare across phones. */
    fun now(): Long = System.currentTimeMillis() + serverOffset

    private val attached = mutableListOf<Pair<Query, ValueEventListener>>()

    fun init(context: Context) {
        prefs = Prefs(context.applicationContext)
        prefs.forgetUnsharedPhone()
        _crashDetection.value = prefs.crashDetection
        _savePower.value = prefs.savePower
        _intercomHalt.value = prefs.intercomHalt
        _talkOn.value = prefs.talk
        // With a ride Android or a phone maker cut short: it's still going to be added, when it's resumed or kept.
        _riddenM.value = prefs.riddenM + (runCatching { RideInProgress(context.filesDir).recorder()?.distanceM }.getOrNull() ?: 0.0)
        _fuel.value = prefs.fuel
        _fuelOn.value = prefs.fuelOn
        _fillUps.value = prefs.fillUps
        FamilyLink.init()
        if (FirebaseApp.getApps(context).isEmpty()) {
            setupError = "Firebase isn't configured: app/google-services.json was missing when this APK was built."
            return
        }
        if (FirebaseApp.getInstance().options.databaseUrl.isNullOrBlank()) {
            setupError = "google-services.json has no Realtime Database URL. Create the Realtime Database " +
                "in the Firebase console first, then download google-services.json again and rebuild."
            return
        }
        db.getReference(".info/connected").addValueEventListener(listener {
            _connected.value = it.getValue(Boolean::class.java) == true
        })
        db.getReference(".info/serverTimeOffset").addValueEventListener(listener {
            serverOffset = (it.value as? Number)?.toLong() ?: 0L
        })
        _groups.value = prefs.groups
        _groupCode.value = prefs.groupCode
        scope.launch {
            val me = signIn() ?: return@launch
            prefs.groupCode?.let { attach(it, me) }
            inEveryGroup { it.updateChildren(presence()) }
            for (g in _groups.value) subscribe(g.code)
            lookAround()
        }
    }

    private fun setGroups(groups: List<MyGroup>) {
        if (groups == _groups.value) return
        prefs.groups = groups
        _groups.value = groups
    }

    private fun meIn(code: String): DatabaseReference? = _uid.value?.let { db.getReference("groups/$code/riders/$it") }

    /** My name, my number and the like are the same in every group I'm in. */
    private fun inEveryGroup(tell: (DatabaseReference) -> Unit) = _groups.value.forEach { g -> meIn(g.code)?.let(tell) }

    /** Ride invites and SOS arrive on a group's topic (idempotent, so fine on every start). */
    private fun subscribe(code: String) = bestEffort { FirebaseMessaging.getInstance().subscribeToTopic(RideInvites.topic(code)) }

    /** Who's in my other groups, and who's riding there right now. Without a signal, only who's in them. */
    suspend fun lookAround() {
        val me = _uid.value ?: return
        val others = _groups.value.filter { it.code != _groupCode.value }
        coroutineScope {
            for (g in others) launch {
                val riders = try {
                    withTimeout(15_000) { db.getReference("groups/${g.code}/riders").get().await() }.children.mapNotNull(::parseRider)
                } catch (e: Exception) {
                    if (e is CancellationException && e !is TimeoutCancellationException) throw e
                    _ridingIn.value -= g.code // they may be home by now
                    return@launch
                }
                setGroups(Groups.heard(_groups.value, g.code, riders, me))
                _ridingIn.value += g.code to Groups.riding(riders, me, now())
            }
        }
    }

    /**
     * Opens another of my groups. Not during a ride, which belongs to the group it began with: false. Works without a signal;
     * what's in the group then comes later.
     */
    fun openGroup(code: String): Boolean {
        if (code == _groupCode.value) return true
        if (rideActive.value || _groups.value.none { it.code == code }) return false
        // They needn't share every position for me any more.
        _groupCode.value?.let { meIn(it)?.child("looking")?.setValue(false) }
        open(code)
        Usage.count(Use.GROUP_SWITCH)
        Diag.log("switched to group $code")
        return true
    }

    private fun open(code: String) {
        // A ride that Android cut short isn't carried on with another group.
        prefs.rideActive = false
        prefs.groupCode = code
        _groupCode.value = code
        setGroups(Groups.opened(_groups.value, code, System.currentTimeMillis()))
        val me = _uid.value
        if (me != null) attach(code, me) // or else as soon as I'm signed in
    }

    /** What I tell the group whenever Convoy opens. */
    private fun presence() = mapOf(
        "name" to prefs.name, "version" to BuildConfig.VERSION_NAME, "seen" to ServerValue.TIMESTAMP,
        "phone" to sharedPhone(), // again each time: one typed without signal may not have got out
        "medical" to prefs.medical.toFields(), "talk" to prefs.talk,
    )

    /** Serialises sign-in so two concurrent first-launch calls can't create two different anonymous users. */
    private val signInLock = Mutex()

    suspend fun signIn(): String? = signInLock.withLock {
        auth.currentUser?.let { _uid.value = it.uid; return it.uid }
        try {
            val user = withTimeout(20_000) { auth.signInAnonymously().await().user }
            _authError.value = null
            // The database has been connecting meanwhile. If it asked who I am just before this, its "nobody" can arrive after
            // the news that I'm signed in and replace it (firebase-database 23.0.0). Everything is then refused, "Permission
            // denied", until Convoy is opened again. Connecting anew makes it ask again.
            db.goOffline()
            db.goOnline()
            _uid.value = user?.uid
            user?.uid
        } catch (e: Exception) {
            Log.w(TAG, "anonymous sign-in failed", e)
            _authError.value = "Sign-in failed (${e.message}). Check your internet, and that Anonymous " +
                "sign-in is enabled in Firebase → Authentication."
            null
        }
    }

    /** Creates a group with a fresh code and joins it. Throws with a user-facing message on failure. */
    suspend fun createGroup(): String {
        val me = signIn() ?: throw IllegalStateException(_authError.value)
        val code = withNetTimeout {
            var c: String
            do {
                c = (1..6).map { CODE_CHARS[Random.nextInt(CODE_CHARS.length)] }.joinToString("")
            } while (db.getReference("groups/$c/meta").get().await().exists())
            db.getReference("groups/$c/meta")
                .setValue(mapOf("createdAt" to ServerValue.TIMESTAMP, "createdBy" to me)).await()
            c
        }
        enter(code, me)
        return code
    }

    /**
     * Joins an existing group and opens it; my other groups stay. During a ride it's only joined, as the ride goes on with the
     * group it began with. Throws with a user-facing message on failure, and [SameName] if someone there has my name: [thatsMe]
     * joins anyway.
     */
    suspend fun joinGroup(rawCode: String, thatsMe: Boolean = false) {
        val code = rawCode.trim().uppercase()
        val me = signIn() ?: throw IllegalStateException(_authError.value)
        val exists = withNetTimeout { db.getReference("groups/$code/meta").get().await().exists() }
        if (!exists) throw IllegalArgumentException("There's no group with code $code. Check it with whoever sent it.")
        if (!thatsMe) {
            val riders = withNetTimeout { db.getReference("groups/$code/riders").get().await() }.children.mapNotNull(::parseRider)
            Names.taken(prefs.name, riders, me)?.let { throw SameName(it) }
        }
        enter(code, me)
    }

    /** Leaves the open group. Then the one I was in before it opens, if there is one. */
    fun leaveGroup() {
        val code = _groupCode.value ?: return
        looking?.cancel()
        FamilyLink.leaving()
        meIn(code)?.let {
            it.child("looking").onDisconnect().cancel() // or it would bring back a nameless me
            it.removeValue()
        }
        bestEffort { FirebaseMessaging.getInstance().unsubscribeFromTopic(RideInvites.topic(code)) }
        detach()
        prefs.groupCode = null // first: the open group is always on the list
        _groupCode.value = null
        setGroups(Groups.without(_groups.value, code))
        Groups.next(_groups.value)?.let { open(it.code) }
    }

    fun setName(name: String) {
        prefs.name = name
        inEveryGroup { it.child("name").setValue(name) }
    }

    /** Your own number, shared with the group so they can call you and their SOS texts reach you. Empty takes it back. */
    fun setPhone(phone: String) {
        prefs.phone = phone
        inEveryGroup { it.child("phone").setValue(sharedPhone()) }
    }

    private fun sharedPhone(): String? = prefs.phone.takeIf { it.isNotBlank() }

    /** For a doctor, and who to ring at home: shared with the group. What's empty is taken back. */
    fun setMedical(medical: Medical) {
        prefs.medical = medical
        inEveryGroup { it.child("medical").setValue(medical.toFields()) }
    }

    fun setCrashDetection(on: Boolean) {
        prefs.crashDetection = on
        _crashDetection.value = on
    }

    fun setSavePower(on: Boolean) {
        prefs.savePower = on
        _savePower.value = on
    }

    /** Hold to talk, on or off: friends are told, so they know who hears them. */
    fun setTalk(on: Boolean) {
        prefs.talk = on
        _talkOn.value = on
        inEveryGroup { it.child("talk").setValue(on) }
    }

    fun setIntercomHalt(on: Boolean) {
        prefs.intercomHalt = on
        _intercomHalt.value = on
    }

    fun publishLocation(loc: Location, stillSince: Long, battery: Int?) {
        val me = _uid.value ?: return
        val g = groupRef() ?: return
        g.child("riders/$me").updateChildren(
            mapOf(
                "name" to prefs.name,
                "lat" to loc.latitude,
                "lng" to loc.longitude,
                "speed" to if (loc.hasSpeed()) loc.speed.toDouble() else 0.0,
                "bearing" to if (loc.hasBearing()) loc.bearing.toDouble() else null,
                "battery" to battery,
                "ts" to loc.time,
                "stillSince" to stillSince,
                "riding" to true,
                "fuelKm" to fuelLeftKm()?.takeIf { it > 0 }?.let(FuelText::about),
            )
        )
    }

    fun setRiding(active: Boolean) {
        val me = _uid.value ?: return
        groupRef()?.child("riders/$me/riding")?.setValue(active)
    }

    /** [crash]: sent by crash detection rather than the rider (always with [Reason.SOS]). */
    fun sendHalt(reason: Reason, crash: Boolean = false) {
        val me = _uid.value ?: return
        val g = groupRef() ?: return
        val loc = myLocation.value
        g.child("events").push().setValue(
            mapOf(
                "type" to "halt",
                "reason" to reason.name,
                "uid" to me,
                "name" to prefs.name,
                "lat" to loc?.latitude,
                "lng" to loc?.longitude,
                "ts" to ServerValue.TIMESTAMP,
                "crash" to (if (crash) true else null),
            ).filterValues { it != null }
        )
        Usage.count(if (reason == Reason.SOS) Use.SOS else Use.HALT)
    }

    /** A heads-up to the group. A second tap of the same call within a few seconds is ignored. */
    fun sendCall(kind: RoadCall) {
        val me = _uid.value ?: return
        val g = groupRef() ?: return
        val now = now()
        if (lastCall?.let { it.first == kind && now - it.second < CALL_REPEAT_MS } == true) return
        lastCall = kind to now
        val loc = myLocation.value
        g.child("calls").push().setValue(
            mapOf(
                "kind" to kind.name,
                "uid" to me,
                "name" to prefs.name,
                "lat" to loc?.latitude,
                "lng" to loc?.longitude,
                "ts" to ServerValue.TIMESTAMP,
                "sentAt" to now,
            ).filterValues { it != null }
        )
        Usage.count(Use.CALL)
    }

    private var lastCall: Pair<RoadCall, Long>? = null
    private const val CALL_REPEAT_MS = 5_000L

    /** Tells the group a ride has started; the Cloud Function turns this into invites. */
    fun announceRide() {
        val me = _uid.value ?: return
        groupRef()?.child("ride")?.setValue(
            mapOf("startedAt" to ServerValue.TIMESTAMP, "by" to me, "name" to prefs.name)
        )
    }

    fun cancelHalt(id: String) {
        groupRef()?.child("events/$id/cancelled")?.setValue(true)
    }

    /**
     * My SOS was texted, and I'm only cancelling it now that the ride is over: the same people are told. (During a ride
     * that's the ride service's.)
     */
    fun textSosCancelled(context: Context, id: String) {
        val people = prefs.sosTextedTo[id] ?: return
        prefs.sosTextedTo -= id
        val outbox = SmsOutbox(context.applicationContext, onAllSent = { Diag.log("SOS cancelled after the ride: texted") }, onFirstFailure = {})
        outbox.send(id, people.map { it.number }, SosText.cancelled(prefs.name, at = now()))
        scope.launch {
            repeat(30) { // no network: for as long as it keeps trying
                delay(61_000)
                outbox.retryDue()
            }
            outbox.close()
        }
    }

    fun ack(id: String) {
        val me = _uid.value ?: return
        groupRef()?.child("acks/$id/$me")?.setValue(ServerValue.TIMESTAMP)
    }

    /**
     * The same from a push, with Convoy otherwise closed: waits (not on the main thread) until it's out, as Android
     * may stop Convoy right after.
     */
    fun ackPushed(code: String, id: String, me: String) = bestEffort {
        Tasks.await(db.getReference("groups/$code/acks/$id/$me").setValue(ServerValue.TIMESTAMP), 10, TimeUnit.SECONDS)
    }

    /** Sets the destination or regroup point, or adds a stop where it fits best. A new destination leaves the stops as they are. */
    fun setPlace(kind: PlaceKind, p: Place) {
        if (kind == PlaceKind.DEST) return goTo(p, newTrip = false)
        val g = groupRef() ?: return
        val fields = fields(p) ?: return
        routeChangedAt = now()
        if (kind == PlaceKind.STOP) {
            val from = myLocation.value?.let { Spot(it.latitude, it.longitude) }
            g.child(kind.key).push().setValue(fields + ("order" to route().orderFor(Spot(p.lat, p.lng), from)))
        } else {
            g.child(kind.key).setValue(fields)
        }
        Usage.count(Use.PLACE_SET)
    }

    private fun fields(p: Place): Map<String, Any>? = _uid.value?.let { me ->
        mapOf(
            "lat" to p.lat, "lng" to p.lng, "label" to p.label.take(200),
            "by" to me, "byName" to prefs.name, "ts" to ServerValue.TIMESTAMP,
        )
    }

    /**
     * Sets the destination. [newTrip]: nothing else on the route stays. Otherwise only a stop at that same place goes, as
     * the ride now ends there. All in one go, so that no phone sees half of it.
     */
    fun goTo(p: Place, newTrip: Boolean) {
        val g = groupRef() ?: return
        val fields = fields(p) ?: return
        val gone = if (newTrip) wholeRoute() - PlaceKind.DEST.key
        else route().stops.filter { !it.over && it.distanceTo(p.lat, p.lng) <= Route.SAME_PLACE_M }.flatMap { listOf("stops/${it.id}", "visits/${it.id}") }
        routeChangedAt = now()
        g.updateChildren(gone.associateWith { null } + (PlaceKind.DEST.key to fields))
        Usage.count(Use.PLACE_SET)
    }

    /** Takes everything off the route, for everyone. */
    fun clearRoute() {
        val g = groupRef() ?: return
        routeChangedAt = now()
        g.updateChildren(wholeRoute().associateWith { null })
    }

    /** Where everything on the route is kept, and who has been there. */
    private fun wholeRoute(): Set<String> =
        setOf(PlaceKind.DEST.key, PlaceKind.REGROUP.key) + _stops.value.map { "stops/${it.id}" } + _visits.value.orEmpty().keys.map { "visits/$it" }

    fun removePlace(p: RoutePlace) {
        val g = groupRef() ?: return
        routeChangedAt = now()
        if (p.kind == PlaceKind.STOP) g.updateChildren(mapOf("stops/${p.id}" to null, "visits/${p.id}" to null))
        else g.child(p.kind.key).removeValue()
    }

    /** Puts the stops in this order, for everyone. */
    fun orderStops(ids: List<String>) {
        val g = groupRef() ?: return
        routeChangedAt = now()
        g.updateChildren(ids.mapIndexed { i, id -> "stops/$id/order" to i + 1.0 }.toMap())
    }

    /** Leaves a place out of my own way, or with [skip] false puts it back. The others' stays as it is. */
    fun skipPlace(p: RoutePlace, skip: Boolean) {
        routeChangedAt = now()
        recordVisit(p, if (skip) Visit(left = now()) else null)
    }

    /** I got to one of the group's places, or left it. */
    fun recordVisit(p: RoutePlace, visit: Visit?) {
        val me = _uid.value ?: return
        val key = Route.key(p.kind, p.place)
        // Right away: the database tells its listeners about it a moment later, and [route] is needed now.
        _visits.value?.let { all ->
            val here = all[key].orEmpty() - me
            _visits.value = all + (key to if (visit == null) here else here + (me to visit))
        }
        val fields = visit?.let { v -> listOfNotNull(v.at?.let { "at" to it }, v.left?.let { "left" to it }).toMap() }
        groupRef()?.child("visits/$key/$me")?.setValue(fields)
    }

    /**
     * Takes a route the group is done with ([Route.finishedAt]) off everyone's phone: the ride is under past rides. This phone may
     * have been asleep since, and a friend may have set the next trip meanwhile. So the server only does it if the
     * destination is still the one we know, and whatever was added after it stays.
     */
    private fun clearFinished() {
        if (!knowsRoute || rideActive.value || clearing) return
        val g = groupRef() ?: return
        val dest = _dest.value ?: return
        val last = Route.finishedAt(dest, _regroup.value, _stops.value, _visits.value.orEmpty(), _riders.value.values, now()) ?: return
        Log.i(TAG, "the route is finished: asking the server to clear it")
        clearing = true
        var same = false
        g.child(PlaceKind.DEST.key).runTransaction(object : Transaction.Handler {
            override fun doTransaction(data: MutableData): Transaction.Result {
                if (data.value == null) return Transaction.success(data) // gone, or not asked the server yet: then it comes back here
                same = (data.child("ts").value as? Number)?.toLong() == dest.ts
                if (!same) return Transaction.abort()
                data.value = null
                return Transaction.success(data)
            }

            override fun onComplete(error: DatabaseError?, committed: Boolean, data: DataSnapshot?) {
                clearing = false
                if (!committed || !same) Log.i(TAG, "the route stays: ${error?.message ?: "it has changed meanwhile"}")
                if (!committed || !same || _groupCode.value != g.key) return
                val stops = _stops.value.filter { it.ts <= last }.flatMap { listOf("stops/${it.id}", "visits/${it.id}") }
                val regroup = _regroup.value?.takeIf { it.ts <= last }?.let { listOf(PlaceKind.REGROUP.key, "visits/${Route.key(PlaceKind.REGROUP, it)}") }
                g.updateChildren((stops + regroup.orEmpty() + "visits/${Route.key(PlaceKind.DEST, dest)}").associateWith { null })
                Log.i(TAG, "cleared a finished route")
            }
        }, false)
    }

    /** Stops the group was at long ago needn't stay: the ride is under past rides. */
    private fun tidyRoute() {
        val g = groupRef() ?: return
        // Who got to the end is what tells that the route is finished, so that stays until somebody isn't riding any more.
        val end = _dest.value?.takeIf { Route.finishedAt(it, _regroup.value, _stops.value, _visits.value.orEmpty(), emptyList(), now()) != null }
            ?.let { Route.key(PlaceKind.DEST, it) }
        val gone = Route.old(_visits.value ?: return, now()).minus(listOfNotNull(end).toSet()).flatMap { key ->
            when {
                key.startsWith(PlaceKind.DEST.key) -> listOf("visits/$key")
                // A place mustn't lose its visits and stay: it would look as if nobody had been there.
                key.startsWith(PlaceKind.REGROUP.key) -> when (_regroup.value?.let { Route.key(PlaceKind.REGROUP, it) }) {
                    null -> emptyList() // none, or not heard yet
                    key -> listOf("visits/$key", PlaceKind.REGROUP.key)
                    else -> listOf("visits/$key")
                }
                else -> listOf("visits/$key", "stops/$key")
            }
        }
        if (gone.isEmpty()) return
        g.updateChildren(gone.associateWith { null })
        Log.i(TAG, "tidied the route: ${gone.size} old entries")
    }

    // --- internals ---

    private fun groupRef(): DatabaseReference? = _groupCode.value?.let { db.getReference("groups/$it") }

    private fun enter(code: String, me: String) {
        val stays = rideActive.value && code != _groupCode.value
        db.getReference("groups/$code/riders/$me").updateChildren(presence() + ("riding" to (rideActive.value && !stays)))
        subscribe(code)
        setGroups(Groups.with(_groups.value, code))
        when {
            stays -> scope.launch { lookAround() } // who's in it, for the list
            code == _groupCode.value -> attach(code, me)
            else -> {
                _groupCode.value?.let { meIn(it)?.child("looking")?.setValue(false) }
                open(code)
            }
        }
    }

    private var looking: Job? = null
    private var tidying: Job? = null

    /** Tells the group whether I have Convoy in front of me, also when the connection is lost or Convoy is killed. */
    private fun tellLooking(me: DatabaseReference) {
        looking?.cancel()
        looking = scope.launch {
            combine(AppVisibility.foreground, _connected) { front, online -> front.takeIf { online } }.collect { front ->
                if (front == null) return@collect
                me.child("looking").onDisconnect().setValue(false)
                me.child("looking").setValue(front)
            }
        }
        tidying?.cancel()
        // Convoy may have been in the background since yesterday. It hears what it missed only after it's back in front.
        tidying = scope.launch {
            combine(AppVisibility.foreground, _connected, _dest, _visits, _riders) { front, online, _, _, _ -> front && online }
                .collect { if (it) clearFinished() }
        }
    }

    /** What's on the route, and who's riding, has all been heard from the server: until then, nothing there could also mean not yet. */
    private val heard = mutableSetOf<String>()
    private val knowsRoute get() = heard.size == 5
    /** The server has been asked to clear a finished route, and hasn't answered yet. */
    private var clearing = false

    private fun heard(what: String) {
        if (!heard.add(what) || !knowsRoute) return
        tidyRoute()
        clearFinished()
    }

    private fun attach(code: String, me: String) {
        detach()
        val g = db.getReference("groups/$code")
        watch(g.child("riders")) { s ->
            _riders.value = s.children.mapNotNull(::parseRider).associateBy { it.uid }
            setGroups(Groups.heard(_groups.value, code, _riders.value.values, me))
            // Only positions from a ride: a rider who isn't riding doesn't move on the map.
            // Here rather than from [riders], which skips values when a friend's positions arrive in a burst
            // (their phone sends what it queued in a dead zone all at once).
            for (r in _riders.value.values) if (r.riding && r.lat != null && r.lng != null) {
                trailRecorder.add(r.uid, r.lat, r.lng, r.ts)
                if (r.uid != me) rideLog?.add(r.uid, r.name, r.lat, r.lng, r.ts)
            }
            _trails.value = trailRecorder.trails()
            heard("riders")
        }
        watch(g.child("dest")) { _dest.value = parsePlace(it); heard("dest") }
        watch(g.child("regroup")) { _regroup.value = parsePlace(it); heard("regroup") }
        watch(g.child("family")) { s -> _groupLink.value = s.str("key")?.let { GroupLink(it, s.str("by").orEmpty(), s.str("byName") ?: "a friend") } }
        watch(g.child("stops")) { s -> _stops.value = s.children.mapNotNull(::parsePlace); heard("stops") }
        watch(g.child("visits")) { s ->
            _visits.value = s.children.associate { place ->
                (place.key ?: "") to place.children.associate { (it.key ?: "") to Visit(it.num("at")?.toLong(), it.num("left")?.toLong()) }
            }
            heard("visits")
        }
        watch(g.child("events").orderByChild("ts").startAt((now() - HISTORY_MS).toDouble())) { s ->
            _halts.value = s.children.mapNotNull(::parseHalt).sortedByDescending { it.ts }
        }
        watch(g.child("calls").orderByChild("ts").startAt((now() - Thresholds.CALL_FRESH_MS).toDouble())) { s ->
            _calls.value = s.children.mapNotNull(::parseCall).sortedByDescending { it.ts }
        }
        watch(g.child("acks")) { s ->
            _acks.value = s.children.associate { event ->
                (event.key ?: "") to event.children.associate { (it.key ?: "") to (it.num("") ?: 0L).toLong() }
            }
        }
        tellLooking(g.child("riders/$me"))
        PastRides.start(code, me)
        Log.i(TAG, "attached to group $code as $me")
    }

    private fun detach() {
        attached.forEach { (q, l) -> q.removeEventListener(l) }
        attached.clear()
        looking?.cancel()
        tidying?.cancel()
        PastRides.stop()
        _riders.value = emptyMap()
        trailRecorder.clear()
        _trails.value = emptyMap()
        _dest.value = null
        _regroup.value = null
        _groupLink.value = null
        _stops.value = emptyList()
        _visits.value = null
        heard.clear()
        clearing = false
        _halts.value = emptyList()
        _calls.value = emptyList()
        _acks.value = emptyMap()
    }

    private fun watch(q: Query, onData: (DataSnapshot) -> Unit) {
        val l = listener(onData)
        q.addValueEventListener(l)
        attached += q to l
    }

    private fun listener(onData: (DataSnapshot) -> Unit) = object : ValueEventListener {
        override fun onDataChange(snapshot: DataSnapshot) = onData(snapshot)
        override fun onCancelled(error: DatabaseError) {
            Log.w(TAG, "listener cancelled: ${error.message}")
        }
    }

    /** Number at [key], or this snapshot's own value when [key] is empty. */
    private fun DataSnapshot.num(key: String): Number? =
        (if (key.isEmpty()) value else child(key).value) as? Number

    private fun DataSnapshot.str(key: String): String? = child(key).value as? String

    private fun parseRider(s: DataSnapshot): Rider? {
        val id = s.key ?: return null
        return Rider(
            uid = id,
            name = s.str("name") ?: "?",
            lat = s.num("lat")?.toDouble(),
            lng = s.num("lng")?.toDouble(),
            speed = s.num("speed")?.toDouble() ?: 0.0,
            battery = s.num("battery")?.toInt(),
            ts = s.num("ts")?.toLong() ?: 0L,
            stillSince = s.num("stillSince")?.toLong(),
            riding = s.child("riding").value == true,
            phone = s.str("phone")?.takeIf { it.isNotBlank() },
            version = s.str("version")?.takeIf { it.isNotBlank() },
            seen = s.num("seen")?.toLong() ?: 0L,
            fuelKm = s.num("fuelKm")?.toInt(),
            looking = s.child("looking").value as? Boolean,
            medical = s.child("medical").let { m -> Medical.of { m.str(it) } },
            talk = s.child("talk").value == true,
        )
    }

    private fun parsePlace(s: DataSnapshot): Place? {
        val lat = s.num("lat")?.toDouble() ?: return null
        val lng = s.num("lng")?.toDouble() ?: return null
        return Place(
            lat, lng, s.str("label") ?: "Pin", s.str("by"), s.str("byName"), s.num("ts")?.toLong() ?: 0L,
            id = s.key.orEmpty(), order = s.num("order")?.toDouble() ?: 0.0,
        )
    }

    private fun parseHalt(s: DataSnapshot): Halt? {
        val id = s.key ?: return null
        return Halt(
            id = id,
            uid = s.str("uid") ?: return null,
            name = s.str("name") ?: "?",
            reason = Reason.of(s.str("reason")),
            lat = s.num("lat")?.toDouble(),
            lng = s.num("lng")?.toDouble(),
            ts = s.num("ts")?.toLong() ?: 0L,
            cancelled = s.child("cancelled").value == true,
            crash = s.child("crash").value == true,
        )
    }

    private fun parseCall(s: DataSnapshot): Call? {
        val ts = s.num("ts")?.toLong() ?: return null
        return Call(
            id = s.key ?: return null,
            uid = s.str("uid") ?: return null,
            name = s.str("name") ?: "?",
            kind = RoadCall.of(s.str("kind")) ?: return null, // a kind from a newer version: skip it
            lat = s.num("lat")?.toDouble(),
            lng = s.num("lng")?.toDouble(),
            ts = ts,
            sentAt = s.num("sentAt")?.toLong() ?: ts,
        )
    }

    private suspend fun <T> withNetTimeout(block: suspend () -> T): T =
        try {
            withTimeout(20_000) { block() }
        } catch (e: TimeoutCancellationException) {
            throw IllegalStateException("Timed out. Check your internet connection.")
        }
}
