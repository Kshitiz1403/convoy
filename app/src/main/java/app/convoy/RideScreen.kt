package app.convoy

import android.Manifest
import android.content.Context
import android.content.Intent
import android.location.Location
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

@Composable
fun RideScreen(code: String) {
    val context = LocalContext.current
    val density = LocalDensity.current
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
    val googleFailed by MapChoice.googleFailed.collectAsStateWithLifecycle()
    val now by produceState(Ride.now()) {
        while (true) {
            delay(5_000)
            value = Ride.now()
        }
    }

    val mapHandle = remember { MapHandle() }
    // How much of the map the top and bottom panels cover, so the map can keep things clear of them.
    var topPanelPx by remember { mutableIntStateOf(0) }
    var bottomPanelPx by remember { mutableIntStateOf(0) }
    val mapPadding = with(density) { PaddingValues(top = topPanelPx.toDp(), bottom = bottomPanelPx.toDp()) }
    var fallbackNoticeHidden by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf<Place?>(null) }
    var showSearch by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showBatteryPrompt by remember { mutableStateOf(false) }
    var confirmEnd by remember { mutableStateOf(false) }
    val dismissed = remember { mutableStateListOf<String>() }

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
    val startRide = {
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        permissionLauncher.launch(perms.toTypedArray())
    }

    // --- what goes on the map ---
    val ids = riders.keys.sorted()
    val activeHalts = halts.filter { !it.cancelled && now - it.ts < Thresholds.HALT_VISIBLE_MS }
    val riderPoints = buildList {
        for (r in riders.values) {
            if (r.uid == myId || r.lat == null || r.lng == null) continue
            val faded = !r.riding || now - r.ts > Thresholds.STALE_MS
            add(MapPoint(r.uid, r.lat, r.lng, r.name, riderColor(r.uid, ids), if (faded) 0.4 else 1.0))
        }
        val mine = myId?.let { riderColor(it, ids) } ?: PALETTE[0]
        me?.let { add(MapPoint(myId ?: "me", it.latitude, it.longitude, "You", mine, isMe = true)) }
    }
    val placePoints = buildList {
        dest?.let { add(MapPoint("dest", it.lat, it.lng, "Destination: ${it.label}", DEST_COLOR)) }
        regroup?.let { add(MapPoint("regroup", it.lat, it.lng, "Regroup: ${it.label}", REGROUP_COLOR)) }
        for (h in activeHalts) {
            if (h.lat != null && h.lng != null) {
                add(MapPoint("halt-${h.id}", h.lat, h.lng, "${h.reason.label}: ${h.name}", HALT_COLOR))
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        RideMap(
            handle = mapHandle,
            riders = riderPoints,
            places = placePoints,
            padding = mapPadding,
            onLongPress = { lat, lng -> pin = Place(lat, lng, DROPPED_PIN) },
            modifier = Modifier.fillMaxSize(),
        )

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
                    code = code,
                    connected = connected,
                    rideActive = rideActive,
                    onShare = { shareCode(context, code) },
                    onSearch = { showSearch = true },
                    onSettings = { showSettings = true },
                )
                authError?.let { Notice(it) }
                if (googleFailed && !fallbackNoticeHidden) {
                    Notice(
                        "Google Maps didn't load, so you're seeing OpenFreeMap. Check the Maps API key and " +
                            "billing; you can switch back in ⚙️. Tap to hide.",
                        onClick = { fallbackNoticeHidden = true },
                    )
                }
                RiderStrip(
                    list = riders.values.sortedWith(compareBy({ it.uid != myId }, { it.name })),
                    myId = myId, me = me, now = now, ids = ids,
                ) { r -> if (r.lat != null && r.lng != null) mapHandle.focus(r.lat, r.lng) }
            }
            for (h in activeHalts.filter { it.id !in dismissed }.take(2)) {
                HaltCard(
                    h = h,
                    mine = h.uid == myId,
                    ackedBy = acks[h.id].orEmpty().keys,
                    riders = riders, myId = myId, me = me, now = now,
                    onCancel = { Ride.cancelHalt(h.id) },
                    onDismiss = { dismissed += h.id },
                    onNavigate = { if (h.lat != null && h.lng != null) Nav.open(context, h.lat, h.lng) },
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
                    if (mapProvider == MapProvider.OPENFREEMAP) {
                        Text(
                            "© OpenFreeMap © OpenMapTiles © OpenStreetMap contributors",
                            fontSize = 9.sp,
                            color = Color.DarkGray,
                            modifier = Modifier.background(Panel, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
                        )
                    }
                }
                MapButton("◎") { me?.let { mapHandle.focus(it.latitude, it.longitude) } }
                Spacer(Modifier.width(8.dp))
                MapButton("⤢") { mapHandle.fit(riderPoints + placePoints) }
            }
            PlacesCard(
                dest = dest, regroup = regroup, me = me,
                onFocus = { mapHandle.focus(it.lat, it.lng) },
                onNavigate = { Nav.open(context, it.lat, it.lng) },
                onClear = { Ride.clearPlace(it) },
            )
            if (rideActive) {
                RideControls(onHalt = { Ride.sendHalt(it) }, onEnd = { confirmEnd = true })
            } else {
                StartRidePanel(onStart = startRide)
            }
        }
    }

    pin?.let { p ->
        PinDialog(
            place = p,
            onSet = { kind, place -> Ride.setPlace(kind, place); pin = null },
            onDismiss = { pin = null },
        )
    }
    if (showSearch) {
        SearchDialog(
            near = me,
            onPick = { p ->
                showSearch = false
                pin = p
                mapHandle.focus(p.lat, p.lng, 13.0)
            },
            onDismiss = { showSearch = false },
        )
    }
    if (showSettings) {
        SettingsDialog(
            code = code,
            onDismiss = { showSettings = false },
            onLeave = {
                showSettings = false
                if (rideActive) RideService.stop(context)
                Ride.leaveGroup()
            },
        )
    }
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
    if (confirmEnd) {
        AlertDialog(
            onDismissRequest = { confirmEnd = false },
            title = { Text("End the ride?") },
            text = { Text("You'll stop sharing your location and won't get halt alerts.") },
            confirmButton = {
                TextButton(onClick = { confirmEnd = false; RideService.stop(context) }) { Text("End ride") }
            },
            dismissButton = { TextButton(onClick = { confirmEnd = false }) { Text("Keep riding") } },
        )
    }
}

private fun shareCode(context: Context, code: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, "Join my Convoy ride group. Code: $code")
    context.startActivity(Intent.createChooser(send, "Share group code"))
}

private fun riderStatus(r: Rider, isMe: Boolean, me: Location?, now: Long): String {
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
            Column(Modifier.weight(1f).clickable(onClick = onShare)) {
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
            TextButton(onClick = onSearch) { Text("🔍", fontSize = 20.sp) }
            TextButton(onClick = onSettings) { Text("⚙️", fontSize = 20.sp) }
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
    me: Location?,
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
    me: Location?,
    now: Long,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onNavigate: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (mine) Color(0xFFFFF3E0) else Color(0xFFFFEBEE),
        shadowElevation = 4.dp,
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
                    TextButton(onClick = onCancel) { Text("Cancel call") }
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
                    TextButton(onClick = onDismiss) { Text("OK") }
                }
            }
        }
    }
}

@Composable
private fun PlacesCard(
    dest: Place?,
    regroup: Place?,
    me: Location?,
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
    me: Location?,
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
        TextButton(onClick = { onClear(kind) }) { Text("✕") }
        Button(onClick = { onNavigate(p) }) { Text("Go") }
    }
}

@Composable
private fun RideControls(onHalt: (Reason) -> Unit, onEnd: () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = Panel, shadowElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { onHalt(Reason.HALT) },
                modifier = Modifier.fillMaxWidth().height(76.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = HaltRed),
            ) { Text("🛑  HALT", fontSize = 28.sp, fontWeight = FontWeight.Black) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (r in listOf(Reason.FUEL, Reason.BREAK, Reason.ISSUE, Reason.SOS)) {
                    FilledTonalButton(
                        onClick = { onHalt(r) },
                        modifier = Modifier.weight(1f).height(56.dp),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(2.dp),
                    ) { Text("${r.emoji}\n${r.label}", textAlign = TextAlign.Center, fontSize = 13.sp, lineHeight = 15.sp) }
                }
            }
            TextButton(onClick = onEnd, modifier = Modifier.align(Alignment.End)) { Text("End ride") }
        }
    }
}

@Composable
private fun StartRidePanel(onStart: () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = Panel, shadowElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().padding(10.dp)) {
            Button(
                onClick = onStart,
                modifier = Modifier.fillMaxWidth().height(64.dp),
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
private fun MapButton(label: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = Panel, shadowElevation = 3.dp, modifier = Modifier.size(44.dp)) {
        Box(contentAlignment = Alignment.Center) { Text(label, fontSize = 20.sp) }
    }
}

// --- dialogs ---

@Composable
private fun PinDialog(place: Place, onSet: (PlaceKind, Place) -> Unit, onDismiss: () -> Unit) {
    var label by remember(place) { mutableStateOf(place.label) }
    LaunchedEffect(place) {
        if (place.label == DROPPED_PIN) PlaceSearch.reverse(place.lat, place.lng)?.let { label = it }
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
private fun SearchDialog(near: Location?, onPick: (Place) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun search() {
        if (query.isBlank() || busy) return
        busy = true
        message = null
        scope.launch {
            try {
                results = PlaceSearch.search(query.trim(), near)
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
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = { search() }, enabled = !busy && query.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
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
private fun SettingsDialog(code: String, onDismiss: () -> Unit, onLeave: () -> Unit) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(Ride.prefs.name) }
    var twoWheeler by remember { mutableStateOf(Ride.prefs.twoWheeler) }
    val bubble by Ride.bubbleEnabled.collectAsStateWithLifecycle()
    val preferredMap by MapChoice.preferred.collectAsStateWithLifecycle()
    val googleFailed by MapChoice.googleFailed.collectAsStateWithLifecycle()
    var confirmLeave by remember { mutableStateOf(false) }

    // Re-check permissions when coming back from a system settings screen.
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumes by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumes++ }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val canOverlay = remember(resumes) { Settings.canDrawOverlays(context) }
    val batteryOk = remember(resumes) { Sys.batteryUnrestricted(context) }

    fun close() {
        name.trim().takeIf { it.isNotEmpty() && it != Ride.prefs.name }?.let { Ride.setName(it) }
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
                    if (MapChoice.googleAvailable) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (p in MapProvider.entries) {
                                FilterChip(
                                    selected = preferredMap == p,
                                    onClick = { MapChoice.choose(p) },
                                    label = { Text(p.label) },
                                )
                            }
                        }
                        if (googleFailed && preferredMap == MapProvider.GOOGLE) {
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
                SwitchRow("Two-wheeler mode in Google Maps", "Motorcycle routing where Google supports it", twoWheeler) {
                    twoWheeler = it
                    Ride.prefs.twoWheeler = it
                }
                SwitchRow(
                    "Floating HALT button",
                    "Floats over Google Maps during a ride. Press and hold it to call a halt.",
                    bubble,
                ) {
                    Ride.setBubble(it)
                    if (it && !canOverlay) Sys.openOverlaySettings(context)
                }
                if (bubble && !canOverlay) {
                    OutlinedButton(onClick = { Sys.openOverlaySettings(context) }) { Text("Allow \"display over other apps\"") }
                }
                if (batteryOk) {
                    Text("✓ Battery optimisation is off for Convoy", fontSize = 13.sp, color = Go)
                } else {
                    Text(
                        "Battery optimisation is on: Android may stop Convoy mid-ride.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                    OutlinedButton(onClick = { Sys.requestBatteryUnrestricted(context) }) { Text("Turn off battery optimisation") }
                }
                OutlinedButton(onClick = { Sys.openAppSettings(context) }) { Text("App settings (autostart, battery)") }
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
                TextButton(onClick = onLeave) { Text("Leave", color = MaterialTheme.colorScheme.error) }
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
