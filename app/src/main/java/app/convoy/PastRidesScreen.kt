package app.convoy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/** The group's rides, newest first, as a full page over the map. [rides] is null until they've been read. */
@Composable
fun PastRidesPage(rides: List<PastRide>?, now: Long, onOpen: (String) -> Unit, onYear: () -> Unit, onBack: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    BackHandler(onBack = onBack)
    Surface(Modifier.fillMaxSize().testTag("rides_page"), color = colors.surface) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            PageHeader("Past rides", onBack)
            when {
                rides == null -> Unit
                rides.isEmpty() -> NoRides()
                else -> LazyColumn(contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
                    item {
                        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)) {
                            Text(
                                RideText.total(rides), style = MaterialTheme.typography.labelLarge, color = colors.primary,
                                modifier = Modifier.testTag("rides_total"),
                            )
                            Text(
                                "Saved for your group. Anyone with the group code can see them.",
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                            )
                        }
                    }
                    item { YearRow(rides, onYear) }
                    items(rides, key = { it.id }) { RideRow(it, now, onClick = { onOpen(it.id) }) }
                }
            }
        }
    }
}

/** The way to [YearPage]: the latest year with rides in it. */
@Composable
private fun YearRow(rides: List<PastRide>, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val y = remember(rides) { YearInRides.years(rides).firstOrNull()?.let { YearInRides.of(rides, it) } } ?: return
    Surface(
        onClick = onClick, shape = MaterialTheme.shapes.medium, color = colors.primaryContainer, contentColor = colors.onPrimaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("year_open"),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(Ic.trophy), null, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Your ${y.year} in rides", style = MaterialTheme.typography.titleMedium)
                Text("${YearInRides.km(y.distanceM)} · to look at and share", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun RideRow(ride: PastRide, now: Long, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val s = ride.shown.summary
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).testTag("ride_row").padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(64.dp).background(colors.surfaceContainerHigh, MaterialTheme.shapes.medium),
            contentAlignment = Alignment.Center,
        ) {
            if (s.route.size >= 2) RouteShape(s.route, Modifier.fillMaxSize(), scale = 0.5f)
            else Icon(painterResource(Ic.bike), null, tint = colors.onSurfaceVariant)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row {
                Text(
                    ride.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(RideText.distance(s.distanceM), style = MaterialTheme.typography.titleMedium)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${RideText.day(s.startedAt, now)} · ${RideText.duration(s.endedAt - s.startedAt)}",
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1, modifier = Modifier.weight(1f),
                )
                if (ride.waiting) {
                    Icon(painterResource(Ic.offline), "Waiting for signal to be saved", tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
            }
            RideText.company(ride)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun NoRides() {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Icon(painterResource(Ic.bike), null, tint = colors.onSurfaceVariant, modifier = Modifier.size(48.dp))
        Text("No rides yet", style = MaterialTheme.typography.titleLarge)
        Text(
            "When you end a ride, it's saved here for the whole group, with everyone's trail. Rides under 500 m aren't saved.",
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, textAlign = TextAlign.Center,
        )
    }
}

/** One past ride: everyone's trail on the map, and what it came to. Also shown right after a ride ends. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PastRideScreen(
    ride: PastRide,
    now: Long,
    trails: (String) -> Flow<RideTrails>,
    map: MapSlot,
    mapProvider: MapProvider,
    /** My id now. After a reinstall I have another one, and my rides from before can't be changed. */
    myId: String?,
    /** It has just ended, and I want to be asked for the odometer. */
    askOdometer: Boolean,
    /** What the odometer should say now. */
    odometerNow: Int?,
    /** I'm asked at the start and end of each ride. */
    asking: Boolean,
    onAsking: (Boolean) -> Unit,
    onOdometer: (Int?, Int?) -> Unit,
    onRename: (String) -> Unit,
    onShare: (ImageBitmap) -> Unit,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val signals = LocalSignals.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val card = rememberGraphicsLayer()
    val s = ride.shown.summary
    var topPx by remember { mutableIntStateOf(0) }
    var bottomPx by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(askOdometer && ride.me?.uid == myId && ride.me?.odoEnd == null) }
    BackHandler(onBack = onClose)

    // Null until they've been read. Again when a friend's phone saves its part while this is open.
    val loaded by produceState<RideTrails?>(null, ride.riders.map { r -> r.parts.map { it.id } }) { trails(ride.id).collect { value = it } }
    val everyone = loaded?.riders.orEmpty()
    // The panel grows when the names come in, so let it settle before fitting the map above it.
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(loaded != null) {
        if (loaded != null) {
            repeat(2) { withFrameNanos { } }
            settled = true
        }
    }

    Surface(Modifier.fillMaxSize().testTag("past_ride"), color = colors.surface) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // The card Share sends: laid out at full size and drawn into a layer, but never onto the screen.
            // A solid background behind it, so the image has no see-through corners.
            Box(
                Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).clearAndSetSemantics { }
                    .drawWithContent { card.record { this@drawWithContent.drawContent() } },
            ) {
                Box(Modifier.background(colors.surface).padding(8.dp)) { SummaryCard(ride, now) }
            }

            // Once the trails and the panels are known, so the map opens on the whole ride.
            if (settled) {
                val edge = 48.0 // room for the markers and their labels
                val handle = remember {
                    val points = everyone.flatMap { it.trail.flatten() }
                    val height = maxHeight.value - with(density) { (topPx + bottomPx).toDp().value }
                    MapHandle(MapStart.around(points, maxWidth.value - 2 * edge, height - 2 * edge))
                }
                val padding = with(density) { PaddingValues(top = topPx.toDp(), bottom = bottomPx.toDp()) }
                map(handle, emptyList(), ends(s.route, signals), lines(everyone, picked), padding, { _, _ -> }, { })

                var first by remember { mutableStateOf(true) }
                LaunchedEffect(picked) {
                    if (!first) handle.fit(corners(everyone.filter { picked == null || it.uid == picked }))
                    first = false
                }
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = with(density) { bottomPx.toDp() })
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Box(Modifier.weight(1f)) { if (mapProvider == MapProvider.OPENFREEMAP) MapCredit() }
                    RoundButton(Ic.fitAll, "Show the whole ride", "ride_fit") {
                        picked = null
                        handle.fit(corners(everyone))
                    }
                }
            }

            Surface(
                shape = CircleShape, color = colors.surface, shadowElevation = 4.dp,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)
                    .fillMaxWidth().height(60.dp).onGloballyPositioned { topPx = it.boundsInParent().bottom.roundToInt() },
            ) {
                Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose, modifier = Modifier.testTag("ride_back")) { Icon(painterResource(Ic.back), "Back") }
                    Column(Modifier.weight(1f).padding(start = 4.dp)) {
                        Text(
                            ride.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("ride_title"),
                        )
                        Text(
                            RideText.when_(s, now), color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.sp), // fits a narrow phone
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { renaming = true }, modifier = Modifier.testTag("rename_ride")) { Icon(painterResource(Ic.edit), "Rename") }
                }
            }

            BottomPanel(Modifier.align(Alignment.BottomCenter).onSizeChanged { bottomPx = it.height }) {
                // My numbers, or those of whoever is picked: null if their phone hasn't saved the ride.
                val rider = if (picked == null) ride.shown else ride.riders.firstOrNull { it.uid == picked }
                val n = rider?.summary
                Column {
                    Text(
                        n?.let { RideText.distance(it.distanceM) } ?: "–",
                        style = MaterialTheme.typography.displaySmall, modifier = Modifier.testTag("ride_distance"),
                    )
                    val about = when {
                        // Not mine: say whose.
                        picked == null && ride.me == null ->
                            listOfNotNull("${ride.shown.name}'s numbers", RideText.company(ride)).joinToString(" · ")
                        picked == null -> RideText.company(ride)
                        rider != null -> "${if (rider.me) "You" else rider.name} · ${RideText.time(rider.summary)}"
                        else -> everyone.firstOrNull { it.uid == picked }?.name
                    }
                    about?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, modifier = Modifier.testTag("ride_about"))
                    }
                }
                Row(Modifier.fillMaxWidth()) {
                    SmallStat("Riding", n?.let { RideText.duration(it.movingMs) } ?: "–", Modifier.weight(1.25f))
                    SmallStat("Stopped", n?.let { RideText.duration(it.stoppedMs) } ?: "–", Modifier.weight(1.25f))
                    SmallStat("Average", n?.let { RideText.speed(it.averageSpeedMs) } ?: "–", Modifier.weight(1f))
                    SmallStat("Top speed", n?.let { RideText.speed(it.topSpeedMs) } ?: "–", Modifier.weight(1f))
                }
                val mine = rider != null && rider.me && rider.uid == myId
                val range = rider?.let { OdometerText.range(it.odoStart, it.odoEnd) }
                if (range != null || mine) OdometerRow(range, onClick = { reading = true }.takeIf { mine })
                if (everyone.size > 1) {
                    // Whose trail is whose. Tapping one picks it out: on the same road, they lie on top of each other.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (t in everyone) FilterChip(
                            selected = picked == t.uid,
                            onClick = { picked = t.uid.takeIf { it != picked } },
                            label = { Text(if (t.me) "You" else t.name) },
                            leadingIcon = { Box(Modifier.size(14.dp).background(parse(t.color), CircleShape)) },
                            modifier = Modifier.testTag("trail_${if (t.me) "You" else t.name}"),
                        )
                    }
                }
                // A ride that just ended takes a moment to be saved: only say so if it's really waiting.
                var waiting by remember { mutableStateOf(false) }
                LaunchedEffect(ride.waiting) {
                    if (ride.waiting) delay(5_000)
                    waiting = ride.waiting
                }
                val note =
                    // Without signal there's no knowing what friends have saved.
                    if (waiting) "Waiting for signal to save this ride for the group and get everyone's trail."
                    else loaded?.takeIf { it.complete && !ride.waiting }?.let { note(ride, it.riders) }
                note?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.testTag("ride_note"))
                }
                Button(
                    onClick = { scope.launch { onShare(card.toImageBitmap()) } },
                    modifier = Modifier.fillMaxWidth().height(52.dp).testTag("share_ride"),
                ) {
                    Icon(painterResource(Ic.share), null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Share")
                }
            }

            BottomCard(
                ride.me?.takeIf { reading }, name = { "Odometer" }, onDismiss = { reading = false }, onHeight = { },
            ) { me ->
                RideOdometerCard(
                    start = me.odoStart, end = me.odoEnd,
                    guessEnd = me.odoStart?.let { it + (me.summary.distanceM / 1000).roundToInt() } ?: odometerNow.takeIf { askOdometer },
                    distanceM = me.summary.distanceM, asking = asking, onAsking = onAsking,
                    onSave = { start, end -> reading = false; onOdometer(start, end) },
                    onClose = { reading = false },
                )
            }
        }
    }

    if (renaming) RenameDialog(ride, onSave = { renaming = false; onRename(it) }, onDismiss = { renaming = false })
}

/** What's not quite there about these trails, if anything. */
internal fun note(ride: PastRide, trails: List<RiderTrail>): String? {
    val absent = ride.others.filter { name -> ride.riders.none { it.name.equals(name, ignoreCase = true) } }
    return when {
        absent.isNotEmpty() ->
            "${RideText.names(absent)} ${if (absent.size == 1) "hasn't" else "haven't"} saved this ride yet (needs Convoy 0.20.0 and signal). " +
                "Until then, that trail may be patchy or missing."
        trails.any { it.source == TrailSource.ROUGH } -> "No signal to load everyone's full trail, so some are rough."
        trails.any { it.trail.size > 1 } -> "Thin lines: nothing was recorded there."
        else -> null
    }
}

@Composable
private fun RenameDialog(ride: PastRide, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(TextFieldValue(ride.title, TextRange(0, ride.title.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        modifier = DialogTags,
        onDismissRequest = onDismiss,
        icon = { Icon(painterResource(Ic.edit), null) },
        title = { Text("Rename for everyone") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.copy(text = it.text.take(MAX_NAME)) },
                label = { Text("Name") },
                placeholder = { Text(ride.autoName) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onSave(name.text) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("ride_name"),
            )
        },
        confirmButton = { TextButton(onClick = { onSave(name.text) }, modifier = Modifier.testTag("save_name")) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private const val MAX_NAME = 50

@Composable
private fun SmallStat(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/**
 * Everyone's trail for the map. Friends mostly take the same road, so the lines under the top one are
 * wider and show on both sides of it. A picked rider is on top, with the others faded. Stretches this
 * phone missed are joined up with a thin line.
 */
internal fun lines(riders: List<RiderTrail>, picked: String?): List<MapTrail> {
    val order = riders.sortedBy { if (picked == null) it.me else it.uid == picked } // mine (or theirs) last: on top
    return order.flatMapIndexed { i, t ->
        val strength = if (picked == null || t.uid == picked) 1.0 else 0.3
        val missed = t.trail.zipWithNext { a, b -> listOf(a.last(), b.first()) }
        listOfNotNull(
            if (missed.isEmpty()) null else MapTrail("${t.uid}-missed", t.color, missed, opacity = strength * 0.5, widthDp = 2.5f),
            MapTrail(
                t.uid, t.color, t.trail, opacity = strength,
                widthDp = if (picked == null) 5f + 4f * (order.lastIndex - i).coerceAtMost(4) else 5f,
            ),
        )
    }
}

/** Where my ride began and ended; one marker when it came back to where it started. */
private fun ends(route: List<TrailPoint>, signals: Signals): List<MapPoint> {
    val start = route.firstOrNull() ?: return emptyList()
    val end = route.last()
    val across = Geo.distanceM(route.minOf { it.lat }, route.minOf { it.lng }, route.maxOf { it.lat }, route.maxOf { it.lng })
    if (Geo.distanceM(start.lat, start.lng, end.lat, end.lng) < across / 12) {
        return listOf(MapPoint("start", start.lat, start.lng, "Start and end", hex(signals.go), icon = Ic.flag))
    }
    return listOf(
        MapPoint("start", start.lat, start.lng, "Start", hex(signals.go), icon = Ic.start),
        MapPoint("end", end.lat, end.lng, "End", hex(signals.halt), icon = Ic.flag),
    )
}

private fun hex(c: Color) = String.format(Locale.US, "#%06X", c.toArgb() and 0xFFFFFF)

/** The south-west and north-east corners around these trails, to fit the map to. */
private fun corners(riders: List<RiderTrail>): List<MapPoint> {
    val points = riders.flatMap { it.trail.flatten() }
    if (points.isEmpty()) return emptyList()
    return listOf(
        MapPoint("sw", points.minOf { it.lat }, points.minOf { it.lng }, "", "#000000"),
        MapPoint("ne", points.maxOf { it.lat }, points.maxOf { it.lng }, "", "#000000"),
    )
}
