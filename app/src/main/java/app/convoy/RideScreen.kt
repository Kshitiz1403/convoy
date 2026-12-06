package app.convoy

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import android.graphics.Color as AndroidColor

private val PALETTE = listOf("#1E88E5", "#E53935", "#43A047", "#8E24AA", "#FB8C00", "#00897B", "#6D4C41", "#D81B60")
private const val DEST_COLOR = "#212121"
private const val REGROUP_COLOR = "#FF6D00"
private const val HALT_COLOR = "#D50000"
private const val DROPPED_PIN = "Dropped pin"
private val HaltRed = Color(0xFFD50000)
private val Go = Color(0xFF2E7D32)
private val Panel = Color.White.copy(alpha = 0.96f)

/** Same colour for a rider on every phone: index in the sorted member list. */
private fun riderColor(uid: String, sortedIds: List<String>): String {
    val i = sortedIds.indexOf(uid)
    return PALETTE[(if (i >= 0) i else abs(uid.hashCode())) % PALETTE.size]
}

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
)

/** What the settings dialog shows. */
data class SettingsUiState(
    val name: String,
    val twoWheeler: Boolean,
    val bubble: Boolean,
    val preferredMap: MapProvider,
    val googleAvailable: Boolean,
    val googleFailed: Boolean,
    val canOverlay: Boolean,
    val batteryOk: Boolean,
)

/** Everything the ride screen can ask for. */
interface RideActions {
    fun startRide()
    fun endRide()
    fun halt(reason: Reason)
    fun cancelHalt(id: String)
    fun setPlace(kind: PlaceKind, place: Place)
    fun clearPlace(kind: PlaceKind)
    fun navigate(lat: Double, lng: Double)
    fun shareCode()
    fun leaveGroup()
    fun setName(name: String)
    fun setTwoWheeler(on: Boolean)
    fun setBubble(on: Boolean)
    fun chooseMap(provider: MapProvider)
    fun openOverlaySettings()
    fun requestBatteryUnrestricted()
    fun openAppSettings()
    suspend fun search(query: String): List<Place>
    suspend fun placeName(lat: Double, lng: Double): String?
}

sealed interface RideDialog {
    data class Pin(val place: Place) : RideDialog
    data object Search : RideDialog
    data object Settings : RideDialog
    data object EndRide : RideDialog
}

/** Draws the map: (camera handle, riders, places, padding covered by panels, on long-press). */
typealias MapSlot = @Composable (MapHandle, List<MapPoint>, List<MapPoint>, PaddingValues, (Double, Double) -> Unit) -> Unit

/** The ride screen wired to live data, the ride service and system settings. */
@Composable
fun RideScreen(code: String) {
    val context = LocalContext.current
    val riders by Ride.riders.collectAsStateWithLifecycle()
    val me by Ride.myLocation.collectAsStateWithLifecycle()
    val myId by Ride.uid.collectAsStateWithLifecycle()
    val dest by Ride.dest.collectAsStateWithLifecycle()
    val regroup by Ride.regroup.collectAsStateWithLifecycle()
    val halts by Ride.halts.collectAsStateWithLifecycle()
    val acks by Ride.acks.collectAsStateWithLifecycle()
    val connected by Ride.connected.collectAsStateWithLifecycle()
    val rideActive by Ride.rideActive.collectAsStateWithLifecycle()
    val authError by Ride.authError.collectAsStateWithLifecycle()
    val mapProvider by MapChoice.effective.collectAsStateWithLifecycle()
    val preferredMap by MapChoice.preferred.collectAsStateWithLifecycle()
    val googleFailed by MapChoice.googleFailed.collectAsStateWithLifecycle()
    val bubble by Ride.bubbleEnabled.collectAsStateWithLifecycle()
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

    // Phone on a handlebar mount: keep the screen on during a ride while Convoy is in front.
    val view = LocalView.current
    DisposableEffect(rideActive) {
        view.keepScreenOn = rideActive
        onDispose { view.keepScreenOn = false }
    }

    // Put you on the map even before a ride starts.
    LaunchedEffect(Unit) {
        if (Ride.myLocation.value == null) {
            val last = Sys.lastLocation(context)
            if (Ride.myLocation.value == null && last != null) Ride.myLocation.value = last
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

    val actions = remember(context, permissionLauncher) {
        object : RideActions {
            override fun startRide() {
                val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
                permissionLauncher.launch(perms.toTypedArray())
            }
            override fun endRide() = RideService.stop(context)
            override fun halt(reason: Reason) = Ride.sendHalt(reason)
            override fun cancelHalt(id: String) = Ride.cancelHalt(id)
            override fun setPlace(kind: PlaceKind, place: Place) = Ride.setPlace(kind, place)
            override fun clearPlace(kind: PlaceKind) = Ride.clearPlace(kind)
            override fun navigate(lat: Double, lng: Double) = Nav.open(context, lat, lng)
            override fun shareCode() = shareCode(context, code)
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
            override fun openOverlaySettings() = Sys.openOverlaySettings(context)
            override fun requestBatteryUnrestricted() = Sys.requestBatteryUnrestricted(context)
            override fun openAppSettings() = Sys.openAppSettings(context)
            override suspend fun search(query: String) = PlaceSearch.search(query, Ride.myLocation.value?.toFix())
            override suspend fun placeName(lat: Double, lng: Double) = PlaceSearch.reverse(lat, lng)
        }
    }

    RideContent(
        state = RideUiState(
            code = code, myId = myId, me = me?.toFix(), riders = riders, dest = dest, regroup = regroup,
            halts = halts, acks = acks, connected = connected, rideActive = rideActive, authError = authError,
            mapProvider = mapProvider, googleFailed = googleFailed, now = now,
        ),
        settings = SettingsUiState(
            name = Ride.prefs.name, twoWheeler = twoWheeler, bubble = bubble, preferredMap = preferredMap,
            googleAvailable = MapChoice.googleAvailable, googleFailed = googleFailed,
            canOverlay = canOverlay, batteryOk = batteryOk,
        ),
        actions = actions,
        map = { handle, riderPoints, placePoints, padding, onLongPress ->
            RideMap(handle, riderPoints, placePoints, padding, onLongPress, Modifier.fillMaxSize())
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
) {
    val density = LocalDensity.current
    val mapHandle = remember { MapHandle() }
    // How much of the map the top and bottom panels cover, so the map can keep things clear of them.
    var topPanelPx by remember { mutableIntStateOf(0) }
    var bottomPanelPx by remember { mutableIntStateOf(0) }
    val mapPadding = with(density) { PaddingValues(top = topPanelPx.toDp(), bottom = bottomPanelPx.toDp()) }
    var fallbackNoticeHidden by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf(initialDialog) }
    val dismissed = remember { mutableStateListOf<String>() }

    val me = state.me
    val now = state.now
    val ids = state.riders.keys.sorted()
    val activeHalts = state.halts.filter { !it.cancelled && now - it.ts < Thresholds.HALT_VISIBLE_MS }
    val riderPoints = buildList {
        for (r in state.riders.values) {
            if (r.uid == state.myId || r.lat == null || r.lng == null) continue
            val faded = !r.riding || now - r.ts > Thresholds.STALE_MS
            add(MapPoint(r.uid, r.lat, r.lng, r.name, riderColor(r.uid, ids), if (faded) 0.4 else 1.0))
        }
        val mine = state.myId?.let { riderColor(it, ids) } ?: PALETTE[0]
        me?.let { add(MapPoint(state.myId ?: "me", it.lat, it.lng, "You", mine, isMe = true)) }
    }
    val placePoints = buildList {
        state.dest?.let { add(MapPoint("dest", it.lat, it.lng, "Destination: ${it.label}", DEST_COLOR)) }
        state.regroup?.let { add(MapPoint("regroup", it.lat, it.lng, "Regroup: ${it.label}", REGROUP_COLOR)) }
        for (h in activeHalts) {
            if (h.lat != null && h.lng != null) {
                add(MapPoint("halt-${h.id}", h.lat, h.lng, "${h.reason.label}: ${h.name}", HALT_COLOR))
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        map(mapHandle, riderPoints, placePoints, mapPadding) { lat, lng ->
            dialog = RideDialog.Pin(Place(lat, lng, DROPPED_PIN))
        }

        Column(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Halt cards come and go below this block; only the fixed part counts as covering the map.
            Column(
                Modifier.onGloballyPositioned { topPanelPx = it.boundsInRoot().bottom.roundToInt() },
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TopBar(
                    code = state.code,
                    connected = state.connected,
                    rideActive = state.rideActive,
                    onShare = actions::shareCode,
                    onSearch = { dialog = RideDialog.Search },
                    onSettings = { dialog = RideDialog.Settings },
                )
                state.authError?.let { Notice(it) }
                if (state.googleFailed && !fallbackNoticeHidden) {
                    Notice(
                        "Google Maps didn't load, so you're seeing OpenFreeMap. Check the Maps API key and " +
                            "billing; you can switch back in ⚙️. Tap to hide.",
                        onClick = { fallbackNoticeHidden = true },
                    )
                }
                RiderStrip(
                    list = state.riders.values.sortedWith(compareBy({ it.uid != state.myId }, { it.name })),
                    myId = state.myId, me = me, now = now, ids = ids,
                ) { r -> if (r.lat != null && r.lng != null) mapHandle.focus(r.lat, r.lng) }
            }
            for (h in activeHalts.filter { it.id !in dismissed }.take(2)) {
                HaltCard(
                    h = h,
                    mine = h.uid == state.myId,
                    ackedBy = state.acks[h.id].orEmpty().keys,
                    riders = state.riders, myId = state.myId, me = me, now = now,
                    onCancel = { actions.cancelHalt(h.id) },
                    onDismiss = { dismissed += h.id },
                    onNavigate = { if (h.lat != null && h.lng != null) actions.navigate(h.lat, h.lng) },
                )
            }
        }

        Column(
            Modifier.align(Alignment.BottomCenter)
                .fillMaxWidth()
                .onSizeChanged { bottomPanelPx = it.height }
                .navigationBarsPadding()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    // Google Maps draws its own logo; OpenFreeMap's attribution is shown here.
                    if (state.mapProvider == MapProvider.OPENFREEMAP) {
                        Text(
                            "© OpenFreeMap © OpenMapTiles © OpenStreetMap contributors",
                            fontSize = 9.sp,
                            color = Color.DarkGray,
                            modifier = Modifier.background(Panel, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
                        )
                    }
                }
                MapButton("◎", "center_me") { me?.let { mapHandle.focus(it.lat, it.lng) } }
                Spacer(Modifier.width(8.dp))
                MapButton("⤢", "fit_all") { mapHandle.fit(riderPoints + placePoints) }
            }
            PlacesCard(
                dest = state.dest, regroup = state.regroup, me = me,
                onFocus = { mapHandle.focus(it.lat, it.lng) },
                onNavigate = { actions.navigate(it.lat, it.lng) },
                onClear = actions::clearPlace,
            )
            if (state.rideActive) {
                RideControls(onHalt = actions::halt, onEnd = { dialog = RideDialog.EndRide })
            } else {
                StartRidePanel(onStart = actions::startRide)
            }
        }
    }

    when (val d = dialog) {
        is RideDialog.Pin -> PinDialog(
            place = d.place,
            placeName = actions::placeName,
            onSet = { kind, place -> actions.setPlace(kind, place); dialog = null },
            onDismiss = { dialog = null },
        )
        RideDialog.Search -> SearchDialog(
            near = me,
            search = actions::search,
            onPick = { p ->
                dialog = RideDialog.Pin(p)
                mapHandle.focus(p.lat, p.lng, 13.0)
            },
            onDismiss = { dialog = null },
        )
        RideDialog.Settings -> SettingsDialog(
            code = state.code,
            settings = settings,
            actions = actions,
            onDismiss = { dialog = null },
        )
        RideDialog.EndRide -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("End the ride?") },
            text = { Text("You'll stop sharing your location and won't get halt alerts.") },
            confirmButton = {
                TextButton(onClick = { dialog = null; actions.endRide() }) { Text("End ride") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Keep riding") } },
        )
        null -> Unit
    }
}

private fun shareCode(context: Context, code: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, "Join my Convoy ride group. Code: $code")
    context.startActivity(Intent.createChooser(send, "Share group code"))
}

private fun riderStatus(r: Rider, isMe: Boolean, me: Fix?, now: Long): String {
    if (!r.riding) return "not riding"
    if (r.ts == 0L) return "waiting for GPS"
    val age = now - r.ts
    if (age > Thresholds.STALE_MS) return "no signal · ${Geo.ago(age)}"
    val parts = mutableListOf<String>()
    val stillFor = r.stillSince?.let { now - it } ?: 0L
    parts += if (stillFor > 60_000) "stopped ${Geo.ago(stillFor)}" else "${(r.speed * 3.6).roundToInt()} km/h"
    if (!isMe) Geo.describe(me, r.lat, r.lng)?.let { parts += it }
    r.battery?.let { parts += "🔋$it%" }
    return parts.joinToString(" · ")
}

// --- panels ---

@Composable
private fun TopBar(
    code: String,
    connected: Boolean,
    rideActive: Boolean,
    onShare: () -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
) {
    Surface(shape = RoundedCornerShape(16.dp), color = Panel, shadowElevation = 3.dp) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(10.dp).background(if (connected) Go else HaltRed, CircleShape))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).clickable(onClick = onShare).testTag("group_code")) {
                Text("Group $code  ↗", fontWeight = FontWeight.Bold)
                Text(
                    when {
                        !connected -> "Offline: changes will sync when back online"
                        rideActive -> "Riding: sharing your location"
                        else -> "Not riding"
                    },
                    fontSize = 12.sp,
                    color = Color.DarkGray,
                )
            }
            TextButton(onClick = onSearch, modifier = Modifier.testTag("search")) { Text("🔍", fontSize = 20.sp) }
            TextButton(onClick = onSettings, modifier = Modifier.testTag("settings")) { Text("⚙️", fontSize = 20.sp) }
        }
    }
}

@Composable
private fun Notice(text: String, onClick: (() -> Unit)? = null) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFFFFEBEE),
        shadowElevation = 2.dp,
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    ) {
        Text(text, Modifier.fillMaxWidth().padding(10.dp), fontSize = 13.sp, color = HaltRed)
    }
}

@Composable
private fun RiderStrip(
    list: List<Rider>,
    myId: String?,
    me: Fix?,
    now: Long,
    ids: List<String>,
    onClick: (Rider) -> Unit,
) {
    if (list.isEmpty()) return
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(list, key = { it.uid }) { r ->
            val isMe = r.uid == myId
            Surface(
                onClick = { onClick(r) },
                shape = RoundedCornerShape(12.dp),
                color = Panel,
                shadowElevation = 2.dp,
            ) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(12.dp)
                            .background(Color(AndroidColor.parseColor(riderColor(r.uid, ids))), CircleShape)
                    )
                    Spacer(Modifier.width(6.dp))
                    Column {
                        Text(if (isMe) "${r.name} (you)" else r.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(riderStatus(r, isMe, me, now), fontSize = 12.sp, color = Color.DarkGray)
                    }
                }
            }
        }
    }
}

@Composable
private fun HaltCard(
    h: Halt,
    mine: Boolean,
    ackedBy: Set<String>,
    riders: Map<String, Rider>,
    myId: String?,
    me: Fix?,
    now: Long,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onNavigate: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (mine) Color(0xFFFFF3E0) else Color(0xFFFFEBEE),
        shadowElevation = 4.dp,
        modifier = Modifier.testTag(if (mine) "halt_card_mine" else "halt_card"),
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 10.dp)) {
            if (mine) {
                Text("${h.reason.emoji} You called: ${h.reason.label}", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                val others = riders.values.filter { it.uid != myId && it.riding }
                Text(
                    if (others.isEmpty()) "No one else is riding right now"
                    else others.joinToString("   ") { if (it.uid in ackedBy) "✓ ${it.name}" else "… ${it.name}" },
                    fontSize = 14.sp,
                )
                Row {
                    TextButton(onClick = onCancel, modifier = Modifier.testTag("halt_cancel")) { Text("Cancel call") }
                    TextButton(onClick = onDismiss) { Text("Hide") }
                }
            } else {
                Text(
                    "${h.reason.emoji} ${h.name}: ${h.reason.label}",
                    fontWeight = FontWeight.Black,
                    fontSize = 20.sp,
                    color = HaltRed,
                )
                Text(
                    listOfNotNull(Geo.describe(me, h.lat, h.lng), "${Geo.ago(now - h.ts)} ago").joinToString(" · "),
                    fontSize = 14.sp,
                )
                Row {
                    if (h.lat != null) TextButton(onClick = onNavigate) { Text("Navigate there") }
                    TextButton(onClick = onDismiss, modifier = Modifier.testTag("halt_ok")) { Text("OK") }
                }
            }
        }
    }
}

@Composable
private fun PlacesCard(
    dest: Place?,
    regroup: Place?,
    me: Fix?,
    onFocus: (Place) -> Unit,
    onNavigate: (Place) -> Unit,
    onClear: (PlaceKind) -> Unit,
) {
    Surface(shape = RoundedCornerShape(16.dp), color = Panel, shadowElevation = 3.dp) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (dest == null && regroup == null) {
                Text(
                    "No destination yet. Long-press the map or tap 🔍 to set one for everyone.",
                    fontSize = 13.sp,
                    color = Color.DarkGray,
                )
            }
            regroup?.let { PlaceRow(PlaceKind.REGROUP, it, me, Color(0xFFE65100), onFocus, onNavigate, onClear) }
            dest?.let { PlaceRow(PlaceKind.DEST, it, me, Color(0xFF212121), onFocus, onNavigate, onClear) }
        }
    }
}

@Composable
private fun PlaceRow(
    kind: PlaceKind,
    p: Place,
    me: Fix?,
    color: Color,
    onFocus: (Place) -> Unit,
    onNavigate: (Place) -> Unit,
    onClear: (PlaceKind) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable { onFocus(p) }) {
            Text(
                listOfNotNull(kind.label.uppercase(), Geo.describe(me, p.lat, p.lng)).joinToString(" · "),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = color,
            )
            Text(p.label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            p.byName?.let { Text("set by $it", fontSize = 11.sp, color = Color.Gray) }
        }
        TextButton(onClick = { onClear(kind) }, modifier = Modifier.testTag("clear_${kind.key}")) { Text("✕") }
        Button(onClick = { onNavigate(p) }, modifier = Modifier.testTag("go_${kind.key}")) { Text("Go") }
    }
}

@Composable
private fun RideControls(onHalt: (Reason) -> Unit, onEnd: () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = Panel, shadowElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { onHalt(Reason.HALT) },
                modifier = Modifier.fillMaxWidth().height(76.dp).testTag("halt"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = HaltRed),
            ) { Text("🛑  HALT", fontSize = 28.sp, fontWeight = FontWeight.Black) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (r in listOf(Reason.FUEL, Reason.BREAK, Reason.ISSUE, Reason.SOS)) {
                    FilledTonalButton(
                        onClick = { onHalt(r) },
                        modifier = Modifier.weight(1f).height(56.dp).testTag("reason_${r.name}"),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(2.dp),
                    ) { Text("${r.emoji}\n${r.label}", textAlign = TextAlign.Center, fontSize = 13.sp, lineHeight = 15.sp) }
                }
            }
            TextButton(onClick = onEnd, modifier = Modifier.align(Alignment.End).testTag("end_ride")) { Text("End ride") }
        }
    }
}

@Composable
private fun StartRidePanel(onStart: () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = Panel, shadowElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().padding(10.dp)) {
            Button(
                onClick = onStart,
                modifier = Modifier.fillMaxWidth().height(64.dp).testTag("start_ride"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Go),
            ) { Text("Start ride", fontSize = 22.sp, fontWeight = FontWeight.Bold) }
            Text(
                "Location sharing and halt alerts only run during a ride.",
                fontSize = 12.sp,
                color = Color.DarkGray,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun MapButton(label: String, tag: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Panel,
        shadowElevation = 3.dp,
        modifier = Modifier.size(44.dp).testTag(tag),
    ) {
        Box(contentAlignment = Alignment.Center) { Text(label, fontSize = 20.sp) }
    }
}

// --- dialogs ---

@Composable
private fun PinDialog(
    place: Place,
    placeName: suspend (Double, Double) -> String?,
    onSet: (PlaceKind, Place) -> Unit,
    onDismiss: () -> Unit,
) {
    var label by remember(place) { mutableStateOf(place.label) }
    LaunchedEffect(place) {
        if (place.label == DROPPED_PIN) placeName(place.lat, place.lng)?.let { label = it }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Share this place?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(label, fontWeight = FontWeight.Bold)
                Text("Everyone in the group gets an alert and a Go button.", fontSize = 13.sp)
            }
        },
        confirmButton = {
            Button(onClick = { onSet(PlaceKind.DEST, place.copy(label = label)) }) { Text("Destination") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                TextButton(onClick = { onSet(PlaceKind.REGROUP, place.copy(label = label)) }) { Text("Regroup here") }
            }
        },
    )
}

@Composable
private fun SearchDialog(
    near: Fix?,
    search: suspend (String) -> List<Place>,
    onPick: (Place) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun runSearch() {
        if (query.isBlank() || busy) return
        busy = true
        message = null
        scope.launch {
            try {
                results = search(query.trim())
                if (results.isEmpty()) message = "Nothing found."
            } catch (e: Exception) {
                message = "Search failed: ${e.message}"
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Find a place") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("Town, café, fuel station…") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = { runSearch() }, enabled = !busy && query.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    Text("Search")
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                message?.let { Text(it, fontSize = 13.sp) }
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(results) { p ->
                        Column(Modifier.fillMaxWidth().clickable { onPick(p) }.padding(vertical = 10.dp)) {
                            Text(p.label, fontWeight = FontWeight.SemiBold)
                            Geo.describe(near, p.lat, p.lng)?.let { Text(it, fontSize = 12.sp, color = Color.Gray) }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun SettingsDialog(
    code: String,
    settings: SettingsUiState,
    actions: RideActions,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(settings.name) }
    var confirmLeave by remember { mutableStateOf(false) }

    fun close() {
        name.trim().takeIf { it.isNotEmpty() && it != settings.name }?.let(actions::setName)
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = { close() },
        title = { Text("Settings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(20) },
                    label = { Text("Your name") },
                    singleLine = true,
                )
                Column {
                    Text("Map", fontWeight = FontWeight.SemiBold)
                    if (settings.googleAvailable) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (p in MapProvider.entries) {
                                FilterChip(
                                    selected = settings.preferredMap == p,
                                    onClick = { actions.chooseMap(p) },
                                    label = { Text(p.label) },
                                )
                            }
                        }
                        if (settings.googleFailed && settings.preferredMap == MapProvider.GOOGLE) {
                            Text(
                                "Google Maps didn't load, so OpenFreeMap is showing. Tap Google Maps to try again.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    } else {
                        Text(
                            "OpenFreeMap. Google Maps needs an API key in the build (see README).",
                            fontSize = 12.sp,
                            color = Color.DarkGray,
                        )
                    }
                }
                SwitchRow(
                    "Two-wheeler mode in Google Maps",
                    "Motorcycle routing where Google supports it",
                    settings.twoWheeler,
                    actions::setTwoWheeler,
                )
                SwitchRow(
                    "Floating HALT button",
                    "Floats over Google Maps during a ride. Press and hold it to call a halt.",
                    settings.bubble,
                    actions::setBubble,
                )
                if (settings.bubble && !settings.canOverlay) {
                    OutlinedButton(onClick = actions::openOverlaySettings) { Text("Allow \"display over other apps\"") }
                }
                if (settings.batteryOk) {
                    Text("✓ Battery optimisation is off for Convoy", fontSize = 13.sp, color = Go)
                } else {
                    Text(
                        "Battery optimisation is on: Android may stop Convoy mid-ride.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                    OutlinedButton(onClick = actions::requestBatteryUnrestricted) { Text("Turn off battery optimisation") }
                }
                OutlinedButton(onClick = actions::openAppSettings) { Text("App settings (autostart, battery)") }
                HorizontalDivider()
                TextButton(onClick = { confirmLeave = true }) {
                    Text("Leave group $code", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = { close() }) { Text("Done") } },
    )

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Leave group $code?") },
            text = { Text("You can rejoin later with the code $code.") },
            confirmButton = {
                TextButton(onClick = { confirmLeave = false; onDismiss(); actions.leaveGroup() }) {
                    Text("Leave", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Stay") } },
        )
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(subtitle, fontSize = 12.sp, color = Color.DarkGray)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun BatteryDialog(onAllow: () -> Unit, onLater: () -> Unit) {
    AlertDialog(
        onDismissRequest = onLater,
        title = { Text("Keep Convoy running") },
        text = {
            Text(
                "To save battery, Android may pause Convoy in the background. That would stop location " +
                    "sharing and halt alerts mid-ride.\n\nAllow Convoy to run unrestricted? On Xiaomi, Oppo, " +
                    "Vivo, Realme and OnePlus phones, also open Settings → App settings → Battery → " +
                    "\"No restrictions\" and turn on Autostart."
            )
        },
        confirmButton = { Button(onClick = onAllow) { Text("Allow") } },
        dismissButton = { TextButton(onClick = onLater) { Text("Later") } },
    )
}
