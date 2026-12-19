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
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal val PALETTE = listOf("#1E88E5", "#E53935", "#43A047", "#8E24AA", "#FB8C00", "#00897B", "#6D4C41", "#D81B60")
private const val DEST_COLOR = "#263238"
private const val REGROUP_COLOR = "#E07A00"
private const val HALT_COLOR = "#D32F2F"
private const val PIN_COLOR = "#1B5EBF"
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
}

/** What the settings page shows. */
data class SettingsUiState(
    val name: String,
    val theme: ThemeMode,
    val twoWheeler: Boolean,
    val bubble: Boolean,
    val preferredMap: MapProvider,
    val googleAvailable: Boolean,
    val googleFailed: Boolean,
    val canOverlay: Boolean,
    val batteryOk: Boolean,
    val showTrails: Boolean = true,
    /** Show arrival times. */
    val arrivalTimes: Boolean = true,
    /** Stops are dragged into order, instead of moved with arrows. */
    val dragStops: Boolean = false,
    /** The panel during a ride is folded, for more of the map. */
    val panelFolded: Boolean = false,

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
    /** Turn the phone up for halts and other alarms. */
    val loudHalts: Boolean = true,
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
    /** Puts the stops in this order (their ids), for everyone. */
    fun orderStops(ids: List<String>)
    /** Leaves a place out of my own way, or puts it back. */
    fun skipPlace(place: RoutePlace, skip: Boolean)
    fun navigate(lat: Double, lng: Double)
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
    fun leaveGroup()
    fun setName(name: String)
    fun setTwoWheeler(on: Boolean)
    fun setBubble(on: Boolean)
    fun setShowTrails(on: Boolean)
    /** Arrival times on or off. */
    fun setArrivalTimes(on: Boolean)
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
    /** Send a picture of a ride to the share sheet. */
    fun shareRideImage(image: ImageBitmap)
    /** The same for a whole year. */
    fun shareYearImage(image: ImageBitmap)
    /** The fuel range and its warnings on or off. */
    fun setFuelOn(on: Boolean)
    /** My tank is good for [rangeKm]. With litres: the bike's mileage, and how big the tank is if this was a full one. */
    fun setFuel(rangeKm: Double, kmPerLitre: Double?, tankLitres: Double?)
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
    /** Folds the panel during a ride, or brings it all back. */
    fun foldPanel(folded: Boolean)
    /** Turning the phone up for halts on or off. */
    fun setLoudHalts(on: Boolean)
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
enum class RidePage { MAP, SEARCH, SETTINGS, PAST_RIDES, ROUTE, CARE, YEAR }

sealed interface RideDialog {
    data class Pin(val place: Place) : RideDialog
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
    /** Phone one of my friends. */
    data object SpeedDial : RideDialog
    /** How to help a friend: 112, where they are, medical details. With or without an SOS from them. */
    data class Helping(val uid: String) : RideDialog
    /** Invite a friend to the group, or let family follow the ride. */
    data object Share : RideDialog
}

/** Where the map should go. [zoom] null: as it is. */
private data class Aim(val lat: Double, val lng: Double, val zoom: Double?)

/** Shown as a card at the bottom ([BottomCard]), not as a popup. */
private val RideDialog?.isCard: Boolean
    get() = this is RideDialog.Pin || this is RideDialog.PlaceMenu || this is RideDialog.Rider || this is RideDialog.Versions ||
        this is RideDialog.Odometer || this is RideDialog.Fuel || this is RideDialog.SpeedDial || this is RideDialog.Helping ||
        this is RideDialog.Share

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
    val bubble by Ride.bubbleEnabled.collectAsStateWithLifecycle()
    val themeMode by ThemeChoice.mode.collectAsStateWithLifecycle()
    var twoWheeler by remember { mutableStateOf(Ride.prefs.twoWheeler) }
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
    val showTrails by Ride.showTrails.collectAsStateWithLifecycle()

    // SOS texts: extra numbers live on this phone only; texting needs Android's permission.
    var sosTexts by remember { mutableStateOf(Ride.prefs.sosTexts) }
    var myPhone by remember { mutableStateOf(Ride.prefs.phone) }
    var loudHalts by remember { mutableStateOf(Ride.prefs.loudHalts) }
    var breakEveryMin by remember { mutableIntStateOf(Ride.prefs.breakEveryMin) }

    // Arrival times: yours while Convoy is on screen, everyone's while their card is open.
    var arrivalTimes by remember { mutableStateOf(Ride.prefs.arrivalTimes) }
    var dragStops by remember { mutableStateOf(Ride.prefs.dragStops) }
    var panelFolded by remember { mutableStateOf(Ride.prefs.panelFolded) }
    var versionsShown by remember {
        mutableStateOf(Ride.prefs.versionsShown.takeIf { System.currentTimeMillis() - Ride.prefs.versionsShownAt < VERSIONS_AGAIN_MS })
    }
    val joinRequested by Ride.joinRequested.collectAsStateWithLifecycle()
    var odometerOn by remember { mutableStateOf(Ride.prefs.odometerOn) }
    val fuel by Ride.fuel.collectAsStateWithLifecycle()
    val fuelOn by Ride.fuelOn.collectAsStateWithLifecycle()
    val riddenM by Ride.riddenM.collectAsStateWithLifecycle()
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
    LaunchedEffect(arrivalTimes) {
        if (!arrivalTimes) return@LaunchedEffect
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
    val talk by Talk.state.collectAsStateWithLifecycle()
    val talkOn by Ride.talkOn.collectAsStateWithLifecycle()
    val heard by Talk.heard.collectAsStateWithLifecycle()
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        toast(context, if (ok) "Now hold the button and talk." else "Allow the microphone for Convoy in Android's settings to talk to your friends.")
    }

    // Phoning friends: on the number they share, or else one picked from this phone's contacts.
    var pickedNumbers by remember { mutableStateOf(FriendNumbers.parse(Ride.prefs.friendNumbers)) }
    val numbers = remember(riders, myId, pickedNumbers) { FriendNumbers.of(riders.values, myId, pickedNumbers) }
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
            override fun halt(reason: Reason) = Ride.sendHalt(reason)
            override fun call(kind: RoadCall) = Ride.sendCall(kind)
            override fun cancelHalt(id: String) {
                Ride.cancelHalt(id)
                if (!Ride.rideActive.value) Ride.textSosCancelled(context, id)
            }
            override fun setPlace(kind: PlaceKind, place: Place) = Ride.setPlace(kind, place)
            override fun removePlace(place: RoutePlace) = Ride.removePlace(place)
            override fun orderStops(ids: List<String>) = Ride.orderStops(ids)
            override fun skipPlace(place: RoutePlace, skip: Boolean) = Ride.skipPlace(place, skip)
            override fun navigate(lat: Double, lng: Double) {
                Nav.open(context, lat, lng)
                Usage.count(Use.NAVIGATE)
            }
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
                if (Ride.rideActive.value) RideService.stop(context)
                Ride.leaveGroup()
            }
            override fun setName(name: String) = Ride.setName(name)
            override fun setTwoWheeler(on: Boolean) {
                twoWheeler = on
                Ride.prefs.twoWheeler = on
            }
            override fun setBubble(on: Boolean) {
                Ride.setBubble(on)
                if (on && !Settings.canDrawOverlays(context)) Sys.openOverlaySettings(context)
            }
            override fun chooseMap(provider: MapProvider) = MapChoice.choose(provider)
            override fun setTheme(mode: ThemeMode) = ThemeChoice.choose(mode)
            override fun setShowTrails(on: Boolean) = Ride.setShowTrails(on)
            override fun setDragStops(on: Boolean) {
                dragStops = on
                Ride.prefs.dragStops = on
            }
            override fun setArrivalTimes(on: Boolean) {
                arrivalTimes = on
                Ride.prefs.arrivalTimes = on
            }
            override fun watchArrivals(id: String?) { arrivalsWatched.value = id }
            override fun openRide(id: String?) {
                PastRides.ended.value = null
                PastRides.open.value = id
                if (id != null) Usage.count(Use.PAST_RIDE)
            }
            override fun setFuelOn(on: Boolean) = Ride.setFuelOn(on)
            override fun setFuel(rangeKm: Double, kmPerLitre: Double?, tankLitres: Double?) {
                Ride.prefs.fuelByRange = kmPerLitre == null
                kmPerLitre?.let { Ride.prefs.kmPerLitre = it.toFloat() }
                tankLitres?.let { Ride.prefs.tankLitres = it.toFloat() }
                Ride.noteFuel(rangeKm)
                Usage.count(Use.FUEL)
            }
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
            override fun foldPanel(folded: Boolean) {
                panelFolded = folded
                Ride.prefs.panelFolded = folded
            }
            override fun setLoudHalts(on: Boolean) {
                loudHalts = on
                Ride.prefs.loudHalts = on
            }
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
            update = update, installAllowed = installAllowed, linkedCode = linkedCode, calls = calls, crashSecondsLeft = crashSecondsLeft,
            haltSecondsLeft = haltSecondsLeft, trails = trails, pastRides = pastRides, openRide = openRide, shared = sharedPlace, times = times,
            stops = stops, visits = visits.orEmpty(),
            myVersion = BuildConfig.VERSION_NAME, myName = Ride.prefs.name, versionsShown = versionsShown, joinRequested = joinRequested,
            askOdometer = askOdometer, odometerNow = odometerNow, endedRide = endedRide,
            fuelLeftKm = fuel?.leftKm(riddenM)?.takeIf { it > 0 }, fuelRequested = fuelRequested, fuelByRange = Ride.prefs.fuelByRange,
            kmPerLitre = Ride.prefs.kmPerLitre.takeIf { it > 0 }?.let { Math.round(it * 10) / 10.0 },
            tankLitres = Ride.prefs.tankLitres.takeIf { it > 0 }?.let { Math.round(it * 10) / 10.0 },
            numbers = numbers, sosSeen = sosSeen, sosTexted = sosTexted, helpFor = helpFor, familyOn = familyKey != null, groupLink = groupLink, talk = talk, heard = heard,
            care = careStates, careLater = careLater, riddenM = riddenM, odometer = odometer,
        ),
        settings = SettingsUiState(
            name = Ride.prefs.name, theme = themeMode, twoWheeler = twoWheeler, bubble = bubble, preferredMap = preferredMap,
            googleAvailable = MapChoice.googleAvailable, googleFailed = googleFailed,
            canOverlay = canOverlay, batteryOk = batteryOk,
            showTrails = showTrails, arrivalTimes = arrivalTimes, dragStops = dragStops, panelFolded = panelFolded,

            breakEveryMin = breakEveryMin, odometer = odometerOn, fuel = fuelOn,
            savePower = savePower, lastRideBattery = Ride.prefs.lastRideBattery,
            crashDetection = crashDetection, strongestJoltG = Ride.prefs.lastRideStrongestG.toDouble(), crashThresholdG = crashThresholdG,
            sosTexts = sosTexts, medical = medical,
            phone = myPhone, sosContacts = sosContacts, canSendSms = smsAllowed,
            friendsWithNumbers = riders.values.filter { it.uid != myId && it.phone != null }.map { it.name }.sorted(),
            talk = talkOn, loudHalts = loudHalts, intercomHalt = intercomHalt, mediaAccess = mediaAccess, intercomLatest = Ride.prefs.intercomLatest,
        ),
        actions = actions,
        map = { handle, riderPoints, placePoints, trailLines, padding, onLongPress, onTap ->
            RideMap(handle, riderPoints, placePoints, trailLines, padding, onLongPress, onTap, Modifier.fillMaxSize())
        },
    )

    if (showBatteryPrompt) {
        BatteryDialog(
            onAllow = {
                Ride.prefs.askedBattery = true
                showBatteryPrompt = false
                Sys.requestBatteryUnrestricted(context)
            },
            onLater = {
                Ride.prefs.askedBattery = true
                showBatteryPrompt = false
            },
        )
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
    val signals = LocalSignals.current
    val mapHandle = remember { MapHandle() }
    // How much of the map the top and bottom panels cover, so the map keeps things clear of them.
    var topPanelPx by remember { mutableIntStateOf(0) }
    var bottomPanelPx by remember { mutableIntStateOf(0) }
    var cardPx by remember { mutableIntStateOf(0) }
    var fallbackNoticeHidden by remember { mutableStateOf(false) }
    var updateHidden by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf(initialDialog) }
    var aim by remember { mutableStateOf<Aim?>(null) }
    // The map centres on what these two are about, so keep that clear of their card. Looking up one of the
    // group's places leaves the map alone.
    val cardOnMap = if (dialog is RideDialog.Pin || dialog is RideDialog.Rider) cardPx else 0
    val mapPadding = with(density) { PaddingValues(top = topPanelPx.toDp(), bottom = (if (cardOnMap > 0) cardOnMap else bottomPanelPx).toDp()) }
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
    val dismissed = remember { mutableStateListOf<String>() }
    /** The finger has slid away from the talk button: letting go cancels. */
    var talkAway by remember { mutableStateOf(false) }
    var searchFor by remember { mutableStateOf("") }
    /** Looking for a place from the route page: back to it afterwards, not to the map. */
    var forRoute by remember { mutableStateOf(false) }
    fun search(fromRoute: Boolean = false) {
        searchFor = ""
        forRoute = fromRoute
        page = RidePage.SEARCH
    }
    fun pinDone() {
        dialog = null
        if (forRoute) page = RidePage.ROUTE
        forRoute = false
    }

    BackHandler(enabled = page != RidePage.MAP) { page = RidePage.MAP }

    // A location shared from another app: find it, then offer it like a dropped pin. Only a name: search
    // for it, so the rider picks.
    var opening by remember { mutableStateOf(false) }
    var sharedProblem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.shared) {
        val shared = state.shared ?: return@LaunchedEffect
        forRoute = false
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
    val riderPoints = buildList {
        for (r in friends) {
            if (r.lat == null || r.lng == null) continue
            val faded = !r.riding || now - r.ts > Thresholds.STALE_MS
            add(MapPoint(r.uid, r.lat, r.lng, r.name, riderColor(r.uid, ids), if (faded) 0.45 else 1.0))
        }
        val mine = state.myId?.let { riderColor(it, ids) } ?: PALETTE[0]
        me?.let {
            add(MapPoint(state.myId ?: "me", it.lat, it.lng, "You", mine, isMe = true, icon = Ic.navigate, rotation = it.bearing ?: 0f))
        }
    }
    // Everyone's recent path in their colour (mine too): shows who took a different road.
    val trailLines = if (!settings.showTrails) emptyList() else state.trails.mapNotNull { (uid, segments) ->
        val r = state.riders[uid] ?: return@mapNotNull null
        val faded = !r.riding || now - r.ts > Thresholds.STALE_MS
        MapTrail(uid, riderColor(uid, ids), segments, opacity = if (faded) 0.35 else 0.75)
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
    val placePoints = buildList {
        for (p in route.places) {
            if (p.over) continue // the group has been and gone
            val behind = !p.aheadOf(myId) && !p.isHere(myId)
            val color = if (p.kind == PlaceKind.REGROUP) REGROUP_COLOR else DEST_COLOR
            val icon = when (p.kind) {
                PlaceKind.DEST -> Ic.flag
                PlaceKind.REGROUP -> Ic.regroup
                PlaceKind.STOP -> null
            }
            add(
                MapPoint(
                    p.id, p.place.lat, p.place.lng, p.label, color, if (behind) 0.45 else 1.0,
                    icon = icon, number = p.number.takeIf { p.kind == PlaceKind.STOP },
                )
            )
        }
        for (h in activeHalts) {
            if (h.lat != null && h.lng != null) {
                add(MapPoint("halt-${h.id}", h.lat, h.lng, "${h.name}: ${h.reason.label}", HALT_COLOR, icon = Ic.of(h.reason)))
            }
        }
    }

    // Centre on what the card is about once it's up: in the part of the map it leaves free.
    LaunchedEffect(aim, cardOnMap > 0) {
        val a = aim
        if (a == null || cardOnMap == 0) return@LaunchedEffect
        repeat(2) { withFrameNanos {} } // the map hears about the card a frame later
        mapHandle.focus(a.lat, a.lng, a.zoom)
        aim = null
    }
    // Where the place on the card is, until it's decided what it's for.
    val picked = (dialog as? RideDialog.Pin)?.place?.let { MapPoint("pin", it.lat, it.lng, it.label, PIN_COLOR, icon = Ic.place) }

    val cards = activeHalts.filter { it.id !in dismissed && it.id !in state.sosSeen }
        .distinctBy { if (it.reason == Reason.SOS) it.uid else it.id }.take(2)
    val said = if (!state.rideActive) emptyList()
    else state.heard.filter { it.id !in dismissed && now - it.sentAt < TalkRules.VISIBLE_MS }.take(2)

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().zIndex(-2f)) {
            val alarm = state.rideActive && cards.any { it.uid != state.myId }
            CompositionLocalProvider(LocalMapAlarm provides alarm) { map(mapHandle, riderPoints, placePoints + listOfNotNull(picked), trailLines, mapPadding, { lat, lng ->
                dialog = RideDialog.Pin(Place(lat, lng, DROPPED_PIN))
                aim = Aim(lat, lng, null)
            }) { id ->
                // A friend, or one of the group's places: the same as tapping them in the panels.
                if (route.find(id) != null) dialog = RideDialog.PlaceMenu(id)
                else friends.firstOrNull { it.uid == id }?.let { dialog = RideDialog.Rider(it.uid) }
            } }
        }

        // --- top: group bar, notices, friends, halt cards ---
        Column(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Halt cards come and go below this block; only the fixed part counts as covering the map.
            Column(
                Modifier.onGloballyPositioned { topPanelPx = it.boundsInRoot().bottom.roundToInt() },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TopBar(
                    code = state.code,
                    connected = state.connected,
                    rideActive = state.rideActive,
                    followed = state.followed,
                    onShare = { dialog = RideDialog.Share },
                    onSearch = { search() },
                    onSettings = { page = RidePage.SETTINGS },
                )
                state.authError?.let { Notice(it, Ic.offline) }
                if (opening) Opening()
                sharedProblem?.let { Notice("$it Tap to hide.", Ic.pin, onClick = { sharedProblem = null }) }
                if (state.googleFailed && !fallbackNoticeHidden) {
                    Notice(
                        "Google Maps didn't load, so you're seeing OpenFreeMap. Check the Maps key and billing. Tap to hide.",
                        Ic.map,
                        onClick = { fallbackNoticeHidden = true },
                    )
                }
                // Not during a ride: installing restarts Convoy.
                if (!state.rideActive && !updateHidden) {
                    UpdateBanner(state.update) {
                        if (state.update is UpdateState.Available) dialog = RideDialog.Update else actions.update()
                    }
                }
                // Before a ride, not during: nobody oils a chain at 80.
                if (!state.rideActive) {
                    val mention = Care.toMention(state.care, state.careLater, now)
                    mention.firstOrNull()?.let { s ->
                        CareBanner(
                            s, more = mention.size - 1, onOpen = ::showCare, onDone = { actions.care.done(s.item) },
                            onLater = { mention.forEach { actions.care.later(it.item) } },
                        )
                    }
                }
                // Centres on them behind their card, so closing it leaves them in view.
                FriendStrip(friends, me, now, ids, route, onShare = actions::shareCode) { r ->
                    dialog = RideDialog.Rider(r.uid)
                    if (r.lat != null && r.lng != null) aim = Aim(r.lat, r.lng, 15.0)
                }
            }
            state.haltSecondsLeft?.let { HaltCountdownCard(it, onCancel = actions::cancelHaltCountdown) }
            for (h in cards) {
                if (h.uid == state.myId) {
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
                } else {
                    HaltCard(
                        h = h, me = me, now = now,
                        onDismiss = { dismiss(h) },
                        onHelp = if (h.reason == Reason.SOS) { -> dialog = RideDialog.Helping(h.uid) } else null,
                        onCall = if (h.uid in state.numbers) { -> actions.phone(h.uid) } else null,
                        onNavigate = { if (h.lat != null && h.lng != null) actions.navigate(h.lat, h.lng) },
                    )
                }
            }
            // Friends' road calls, briefly: they're spoken too, so this is just a reminder of who said what.
            if (state.rideActive) {
                for (c in state.calls.filter { it.uid != state.myId && it.id !in dismissed && now - it.sentAt in 0..Thresholds.CALL_VISIBLE_MS }.take(2)) {
                    CallCard(c, me, now, onDismiss = { dismissed += c.id })
                }
                for (s in said) {
                    SaidCard(s, parse(riderColor(s.uid, ids)), now, onPlay = { actions.playAgain(s.id) }, onDismiss = { dismissed += s.id })
                }
            }
        }

        // --- bottom: map buttons, then the panel. Out of the way while a card is there: the panel can be taller. ---
        val folded = state.rideActive && settings.panelFolded
        val panelAlpha by animateFloatAsState(if (dialog.isCard) 0f else 1f, label = "panel")
        Column(
            // On a small phone the two meet: a halt, an SOS or what a friend said then goes in front of this, not behind it.
            Modifier.align(Alignment.BottomCenter).zIndex(if (cards.isEmpty() && said.isEmpty()) 0f else -1f).fillMaxWidth().graphicsLayer { alpha = panelAlpha },
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Box(Modifier.weight(1f)) {
                    // Google Maps draws its own logo; OpenFreeMap's attribution goes here.
                    if (state.mapProvider == MapProvider.OPENFREEMAP) MapCredit()
                }
                // Only what's about the map itself. Everything else is in the panel: the map needs the room.
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    RoundButton(Ic.fitAll, "Show everyone", "fit_all") { mapHandle.fit(riderPoints + placePoints) }
                    RoundButton(Ic.myLocation, "Centre on me", "center_me") {
                        if (me != null) mapHandle.focus(me.lat, me.lng)
                        else {
                            centreWhenFound = true
                            actions.locateMe()
                        }
                    }
                }
            }
            // Only the panel counts as covering the map: the round buttons above it are small and on the
            // right, and counting them pushed the Google logo halfway up the screen.
            BottomPanel(foldable = state.rideActive, onHeight = { bottomPanelPx = it }) {
                val places: @Composable () -> Unit = {
                    PlacesSection(
                        route = route,
                        myId = myId,
                        line = { placeLine(it, route, state, settings.arrivalTimes) },
                        onOpen = { dialog = RideDialog.PlaceMenu(it.id) },
                        onNavigate = { actions.navigate(it.lat, it.lng) },
                        onRoute = { page = RidePage.ROUTE },
                        onSetDestination = { search() },
                        short = folded,
                    )
                }
                if (state.rideActive) FoldingTop(folded, actions::foldPanel) { places() } else places()
                val phone: (() -> Unit)? = if (friends.isNotEmpty()) ({ dialog = RideDialog.SpeedDial }) else null
                val fuelChip: (@Composable () -> Unit)? =
                    if (settings.fuel) { -> FuelChip(state.fuelLeftKm) { dialog = RideDialog.Fuel } } else null
                if (state.rideActive) {
                    HaltControls(
                        folded = folded, onHalt = actions::halt, onCall = actions::call, onEnd = { dialog = RideDialog.EndRide },
                        talk = if (!settings.talk || friends.isEmpty()) null else { m ->
                            TalkButton(
                                talking = state.talk != TalkState.Idle, onPress = actions::talk, onAway = { talkAway = it },
                                onRelease = { send -> talkAway = false; actions.talked(send) }, modifier = m,
                            )
                        },
                        onPhone = phone, fuel = fuelChip,
                    )
                } else {
                    StartRide(onStart = { start() }, onPastRides = ::showPastRides, onPhone = phone, fuel = fuelChip)
                }
            }
        }
        if (state.talk != TalkState.Idle) {
            val (hearing, deaf) = TalkRules.hearing(friends, state.myId)
            TalkPanel(
                state.talk, hearing, deaf, away = talkAway,
                // Taller than the folded panel: what it says is above the finger, not under it.
                minHeight = with(density) { bottomPanelPx.toDp() } + if (folded) 88.dp else 0.dp, modifier = Modifier.align(Alignment.BottomCenter),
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
                        dialog = RideDialog.Pin(p)
                        aim = Aim(p.lat, p.lng, 13.0)
                    },
                    onBack = { page = if (forRoute) RidePage.ROUTE else RidePage.MAP },
                    initialQuery = searchFor,
                )
            }
            RidePage.ROUTE -> RoutePage(
                route = route,
                line = { p, on -> placeLine(p, on, state, settings.arrivalTimes) },
                onOpen = { dialog = RideDialog.PlaceMenu(it.id) },
                dragging = settings.dragStops,
                onDragging = actions::setDragStops,
                onOrder = actions::orderStops,
                onAddStop = { search(fromRoute = true) },
                onSetDestination = { search(fromRoute = true) },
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
                namesake = { Names.taken(it, state.riders.values, state.myId) },
            )
            RidePage.CARE -> CarePage(state.care, state.riddenM, state.odometer, Care.today(now), actions.care, onBack = { page = careFrom })
            RidePage.PAST_RIDES -> PastRidesPage(
                state.pastRides, now, onOpen = { actions.openRide(it) }, onYear = { page = RidePage.YEAR }, onBack = { page = pastRidesFrom },
            )
            RidePage.YEAR -> YearPage(state.pastRides.orEmpty(), now, onShare = actions::shareYearImage, onBack = { page = RidePage.PAST_RIDES })
            RidePage.MAP -> Unit
        }

        // A card about something on the map. It goes by itself if that's gone.
        val card = when (val d = dialog) {
            is RideDialog.Pin -> d
            is RideDialog.PlaceMenu -> d.takeIf { route.find(it.id) != null }
            is RideDialog.Rider -> d.takeIf { it.uid in state.riders }
            RideDialog.Versions -> d.takeIf { versions != null }
            RideDialog.Odometer -> d.takeIf { state.rideActive }
            RideDialog.Fuel -> d
            RideDialog.SpeedDial -> d.takeIf { friends.isNotEmpty() }
            is RideDialog.Helping -> d.takeIf { Help.of(it.uid, state.riders, state.halts, now) != null }
            RideDialog.Share -> d
            else -> null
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
                    RideDialog.Fuel -> "Fuel"
                    RideDialog.SpeedDial -> "Call a friend"
                    is RideDialog.Helping -> "Help for a friend"
                    RideDialog.Share -> "Share"
                    else -> null
                }.orEmpty()
            },
            onDismiss = {
                if (it is RideDialog.Pin) pinDone() else dialog = null
                if (it is RideDialog.Odometer) actions.noteOdometer(null)
            },
            onHeight = { cardPx = it },
        ) { d ->
            when (d) {
                is RideDialog.Pin -> PickedPlaceCard(
                    place = d.place,
                    me = me,
                    placeName = actions::placeName,
                    dest = state.dest,
                    stopsFull = route.full,
                    onSet = { kind, place -> actions.setPlace(kind, place); pinDone() },
                    onClose = ::pinDone,
                )
                is RideDialog.PlaceMenu -> route.find(d.id)?.let { p ->
                    GroupPlaceCard(
                        p = p,
                        myId = myId,
                        me = me,
                        rows = if (!settings.arrivalTimes) emptyList()
                        else EtaText.rows(myId, me?.spot(), friends, p, route, state.times, now),
                        byWay = p.aheadOf(myId) && route.before(myId, p) != null,
                        rowColor = { uid -> parse(riderColor(uid, ids)) },
                        watch = { on -> actions.watchArrivals(p.id.takeIf { on && settings.arrivalTimes }) },
                        onNavigate = { dialog = null; actions.navigate(p.place.lat, p.place.lng) },
                        onShow = { dialog = null; page = RidePage.MAP; mapHandle.focus(p.place.lat, p.place.lng, 14.0) },
                        onAddStop = { dialog = null; search(fromRoute = page == RidePage.ROUTE) },
                        onSkip = { skip -> dialog = null; actions.skipPlace(p, skip) },
                        onRemove = { dialog = null; actions.removePlace(p) },
                        onClose = { dialog = null },
                    )
                }
                is RideDialog.Rider -> state.riders[d.uid]?.let { r ->
                    FriendCard(
                        r = r,
                        color = parse(riderColor(r.uid, ids)),
                        me = me,
                        now = now,
                        route = route,
                        myVersion = state.myVersion,
                        number = state.numbers[r.uid],
                        onCall = { dialog = null; actions.phone(r.uid) },
                        onPickNumber = { actions.pickNumber(r.uid) },
                        onNavigate = {
                            dialog = null
                            if (r.lat != null && r.lng != null) actions.navigate(r.lat, r.lng)
                        },
                        onHelp = { dialog = RideDialog.Helping(r.uid) },
                        onClose = { dialog = null },
                    )
                }
                RideDialog.Share -> ShareCard(
                    code = state.code, me = Face(state.riders[myId]?.name ?: state.myName, parse(riderColor(myId, ids))),
                    friends = friends.map { Face(it.name, parse(riderColor(it.uid, ids))) },
                    rideLink = state.familyOn, groupLink = state.groupLink, mine = state.groupLink?.by == myId, riding = state.rideActive,
                    onInvite = { dialog = null; actions.shareCode() },
                    onRide = actions::shareFamilyLink, onStopRide = actions::stopFamilyLink,
                    onGroup = actions::shareGroupLink, onStopGroup = actions::stopGroupLink,
                    onClose = { dialog = null },
                )
                // Stays open: you may need the next thing on it after the call.
                is RideDialog.Helping -> Help.of(d.uid, state.riders, state.halts, now)?.let { help ->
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
                    color = { uid -> parse(riderColor(uid, ids)) },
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
                    val way = last?.let { placeLine(it, route, state, settings.arrivalTimes).arrival as? ArrivalRow.State.OnTheWay }
                    FuelCard(
                        left = state.fuelLeftKm,
                        reach = FuelText.reach(state.fuelLeftKm, way?.meters, last?.label.orEmpty()),
                        me = Face(state.riders[myId]?.name ?: state.myName, parse(riderColor(myId, ids))),
                        friends = FuelText.friends(state.riders.values, myId, now).map { (r, km) -> FuelLine(r.uid, r.name, parse(riderColor(r.uid, ids)), km) },
                        byRange = state.fuelByRange, kmPerLitre = state.kmPerLitre, tankLitres = state.tankLitres,
                        onSave = { range, perLitre, tank -> dialog = null; actions.setFuel(range, perLitre, tank) },
                        onFindPump = actions::findPetrolPump,
                        onClose = { dialog = null },
                    )
                }
                RideDialog.Odometer -> OdometerStartCard(
                    guess = state.odometerNow,
                    onSave = { dialog = null; actions.noteOdometer(it) },
                    onSkip = { dialog = null; actions.noteOdometer(null) },
                )
                RideDialog.Versions -> versions?.let { v ->
                    VersionCard(
                        check = v,
                        color = { uid -> parse(riderColor(uid, ids)) },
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
                else -> Unit
            }
        }

        // A past ride, also the one that just ended: over the map and pages (but under a crash countdown).
        state.openRide?.let { id -> state.pastRides?.firstOrNull { it.has(id) } }?.let { ride ->
            key(state.openRide) {
                PastRideScreen(
                    ride, now, actions::rideTrails, map, state.mapProvider,
                    myId = state.myId,
                    askOdometer = settings.odometer && state.endedRide?.let(ride::has) == true,
                    odometerNow = state.odometerNow,
                    asking = settings.odometer,
                    onAsking = actions::setOdometer,
                    onOdometer = { start, end -> actions.setRideOdometer(ride.id, start, end) },
                    onRename = { actions.renameRide(ride.id, it) },
                    onShare = actions::shareRideImage,
                    onClose = { actions.openRide(null) },
                )
            }
        }

        // Crash countdown: over everything, pages included.
        state.crashSecondsLeft?.let { CrashCountdown(it, onOk = actions::crashOk, onSosNow = actions::crashSosNow) }
    }

    when (dialog) {
        RideDialog.EndRide -> AlertDialog(
            modifier = DialogTags,
            onDismissRequest = { dialog = null },
            icon = { Icon(painterResource(Ic.stop), null) },
            title = { Text("End the ride?") },
            text = {
                Text(
                    "You'll stop sharing your location, and halt calls won't reach you." +
                        if (state.followed) " Your family sees that the ride is over." else "",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { dialog = null; actions.endRide() },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_end"),
                ) { Text("End ride") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Keep riding") } },
        )
        RideDialog.Update -> (state.update as? UpdateState.Available)?.let {
            UpdateDialog(
                release = it.release,
                installAllowed = state.installAllowed,
                onUpdate = { dialog = null; actions.update() },
                onLater = { dialog = null; updateHidden = true },
                onDismiss = { dialog = null },
            )
        }
        else -> Unit // the cards, above
    }

    // Opened a group link while in a group: the same group needs nothing; another one, ask first.
    val linked = state.linkedCode
    LaunchedEffect(linked) { if (linked == state.code) actions.dismissLink() }
    if (linked != null && linked != state.code) {
        SwitchGroupDialog(current = state.code, next = linked, riding = state.rideActive, onSwitch = actions::leaveGroup, onStay = actions::dismissLink)
    }
}

/** Leaving one group to join another, from a link. The join screen then has the new code filled in. */
@Composable
private fun SwitchGroupDialog(current: String, next: String, riding: Boolean, onSwitch: () -> Unit, onStay: () -> Unit) {
    AlertDialog(
        modifier = DialogTags,
        onDismissRequest = onStay,
        icon = { Icon(painterResource(Ic.join), null) },
        title = { Text("Switch to group $next?") },
        text = {
            Text(
                "You're in group $current. Joining $next leaves it" +
                    (if (riding) " and ends your ride." else ".") + " You can rejoin $current later with its code.",
            )
        },
        confirmButton = { TextButton(onClick = onSwitch, modifier = Modifier.testTag("switch_group")) { Text("Switch to $next") } },
        dismissButton = { TextButton(onClick = onStay, modifier = Modifier.testTag("stay_in_group")) { Text("Stay in $current") } },
    )
}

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

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

// --- top ---

@Composable
private fun TopBar(
    code: String,
    connected: Boolean,
    rideActive: Boolean,
    followed: Boolean,
    onShare: () -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
) {
    val signals = LocalSignals.current
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            onClick = onShare,
            shape = CircleShape,
            color = colors.surface,
            shadowElevation = 4.dp,
            modifier = Modifier.weight(1f).height(56.dp).testTag("group_code"),
        ) {
            Row(Modifier.padding(start = 8.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                val (bg, fg, icon) = when {
                    !connected -> Triple(colors.errorContainer, colors.onErrorContainer, Ic.offline)
                    rideActive -> Triple(signals.go, signals.onGo, Ic.bike)
                    else -> Triple(colors.secondaryContainer, colors.onSecondaryContainer, Ic.bike)
                }
                Box(Modifier.size(40.dp).background(bg, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(painterResource(icon), null, tint = fg, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(code, style = MaterialTheme.typography.titleMedium, letterSpacing = 2.sp)
                    Text(
                        when {
                            !connected -> "Offline · will sync"
                            rideActive && followed -> "Riding · family can follow"
                            rideActive -> "Riding · sharing location"
                            followed -> "Not riding · family link"
                            else -> "Not riding"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (!connected) colors.error else colors.onSurfaceVariant,
                    )
                }
                Icon(painterResource(Ic.share), "Share", tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
        }
        RoundButton(Ic.search, "Find a place", "search", size = 56.dp, onClick = onSearch)
        RoundButton(Ic.settings, "Settings", "settings", size = 56.dp, onClick = onSettings)
    }
}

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

@Composable
internal fun RoundButton(@DrawableRes icon: Int, label: String, tag: String, size: Dp = 48.dp, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 4.dp,
        modifier = Modifier.size(size).testTag(tag),
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(painterResource(icon), label, modifier = Modifier.size(24.dp)) }
    }
}

@Composable
private fun Notice(text: String, @DrawableRes icon: Int, onClick: (() -> Unit)? = null) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shadowElevation = 2.dp,
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Looking up a location shared from another app. */
@Composable
private fun Opening() {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface, shadowElevation = 3.dp, modifier = Modifier.testTag("opening_shared")) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text("Finding the place you shared…", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FriendStrip(
    friends: List<Rider>,
    me: Fix?,
    now: Long,
    ids: List<String>,
    route: Route,
    onShare: () -> Unit,
    onClick: (Rider) -> Unit,
) {
    if (friends.isEmpty()) {
        Surface(
            onClick = onShare,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 3.dp,
        ) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(Ic.share), null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("No friends here yet. Tap to share the code.", style = MaterialTheme.typography.labelLarge)
            }
        }
        return
    }
    // Wraps onto a second line rather than pushing anyone off screen.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (r in friends) {
            val status = friendStatus(r, me, now, route)
            Surface(
                onClick = { onClick(r) },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 3.dp,
                modifier = Modifier.testTag("rider_${r.name}"),
            ) {
                Row(Modifier.padding(start = 4.dp, end = 14.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(r.name, parse(riderColor(r.uid, ids)), 36.dp, faded = status.faded)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(r.name, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        Text(
                            status.text,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (status.alarming) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    if ((r.battery ?: 100) < LOW_BATTERY && r.riding) {
                        Spacer(Modifier.width(6.dp))
                        Icon(painterResource(Ic.batteryLow), "Low battery", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

internal data class FriendStatus(val text: String, val alarming: Boolean = false, val faded: Boolean = false)

internal fun friendStatus(r: Rider, me: Fix?, now: Long, route: Route): FriendStatus {
    if (!r.riding) return FriendStatus("Not riding", faded = true)
    if (r.ts == 0L) return FriendStatus("Waiting for GPS", faded = true)
    val age = now - r.ts
    if (age > Thresholds.STALE_MS) return FriendStatus("No signal · ${Geo.ago(age)}", faded = true)
    val stillFor = r.stillSince?.let { now - it } ?: 0L
    if (stillFor > 60_000) {
        // Stopped where the group stops is nothing to worry about.
        StopText.whereabouts(r, route)?.let { return FriendStatus("$it · ${Geo.ago(stillFor)}") }
        val where = if (me != null && r.lat != null && r.lng != null) " · ${Geo.shortDistance(Geo.distanceM(me.lat, me.lng, r.lat, r.lng))}" else ""
        return FriendStatus("Stopped ${Geo.ago(stillFor)}$where", alarming = stillFor >= Thresholds.STOPPED_ALERT_MS)
    }
    return FriendStatus(Geo.describe(me, r.lat, r.lng) ?: "${(r.speed * 3.6).roundToInt()} km/h")
}

@Composable
internal fun Avatar(name: String, color: Color, size: Dp, faded: Boolean = false) {
    Box(
        Modifier.size(size).alpha(if (faded) 0.45f else 1f).background(color, CircleShape).border(2.dp, Color.White, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.take(1).uppercase(),
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.42f).sp,
        )
    }
}

@Composable
private fun HaltCard(
    h: Halt, me: Fix?, now: Long, onDismiss: () -> Unit,
    /** An SOS: 112, medical details and the rest. */
    onHelp: (() -> Unit)?,
    /** Null: no number for them. */
    onCall: (() -> Unit)?,
    onNavigate: () -> Unit,
) {
    val signals = LocalSignals.current
    Surface(
        shape = MaterialTheme.shapes.large,
        color = signals.haltContainer,
        contentColor = signals.onHaltContainer,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().testTag("halt_card"),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 12.dp, top = 16.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).background(signals.halt, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(painterResource(Ic.of(h.reason)), null, tint = signals.onHalt, modifier = Modifier.size(28.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(h.headline(), style = MaterialTheme.typography.titleLarge)
                    Text(
                        listOfNotNull(Geo.describe(me, h.lat, h.lng), "${Geo.ago(now - h.ts)} ago").joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(
                    onClick = onDismiss,
                    colors = ButtonDefaults.textButtonColors(contentColor = signals.onHaltContainer),
                    modifier = Modifier.testTag("halt_ok"),
                ) { Text("Dismiss") }
                if (onCall != null) {
                    Button(
                        onClick = onCall,
                        colors = ButtonDefaults.buttonColors(containerColor = signals.go, contentColor = signals.onGo),
                        contentPadding = PaddingValues(horizontal = 18.dp),
                        modifier = Modifier.testTag("halt_call"),
                    ) {
                        Icon(painterResource(Ic.call), null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Call")
                    }
                }
                if (h.lat != null) {
                    Button(
                        onClick = onNavigate,
                        colors = ButtonDefaults.buttonColors(containerColor = signals.halt, contentColor = signals.onHalt),
                        contentPadding = PaddingValues(horizontal = 18.dp),
                    ) {
                        Icon(painterResource(Ic.navigate), null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Navigate")
                    }
                }
            }
            if (onHelp != null) {
                Button(
                    onClick = onHelp,
                    shape = MaterialTheme.shapes.medium,
                    colors = ButtonDefaults.buttonColors(containerColor = signals.onHaltContainer, contentColor = signals.haltContainer),
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp, end = 4.dp).height(52.dp).testTag("halt_help"),
                ) { Text("112 and medical details", style = MaterialTheme.typography.titleMedium) }
            }
        }
    }
}

/** Crash detected: the countdown to an SOS, with an I'm OK button big enough for gloves. */
@Composable
private fun CrashCountdown(secondsLeft: Int, onOk: () -> Unit, onSosNow: () -> Unit) {
    val signals = LocalSignals.current
    Surface(Modifier.fillMaxSize().testTag("crash_countdown"), color = signals.halt, contentColor = signals.onHalt) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(painterResource(Ic.of(Reason.SOS)), null, modifier = Modifier.size(72.dp))
            Spacer(Modifier.height(16.dp))
            Text("Crash detected", fontSize = 34.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(
                "Sending an SOS to your group in",
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            Text("$secondsLeft", fontSize = 96.sp, fontWeight = FontWeight.Black)
            Text("seconds", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(32.dp))
            Button(
                onClick = onOk,
                modifier = Modifier.fillMaxWidth().height(112.dp).testTag("crash_ok"),
                shape = MaterialTheme.shapes.extraLarge,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = signals.halt),
            ) { Text("I'M OK", fontSize = 36.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp) }
            Spacer(Modifier.height(16.dp))
            TextButton(
                onClick = onSosNow,
                colors = ButtonDefaults.textButtonColors(contentColor = signals.onHalt),
                modifier = Modifier.testTag("crash_sos_now"),
            ) { Text("Send SOS now", style = MaterialTheme.typography.titleMedium) }
        }
    }
}

/** A friend's road call, for a minute after it was spoken. */
@Composable
private fun CallCard(c: Call, me: Fix?, now: Long, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.large,
        color = colors.secondaryContainer,
        contentColor = colors.onSecondaryContainer,
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth().testTag("call_card"),
    ) {
        Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).background(colors.secondary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(Ic.of(c.kind)), null, tint = colors.onSecondary, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("${c.name}: ${c.kind.label}", style = MaterialTheme.typography.titleMedium)
                Text(
                    listOfNotNull(Geo.describe(me, c.lat, c.lng), "${Geo.ago(now - c.sentAt)} ago").joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            IconButton(onClick = onDismiss, modifier = Modifier.testTag("call_dismiss")) { Icon(painterResource(Ic.close), "Dismiss") }
        }
    }
}

/** A halt called from the intercom, about to go out. */
@Composable
private fun HaltCountdownCard(secondsLeft: Int, onCancel: () -> Unit) {
    val signals = LocalSignals.current
    Surface(
        shape = MaterialTheme.shapes.large,
        color = signals.halt,
        contentColor = signals.onHalt,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().testTag("halt_countdown"),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$secondsLeft", style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("Calling a halt", style = MaterialTheme.typography.titleMedium)
                Text("Press play on your intercom to cancel", style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.width(12.dp))
            Button(
                onClick = onCancel,
                colors = ButtonDefaults.buttonColors(containerColor = signals.onHalt, contentColor = signals.halt),
                modifier = Modifier.heightIn(min = 56.dp).testTag("halt_countdown_cancel"),
            ) { Text("Cancel", style = MaterialTheme.typography.titleMedium) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MyHaltCard(
    h: Halt, friends: List<Rider>, ackedBy: Set<String>,
    /** An SOS: who it's being texted to, or will be. */
    texts: String?,
    /** An SOS: call 112. */
    onEmergency: (() -> Unit)?,
    onCancel: () -> Unit, onHide: () -> Unit,
) {
    val signals = LocalSignals.current
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.large,
        color = colors.secondaryContainer,
        contentColor = colors.onSecondaryContainer,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().testTag("halt_card_mine"),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 12.dp, top = 16.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).background(signals.halt, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(painterResource(Ic.of(h.reason)), null, tint = signals.onHalt, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(h.mine(), style = MaterialTheme.typography.titleMedium)
                    val got = friends.count { it.uid in ackedBy }
                    val riding = friends.count { it.riding }
                    Text(
                        when {
                            friends.isEmpty() && h.reason == Reason.SOS -> "No friend's phone has it yet"
                            // Only phones that have it are listed then: "everyone" would be a guess.
                            riding == 0 && got > 0 -> if (got == 1) "1 phone has it" else "$got phones have it"
                            friends.isEmpty() -> "No one else is riding right now"
                            got == friends.size -> "Everyone got it"
                            else -> "$got of ${friends.size} phones got it"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    texts?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("sos_texts")) }
                }
            }
            if (friends.isNotEmpty()) {
                FlowRow(
                    Modifier.padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (r in friends) {
                        val acked = r.uid in ackedBy
                        Surface(
                            shape = CircleShape,
                            color = if (acked) signals.go else colors.surface,
                            contentColor = if (acked) signals.onGo else colors.onSurfaceVariant,
                        ) {
                            Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(painterResource(if (acked) Ic.check else Ic.waiting), null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(r.name, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
            if (onEmergency != null) {
                Button(
                    onClick = onEmergency,
                    shape = MaterialTheme.shapes.medium,
                    colors = ButtonDefaults.buttonColors(containerColor = signals.halt, contentColor = signals.onHalt),
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp, end = 4.dp).height(56.dp).testTag("halt_112"),
                ) {
                    Icon(painterResource(Ic.call), null, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Call 112", style = MaterialTheme.typography.titleMedium)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)) {
                TextButton(onClick = onHide, colors = ButtonDefaults.textButtonColors(contentColor = colors.onSecondaryContainer)) {
                    Text("Hide")
                }
                TextButton(
                    onClick = onCancel,
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.error),
                    modifier = Modifier.testTag("halt_cancel"),
                ) { Text("Cancel call") }
            }
        }
    }
}

// --- bottom ---

@Composable
internal fun BottomPanel(
    modifier: Modifier = Modifier, foldable: Boolean = false, onHeight: (Int) -> Unit = {}, content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        // It slides; the map is told the new height once, at the start, not at every step.
        modifier = if (foldable) modifier.animateContentSize() else modifier,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 12.dp,
    ) {
        Column(
            Modifier.onSizeChanged { onHeight(it.height) }.fillMaxWidth().navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = if (foldable) 0.dp else 14.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/** The narrowest they get, and apart enough for a glove: the mic and SOS never sit next to each other, as an SOS sets off everyone's siren. */
private val BESIDE_HALT = 80.dp
private val APART = 14.dp

/**
 * @param folded only what's needed while moving: HALT, SOS and the mic
 * @param talk hold to talk, if there's anyone to talk to
 * @param onPhone calls a friend; null if there's none
 */
@Composable
private fun HaltControls(
    folded: Boolean, onHalt: (Reason) -> Unit, onCall: (RoadCall) -> Unit, onEnd: () -> Unit,
    talk: (@Composable (Modifier) -> Unit)?, onPhone: (() -> Unit)?, fuel: (@Composable () -> Unit)?,
) {
    val signals = LocalSignals.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Heads-ups first: they're for riding on, the stop calls below are for pulling over.
        if (!folded) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (c in RoadCall.entries) {
                OutlinedButton(
                    onClick = { onCall(c) },
                    modifier = Modifier.weight(1f).height(56.dp).testTag("call_${c.name}"),
                    shape = MaterialTheme.shapes.medium,
                    contentPadding = PaddingValues(4.dp),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(painterResource(Ic.of(c)), null, modifier = Modifier.size(20.dp))
                        Text(c.label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 1)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(APART)) {
            if (folded) ReasonButton(Reason.SOS, Modifier.width(BESIDE_HALT).height(80.dp), MaterialTheme.shapes.large, onHalt)
            Button(
                onClick = { onHalt(Reason.HALT) },
                modifier = Modifier.weight(1f).height(80.dp).testTag("halt"),
                shape = MaterialTheme.shapes.large,
                colors = ButtonDefaults.buttonColors(containerColor = signals.halt, contentColor = signals.onHalt),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 2.dp),
                contentPadding = PaddingValues(8.dp),
            ) {
                Icon(painterResource(Ic.halt), null, modifier = Modifier.size(if (folded) 28.dp else 34.dp))
                Spacer(Modifier.width(if (folded) 6.dp else 12.dp))
                // Smaller rather than cut off, on a small phone with large text.
                Text(
                    "HALT", fontWeight = FontWeight.Black, letterSpacing = if (folded) 1.sp else 3.sp, maxLines = 1, softWrap = false,
                    autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = if (folded) 26.sp else 30.sp),
                )
            }
            talk?.invoke(Modifier.size(BESIDE_HALT, 80.dp))
        }
        if (!folded) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (r in listOf(Reason.FUEL, Reason.BREAK, Reason.ISSUE, Reason.SOS)) {
                    ReasonButton(r, Modifier.weight(1f).height(64.dp), MaterialTheme.shapes.medium, onHalt)
                }
            }
            // That it's sharing my location, or can't, is at the top of the screen.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                onPhone?.let { PanelChip(Ic.call, "Call a friend", "Call", "speed_dial", onClick = it) }
                fuel?.invoke()
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onEnd, modifier = Modifier.testTag("end_ride")) {
                    Icon(painterResource(Ic.stop), null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("End ride")
                }
            }
        }
    }
}

@Composable
private fun ReasonButton(r: Reason, modifier: Modifier, shape: Shape, onHalt: (Reason) -> Unit) {
    val colors = MaterialTheme.colorScheme
    FilledTonalButton(
        onClick = { onHalt(r) },
        modifier = modifier.testTag("reason_${r.name}"),
        shape = shape,
        contentPadding = PaddingValues(4.dp),
        colors = if (r == Reason.SOS) {
            ButtonDefaults.filledTonalButtonColors(containerColor = colors.errorContainer, contentColor = colors.onErrorContainer)
        } else {
            ButtonDefaults.filledTonalButtonColors()
        },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(Ic.of(r)), null, modifier = Modifier.size(24.dp))
            Text(r.label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
        }
    }
}

/**
 * The top of the panel during a ride: tap the arrow, or pull anywhere up here, to fold the panel or get it back. Not on the
 * buttons below: a press on HALT that slips a little is still a press.
 */
@Composable
private fun FoldingTop(folded: Boolean, onFold: (Boolean) -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val now by rememberUpdatedState(folded)
    val fold by rememberUpdatedState(onFold)
    Column(
        Modifier.fillMaxWidth().testTag("panel_top").pointerInput(Unit) {
            val enough = 24.dp.toPx()
            var pulled = 0f
            var done = false
            detectVerticalDragGestures(onDragStart = { pulled = 0f; done = false }) { change, by ->
                change.consume()
                pulled += by
                // Once per pull: the rest of it arrives before the panel has changed.
                if (!done && abs(pulled) > enough) {
                    done = true
                    if (now != pulled > 0) fold(pulled > 0)
                }
            }
        },
    ) {
        Box(
            Modifier.fillMaxWidth().height(30.dp).clip(MaterialTheme.shapes.medium)
                .clickable(onClickLabel = if (folded) "Show all buttons" else "Show more of the map") { onFold(!folded) }.testTag("panel_fold"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(if (folded) R.drawable.ic_arrow_up else R.drawable.ic_arrow_down), if (folded) "Show all buttons" else "Show more of the map",
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun StartRide(onStart: () -> Unit, onPastRides: () -> Unit, onPhone: (() -> Unit)?, fuel: (@Composable () -> Unit)?) {
    val signals = LocalSignals.current
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = onStart,
                modifier = Modifier.weight(1f).height(64.dp).testTag("start_ride"),
                shape = MaterialTheme.shapes.large,
                colors = ButtonDefaults.buttonColors(containerColor = signals.go, contentColor = signals.onGo),
            ) {
                Icon(painterResource(Ic.start), null, modifier = Modifier.size(28.dp))
                Spacer(Modifier.width(8.dp))
                Text("Start ride", style = MaterialTheme.typography.titleLarge)
            }
            FilledTonalButton(
                onClick = onPastRides,
                modifier = Modifier.height(64.dp).testTag("past_rides"),
                shape = MaterialTheme.shapes.large,
                contentPadding = PaddingValues(horizontal = 14.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(painterResource(Ic.history), null, modifier = Modifier.size(24.dp))
                    Text("Past rides", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Your location is shared only during a ride.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = if (fuel != null || onPhone != null) Modifier.weight(1f) else Modifier,
            )
            onPhone?.let { PanelChip(Ic.call, "Call a friend", "Call", "speed_dial", onClick = it) }
            fuel?.invoke()
        }
    }
}

// --- dialogs ---

private const val NO_LINK = "The link couldn't be made. Check your internet and try again."

/** Without a ride running, your position is looked up again when you come back to Convoy after this long. */
private const val OLD_FIX_MS = 2 * 60_000L

/** The same different versions are brought up again before a ride after this long: likely the next ride. */
private const val VERSIONS_AGAIN_MS = 12 * 60 * 60_000L

@Composable
private fun BatteryDialog(onAllow: () -> Unit, onLater: () -> Unit) {
    AlertDialog(
        modifier = DialogTags,
        onDismissRequest = onLater,
        icon = { Icon(painterResource(Ic.battery), null) },
        title = { Text("Keep Convoy running") },
        text = {
            Text(
                "To save battery, Android may pause Convoy in the background. That would stop location " +
                    "sharing and halt alerts mid-ride.\n\nAllow Convoy to run unrestricted? On Xiaomi, Oppo, " +
                    "Vivo, Realme and OnePlus phones, also set Battery to \"No restrictions\" and turn on " +
                    "Autostart in the app's settings."
            )
        },
        confirmButton = { Button(onClick = onAllow) { Text("Allow") } },
        dismissButton = { TextButton(onClick = onLater) { Text("Later") } },
    )
}

/** Popups are separate windows; expose their test tags too, for on-device automation. */
internal val DialogTags = Modifier.semantics { testTagsAsResourceId = true }

