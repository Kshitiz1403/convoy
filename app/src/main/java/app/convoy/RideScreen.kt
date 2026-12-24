package app.convoy

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal val PALETTE = listOf("#1E88E5", "#E53935", "#43A047", "#8E24AA", "#FB8C00", "#00897B", "#6D4C41", "#D81B60")
private const val LOW_BATTERY = 20

/** Same colour for a rider on every phone: index in the sorted member list. */
internal fun riderColor(uid: String, sortedIds: List<String>): String {
    val i = sortedIds.indexOf(uid)
    return PALETTE[(if (i >= 0) i else abs(uid.hashCode())) % PALETTE.size]
}

internal fun parse(hex: String) = Color(AndroidColor.parseColor(hex))

/** Everything the ride screen shows. */
data class RideUiState(
    val code: String,
    val myId: String?,
    val me: Fix?,
    val riders: Map<String, Rider>,
    val dest: Place?,
    val regroup: Place?,
    val halts: List<Halt>,
    val acks: Map<String, Map<String, Long>>,
    val connected: Boolean,
    val rideActive: Boolean,
    val authError: String?,
    val mapProvider: MapProvider,
    val googleFailed: Boolean,
    val now: Long,
    val update: UpdateState = UpdateState.Unknown,
    /** Whether Android already lets Convoy install apps (else it asks during the first update). */
    val installAllowed: Boolean = true,
    /** The Google Maps app is on this phone. */
    val hasGoogleMaps: Boolean = true,
    /** A group code from a link the rider opened (handled once, then cleared with [RideActions.dismissLink]). */
    val linkedCode: String? = null,
    /** A location shared from another app (handled once, then cleared with [RideActions.dismissShared]). */
    val shared: SharedText? = null,
    /** Recent road calls, newest first. */
    val calls: List<Call> = emptyList(),
    /** Seconds left before crash detection sends an SOS, while it counts down. */
    val crashSecondsLeft: Int? = null,
    /** Seconds left before a halt called from the intercom goes out, while it counts down. */
    val haltSecondsLeft: Int? = null,
    /** Everyone's recent path, by uid. */
    val trails: Map<String, Trail> = emptyMap(),
    /** Past rides, newest first; null until they've been read. */
    val pastRides: List<PastRide>? = null,
    /** The past ride to show over everything else, by one of its parts: picked from the list, or just ended. */
    val openRide: String? = null,
    /** The trip to show, by its id; [openRide] goes over it. */
    val openTrip: String? = null,
    /** Who gets to the group's places when. */
    val times: Times = Times(),
    /** The stops on the way to [dest], and who has been to the group's places: together, the [Route]. */
    val stops: List<Place> = emptyList(),
    val visits: Map<String, Map<String, Visit>> = emptyMap(),
    /** The Convoy on this phone. */
    val myVersion: String = "",
    val myName: String = "",
    /** The [VersionCheck.signature] shown lately: not again before every ride. */
    val versionsShown: String? = null,
    /** Tapped Join on an invite: start the ride as if they had tapped Start (then cleared with [RideActions.joinHandled]). */
    val joinRequested: Boolean = false,
    /** A ride has just started, and the rider wants to be asked for the odometer. */
    val askOdometer: Boolean = false,
    /** What the odometer should say now, as far as Convoy knows. */
    val odometerNow: Int? = null,
    /** The ride that just ended, by its id. */
    val endedRide: String? = null,
    /** How far my tank still goes, in km; null if not known. */
    val fuelLeftKm: Double? = null,
    /** My bike's, if known: km per litre, and litres in a full tank. */
    val kmPerLitre: Double? = null,
    val tankLitres: Double? = null,
    /** That mileage was measured at the pump, not typed; and what it's measured by. */
    val mileageMeasured: Boolean = false,
    val fillUps: List<FillUp> = emptyList(),
    /** Last time the range was typed in, not litres. */
    val fuelByRange: Boolean = false,
    /** Tapped a fuel notification: show the card (then cleared with [RideActions.fuelHandled]). */
    val fuelRequested: Boolean = false,
    /** Friends who can be phoned from here, by uid. */
    val numbers: Map<String, FriendNumber> = emptyMap(),
    /** SOS calls I've dismissed, by id. */
    val sosSeen: Set<String> = emptySet(),
    /** Who my SOS is being texted to, by its id: "Texting Mum". */
    val sosTexted: Map<String, String> = emptyMap(),
    /** Tapped a friend's SOS notification: show how to help them (then cleared with [RideActions.helpHandled]). */
    val helpFor: String? = null,
    /** There's a link for family to follow this ride, or the next: only me. */
    val familyOn: Boolean = false,
    /** The link for family to follow every ride of the group, if someone made one. */
    val groupLink: GroupLink? = null,
    /** Every group I'm in, with [code] the open one, and who's on a ride in the others. */
    val groups: List<MyGroup> = emptyList(),
    val ridingIn: Map<String, List<String>> = emptyMap(),
    /** The friend from another group I'm helping during a ride with this one. */
    val elsewhere: Elsewhere? = null,
    /** Hold to talk: what I'm doing, and what friends said lately, newest first. */
    val talk: TalkState = TalkState.Idle,
    val heard: List<Said> = emptyList(),
    /** Bike care: how what I filled in stands, and what I've put off until when. */
    val care: List<CareState> = emptyList(),
    val careLater: Map<CareItem, Long> = emptyMap(),
    /** Every metre ridden with Convoy, and the latest odometer reading: for filling in when something was last done. */
    val riddenM: Double = 0.0,
    val odometer: Odometer? = null,
) {
    /** Someone outside the group can see where I am on this ride. */
    val followed: Boolean get() = familyOn || groupLink != null

    /** How to help [uid], who may be in the group I'm not riding with. */
    fun help(uid: String): Help? {
        val away = elsewhere?.takeIf { it.uid == uid } ?: return Help.of(uid, riders, halts, now)
        return Help.of(uid, away.rider?.let { mapOf(uid to it) }.orEmpty(), away.halts, now)
    }
}

/** What the settings page shows. */
data class SettingsUiState(
    val name: String,
    val theme: ThemeMode,
    val preferredMap: MapProvider,
    val googleAvailable: Boolean,
    val googleFailed: Boolean,
    val canOverlay: Boolean,
    val batteryOk: Boolean,
    /** Stops are dragged into order, instead of moved with arrows. */
    val dragStops: Boolean = false,

    /** Minutes on the road after which Convoy reminds me to take a break; 0: it doesn't. */
    val breakEveryMin: Int = BreakText.DEFAULT_MIN,
    /** Ask for the odometer at the start and end of each ride. */
    val odometer: Boolean = false,
    /** Show how far my tank still goes, and warn when anyone's gets low. */
    val fuel: Boolean = false,
    /** Less GPS and sharing when it makes no difference (beta). */
    val savePower: Boolean = false,
    /** What the latest ride used: "12% in 1 h 40 min"; null if not known. */
    val lastRideBattery: String? = null,
    val crashDetection: Boolean = false,
    /** The hardest jolt on the latest ride, and what counts as a crash on this phone (both in g). */
    val strongestJoltG: Double = 0.0,
    val crashThresholdG: Double = CrashDetector.DEFAULT_IMPACT_G,
    /** My own number, shared with the group; empty: not shared. */
    val phone: String = "",
    /** For a doctor, and who to ring at home: shared with the group. */
    val medical: Medical = Medical(),
    /** SOS texts: my extra numbers, and friends who added theirs. */
    val sosTexts: Boolean = false,
    val sosContacts: List<SosContact> = emptyList(),
    val friendsWithNumbers: List<String> = emptyList(),
    val canSendSms: Boolean = true,
    /** Hold to talk: the button, and hearing friends. */
    val talk: Boolean = true,
    /** Halt from the intercom, and whether Android lets Convoy see the music (it needs to). */
    val intercomHalt: Boolean = false,
    val mediaAccess: Boolean = true,
    /** The latest presses it noticed, e.g. "pause, then play after 1.1 s". */
    val intercomLatest: String = "",
)

/** Everything the ride screen can ask for. */
interface RideActions {
    fun startRide()
    /** Done with [RideUiState.joinRequested]. */
    fun joinHandled()
    /** They've seen who has which version ([VersionCheck.signature]). */
    fun versionsShown(signature: String)
    /** Ask friends to update to [newest], through the share sheet. */
    fun askToUpdate(newest: String)
    fun endRide()
    fun halt(reason: Reason)
    /** A heads-up to the group (no stop). */
    fun call(kind: RoadCall)
    fun cancelHalt(id: String)
    /** Sets the destination or regroup point, or adds a stop. */
    fun setPlace(kind: PlaceKind, place: Place)
    fun removePlace(place: RoutePlace)
    /** Sets the destination, and takes everything else off the route. */
    fun newTrip(dest: Place)
    /** Takes everything off the route, for everyone. */
    fun clearRoute()
    /** Puts the stops in this order (their ids), for everyone. */
    fun orderStops(ids: List<String>)
    /** Leaves a place out of my own way, or puts it back. */
    fun skipPlace(place: RoutePlace, skip: Boolean)
    fun navigate(lat: Double, lng: Double)
    /** Open Google Maps where [area] can be saved for use without a signal. */
    fun offlineMap(area: OfflineArea)
    fun shareCode()
    /** Send the link my family can follow this ride on, making one if there's none. */
    fun shareFamilyLink()
    fun stopFamilyLink()
    /** The same for every ride of the group: one link, for everyone. */
    fun shareGroupLink()
    fun stopGroupLink()
    val care: CareActions
    /** The talk button is held, and let go again ([send] false: never mind). */
    fun talk()
    fun talked(send: Boolean)
    /** Play what a friend said ([Said.id]) once more. */
    fun playAgain(id: String)
    /** Leaves the open group; another one I'm in opens. */
    fun leaveGroup()
    /** Opens another of my groups. Not during a ride. */
    fun openGroup(code: String)
    /** Asks who's in my other groups and who's riding there now ([RideUiState.groups], [RideUiState.ridingIn]). */
    suspend fun lookAtGroups()
    /** Joins the group with this code. [thatsMe]: the friend there with my name is me. [name]: a new one I picked. */
    suspend fun joinGroup(code: String, thatsMe: Boolean = false, name: String? = null): Joining
    suspend fun createGroup(): Joining
    fun setName(name: String)
    /** Dragging stops into order on the route page, or the arrows (the default). */
    fun setDragStops(on: Boolean)
    /** Looking at when everyone gets to this place ([RoutePlace.id]; null: not any more), so friends' times are wanted too. */
    fun watchArrivals(id: String?)
    /** Look at a past ride; null: done with it. */
    fun openRide(id: String?)
    /** Everyone's trail on a past ride: what's on the phone, then again with what the server had. */
    fun rideTrails(id: String): Flow<RideTrails>
    /** Give a past ride a name, for everyone; blank goes back to Convoy's own. */
    fun renameRide(id: String, name: String)
    /** Look at a trip; null: done with it. */
    fun openTrip(id: String?)
    /** Make a trip of these rides ([id] null: a new one), for everyone; no rides: split it up. Returns its id. */
    fun saveTrip(id: String?, rides: List<String>, name: String): String
    /** The town a spot is in; null if it has no name, or there's no signal to ask. */
    suspend fun townAt(lat: Double, lng: Double): String?
    /** Send a picture of a ride to the share sheet. */
    fun shareRideImage(image: ImageBitmap)
    /** The same for a whole year. */
    fun shareYearImage(image: ImageBitmap)
    /** The fuel range and its warnings on or off. */
    fun setFuelOn(on: Boolean)
    /** My tank is good for [rangeKm]. With litres: the bike's mileage, how big the tank is if this was a full one, and how many were [added]. */
    fun setFuel(rangeKm: Double, kmPerLitre: Double?, tankLitres: Double?, added: Double?)
    /** How much that full tank took, and what the odometer says, if they're asked for it. */
    fun noteLitres(litres: Double, odoKm: Int?)
    /** Count with the mileage measured at the pump from now on. */
    fun useMileage(kmPerLitre: Double)
    /** Petrol pumps nearby, in Google Maps. */
    fun findPetrolPump()
    /** Done with [RideUiState.fuelRequested]. */
    fun fuelHandled()
    /** Asking for the odometer at the start and end of each ride, on or off. */
    fun setOdometer(on: Boolean)
    /** What the odometer says at the start of this ride; null: they'd rather not say. */
    fun noteOdometer(km: Int?)
    /** What it said before and after one of my past rides. */
    fun setRideOdometer(rideId: String, start: Int?, end: Int?)
    fun setCrashDetection(on: Boolean)
    fun setSavePower(on: Boolean)
    /** SOS texts on or off (opt-in). */
    fun setSosTexts(on: Boolean)
    /** Your own number, so friends can call you and text you an SOS; empty: not shared. */
    fun setPhone(phone: String)
    /** Phone a friend (one of [RideUiState.numbers]). */
    fun phone(uid: String)
    /** Phone any number: who to ring at home, say. */
    fun phoneNumber(number: String)
    /** The phone app with 112 filled in. */
    fun callEmergency()
    /** Done with this SOS (its id): it doesn't come back. */
    fun sosSeen(id: String)
    /** The card about helping a friend is gone. */
    fun helped()
    /** Done with [RideUiState.helpFor]. */
    fun helpHandled()
    fun setMedical(medical: Medical)
    /** Pick who to ring at home from the phone's contacts. */
    fun pickHomeContact()
    /** Pick a friend's number from the phone's contacts. */
    fun pickNumber(uid: String)
    fun addSosContact(contact: SosContact)
    fun removeSosContact(contact: SosContact)
    /** Pick an extra SOS number from the phone's contacts. */
    fun pickSosContact()
    /** Ask Android to let Convoy send texts. */
    fun allowSms()
    /** "I'm OK" during a crash countdown. */
    fun crashOk()
    /** Send the crash SOS now instead of waiting out the countdown. */
    fun crashSosNow()
    /** Remind me to take a break after this many minutes; 0: don't. */
    fun setBreakEvery(minutes: Int)
    /** Hold to talk on or off: the button, and hearing friends. */
    fun setTalk(on: Boolean)
    /** Halt from the intercom on or off (opt-in). */
    fun setIntercomHalt(on: Boolean)
    /** Open Android's page for letting Convoy see the music (notification access). */
    fun allowMediaAccess()
    /** Open Android's list of apps, where a restricted setting can be allowed for Convoy. */
    fun openAppsList()
    /** Stop a halt called from the intercom while it's still counting down. */
    fun cancelHaltCountdown()
    fun chooseMap(provider: MapProvider)
    fun setTheme(mode: ThemeMode)
    fun openOverlaySettings()
    fun requestBatteryUnrestricted()
    fun openAppSettings()
    /** Find the phone when its location isn't known yet, asking for location permission if needed. */
    fun locateMe()
    /** A fresh place search, one per visit to the search page (one Google billing session). */
    fun newSearch(): SearchSession
    suspend fun placeName(lat: Double, lng: Double): String?
    /** Look for a newer Convoy now (Settings). */
    fun checkForUpdate()
    /** Download the newer Convoy, or open Android's installer once it's downloaded. */
    fun update()
    /** Done with [RideUiState.linkedCode]. */
    fun dismissLink()
    /** Where a location shared from another app is. */
    suspend fun locate(shared: SharedText): Located
    /** Done with [RideUiState.shared]. */
    fun dismissShared()
}

/** Full-screen pages drawn over the map (the map stays alive underneath). */
/** Choosing the rides for a trip: a new one around [ride], or for one there is. */
private data class TripPick(val ride: String? = null, val trip: String? = null)

enum class RidePage { MAP, SEARCH, SETTINGS, GROUPS, PAST_RIDES, ROUTE, CARE, YEAR }

sealed interface RideDialog {
    /** A place to do something with. [asDest]: it was looked for as the destination. */
    data class Pin(val place: Place, val asDest: Boolean = false) : RideDialog
    /** One of the group's places, by [RoutePlace.id]: shown as it is now, also when someone changes it meanwhile. */
    data class PlaceMenu(val id: String) : RideDialog
    data object EndRide : RideDialog
    /** What's new in the version on offer ([RideUiState.update]). */
    data object Update : RideDialog
    /** A friend: where they are, and Navigate. Shows them live, by [uid]. */
    data class Rider(val uid: String) : RideDialog
    /** Before a ride: not everyone has the same Convoy. */
    data object Versions : RideDialog
    /** A ride has just started: what does the odometer say? */
    data object Odometer : RideDialog
    /** What's in my tank, and whether it's enough. */
    data object Fuel : RideDialog
    /** The tank is full again: how much did it take? */
    data object FilledUp : RideDialog
    /** What that says about the bike's mileage, next to what Convoy went by ([before], [wasMeasured] or typed). */
    data class RealMileage(val measured: Measured, val before: Double, val wasMeasured: Boolean) : RideDialog
    /** Phone one of my friends. */
    data object SpeedDial : RideDialog
    /** How to help a friend: 112, where they are, medical details. With or without an SOS from them. */
    data class Helping(val uid: String) : RideDialog
    /** Invite a friend to the group, or let family follow the ride. */
    data object Share : RideDialog
    /** Get a map of the way there for Google Maps to use without a signal. */
    data object OfflineMap : RideDialog
    /** Join another group, or start one. */
    data object JoinGroup : RideDialog
}

/** Where the map should go. [zoom] null: as it is. */
private data class Aim(val lat: Double, val lng: Double, val zoom: Double?)

/** Draws the map: (camera handle, riders, places, trails, padding covered by panels, on long-press, on marker tap by [MapPoint.id]). */
typealias MapSlot = @Composable (MapHandle, List<MapPoint>, List<MapPoint>, List<MapTrail>, PaddingValues, (Double, Double) -> Unit, (String) -> Unit) -> Unit

/** The ride screen wired to live data, the ride service and system settings. */
@Composable
fun RideScreen(code: String) {
    val context = LocalContext.current
    val riders by Ride.riders.collectAsStateWithLifecycle()
    val me by Ride.myLocation.collectAsStateWithLifecycle()
    val myId by Ride.uid.collectAsStateWithLifecycle()
    val dest by Ride.dest.collectAsStateWithLifecycle()
    val regroup by Ride.regroup.collectAsStateWithLifecycle()
    val stops by Ride.stops.collectAsStateWithLifecycle()
    val visits by Ride.visits.collectAsStateWithLifecycle()
    val halts by Ride.halts.collectAsStateWithLifecycle()
    val acks by Ride.acks.collectAsStateWithLifecycle()
    val connected by Ride.connected.collectAsStateWithLifecycle()
    val rideActive by Ride.rideActive.collectAsStateWithLifecycle()
    val authError by Ride.authError.collectAsStateWithLifecycle()
    val mapProvider by MapChoice.effective.collectAsStateWithLifecycle()
    val preferredMap by MapChoice.preferred.collectAsStateWithLifecycle()
    val googleFailed by MapChoice.googleFailed.collectAsStateWithLifecycle()
    val themeMode by ThemeChoice.mode.collectAsStateWithLifecycle()
    var showBatteryPrompt by remember { mutableStateOf(false) }
    val now by produceState(Ride.now()) {
        while (true) {
            delay(5_000)
            value = Ride.now()
        }
    }

    // Re-check system permissions when coming back from a settings screen.
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumes by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumes++ }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val canOverlay = remember(resumes) { Settings.canDrawOverlays(context) }
    val batteryOk = remember(resumes) { Sys.batteryUnrestricted(context) }
    val installAllowed = remember(resumes) { context.packageManager.canRequestPackageInstalls() }
    val hasGoogleMaps = remember(resumes) { Nav.hasMaps(context) }
    val mediaAccess = remember(resumes) { MediaAccess.allowed(context) }

    // A newer Convoy on GitHub? Looked for each time Convoy comes to the front (at most hourly).
    val update by Updates.state.collectAsStateWithLifecycle()
    val linkedCode by Ride.linkedCode.collectAsStateWithLifecycle()
    val sharedPlace by Ride.sharedPlace.collectAsStateWithLifecycle()
    val calls by Ride.calls.collectAsStateWithLifecycle()
    val crashSecondsLeft by Ride.crashCountdown.collectAsStateWithLifecycle()
    val crashDetection by Ride.crashDetection.collectAsStateWithLifecycle()
    val savePower by Ride.savePower.collectAsStateWithLifecycle()
    val haltSecondsLeft by Ride.haltCountdown.collectAsStateWithLifecycle()
    val intercomHalt by Ride.intercomHalt.collectAsStateWithLifecycle()
    val trails by Ride.trails.collectAsStateWithLifecycle()
    val pastRides by PastRides.rides.collectAsStateWithLifecycle()
    val openRide by PastRides.open.collectAsStateWithLifecycle()
    val openTrip by PastRides.openTrip.collectAsStateWithLifecycle()

    // SOS texts: extra numbers live on this phone only; texting needs Android's permission.
    var sosTexts by remember { mutableStateOf(Ride.prefs.sosTexts) }
    var myPhone by remember { mutableStateOf(Ride.prefs.phone) }
    var breakEveryMin by remember { mutableIntStateOf(Ride.prefs.breakEveryMin) }

    // Arrival times: yours while Convoy is on screen, everyone's while their card is open.
    var dragStops by remember { mutableStateOf(Ride.prefs.dragStops) }
    var versionsShown by remember {
        mutableStateOf(Ride.prefs.versionsShown.takeIf { System.currentTimeMillis() - Ride.prefs.versionsShownAt < VERSIONS_AGAIN_MS })
    }
    val joinRequested by Ride.joinRequested.collectAsStateWithLifecycle()
    var odometerOn by remember { mutableStateOf(Ride.prefs.odometerOn) }
    val fuel by Ride.fuel.collectAsStateWithLifecycle()
    val fuelOn by Ride.fuelOn.collectAsStateWithLifecycle()
    val riddenM by Ride.riddenM.collectAsStateWithLifecycle()
    val fillUps by Ride.fillUps.collectAsStateWithLifecycle()
    val fuelRequested by Ride.fuelRequested.collectAsStateWithLifecycle()
    val askOdometer by Ride.askOdometer.collectAsStateWithLifecycle()
    val endedRide by PastRides.ended.collectAsStateWithLifecycle()
    val odometerNow = remember(askOdometer, endedRide, rideActive) { Ride.prefs.odometer?.expectedKm(Ride.prefs.riddenM) }
    // Bike care: worked out again when a ride adds kilometres, a reading comes in, or the day changes.
    var careRecords by remember { mutableStateOf(Ride.prefs.care) }
    var careLater by remember { mutableStateOf(Ride.prefs.careLater) }
    val today = Care.today(now)
    val odometer = remember(askOdometer, endedRide, rideActive, riddenM) { Ride.prefs.odometer }
    val careStates = remember(careRecords, riddenM, odometer, today) {
        CareItem.entries.mapNotNull { item -> careRecords[item]?.let { Care.state(item, it, riddenM, odometer, today) } }
    }
    val times by Ride.etas.times.collectAsStateWithLifecycle()
    val arrivalsWatched = remember { MutableStateFlow<String?>(null) }
    LaunchedEffect(Unit) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                Ride.updateEtas(everyoneTo = arrivalsWatched.value) // asks for nothing that isn't due
                delay(1_000)
            }
        }
    }

    var sosContacts by remember { mutableStateOf(SosContacts.parse(Ride.prefs.sosContacts)) }
    fun saveSosContacts(list: List<SosContact>) {
        sosContacts = list
        Ride.prefs.sosContacts = SosContacts.toJson(list)
    }
    fun canSms() = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
    var smsAllowed by remember { mutableStateOf(canSms()) }
    val smsPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { smsAllowed = it }
    LaunchedEffect(resumes) { smsAllowed = canSms() } // e.g. allowed in Android's settings meanwhile
    /** The contact picked in Android's own picker, which needs no permission to read the others. */
    fun contactFrom(result: ActivityResult): SosContact? {
        val uri = result.data?.data ?: return null
        return runCatching {
            context.contentResolver.query(uri, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null)?.use { c ->
                if (c.moveToFirst()) SosContact(c.getString(0) ?: "", c.getString(1) ?: "") else null
            }
        }.getOrNull()?.takeIf { it.number.isNotBlank() }
    }
    val contactPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val picked = contactFrom(result)
        if (picked != null && sosContacts.none { SosText.clean(it.number) == SosText.clean(picked.number) }) saveSosContacts(sosContacts + picked)
    }

    // An SOS: what friends can see about me, who I've dismissed, and who's being texted.
    var medical by remember { mutableStateOf(Ride.prefs.medical) }
    fun saveMedical(m: Medical) {
        medical = m
        Ride.setMedical(m)
    }
    val homePicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        contactFrom(result)?.let { saveMedical(Ride.prefs.medical.copy(homeName = it.name, homePhone = it.number)) }
    }
    var sosSeen by remember { mutableStateOf(Ride.prefs.sosSeen) }
    val sosTexted by Ride.sosTexted.collectAsStateWithLifecycle()
    val helpFor by Ride.helpFor.collectAsStateWithLifecycle()
    val familyKey by FamilyLink.key.collectAsStateWithLifecycle()
    val groupLink by Ride.groupLink.collectAsStateWithLifecycle()
    val groups by Ride.groups.collectAsStateWithLifecycle()
    val ridingIn by Ride.ridingIn.collectAsStateWithLifecycle()
    val elsewhere by Ride.elsewhere.collectAsStateWithLifecycle()
    val groupScope = rememberCoroutineScope()
    val talk by Talk.state.collectAsStateWithLifecycle()
    val talkOn by Ride.talkOn.collectAsStateWithLifecycle()
    val heard by Talk.heard.collectAsStateWithLifecycle()
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        toast(context, if (ok) "Now hold the button and talk." else "Allow the microphone for Convoy in Android's settings to talk to your friends.")
    }

    // Phoning friends: on the number they share, or else one picked from this phone's contacts.
    var pickedNumbers by remember { mutableStateOf(FriendNumbers.parse(Ride.prefs.friendNumbers)) }
    val numbers = remember(riders, elsewhere, myId, pickedNumbers) { FriendNumbers.of(riders.values + listOfNotNull(elsewhere?.rider), myId, pickedNumbers) }
    val numbersNow by rememberUpdatedState(numbers)
    // Saved, because Android may start the screen afresh while its own is in front (turning the phone does that).
    var pickingFor by rememberSaveable { mutableStateOf<String?>(null) }
    val friendPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uid = pickingFor
        pickingFor = null
        val picked = contactFrom(result)
        if (uid == null || picked == null) return@rememberLauncherForActivityResult
        if (FriendNumbers.dialable(picked.number) == null) {
            toast(context, "That contact's number can't be called.")
            return@rememberLauncherForActivityResult
        }
        pickedNumbers = pickedNumbers + (uid to picked)
        Ride.prefs.friendNumbers = FriendNumbers.toJson(pickedNumbers)
    }
    var callWhenAnswered by rememberSaveable { mutableStateOf<String?>(null) }
    val callPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Either way: without it, the phone app opens with the number filled in.
        callWhenAnswered?.let { number -> PhoneCalls.call(context, number) }
        callWhenAnswered = null
    }
    val crashThresholdG = remember {
        context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?.let { CrashDetector.thresholdFor(it.maximumRange) } ?: CrashDetector.DEFAULT_IMPACT_G
    }
    LaunchedEffect(resumes) { if (resumes > 0) Updates.check(context) } // the first resume comes right away
    // A ride the phone died on, say: nobody ended it, but it belongs with the others.
    LaunchedEffect(resumes) {
        if (!Ride.rideActive.value) PastRides.keepUnfinished({ riderColor(it, Ride.riders.value.keys.sorted()) })
    }

    // Phone on a handlebar mount: keep the screen on during a ride while Convoy is in front.
    // Unless the phone is about to run out: the screen takes more than everything else together.
    // On the window, not with View.keepScreenOn: that one stayed on after the ride (seen on Android 16).
    val lastBitOfBattery by Ride.lastBitOfBattery.collectAsStateWithLifecycle()
    DisposableEffect(rideActive, lastBitOfBattery) {
        val window = context.findActivity()?.window
        if (rideActive && !lastBitOfBattery) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    // Put you on the map even before a ride starts (once location is allowed).
    // Later, without a ride, only coming back to Convoy tells where you've got to since.
    LaunchedEffect(resumes) {
        val known = Ride.myLocation.value
        if (known == null || (!Ride.rideActive.value && System.currentTimeMillis() - known.time > OLD_FIX_MS)) {
            val fix = Sys.currentLocation(context)
            if (Ride.myLocation.value === known && fix != null) Ride.myLocation.value = fix
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            RideService.start(context)
            if (!Sys.batteryUnrestricted(context) && !Ride.prefs.askedBattery) showBatteryPrompt = true
        } else {
            Toast.makeText(
                context,
                "Convoy needs precise location to share your position. Allow it in the app's settings.",
                Toast.LENGTH_LONG,
            ).show()
            Sys.openAppSettings(context)
        }
    }

    // "Centre on me" before Convoy knows where you are. The map centres once the fix arrives.
    val scope = rememberCoroutineScope()
    fun findMe() = scope.launch {
        if (!Sys.locationOn(context)) {
            toast(context, "Your phone's location is off. Turn it on to see yourself on the map.")
            Sys.openLocationSettings(context)
            return@launch
        }
        val slow = launch { delay(1_000); toast(context, "Finding you…", long = false) }
        val fix = Sys.currentLocation(context)
        slow.cancel()
        when {
            fix == null -> toast(context, "Couldn't find you yet. Try again in a moment.")
            Ride.myLocation.value == null -> Ride.myLocation.value = fix
        }
    }
    val locatePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        when {
            granted.values.any { it } -> findMe() // precise or approximate: either can show you on the map
            // Turned down just now; Android will ask again next time.
            context.findActivity()?.let {
                ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.ACCESS_FINE_LOCATION)
            } == true -> toast(context, "Allow location to see yourself on the map.")
            // Blocked earlier with "Don't allow": Android no longer shows the prompt, so the tap
            // used to do nothing at all. Only the app's settings page can turn it back on.
            else -> {
                toast(context, "Location is blocked for Convoy. Allow it under Permissions.")
                Sys.openAppSettings(context)
            }
        }
    }

    val actions = remember(context, permissionLauncher, locatePermission) {
        object : RideActions {
            override fun startRide() {
                val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
                permissionLauncher.launch(perms.toTypedArray())
            }
            override fun joinHandled() { Ride.joinRequested.value = false }
            override fun versionsShown(signature: String) {
                versionsShown = signature
                Ride.prefs.versionsShown = signature
                Ride.prefs.versionsShownAt = System.currentTimeMillis()
            }
            override fun askToUpdate(newest: String) = shareText(context, VersionCheck.shareText(newest), "Ask them to update")
            override fun endRide() = RideService.stop(context)
            override fun halt(reason: Reason) {
                showBatteryPrompt = false // not answered: it's asked again another time
                Ride.sendHalt(reason)
            }
            override fun call(kind: RoadCall) = Ride.sendCall(kind)
            override fun cancelHalt(id: String) {
                Ride.cancelHalt(id)
                if (!Ride.rideActive.value) Ride.textSosCancelled(context, id)
            }
            override fun setPlace(kind: PlaceKind, place: Place) = Ride.setPlace(kind, place)
            override fun removePlace(place: RoutePlace) = Ride.removePlace(place)
            override fun newTrip(dest: Place) = Ride.goTo(dest, newTrip = true)
            override fun clearRoute() = Ride.clearRoute()
            override fun orderStops(ids: List<String>) = Ride.orderStops(ids)
            override fun skipPlace(place: RoutePlace, skip: Boolean) = Ride.skipPlace(place, skip)
            override fun navigate(lat: Double, lng: Double) {
                Nav.open(context, lat, lng)
                Usage.count(Use.NAVIGATE)
            }
            override fun offlineMap(area: OfflineArea) = Nav.offlineMap(context, area)
            override fun shareCode() = shareCode(context, code)
            override fun shareFamilyLink() {
                scope.launch {
                    if (!FamilyLink.create()) toast(context, NO_LINK)
                    FamilyLink.key.value?.let { shareText(context, FamilyPage.shareText(it), "Send to family") }
                }
            }
            override fun stopFamilyLink() = FamilyLink.stop()
            override fun shareGroupLink() {
                scope.launch {
                    val link = FamilyLink.createForGroup()
                    if (link == null) toast(context, NO_LINK) else shareText(context, FamilyPage.groupShareText(link.key), "Send to family")
                }
            }
            override fun stopGroupLink() = FamilyLink.stopForGroup()
            override val care = object : CareActions {
                override fun save(item: CareItem, record: CareRecord?) {
                    careRecords = if (record == null) careRecords - item else careRecords + (item to record)
                    Ride.prefs.care = careRecords
                    putOff(careLater - item) // filled in anew: whatever was put off before doesn't count
                }
                override fun done(item: CareItem) {
                    val record = careRecords[item] ?: return
                    save(item, Care.done(record, Ride.riddenM.value, Ride.prefs.odometer, Care.today(System.currentTimeMillis())))
                    Usage.count(Use.CARE)
                }
                override fun later(item: CareItem) = putOff(careLater + (item to Ride.now() + Care.LATER_MS))
                private fun putOff(all: Map<CareItem, Long>) {
                    careLater = all
                    Ride.prefs.careLater = all
                }
            }
            override fun talk() {
                if (Talk.allowed(context)) Talk.press(context) else micPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
            override fun talked(send: Boolean) = Talk.release(send)
            override fun playAgain(id: String) = Talk.replay(id)
            override fun leaveGroup() {
                groupScope.launch {
                    // The ride ends first, with the group it's with: the next one opens right after.
                    if (Ride.rideActive.value) {
                        RideService.stop(context)
                        withTimeoutOrNull(5_000) { Ride.rideActive.first { !it } }
                    }
                    Ride.leaveGroup()
                }
            }
            override fun openGroup(code: String) {
                if (!Ride.openGroup(code)) toast(context, "You're riding with another group. End that ride first.")
            }
            override suspend fun lookAtGroups() = Ride.lookAround()
            override suspend fun joinGroup(code: String, thatsMe: Boolean, name: String?) = joining {
                name?.let(Ride::setName)
                Ride.joinGroup(code, thatsMe)
            }
            override suspend fun createGroup() = joining { Ride.createGroup() }
            private suspend fun joining(join: suspend () -> Unit): Joining = try {
                join()
                if (Ride.rideActive.value) toast(context, "You're in. You can switch to it in Settings, Groups, after this ride.")
                Joining.Done
            } catch (e: CancellationException) {
                throw e
            } catch (e: SameName) {
                Joining.Taken(e.other)
            } catch (e: Exception) {
                Joining.Problem(e.message ?: e.toString())
            }
            override fun setName(name: String) = Ride.setName(name)
            override fun chooseMap(provider: MapProvider) = MapChoice.choose(provider)
            override fun setTheme(mode: ThemeMode) = ThemeChoice.choose(mode)
            override fun setDragStops(on: Boolean) {
                dragStops = on
                Ride.prefs.dragStops = on
            }
            override fun watchArrivals(id: String?) { arrivalsWatched.value = id }
            override fun openRide(id: String?) {
                PastRides.ended.value = null
                PastRides.open.value = id
                if (id != null) Usage.count(Use.PAST_RIDE)
            }
            override fun setFuelOn(on: Boolean) = Ride.setFuelOn(on)
            override fun setFuel(rangeKm: Double, kmPerLitre: Double?, tankLitres: Double?, added: Double?) {
                Ride.prefs.fuelByRange = kmPerLitre == null
                kmPerLitre?.let {
                    if (abs(it - Ride.prefs.kmPerLitre) >= 0.05) Ride.prefs.mileageMeasured = false // typed another one
                    Ride.prefs.kmPerLitre = it.toFloat()
                }
                tankLitres?.let { Ride.prefs.tankLitres = it.toFloat() }
                Ride.noteFuel(rangeKm, full = tankLitres != null, added = added)
                Usage.count(Use.FUEL)
            }
            override fun noteLitres(litres: Double, odoKm: Int?) = Ride.noteLitres(litres, odoKm)
            override fun useMileage(kmPerLitre: Double) = Ride.useMileage(kmPerLitre)
            override fun findPetrolPump() = Nav.petrolPumps(context)
            override fun fuelHandled() { Ride.fuelRequested.value = false }
            override fun setOdometer(on: Boolean) {
                odometerOn = on
                Ride.prefs.odometerOn = on
            }
            override fun noteOdometer(km: Int?) {
                if (km != null) Ride.noteOdometer(km) else Ride.askOdometer.value = false
                if (km != null) Usage.count(Use.ODOMETER)
            }
            override fun setRideOdometer(rideId: String, start: Int?, end: Int?) {
                val mine = PastRides.rides.value.orEmpty().filter { it.me?.uid == Ride.uid.value }
                val ride = mine.firstOrNull { it.has(rideId) } ?: return
                // The latest ride's also tells what the odometer says now.
                if (!Ride.rideActive.value && ride == mine.first()) {
                    val ridden = Ride.prefs.riddenM
                    val at = System.currentTimeMillis()
                    if (end != null) Ride.readOdometer(Odometer(end, ridden, at))
                    else if (start != null) Ride.readOdometer(Odometer(start, (ridden - (ride.me?.summary?.distanceM ?: 0.0)).coerceAtLeast(0.0), at))
                }
                PastRides.setOdometer(rideId, start, end)
                Usage.count(Use.ODOMETER)
            }
            override fun rideTrails(id: String) = PastRides.trails(id) { riderColor(it, Ride.riders.value.keys.sorted()) }
            override fun renameRide(id: String, name: String) = PastRides.rename(id, name)
            override fun openTrip(id: String?) {
                PastRides.openTrip.value = id
                if (id != null) Usage.count(Use.PAST_RIDE)
            }
            override fun saveTrip(id: String?, rides: List<String>, name: String) = PastRides.saveTrip(id, rides, name)
            override suspend fun townAt(lat: Double, lng: Double) = Towns.name(lat, lng)
            override fun shareRideImage(image: ImageBitmap) = shareImage(context, image)
            override fun shareYearImage(image: ImageBitmap) {
                shareImage(context, image, "Share your year")
                Usage.count(Use.YEAR)
            }
            override fun setCrashDetection(on: Boolean) = Ride.setCrashDetection(on)
            override fun setSavePower(on: Boolean) = Ride.setSavePower(on)
            override fun setSosTexts(on: Boolean) {
                sosTexts = on
                Ride.prefs.sosTexts = on
                if (on && !smsAllowed) smsPermission.launch(Manifest.permission.SEND_SMS)
            }
            override fun setPhone(phone: String) {
                myPhone = phone
                Ride.setPhone(phone)
            }
            override fun phone(uid: String) { numbersNow[uid]?.let { phoneNumber(it.number) } }
            override fun callEmergency() = PhoneCalls.dialEmergency(context)
            override fun sosSeen(id: String) {
                // Only those that could still come back.
                sosSeen = sosSeen.intersect(Ride.halts.value.map { it.id }.toSet()) + id
                Ride.prefs.sosSeen = sosSeen
                Notifs.clearSos(context, id)
            }
            override fun helpHandled() { Ride.helpFor.value = null }
            override fun helped() = Ride.lookAway()
            override fun setMedical(medical: Medical) = saveMedical(medical)
            override fun pickHomeContact() {
                bestEffort { homePicker.launch(Intent(Intent.ACTION_PICK).setType(Phone.CONTENT_TYPE)) }
            }
            override fun phoneNumber(number: String) {
                Usage.count(Use.PHONE)
                if (PhoneCalls.allowed(context)) return PhoneCalls.call(context, number)
                callWhenAnswered = number
                callPermission.launch(Manifest.permission.CALL_PHONE)
            }
            override fun pickNumber(uid: String) {
                pickingFor = uid
                bestEffort { friendPicker.launch(Intent(Intent.ACTION_PICK).setType(Phone.CONTENT_TYPE)) }
            }
            override fun addSosContact(contact: SosContact) {
                if (sosContacts.none { SosText.clean(it.number) == SosText.clean(contact.number) }) saveSosContacts(sosContacts + contact)
                if (!smsAllowed) smsPermission.launch(Manifest.permission.SEND_SMS)
            }
            override fun removeSosContact(contact: SosContact) = saveSosContacts(sosContacts - contact)
            override fun pickSosContact() {
                bestEffort { contactPicker.launch(Intent(Intent.ACTION_PICK).setType(Phone.CONTENT_TYPE)) }
            }
            override fun allowSms() = smsPermission.launch(Manifest.permission.SEND_SMS)
            override fun crashOk() = RideService.crashOk(context)
            override fun crashSosNow() = RideService.crashSosNow(context)
            override fun setBreakEvery(minutes: Int) {
                breakEveryMin = minutes
                Ride.prefs.breakEveryMin = minutes
            }
            override fun setTalk(on: Boolean) = Ride.setTalk(on)
            override fun setIntercomHalt(on: Boolean) = Ride.setIntercomHalt(on)
            override fun allowMediaAccess() = Sys.openNotificationAccess(context)
            override fun openAppsList() = Sys.openAppsList(context)
            override fun cancelHaltCountdown() = RideService.cancelHaltCountdown(context)
            override fun openOverlaySettings() = Sys.openOverlaySettings(context)
            override fun requestBatteryUnrestricted() = Sys.requestBatteryUnrestricted(context)
            override fun openAppSettings() = Sys.openAppSettings(context)
            override fun locateMe() {
                if (Sys.hasAnyLocation(context)) findMe()
                else locatePermission.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                )
            }
            override fun newSearch() = SearchSession(
                google = GoogleSearch.client?.let(::GooglePlacesSource),
                fallback = PhotonSource(),
                onGoogleFailed = { Diag.error("Google place search failed; using OpenStreetMap for this search", it) },
                history = SearchHistory(Ride.prefs.searchHistory),
            )
            override suspend fun placeName(lat: Double, lng: Double) =
                PinNames.name(lat, lng, onGoogleMap = MapChoice.effective.value == MapProvider.GOOGLE)
            override fun checkForUpdate() = Updates.check(context, force = true)
            override fun dismissLink() { Ride.linkedCode.value = null }
            override suspend fun locate(shared: SharedText) = newSearch().locate(shared.text, shared.title)
            override fun dismissShared() { Ride.sharedPlace.value = null }
            override fun update() {
                // Installing restarts Convoy, which would end the ride.
                if (!Ride.rideActive.value) Updates.proceed(context)
            }
        }
    }

    // A finished download goes straight to Android's installer, once. [update] only changes while Convoy
    // is on screen, so a download that finishes in the background waits for the rider to come back.
    LaunchedEffect(update, rideActive) {
        val u = update
        if (u is UpdateState.Ready && !u.opened && !rideActive) actions.update()
    }
    // The first update stops at Android's "allow installs from this source". Turning that on brings the
    // rider back to Convoy, not to the installer (Android 16), so reopen it for them.
    var wasAllowed by remember { mutableStateOf(installAllowed) }
    LaunchedEffect(installAllowed) {
        if (installAllowed && !wasAllowed && update is UpdateState.Ready && !rideActive) actions.update()
        wasAllowed = installAllowed
    }


    // Invites are notifications. A friend who has never started a ride hasn't been asked yet.
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && !Ride.prefs.askedNotifications && !Ride.joinRequested.value &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Ride.prefs.askedNotifications = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    RideContent(
        state = RideUiState(
            code = code, myId = myId, me = me?.toFix(), riders = riders, dest = dest, regroup = regroup,
            halts = halts, acks = acks, connected = connected, rideActive = rideActive, authError = authError,
            mapProvider = mapProvider, googleFailed = googleFailed, now = now,
            update = update, installAllowed = installAllowed, hasGoogleMaps = hasGoogleMaps, linkedCode = linkedCode, calls = calls, crashSecondsLeft = crashSecondsLeft,
            haltSecondsLeft = haltSecondsLeft, trails = trails, pastRides = pastRides, openRide = openRide, openTrip = openTrip, shared = sharedPlace, times = times,
            stops = stops, visits = visits.orEmpty(),
            myVersion = BuildConfig.VERSION_NAME, myName = Ride.prefs.name, versionsShown = versionsShown, joinRequested = joinRequested,
            askOdometer = askOdometer, odometerNow = odometerNow, endedRide = endedRide,
            fuelLeftKm = fuel?.leftKm(riddenM)?.takeIf { it > 0 }, fuelRequested = fuelRequested, fuelByRange = Ride.prefs.fuelByRange,
            kmPerLitre = Ride.prefs.kmPerLitre.takeIf { it > 0 }?.let { Math.round(it * 10) / 10.0 },
            tankLitres = Ride.prefs.tankLitres.takeIf { it > 0 }?.let { Math.round(it * 10) / 10.0 },
            mileageMeasured = Ride.prefs.mileageMeasured, fillUps = fillUps,
            numbers = numbers, sosSeen = sosSeen, sosTexted = sosTexted, helpFor = helpFor, familyOn = familyKey != null, groupLink = groupLink,
            groups = groups, ridingIn = ridingIn, elsewhere = elsewhere, talk = talk, heard = heard,
            care = careStates, careLater = careLater, riddenM = riddenM, odometer = odometer,
        ),
        settings = SettingsUiState(
            name = Ride.prefs.name, theme = themeMode, preferredMap = preferredMap,
            googleAvailable = MapChoice.googleAvailable, googleFailed = googleFailed,
            canOverlay = canOverlay, batteryOk = batteryOk,
            dragStops = dragStops,

            breakEveryMin = breakEveryMin, odometer = odometerOn, fuel = fuelOn,
            savePower = savePower, lastRideBattery = Ride.prefs.lastRideBattery,
            crashDetection = crashDetection, strongestJoltG = Ride.prefs.lastRideStrongestG.toDouble(), crashThresholdG = crashThresholdG,
            sosTexts = sosTexts, medical = medical,
            phone = myPhone, sosContacts = sosContacts, canSendSms = smsAllowed,
            friendsWithNumbers = riders.values.filter { it.uid != myId && it.phone != null }.map { it.name }.sorted(),
            talk = talkOn, intercomHalt = intercomHalt, mediaAccess = mediaAccess, intercomLatest = Ride.prefs.intercomLatest,
        ),
        actions = actions,
        map = { handle, riderPoints, placePoints, trailLines, padding, onLongPress, onTap ->
            RideMap(handle, riderPoints, placePoints, trailLines, padding, onLongPress, onTap, Modifier.fillMaxSize())
        },
    )

    fun answered() {
        Ride.prefs.askedBattery = true
        showBatteryPrompt = false
    }
    BottomCard(Unit.takeIf { showBatteryPrompt }, name = { "Keep Convoy running" }, onDismiss = { answered() }, onHeight = {}, overHalt = rideActive) {
        BatteryCard(onAllow = { answered(); Sys.requestBatteryUnrestricted(context) }, onLater = ::answered)
    }
}

/** The ride screen as a pure function of [state]: no Firebase, services or system calls. */
@Composable
fun RideContent(
    state: RideUiState,
    settings: SettingsUiState,
    actions: RideActions,
    map: MapSlot,
    initialDialog: RideDialog? = null,
    initialPage: RidePage = RidePage.MAP,
) {
    val density = LocalDensity.current
    val mapHandle = remember { MapHandle() }
    // How much of the map the top and bottom panels cover, so the map keeps things clear of them.
    var topPanelPx by remember { mutableIntStateOf(0) }
    var bottomPanelPx by remember { mutableIntStateOf(0) }
    var cardPx by remember { mutableIntStateOf(0) }
    var fallbackNoticeHidden by remember { mutableStateOf(false) }
    var updateHidden by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf(initialDialog) }
    var aim by remember { mutableStateOf<Aim?>(null) }
    /** How often the map has been moved since it was last put back. During a ride it puts itself back after a while. */
    var touched by remember { mutableIntStateOf(0) }
    // The map centres on what these are about, so keep that clear of their card.
    val cardOnMap = if (dialog is RideDialog.Pin || dialog is RideDialog.Rider || dialog is RideDialog.PlaceMenu) cardPx else 0
    var page by remember { mutableStateOf(initialPage) }
    /** Past rides open from the map and from Settings; Back goes where you came from. */
    var pastRidesFrom by remember { mutableStateOf(RidePage.MAP) }
    fun showPastRides() {
        pastRidesFrom = page
        page = RidePage.PAST_RIDES
    }
    /** Bike care opens from its reminder on the map and from Settings. */
    var careFrom by remember { mutableStateOf(RidePage.SETTINGS) }
    fun showCare() {
        careFrom = page
        page = RidePage.CARE
    }
    // Kept when the phone goes dark or turns: a halt that's been put away shouldn't fill the screen again.
    val dismissed = rememberSaveable(saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() })) { mutableStateListOf<String>() }
    /** The finger has slid away from the talk button: letting go cancels. */
    var talkAway by remember { mutableStateOf(false) }
    var searchFor by remember { mutableStateOf("") }
    /** Looking for a place from the route page: back to it afterwards, not to the map. */
    var forRoute by remember { mutableStateOf(false) }
    /** Looking for where the group should go, so what's picked needn't be asked. */
    var forDest by remember { mutableStateOf(false) }
    fun search(fromRoute: Boolean = false, dest: Boolean = false) {
        searchFor = ""
        forRoute = fromRoute
        forDest = dest
        page = RidePage.SEARCH
    }
    fun pinDone() {
        dialog = null
        if (forRoute) page = RidePage.ROUTE
        forRoute = false
    }

    val context = LocalContext.current
    BackHandler(enabled = page != RidePage.MAP) { page = RidePage.MAP }

    // A location shared from another app: find it, then offer it like a dropped pin. Only a name: search
    // for it, so the rider picks.
    var opening by remember { mutableStateOf(false) }
    var sharedProblem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.shared) {
        val shared = state.shared ?: return@LaunchedEffect
        forRoute = false
        forDest = false
        page = RidePage.MAP
        dialog = null
        sharedProblem = null
        opening = true
        when (val found = actions.locate(shared)) {
            is Located.Here -> {
                dialog = RideDialog.Pin(found.place)
                aim = Aim(found.place.lat, found.place.lng, 14.0)
            }
            is Located.Search -> {
                searchFor = found.query
                page = RidePage.SEARCH
            }
            is Located.Problem -> sharedProblem = found.message
        }
        opening = false
        actions.dismissShared()
    }

    val me = state.me
    // Tapped "Centre on me" before your location was known: centre as soon as it is.
    var centreWhenFound by remember { mutableStateOf(false) }
    LaunchedEffect(me, centreWhenFound) {
        if (centreWhenFound && me != null) {
            mapHandle.focus(me.lat, me.lng)
            centreWhenFound = false
        }
    }
    val now = state.now
    val ids = state.riders.keys.sorted()
    val friends = state.riders.values.filter { it.uid != state.myId }.sortedBy { it.name }
    // Halt cards and pins belong to a ride in progress; an old call shouldn't linger after it ends. An SOS does stay,
    // ride or no ride, until it's cancelled or dismissed, and comes first.
    val activeHalts = state.halts.filter {
        val age = now - it.ts
        !it.cancelled && (state.rideActive && age < Thresholds.HALT_VISIBLE_MS ||
            it.reason == Reason.SOS && age < Thresholds.SOS_VISIBLE_MS && it.id !in state.sosSeen)
    }.sortedByDescending { it.reason == Reason.SOS }
    /** Someone who taps SOS again has one emergency, not two: one card, and what's done to it goes for all of them. */
    fun same(h: Halt) = if (h.reason == Reason.SOS) activeHalts.filter { it.reason == Reason.SOS && it.uid == h.uid } else listOf(h)
    fun dismiss(h: Halt) = same(h).forEach {
        dismissed += it.id
        if (it.reason == Reason.SOS) actions.sosSeen(it.id)
    }
    val latest = when (val u = state.update) {
        is UpdateState.Available -> u.release.version
        is UpdateState.Downloading -> u.release.version
        is UpdateState.Ready -> u.release.version
        is UpdateState.Failed -> u.release.version
        else -> null
    }
    val versions = VersionCheck.of(state.myVersion, state.myId, state.myName, state.riders, latest, now)

    /** Start, unless there's something to sort out first. */
    fun start() {
        if (versions != null && versions.signature != state.versionsShown) dialog = RideDialog.Versions else actions.startRide()
    }
    val ready by rememberUpdatedState(state.riders.isNotEmpty())
    val startNow by rememberUpdatedState { start() } // not ::start, which counts as unchanged when what it looks at has
    LaunchedEffect(state.joinRequested) {
        if (!state.joinRequested) return@LaunchedEffect
        // Convoy may have been opened just now, by that tap: wait a little for the others.
        withTimeoutOrNull(3_000) { snapshotFlow { ready }.first { it } }
        actions.joinHandled()
        if (!state.rideActive) startNow()
    }

    LaunchedEffect(state.askOdometer) { if (state.askOdometer && dialog == null) dialog = RideDialog.Odometer }
    LaunchedEffect(state.fuelRequested) {
        if (!state.fuelRequested) return@LaunchedEffect
        page = RidePage.MAP
        dialog = RideDialog.Fuel
        actions.fuelHandled()
    }
    // Another group: what was open is about places and friends of the one before.
    var shownGroup by remember { mutableStateOf(state.code) }
    LaunchedEffect(state.code) {
        if (shownGroup == state.code) return@LaunchedEffect
        shownGroup = state.code
        dialog = null
        aim = null
        if (page == RidePage.GROUPS) delay(SWITCHED_MS) // which shows the switch first
        page = RidePage.MAP
    }
    LaunchedEffect(state.elsewhere != null && state.helpFor == null && dialog !is RideDialog.Helping) {
        if (state.elsewhere != null && state.helpFor == null && dialog !is RideDialog.Helping) actions.helped()
    }
    LaunchedEffect(state.helpFor) {
        val uid = state.helpFor ?: return@LaunchedEffect
        page = RidePage.MAP
        dialog = RideDialog.Helping(uid) // shows as soon as the group is here, if Convoy was closed
        actions.helpHandled()
    }

    val myId = state.myId ?: "me"
    val route = remember(state.dest, state.regroup, state.stops, state.visits, now) {
        Route.of(state.dest, state.regroup, state.stops, state.visits, now)
    }
    val ridingNow = StopText.others(state.riders, myId, now).map { it.name }.sorted()
    /** Stops somebody on this ride still has to get to: me, or a friend who's riding. */
    val toCome = route.toCome(StopText.others(state.riders, myId, now).map { it.uid } + myId)
    /** Where a map without a signal could still be of use. Getting one is for before the ride. */
    val offlineTo = route.places.firstOrNull { it.kind == PlaceKind.DEST && it.aheadOf(myId) }?.takeIf { !state.rideActive && state.hasGoogleMaps }
    // Centre on what the card is about once it's up: in the part of the map it leaves free.
    LaunchedEffect(aim, cardOnMap > 0) {
        val a = aim
        if (a == null || cardOnMap == 0) return@LaunchedEffect
        repeat(2) { withFrameNanos {} } // the map hears about the card a frame later
        mapHandle.focus(a.lat, a.lng, a.zoom)
        if (!state.rideActive) touched++ // away from me, so there should be a way back
        aim = null
    }
    // Where the place on the card is, until it's decided what it's for.
    val picked = (dialog as? RideDialog.Pin)?.place?.let { MapPoint("pin", it.lat, it.lng, it.label, place = true, chosen = true) }

    val cards = activeHalts.filter { it.id !in dismissed && it.id !in state.sosSeen }
        .distinctBy { if (it.reason == Reason.SOS) it.uid else it.id }
    val mine = cards.filter { it.uid == state.myId }.take(2)
    val theirs = cards.filter { it.uid != state.myId }
    // One at a time, SOS first. With my own SOS out, someone's fuel stop can wait.
    val alarm = theirs.firstOrNull()?.takeUnless { it.reason != Reason.SOS && mine.any { m -> m.reason == Reason.SOS } }?.let { h ->
        Alarm(
            h, listOfNotNull(Geo.describe(me, h.lat, h.lng), if (now - h.ts >= 60_000) "${Geo.ago(now - h.ts)} ago" else null).joinToString(", ").ifEmpty { null },
            others = theirs.map { it.name }.distinct() - h.name,
        )
    }
    /** The ink screens: during a ride, and whenever a friend needs help. */
    val inkScreen = state.rideActive || alarm != null
    val ink = Ink.of(LocalDarkTheme.current, alarm != null)
    LightStatusBar(!LocalDarkTheme.current && alarm == null)
    var more by remember { mutableStateOf(false) }
    LaunchedEffect(alarm?.halt?.id, state.rideActive) { more = false }
    // Halt comes up right where Start ride was. Only then: opening Convoy in the middle of a ride, it works at once.
    var haltReady by remember { mutableStateOf(state.rideActive) }
    LaunchedEffect(state.rideActive) {
        if (!state.rideActive) haltReady = false
        else if (!haltReady) {
            delay(HALT_WAITS_MS)
            haltReady = true
        }
    }

    // During a ride the map keeps everyone in view by itself, until it's touched.
    var screen by remember { mutableStateOf(IntSize.Zero) }
    var shown by remember { mutableStateOf<MapStart?>(null) }
    var shownIn by remember { mutableStateOf<PaddingValues?>(null) }
    SideEffect { mapHandle.onTouched = { touched++ } }
    LaunchedEffect(touched, state.rideActive) {
        if (touched == 0 || !state.rideActive) return@LaunchedEffect // before a ride, nothing moves it back by itself
        delay(KeepInView.HANDS_OFF_MS)
        touched = 0
    }
    val clearTop = if (inkScreen || topPanelPx == 0) maxOf(topPanelPx, with(density) { 64.dp.roundToPx() }) else topPanelPx // not under the clock
    /** Me and [others], in the part of the map that's free. */
    fun around(others: List<Rider>): MapStart? = if (screen == IntSize.Zero) null else with(density) {
        KeepInView.of(
            me, others.map { Spot(it.lat!!, it.lng!!) },
            calling = alarm?.halt?.let { h -> if (h.lat != null && h.lng != null) Spot(h.lat, h.lng) else null },
            widthDp = screen.width.toDp().value - 2 * 76.0, heightDp = (screen.height - clearTop - bottomPanelPx).toDp().value - 2 * 36.0,
        )
    }
    val view = if (!state.rideActive) null else around(friends.filter { it.riding && it.lat != null && it.lng != null && now - it.ts <= Thresholds.STALE_MS })
    // A card about something on the map. It goes by itself if that's gone.
    val card = when (val d = dialog) {
        is RideDialog.Pin -> d
        is RideDialog.PlaceMenu -> d.takeIf { route.find(it.id) != null }
        is RideDialog.Rider -> d.takeIf { it.uid in state.riders }
        RideDialog.Versions -> d.takeIf { versions != null }
        RideDialog.Odometer -> d.takeIf { state.rideActive }
        RideDialog.Fuel, RideDialog.FilledUp, is RideDialog.RealMileage -> d
        RideDialog.SpeedDial -> d.takeIf { friends.isNotEmpty() }
        is RideDialog.Helping -> d.takeIf { state.help(it.uid) != null }
        RideDialog.Share, RideDialog.EndRide, RideDialog.JoinGroup -> d
        RideDialog.Update -> d.takeIf { state.update is UpdateState.Available }
        RideDialog.OfflineMap -> d.takeIf { offlineTo != null }
        null -> null
    }
    val mapIsFree = touched == 0 && card == null && page == RidePage.MAP && !more
    val mapPadding = with(density) {
        if (cardOnMap > 0) PaddingValues(top = clearTop.toDp(), bottom = cardOnMap.toDp())
        else {
            // Google's logo stays above the fade. As much room at the top, so the map's middle, where the crosshair puts me, is the
            // middle of what can be seen. Less on a phone held sideways.
            val room = FADE_OVER_MAP.coerceAtMost((screen.height - clearTop - bottomPanelPx).coerceAtLeast(0).toDp() / 4)
            PaddingValues(top = clearTop.toDp() + room, bottom = bottomPanelPx.toDp() + room)
        }
    }
    LaunchedEffect(view, mapIsFree, mapPadding) {
        // During a ride: wherever it goes now, it won't be what we last set. Before one, only a touch changes that.
        if (!mapIsFree) { if (view != null) shown = null }
        else if (view != null && (shownIn != mapPadding || KeepInView.worthIt(shown, view))) {
            repeat(2) { withFrameNanos {} } // the map hears about its edges a frame later
            if (mapHandle.show(view)) {
                shown = view
                shownIn = mapPadding
            }
        }
    }
    /** Before a ride it's known after Recentre, until the map is moved. */
    val looking = view ?: shown?.takeIf { touched == 0 }
    fun left(lng: Double) = labelLeft(me, lng, looking, with(density) { screen.width.toDp().value.toDouble() }, room = 40 + 125.0 * density.fontScale)
    val placePoints = buildList {
        for (p in route.places) {
            if (p.over) continue // the group has been and gone
            val behind = !p.aheadOf(myId) && !p.isHere(myId)
            val open = (dialog as? RideDialog.PlaceMenu)?.id == p.id
            add(MapPoint(p.id, p.place.lat, p.place.lng, p.shortLabel, place = true, faded = behind, chosen = open, labelLeft = left(p.place.lng)))
        }
        for (h in activeHalts) {
            if (h.lat != null && h.lng != null) add(MapPoint("halt-${h.id}", h.lat, h.lng, "", dot = true))
        }
    }

    val riderPoints = buildList {
        for (f in friends) {
            if (f.lat == null || f.lng == null) continue
            add(
                MapPoint(
                    f.uid, f.lat, f.lng, f.name, note = mapNote(f, me, now, route), faded = !f.riding || now - f.ts > Thresholds.STALE_MS,
                    lowBattery = f.riding && (f.battery ?: 100) < LOW_BATTERY, calling = f.uid == alarm?.halt?.uid, chosen = (dialog as? RideDialog.Rider)?.uid == f.uid, labelLeft = left(f.lng),
                )
            )
        }
        me?.let { add(MapPoint(state.myId ?: "me", it.lat, it.lng, "You", isMe = true, rotation = it.bearing ?: 0f)) }
    }
    // Everyone's recent path, mine the darkest and on top: shows who took a different road.
    val trailLines = state.trails.entries.sortedBy { it.key == state.myId }.mapNotNull { (uid, segments) ->
        val rider = state.riders[uid] ?: return@mapNotNull null
        val faded = !rider.riding || now - rider.ts > Thresholds.STALE_MS
        if (uid == state.myId) MapTrail(uid, hex(ink.ink), segments, opacity = if (faded) 0.35 else 1.0, widthDp = 4f)
        else MapTrail(uid, hex(ink.ink), segments, opacity = if (faded) 0.15 else 0.3, widthDp = 4f)
    }

    val said = if (!state.rideActive || alarm != null) emptyList()
    else state.heard.filter { it.id !in dismissed && now - it.sentAt < TalkRules.VISIBLE_MS }.take(2)

    /** One of the group's places, from the map or the number: centred above its card. */
    fun openPlace(p: RoutePlace) {
        dialog = RideDialog.PlaceMenu(p.id)
        aim = Aim(p.place.lat, p.place.lng, null)
    }
    /** Closed without an answer. */
    fun closeCard() {
        if (dialog is RideDialog.Odometer) actions.noteOdometer(null)
        if (dialog is RideDialog.Pin) pinDone() else dialog = null
    }
    /** Halt is on the screen, and stays there: cards end above it. The pages don't have it. */
    val haltThere = state.rideActive && page == RidePage.MAP
    val panelAlpha by animateFloatAsState(if (card != null) 0f else 1f, label = "panel")

    Box(Modifier.fillMaxSize().onSizeChanged { screen = it }) {
        Box(Modifier.fillMaxSize().zIndex(-2f)) {
            CompositionLocalProvider(LocalMapAlarm provides (alarm != null)) { map(mapHandle, riderPoints, placePoints + listOfNotNull(picked), trailLines, mapPadding, { lat, lng ->
                dialog = RideDialog.Pin(Place(lat, lng, DROPPED_PIN))
                aim = Aim(lat, lng, null)
            }) { id ->
                // A friend, or one of the group's places: the same as tapping them in the panels.
                // Centred above the card, or that would be over them.
                route.find(id)?.let { openPlace(it) } ?: friends.firstOrNull { it.uid == id }?.let {
                    dialog = RideDialog.Rider(it.uid)
                    if (it.lat != null && it.lng != null) aim = Aim(it.lat, it.lng, null)
                }
            } }
        }

        // A faint edge under the status bar, so the clock can be read over the map.
        if (alarm == null) Box(Modifier.fillMaxWidth().height(64.dp).background(Brush.verticalGradient(listOf(ink.land.copy(alpha = 0.85f), ink.land.copy(alpha = 0f)))))

        // --- top: notices, my halt, what friends said. Not over a friend's halt, or what's under More. ---
        if (alarm == null && !more) Column(
            // Before a ride, under Past rides and Settings.
            Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(top = if (state.rideActive) 8.dp else 60.dp, start = 12.dp, end = 12.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Halt cards come and go below this block; only the fixed part counts as covering the map.
            Column(
                // Not boundsInRoot: with nothing in here that's zero, and the map would forget the clock and the words above.
                Modifier.onGloballyPositioned { topPanelPx = it.positionInRoot().y.roundToInt() + it.size.height }.graphicsLayer { alpha = panelAlpha },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val care = if (state.rideActive) emptyList() else Care.toMention(state.care, state.careLater, now)
                when {
                    state.authError != null -> InkNotice("Something's wrong", state.authError, "auth_error")
                    opening -> InkNotice("Finding the place you shared…", null, "opening_shared")
                    sharedProblem != null -> InkNotice("That didn't work", sharedProblem, "shared_problem", close = "shared_problem_hide" to { sharedProblem = null })
                    state.googleFailed && !fallbackNoticeHidden -> InkNotice(
                        "Google Maps didn't load", "You're seeing OpenFreeMap instead. Check the Maps key and billing.", "google_failed",
                        close = "google_failed_hide" to { fallbackNoticeHidden = true },
                    )
                    // Not during a ride: installing restarts Convoy.
                    !state.rideActive && !updateHidden && state.update.worthSaying -> UpdateBanner(
                        state.update, onClick = { if (state.update is UpdateState.Available) dialog = RideDialog.Update else actions.update() }, onLater = { updateHidden = true },
                    )
                    // Before a ride, not during: nobody oils a chain at 80.
                    care.isNotEmpty() -> CareBanner(
                        care.first(), more = care.size - 1, onOpen = ::showCare, onDone = { actions.care.done(care.first().item) },
                        onLater = { care.forEach { actions.care.later(it.item) } },
                    )
                }
                if (!inkScreen && settings.fuel) Row(Modifier.padding(horizontal = 12.dp)) {
                    InkWord(fuelWords(state.fuelLeftKm), "fuel", onMap = true) { dialog = RideDialog.Fuel }
                }
            }
            state.haltSecondsLeft?.let { HaltCountdownCard(it, onCancel = actions::cancelHaltCountdown) }
            for (h in mine) {
                val got = same(h).flatMap { state.acks[it.id].orEmpty().keys }.toSet()
                MyHaltCard(
                    h = h,
                    // An SOS also reaches phones without a ride running: those show once they have it.
                    friends = friends.filter { it.riding || h.reason == Reason.SOS && it.uid in got },
                    ackedBy = got,
                    texts = if (h.reason != Reason.SOS) null
                    else state.sosTexted[h.id] ?: SosText.soon(h, settings.sosTexts && settings.canSendSms, settings.sosContacts, now),
                    onEmergency = if (h.reason == Reason.SOS) actions::callEmergency else null,
                    onCancel = { same(h).forEach { actions.cancelHalt(it.id) } },
                    onHide = { dismiss(h) },
                )
            }
            // Friends' road calls, briefly: they're spoken too, so this is just a reminder of who said what.
            if (state.rideActive) {
                for (c in state.calls.filter { it.uid != state.myId && it.id !in dismissed && now - it.sentAt in 0..Thresholds.CALL_VISIBLE_MS }.take(2)) {
                    CallCard(c, me, now, onDismiss = { dismissed += c.id })
                }
                for (s in said) {
                    SaidCard(s, now, onPlay = { actions.playAgain(s.id) }, onDismiss = { dismissed += s.id })
                }
            }
        }

        // --- bottom. Out of the way while a card is there: this can be taller. ---
        val phone: (() -> Unit)? = if (friends.isNotEmpty()) ({ dialog = RideDialog.SpeedDial }) else null
        run {
            val next = route.ahead(myId).firstOrNull()?.let { placeLine(it, route, state) }
            val at = route.at(myId)?.let { placeLine(it, route, state) }
            // Before a ride it's about the whole way, not the next stop.
            val last = route.ahead(myId).lastOrNull()?.let { placeLine(it, route, state) }
            val before = if (inkScreen) null else Before(
                arrival = (last?.arrival as? ArrivalRow.State.OnTheWay)?.let { (if (it.rough) "about " else "") + clock(it) },
                hasRoute = route.places.any { !it.over }, alone = friends.isEmpty(),
                start = { start() }, pastRides = ::showPastRides, open = ::openPlace,
            )
            CompositionLocalProvider(LocalMapAlarm provides (alarm != null)) {
                InkRide(
                    riding = state.rideActive, before = before, headline = Headline.of(if (before == null) next else last, at, me),
                    above = when {
                        !state.connected -> if (state.rideActive) "No signal. Halts go out later." else "No signal"
                        at != null && next != null -> listOfNotNull("You're at ${at.place.shortLabel}", at.company).joinToString(", ")
                        at?.company != null -> at.company.replaceFirstChar { it.uppercase() }
                        // Not on the map, so nothing else would tell.
                        else -> friends.filter { it.riding && (it.lat == null || it.lng == null) }.map { it.name }.ifEmpty { null }
                            ?.let { "No location from ${StopText.names(it)} yet" }
                    },
                    alarm = alarm, followed = state.followed, haltReady = haltReady,
                    fuelLeft = if (settings.fuel) fuelWords(state.fuelLeftKm) else null,
                    open = more, onOpen = { more = it }, onHeight = { bottomPanelPx = it }, onTop = { if (alarm != null) topPanelPx = it },
                    modifier = Modifier.zIndex(if (mine.isEmpty() && said.isEmpty()) 0f else -1f), rest = { panelAlpha },
                    credit = if (state.mapProvider == MapProvider.OPENFREEMAP) ({ MapCredit() }) else null,
                    actions = InkActions(
                        // With a card open too: that goes, and it's about the halt from then on.
                        halt = { reason ->
                            forRoute = false
                            closeCard()
                            if (state.linkedCode != null) actions.dismissLink()
                            actions.halt(reason)
                        },
                        call = actions::call, go = { actions.navigate(it.place.lat, it.place.lng) }, search = { search() },
                        route = { page = RidePage.ROUTE }, share = { dialog = RideDialog.Share }, settings = { page = RidePage.SETTINGS },
                        end = { dialog = RideDialog.EndRide }, phone = phone, fuel = { dialog = RideDialog.Fuel },
                        locate = when {
                            state.rideActive -> if (touched > 0) Locate("Show everyone", "everyone") { touched = 0 } else null
                            // Before a ride: once the map has been moved, or there's still to find out where I am. Me in the
                            // middle, as the map itself centres it: friends who aren't riding may be anywhere.
                            touched > 0 || me == null -> Locate(if (me == null) "Find me" else "Show me", "center_me") {
                                touched = 0
                                if (me == null) {
                                    centreWhenFound = true
                                    actions.locateMe()
                                } else mapHandle.focus(me.lat, me.lng)
                            }
                            else -> null
                        },
                        talk = if (!settings.talk || friends.isEmpty()) null else { m ->
                            TalkButton(
                                talking = state.talk != TalkState.Idle, onPress = actions::talk, onAway = { talkAway = it },
                                onRelease = { send -> talkAway = false; actions.talked(send) }, modifier = m,
                            )
                        },
                        dismiss = { alarm?.let { dismiss(it.halt) } },
                        navigate = alarm?.halt?.let { h -> if (h.lat != null && h.lng != null) ({ actions.navigate(h.lat, h.lng) }) else null },
                        callThem = alarm?.halt?.uid?.takeIf { it in state.numbers }?.let { uid -> { actions.phone(uid) } },
                        help = alarm?.halt?.takeIf { it.reason == Reason.SOS }?.let { h -> { dialog = RideDialog.Helping(h.uid) } },
                    ),
                )
            }
        }
        if (state.talk != TalkState.Idle) {
            val (hearing, deaf) = TalkRules.hearing(friends, state.myId)
            TalkPanel(
                state.talk, hearing, deaf, away = talkAway,
                // Taller than what it covers: what it says is above the finger, not under it.
                minHeight = with(density) { bottomPanelPx.toDp() } + 132.dp, modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        // --- full-screen pages over the map ---
        when (page) {
            RidePage.SEARCH -> {
                // Rank results around me; if my position isn't known yet, around what the map shows, or a friend.
                val near = me ?: mapHandle.center() ?: friends.firstNotNullOfOrNull { r ->
                    if (r.lat != null && r.lng != null) Fix(r.lat, r.lng) else null
                }
                val search = remember { actions.newSearch() }
                SearchScreen(
                    near = near,
                    session = search,
                    onPick = { p ->
                        page = RidePage.MAP
                        dialog = RideDialog.Pin(p, asDest = forDest)
                        aim = Aim(p.lat, p.lng, 13.0)
                    },
                    onBack = { page = if (forRoute) RidePage.ROUTE else RidePage.MAP },
                    initialQuery = searchFor,
                )
            }
            RidePage.ROUTE -> RoutePage(
                route = route,
                me = me,
                line = { p, on -> placeLine(p, on, state) },
                onOpen = { dialog = RideDialog.PlaceMenu(it.id) },
                dragging = settings.dragStops,
                onDragging = actions::setDragStops,
                onOrder = actions::orderStops,
                onAddStop = { search(fromRoute = true) },
                onDestination = { search(fromRoute = true, dest = true) },
                onClear = { page = RidePage.MAP; actions.clearRoute() },
                online = state.connected,
                riding = ridingNow,
                kmPerLitre = state.kmPerLitre.takeIf { settings.fuel && !state.rideActive },
                onOffline = if (offlineTo == null) null else ({ dialog = RideDialog.OfflineMap }),
                onBack = { page = RidePage.MAP },
            )
            RidePage.SETTINGS -> SettingsScreen(
                code = state.code,
                settings = settings,
                update = state.update,
                rideActive = state.rideActive,
                actions = actions,
                onBack = { page = RidePage.MAP },
                pastRides = state.pastRides,
                onPastRides = ::showPastRides,
                care = state.care,
                onCare = ::showCare,
                namesake = { Groups.namesake(it, state.riders.values, state.myId, state.groups.filter { g -> g.code != state.code }) },
                groups = state.groups, ridingIn = state.ridingIn, online = state.connected, onGroups = { page = RidePage.GROUPS },
            )
            RidePage.GROUPS -> GroupsPage(
                state.code, state.groups, state.ridingIn, state.rideActive, online = state.connected, now, actions,
                onAdd = { dialog = RideDialog.JoinGroup }, onLeft = { page = RidePage.MAP }, onBack = { page = RidePage.SETTINGS },
            )
            RidePage.CARE -> CarePage(state.care, state.riddenM, state.odometer, Care.today(now), actions.care, onBack = { page = careFrom })
            RidePage.PAST_RIDES -> PastRidesPage(
                state.pastRides, now, onOpen = { actions.openRide(it) }, onTrip = { actions.openTrip(it) }, onYear = { page = RidePage.YEAR }, onBack = { page = pastRidesFrom },
            )
            RidePage.YEAR -> YearPage(state.pastRides.orEmpty(), now, onShare = actions::shareYearImage, onBack = { page = RidePage.PAST_RIDES })
            RidePage.MAP -> Unit
        }

        BottomCard(
            card,
            name = { d ->
                when (d) {
                    is RideDialog.Pin -> d.place.label
                    is RideDialog.PlaceMenu -> route.find(d.id)?.label
                    is RideDialog.Rider -> state.riders[d.uid]?.name
                    RideDialog.Versions -> "Convoy versions"
                    RideDialog.Odometer -> "Odometer"
                    RideDialog.Fuel, RideDialog.FilledUp -> "Fuel"
                    is RideDialog.RealMileage -> "Your mileage"
                    RideDialog.SpeedDial -> "Call a friend"
                    is RideDialog.Helping -> "Help for a friend"
                    RideDialog.Share -> "Share"
                    RideDialog.EndRide -> "End the ride?"
                    RideDialog.Update -> "Update"
                    RideDialog.OfflineMap -> "Offline map"
                    RideDialog.JoinGroup -> "Join a group"
                }.orEmpty()
            },
            onDismiss = { closeCard() },
            onHeight = { cardPx = it },
            whole = { it is RideDialog.Helping },
            overHalt = haltThere, alarm = alarm != null,
        ) { d ->
            when (d) {
                is RideDialog.Pin -> PickedPlaceCard(
                    place = d.place,
                    me = me,
                    placeName = actions::placeName,
                    dest = state.dest,
                    stops = toCome,
                    stopsFull = route.full,
                    asDest = d.asDest,
                    online = state.connected,
                    riding = ridingNow,
                    onSet = { kind, place -> actions.setPlace(kind, place); pinDone() },
                    onNewTrip = { actions.newTrip(it); pinDone() },
                    onClose = ::pinDone,
                )
                is RideDialog.PlaceMenu -> route.find(d.id)?.let { p ->
                    GroupPlaceCard(
                        p = p,
                        myId = myId,
                        me = me,
                        rows = EtaText.rows(myId, me?.spot(), friends, p, route, state.times, now),
                        byWay = p.aheadOf(myId) && route.before(myId, p) != null,
                        watch = { on -> actions.watchArrivals(p.id.takeIf { on }) },
                        onNavigate = { dialog = null; actions.navigate(p.place.lat, p.place.lng) },
                        onShow = { dialog = null; page = RidePage.MAP; mapHandle.focus(p.place.lat, p.place.lng, 14.0) },
                        stops = toCome.size,
                        online = state.connected,
                        onChange = { dialog = null; search(fromRoute = page == RidePage.ROUTE, dest = true) },
                        onClear = { dialog = null; page = RidePage.MAP; actions.clearRoute() },
                        onSkip = { skip -> dialog = null; actions.skipPlace(p, skip) },
                        onRemove = { dialog = null; actions.removePlace(p) },
                        onClose = { dialog = null },
                    )
                }
                is RideDialog.Rider -> state.riders[d.uid]?.let { r ->
                    FriendCard(
                        r = r,
                        me = me,
                        now = now,
                        route = route,
                        myVersion = state.myVersion,
                        number = state.numbers[r.uid],
                        onCall = { dialog = null; actions.phone(r.uid) },
                        onPickNumber = { actions.pickNumber(r.uid) },
                        onNavigate = {
                            dialog = null
                            if (r.lat != null && r.lng != null) {
                                wontFollow(r, now)?.let { toast(context, it) } // over Google Maps, where it matters
                                actions.navigate(r.lat, r.lng)
                            }
                        },
                        onHelp = { dialog = RideDialog.Helping(r.uid) },
                        onClose = { dialog = null },
                    )
                }
                RideDialog.Share -> ShareCard(
                    code = state.code, rideLink = state.familyOn, groupLink = state.groupLink, mine = state.groupLink?.by == myId, riding = state.rideActive,
                    onInvite = { dialog = null; actions.shareCode() },
                    onRide = actions::shareFamilyLink, onStopRide = actions::stopFamilyLink,
                    onGroup = actions::shareGroupLink, onStopGroup = actions::stopGroupLink,
                    onClose = { dialog = null },
                )
                // Stays open: you may need the next thing on it after the call.
                is RideDialog.Helping -> state.help(d.uid)?.let { help ->
                    HelpCard(
                        help = help, me = me, now = now, number = state.numbers[d.uid],
                        placeName = actions::placeName,
                        onCall = { actions.phone(d.uid) },
                        onEmergency = actions::callEmergency,
                        onHome = actions::phoneNumber,
                        onNavigate = { if (help.lat != null && help.lng != null) actions.navigate(help.lat, help.lng) },
                        onClose = { dialog = null },
                    )
                }
                RideDialog.SpeedDial -> SpeedDialCard(
                    friends = friends,
                    numbers = state.numbers,
                    status = { friendStatus(it, me, now, route) },
                    myNumberShared = settings.phone.isNotBlank(),
                    onCall = { dialog = null; actions.phone(it.uid) },
                    onPick = { actions.pickNumber(it.uid) },
                    onAddMine = { dialog = null; page = RidePage.SETTINGS },
                    onClose = { dialog = null },
                )
                RideDialog.Fuel -> {
                    // By road, by way of the stops still to come.
                    val last = route.ahead(myId).lastOrNull()
                    val way = last?.let { placeLine(it, route, state).arrival as? ArrivalRow.State.OnTheWay }
                    FuelCard(
                        left = state.fuelLeftKm,
                        reach = FuelText.reach(state.fuelLeftKm, way?.meters, last?.shortLabel.orEmpty()),
                        friends = FuelText.friends(state.riders.values, myId, now).map { (r, km) -> FuelLine(r.uid, r.name, km) },
                        byRange = state.fuelByRange, kmPerLitre = state.kmPerLitre, tankLitres = state.tankLitres,
                        measured = state.mileageMeasured,
                        onSave = { range, perLitre, tank, added ->
                            val after = if (tank == null) emptyList() else FillUps.add(state.fillUps, FillUp(now, state.riddenM, full = true), state.odometer)
                            dialog = if (FillUps.worthAsking(after, settings.odometer)) RideDialog.FilledUp else null
                            actions.setFuel(range, perLitre, tank, added)
                        },
                        onFindPump = actions::findPetrolPump,
                        onClose = { dialog = null },
                    )
                }
                RideDialog.FilledUp -> FilledUpCard(
                    fillUps = state.fillUps,
                    odometer = if (settings.odometer) state.odometer?.expectedKm(state.riddenM) else null,
                    asking = settings.odometer,
                    onSave = { litres, odoKm ->
                        val measured = FillUps.measure(FillUps.answered(state.fillUps, litres, odoKm))
                        val before = state.kmPerLitre
                        dialog = if (measured != null && before != null) RideDialog.RealMileage(measured, before, state.mileageMeasured) else null
                        actions.noteLitres(litres, odoKm)
                    },
                    onSkip = { dialog = null },
                )
                is RideDialog.RealMileage -> MileageCard(d.measured, d.before, d.wasMeasured, onUse = { dialog = null; actions.useMileage(d.measured.kmPerLitre) }, onKeep = { dialog = null })
                RideDialog.Odometer -> OdometerStartCard(
                    guess = state.odometerNow,
                    onSave = { dialog = null; actions.noteOdometer(it) },
                    onSkip = { dialog = null; actions.noteOdometer(null) },
                )
                RideDialog.Versions -> versions?.let { v ->
                    VersionCard(
                        check = v,
                        onUpdate = when (state.update) {
                            is UpdateState.Available -> { -> dialog = RideDialog.Update }
                            is UpdateState.Ready, is UpdateState.Failed -> { -> dialog = null; actions.update() }
                            else -> null
                        },
                        onAsk = { actions.askToUpdate(v.newest) },
                        onStart = { dialog = null; actions.versionsShown(v.signature); actions.startRide() },
                        onClose = { dialog = null },
                    )
                }
                RideDialog.JoinGroup -> JoinGroupCard(
                    state.myName, now, join = actions::joinGroup, create = actions::createGroup,
                    // It's the open one now. During a ride it's only on the list.
                    onDone = { dialog = null; if (!state.rideActive) page = RidePage.MAP }, onClose = { dialog = null },
                )
                RideDialog.EndRide -> EndRideCard(state.followed, onEnd = { dialog = null; actions.endRide() }, onClose = { dialog = null })
                RideDialog.OfflineMap -> offlineTo?.let { to ->
                    val window = LocalWindowInfo.current.containerSize
                    val (wide, high) = with(LocalDensity.current) { window.width.toDp().value.toInt() to window.height.toDp().value.toInt() }
                    val way = listOfNotNull(me?.spot()) + route.ahead(myId).map { it.spot }
                    OfflineMapCard(
                        to = to.place.label.substringBefore(", "),
                        area = remember(way, wide, high) { if (me == null) null else OfflineArea.of(way, wide, high) },
                        online = state.connected,
                        onOpen = { dialog = null; actions.offlineMap(it) },
                        onLocate = actions::locateMe,
                        onClose = { dialog = null },
                    )
                }
                RideDialog.Update -> (state.update as? UpdateState.Available)?.let {
                    UpdateCard(
                        it.release, state.installAllowed, onUpdate = { dialog = null; actions.update() }, onLater = { dialog = null; updateHidden = true },
                        onClose = { dialog = null },
                    )
                }
            }
        }

        // A trip, and a past ride, also the one that just ended: over the map and pages (but under a crash countdown).
        val rides = state.pastRides.orEmpty()
        val tours = remember(state.pastRides) { Tours.of(rides) }
        val towns = remember { mutableStateMapOf<String, Pair<String?, String?>>() }
        var picking by remember { mutableStateOf<TripPick?>(null) }
        val openRide = state.openRide?.let { id -> rides.firstOrNull { it.has(id) } }
        state.openTrip?.let { id -> tours.firstOrNull { it.id == id } }?.let { trip ->
            key(trip.id) {
                TripPage(
                    trip, now, actions::rideTrails, map, state.mapProvider, towns, actions::townAt,
                    myName = state.riders[state.myId]?.name.orEmpty(),
                    covered = openRide != null || picking != null,
                    onDay = { actions.openRide(it.id) },
                    onRename = { actions.saveTrip(trip.id, trip.rides.map(PastRide::id), it) },
                    onChange = { picking = TripPick(trip = trip.id) },
                    onSplit = { actions.openTrip(null); actions.saveTrip(trip.id, emptyList(), "") },
                    onShare = actions::shareRideImage,
                    onClose = { actions.openTrip(null) },
                )
            }
        }
        openRide?.let { found ->
            val trip = tours.firstOrNull { t -> t.rides.any { it.id == found.id } }
            val ride = if (trip == null) found else found.copy(towns = towns[found.id])
            key(state.openRide) {
                PastRideScreen(
                    ride, now, actions::rideTrails, map, state.mapProvider,
                    myId = state.myId,
                    riding = state.rideActive,
                    askOdometer = settings.odometer && state.endedRide?.let(ride::has) == true,
                    odometerNow = state.odometerNow,
                    asking = settings.odometer,
                    onAsking = actions::setOdometer,
                    onOdometer = { start, end -> actions.setRideOdometer(ride.id, start, end) },
                    onRename = { actions.renameRide(ride.id, it) },
                    dayOf = trip?.let { TripText.dayOf(it, ride) },
                    onTrip = { picking = TripPick(ride = ride.id) }.takeIf { trip == null },
                    onShare = actions::shareRideImage,
                    onClose = { actions.openRide(null) },
                )
            }
        }
        picking?.let { pick ->
            val trip = tours.firstOrNull { it.id == pick.trip }
            val ride = rides.firstOrNull { pick.ride != null && it.has(pick.ride) }
            // Someone else may have split it up meanwhile.
            if (trip == null && ride == null) LaunchedEffect(pick) { picking = null }
            else key(pick) {
                TripPickPage(
                    rides, ride, trip, now, towns, actions::townAt,
                    onSave = { ids, name ->
                        val id = actions.saveTrip(trip?.id, ids, name)
                        picking = null
                        if (trip == null) {
                            actions.openRide(null)
                            actions.openTrip(id)
                        }
                    },
                    onBack = { picking = null },
                )
            }
        }

        // Crash countdown: over everything, pages included.
        state.crashSecondsLeft?.let { CrashCountdown(it, onOk = actions::crashOk, onSosNow = actions::crashSosNow) }
    }

    // Opened a group link while in a group: one I'm in already just opens; another one, ask first.
    val linked = state.linkedCode
    val known = linked == state.code || state.groups.any { it.code == linked }
    LaunchedEffect(linked) {
        if (linked == null || !known) return@LaunchedEffect
        actions.dismissLink()
        if (linked != state.code) actions.openGroup(linked)
    }
    BottomCard(linked?.takeIf { !known }, name = { "Join the group?" }, onDismiss = { actions.dismissLink() }, onHeight = {}, overHalt = haltThere, alarm = alarm != null) { next ->
        GroupLinkCard(next, state.rideActive, state.myName, now, join = actions::joinGroup, onDone = actions::dismissLink, onClose = actions::dismissLink)
    }
}

/** "Fuel for 180 km", or an invitation to fill it in. */
private fun fuelWords(leftKm: Double?) = leftKm?.let { "Fuel for ${FuelText.about(it)} km" } ?: "Set fuel"

/** A picture of a ride to the share sheet, through the app's file provider. */
private fun shareImage(context: Context, image: ImageBitmap, title: String = "Share your ride") {
    bestEffort {
        val file = File(File(context.cacheDir, "share").apply { mkdirs() }, "convoy-ride.png")
        file.outputStream().use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .apply { clipData = ClipData.newRawUri(null, uri) } // lets the share sheet show a preview
        context.startActivity(Intent.createChooser(send, title))
    }
}

private fun shareCode(context: Context, code: String) = shareText(context, JoinLinks.shareText(code), "Share group link")

private fun shareText(context: Context, text: String, title: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, title))
}

private fun toast(context: Context, text: String, long: Boolean = true) =
    Toast.makeText(context, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()

/** The clock and the rest of the status bar: dark on white, white on the red of a friend's halt. */
@Composable
private fun LightStatusBar(light: Boolean) {
    val view = LocalView.current
    val window = LocalContext.current.findActivity()?.window ?: return
    LaunchedEffect(light) { WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = light }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

// --- top ---

/** OpenFreeMap asks to be credited; Google Maps draws its own logo. */
@Composable
internal fun MapCredit() {
    Text(
        "© OpenFreeMap © OpenMapTiles © OpenStreetMap",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

internal data class FriendStatus(val text: String, val alarming: Boolean = false, val faded: Boolean = false)

internal fun friendStatus(r: Rider, me: Fix?, now: Long, route: Route): FriendStatus {
    if (!r.riding) return FriendStatus("Not riding", faded = true)
    if (r.ts == 0L) return FriendStatus("Waiting for GPS", faded = true)
    val age = now - r.ts
    if (age > Thresholds.STALE_MS) return FriendStatus("No signal, ${Geo.ago(age)}", faded = true)
    val stillFor = r.stillSince?.let { now - it } ?: 0L
    if (stillFor > 60_000) {
        // Stopped where the group stops is nothing to worry about.
        StopText.whereabouts(r, route)?.let { return FriendStatus("$it, ${Geo.ago(stillFor)}") }
        val where = if (me != null && r.lat != null && r.lng != null) ", ${Geo.shortDistance(Geo.distanceM(me.lat, me.lng, r.lat, r.lng))}" else ""
        return FriendStatus("Stopped ${Geo.ago(stillFor)}$where", alarming = stillFor >= Thresholds.STOPPED_ALERT_MS)
    }
    return FriendStatus(Geo.describe(me, r.lat, r.lng) ?: "${(r.speed * 3.6).roundToInt()} km/h")
}

/** Crash detected: the countdown to an SOS, with an I'm OK button big enough for gloves. */
@Composable
private fun CrashCountdown(secondsLeft: Int, onOk: () -> Unit, onSosNow: () -> Unit) = CompositionLocalProvider(LocalMapAlarm provides true) {
    LightStatusBar(false)
    InkPage("crash_countdown") {
        val ink = ink()
        val sizes = LocalInkSizes.current
        Column(Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = sizes.side).padding(top = if (sizes.small) 8.dp else 18.dp, bottom = sizes.below)) {
            InkHeading("Crash\ndetected", "crash_title", lines = 2)
            Spacer(Modifier.weight(0.3f))
            BigText("$secondsLeft", null, if (sizes.small) 170.dp else 260.dp, 0.dp, ink.ink)
            InkName("seconds to an SOS\nto your group", "crash_about", Modifier.padding(top = if (sizes.small) 14.dp else 24.dp))
            Spacer(Modifier.weight(1f))
            InkBar("Send SOS now", "crash_sos_now", onClick = onSosNow)
            Spacer(Modifier.height(if (sizes.small) 14.dp else 26.dp))
            Surface(onClick = onOk, shape = InkText.CORNER, color = ink.halt, contentColor = ink.onHalt, modifier = Modifier.fillMaxWidth().height(if (sizes.small) 96.dp else 122.dp).testTag("crash_ok")) {
                Box(contentAlignment = Alignment.Center) { Text("I'm OK", style = InkText.button.copy(fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight(600), letterSpacing = (-0.04).em)) }
            }
        }
    }
}

/** Over the map while riding: a few words, and one or two things to do about them. */
@Composable
internal fun InkCard(tag: String, content: @Composable ColumnScope.() -> Unit) {
    val ink = ink()
    Surface(shape = RoundedCornerShape(22.dp), color = ink.tint, contentColor = ink.ink, modifier = Modifier.fillMaxWidth().testTag(tag)) {
        Column(Modifier.padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 10.dp), content = content)
    }
}

/** A friend's road call, for a minute after it was spoken. */
@Composable
private fun CallCard(c: Call, me: Fix?, now: Long, onDismiss: () -> Unit) = InkCard("call_card") {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${c.name}: ${c.kind.label}", style = MaterialTheme.typography.titleLarge)
            Text(
                listOfNotNull(Geo.describe(me, c.lat, c.lng), "${Geo.ago(now - c.sentAt)} ago").joinToString(", "),
                style = MaterialTheme.typography.bodyLarge, color = ink().muted,
            )
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(56.dp).testTag("call_dismiss")) { Icon(painterResource(Ic.close), "Dismiss") }
    }
}

/** A halt called from the intercom, about to go out. */
@Composable
private fun HaltCountdownCard(secondsLeft: Int, onCancel: () -> Unit) {
    val ink = ink()
    Surface(shape = InkText.CORNER, color = ink.halt, contentColor = ink.onHalt, modifier = Modifier.fillMaxWidth().testTag("halt_countdown")) {
        Row(Modifier.padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            BigText("$secondsLeft", null, 64.dp, 0.dp, ink.onHalt, Modifier.width(52.dp))
            Column(Modifier.weight(1f)) {
                Text("Calling a halt", style = InkText.button)
                InkNote("Press play on your intercom to cancel", color = ink.onHalt)
            }
            Spacer(Modifier.width(10.dp))
            InkPill("Cancel", "halt_countdown_cancel", 64.dp, ink.onHalt, ink.halt, Modifier.width(104.dp), onCancel)
        }
    }
}

/** My own halt: who has it, and taking it back. */
@Composable
private fun MyHaltCard(
    h: Halt, friends: List<Rider>, ackedBy: Set<String>,
    /** An SOS: who it's being texted to, or will be. */
    texts: String?,
    /** An SOS: call 112. */
    onEmergency: (() -> Unit)?,
    onCancel: () -> Unit, onHide: () -> Unit,
) = InkCard("halt_card_mine") {
    val muted = ink().muted
    Text(h.mine(), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 2.dp))
    val got = friends.count { it.uid in ackedBy }
    val riding = friends.count { it.riding }
    Text(
        when {
            friends.isEmpty() && h.reason == Reason.SOS -> "No friend's phone has it yet"
            // Only phones that have it are listed then: "everyone" would be a guess.
            riding == 0 && got > 0 -> if (got == 1) "1 phone has it" else "$got phones have it"
            friends.isEmpty() -> "No one else is riding right now"
            got == friends.size -> "Everyone got it"
            got == 0 -> "Waiting for ${StopText.names(friends.map { it.name })}"
            else -> "${StopText.names(friends.filter { it.uid in ackedBy }.map { it.name })} got it, waiting for ${StopText.names(friends.filter { it.uid !in ackedBy }.map { it.name })}"
        },
        style = MaterialTheme.typography.bodyLarge, color = muted, modifier = Modifier.padding(top = 4.dp).testTag("halt_got"),
    )
    texts?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = muted, modifier = Modifier.testTag("sos_texts")) }
    if (onEmergency != null) {
        Button(onClick = onEmergency, shape = CircleShape, modifier = Modifier.fillMaxWidth().padding(top = 12.dp, end = 8.dp).height(64.dp).testTag("halt_112")) {
            Text("Call 112", style = MaterialTheme.typography.titleLarge)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        val words = ButtonDefaults.textButtonColors(contentColor = ink().ink)
        TextButton(onClick = onHide, colors = words, modifier = Modifier.heightIn(min = 56.dp)) { Text("Hide", style = MaterialTheme.typography.titleMedium) }
        TextButton(onClick = onCancel, colors = words, modifier = Modifier.heightIn(min = 56.dp).testTag("halt_cancel")) { Text("Cancel it", style = MaterialTheme.typography.titleMedium) }
    }
}

// --- bottom ---

// --- dialogs ---

private const val NO_LINK = "The link couldn't be made. Check your internet and try again."

/** Without a ride running, your position is looked up again when you come back to Convoy after this long. */
private const val OLD_FIX_MS = 2 * 60_000L

/** The same different versions are brought up again before a ride after this long: likely the next ride. */
private const val VERSIONS_AGAIN_MS = 12 * 60 * 60_000L

@Composable
private fun ColumnScope.BatteryCard(onAllow: () -> Unit, onLater: () -> Unit) {
    CardHeader("Keep Convoy running", "battery_card", about = null, onClose = onLater, long = true)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        InkNote("To save battery, Android may pause Convoy in the background. That would stop location sharing and halts mid-ride.")
        InkNote(
            "On Xiaomi, Oppo, Vivo, Realme and OnePlus phones, also set Battery to \"No restrictions\" and turn on Autostart in the app's settings.",
            Modifier.padding(top = 10.dp, bottom = 26.dp),
        )
    }
    InkAnswers("Later", "battery_later", onLater, "Allow", "battery_allow", onAllow)
}

/** Popups are separate windows; expose their test tags too, for on-device automation. */
internal val DialogTags = Modifier.semantics { testTagsAsResourceId = true }

