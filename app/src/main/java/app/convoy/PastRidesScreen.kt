package app.convoy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** The group's rides, newest first, as a full page over the map. [rides] is null until they've been read. */
@Composable
fun PastRidesPage(rides: List<PastRide>?, now: Long, onOpen: (String) -> Unit, onTrip: (String) -> Unit, onYear: () -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val year = remember(rides) { rides?.let { r -> YearInRides.years(r).firstOrNull()?.let { YearInRides.of(r, it) } } }
    val listed = remember(rides) { Tours.listed(rides.orEmpty()) }
    InkPage("rides_page", foot = year?.let { y -> { InkBar("Your ${y.year}", "year_open", value = YearInRides.km(y.distanceM), onClick = onYear) } }) {
        val sizes = LocalInkSizes.current
        if (rides != null && rides.isEmpty()) {
            Column(Modifier.padding(horizontal = sizes.side)) {
                InkBack(onBack)
                InkHeading("No rides yet", "rides_total")
                InkNote("When you end a ride, it's saved here for the whole group, with everyone's trail. Rides under 500 m aren't saved.", Modifier.padding(top = 12.dp))
            }
            return@InkPage
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = sizes.side, end = sizes.side, bottom = 40.dp)) {
            item {
                InkBack(onBack)
                if (rides != null) {
                    val mine = rides.sumOf { it.me?.summary?.distanceM ?: 0.0 }
                    if (mine > 0) {
                        val (n, unit) = YearInRides.km(mine).split(' ')
                        InkNumber(n, unit)
                        InkNote("Your past rides", Modifier.padding(top = sizes.underNumber - 2.dp, bottom = sizes.aboveHalt).testTag("rides_total"))
                    } else {
                        InkHeading("Past rides", "rides_total")
                        Spacer(Modifier.height(sizes.aboveHalt))
                    }
                }
            }
            // A trip is one line, where its last day would be.
            items(listed, key = { it.key }) {
                it.trip?.let { t -> TripRow(t, now, onClick = { onTrip(t.id) }) }
                it.ride?.let { r -> RideRow(r, now, onClick = { onOpen(r.id) }) }
            }
        }
    }
}

@Composable
private fun RideRow(ride: PastRide, now: Long, onClick: () -> Unit) = KmRow(
    ride.title,
    listOfNotNull(
        RideText.date(ride.shown.summary.startedAt, now),
        if (ride.me != null) null else if (ride.withMe) "${ride.shown.name}'s km" else "without you",
        if (ride.waiting) "only on this phone" else null,
    ).joinToString(", "),
    ride.shown.summary.distanceM, mine = ride.me != null, "ride_row", onClick,
)

/** What tells it from a ride is that it has days. */
@Composable
private fun TripRow(trip: Trip, now: Long, onClick: () -> Unit) = KmRow(
    trip.name,
    listOfNotNull(
        TripText.behind(trip), TripText.dates(trip.rides, now),
        if (trip.me != null) null else if (trip.withMe) "${trip.shown.name}'s km" else "without you",
    ).joinToString(", "),
    trip.shown.summary.distanceM, mine = trip.me != null, "ride_row", onClick,
)

/** A ride, a trip or a day of one: what and when, and how far at the end of the line. */
@Composable
internal fun KmRow(title: String, about: String, distanceM: Double, mine: Boolean, tag: String, onClick: () -> Unit) {
    val ink = ink()
    val small = LocalInkSizes.current.small
    Row(
        Modifier.fillMaxWidth().line(Modifier.clickable(onClick = onClick).testTag(tag)).heightIn(min = if (small) 72.dp else 86.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(title, style = InkText.item, color = ink.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            InkNote(about)
        }
        // Someone else's kilometres are grey. Without a unit: they're all kilometres, unless it's hardly one.
        val (n, unit) = RideText.distance(distanceM).split(' ')
        Text(
            if (unit == "km") n else "$n $unit", maxLines = 1, color = if (mine) ink.ink else ink.muted, modifier = Modifier.padding(start = 12.dp),
            style = InkText.value.copy(fontSize = if (small) 36.sp else 44.sp, lineHeight = if (small) 40.sp else 48.sp, letterSpacing = (-0.045).em),
        )
    }
}

/** One past ride: everyone's trail on the map, and what it came to. Also shown right after a ride ends. */
@Composable
fun PastRideScreen(
    ride: PastRide,
    now: Long,
    trails: (String) -> Flow<RideTrails>,
    map: MapSlot,
    mapProvider: MapProvider,
    /** My id now. After a reinstall I have another one, and my rides from before can't be changed. */
    myId: String?,
    /** I'm on a ride right now. */
    riding: Boolean,
    /** Which day of which trip it is: "day 3 of Ladakh". */
    dayOf: String?,
    /** Make a trip with this ride in it; null if it's in one. */
    onTrip: (() -> Unit)?,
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
    /** Who I tapped, to see their trail in black and their numbers. */
    var choice by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf(if (askOdometer && ride.me?.uid == myId && ride.me?.odoEnd == null) RideCard.ODOMETER else null) }

    // Null until they've been read. Again when a friend's phone saves its part while this is open.
    val loaded by produceState<RideTrails?>(null, ride.riders.map { r -> r.parts.map { it.id } }) { trails(ride.id).collect { value = it } }
    val everyone = loaded?.riders.orEmpty()
    val trail = everyone.firstOrNull { it.uid == choice }
    val picked = trail?.uid ?: ride.shown.uid
    /** Null if their phone hasn't saved the ride: there's what this phone saw of their trail, but no numbers. */
    val rider = ride.riders.firstOrNull { it.uid == picked }
    val whose = RideText.whose(ride, picked, rider?.name ?: trail?.name.orEmpty(), riding)
    // A ride that just ended takes a moment to be saved: only say so if it's really waiting.
    var waiting by remember { mutableStateOf(false) }
    LaunchedEffect(ride.waiting) {
        if (ride.waiting) delay(5_000)
        waiting = ride.waiting
    }
    val s = ride.shown.summary
    val ink = ink()

    TrailsPage(
        "past_ride", picture = { SummaryCard(ride, now, rider ?: ride.shown) }, onShare = onShare,
        points = if (loaded == null) null else whole(everyone, s.route),
        marks = { _, _ -> marks(ride, everyone, picked) }, trails = lines(everyone, picked, hex(ink.ink), hex(ink.land)),
        map = map, mapProvider = mapProvider, still = choice != null, onBack = onClose, onMore = { open = RideCard.MORE },
        top = {
            val (n, unit) = rider?.let { RideText.distance(it.summary.distanceM).split(' ') } ?: listOf("–", "km")
            PageTop(n, unit, ride.title, listOfNotNull(RideText.day(s.startedAt, now), dayOf).joinToString(", "), RideText.with(ride), whose)
            if (waiting) InkNote("Waiting for signal to save this ride for the group and get everyone's trail.", Modifier.testTag("ride_note"))
        },
        names = if (everyone.size > 1) everyone.map { Triple(it.called, "trail_${it.called}", it.uid == picked) } else emptyList(),
        onPick = { choice = everyone[it].uid },
        bottom = { share ->
            PageNumbers(rider?.summary?.movingMs, rider?.fuel, ride.halts)
            InkBar("Share", "share_ride", onClick = share)
        },
        card = open, cardName = { it.name }, onDismiss = { open = if (it == RideCard.RENAME) RideCard.MORE else null },
    ) { shownCard ->
        when (shownCard) {
            RideCard.MORE -> RideMoreCard(
                ride, rider, whose, myId, now, note = loaded?.takeIf { it.complete && !ride.waiting }?.let { note(ride, it.riders) },
                onOdometer = { open = RideCard.ODOMETER }, onRename = { open = RideCard.RENAME }, onTrip = onTrip, onClose = { open = null },
            )
            RideCard.ODOMETER -> ride.me?.let { me ->
                RideOdometerCard(
                    start = me.odoStart, end = me.odoEnd,
                    guessEnd = me.odoStart?.let { it + (me.summary.distanceM / 1000).roundToInt() } ?: odometerNow.takeIf { askOdometer },
                    distanceM = me.summary.distanceM, asking = asking, onAsking = onAsking,
                    onSave = { start, end -> open = null; onOdometer(start, end) },
                    onClose = { open = null },
                )
            }
            RideCard.RENAME -> RenameCard(ride.title, ride.autoName, onSave = { open = null; onRename(it) }, onClose = { open = null })
        }
    }
}

/** What a page of trails is about: the big number, its name, when, with whom, and whose it is if it isn't mine. */
@Composable
internal fun PageTop(number: String, unit: String, title: String, date: String, about: String?, whose: String?) {
    Box(Modifier.testTag("ride_distance").semantics(mergeDescendants = true) {}) { InkNumber(number, unit) }
    // The comma in "1,105" hangs below the figures.
    InkName(title, "ride_title", Modifier.padding(top = LocalInkSizes.current.underNumber + if (',' in number) 8.dp else 0.dp))
    InkNote(date, Modifier.padding(top = 5.dp).testTag("ride_date"))
    about?.let { InkNote(it, Modifier.testTag("ride_about")) }
    whose?.let { InkNote(it, Modifier.testTag("ride_whose"), ink().ink) }
}

@Composable
internal fun PageNumbers(movingMs: Long?, fuel: FuelUsed?, halts: Int) {
    Row(Modifier.fillMaxWidth().padding(bottom = LocalInkSizes.current.aboveHalt), horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f, fill = false)) {
            movingMs?.let { InkName("${RideText.short(it)} riding", "ride_riding") }
            fuel?.let { InkNote("About ${FuelText.litres(it.litres)} of fuel", Modifier.padding(top = 5.dp).testTag("ride_fuel")) }
        }
        if (halts > 0) InkName(if (halts == 1) "1 halt" else "$halts halts", "ride_halts", Modifier.padding(start = 12.dp), color = ink().word)
    }
}

/** A page of trails, for a ride and a trip: the map from edge to edge, with what's above and under it fading into it. */
@Composable
internal fun <C : Any> TrailsPage(
    tag: String,
    /** What Share sends. */
    picture: @Composable () -> Unit,
    onShare: (ImageBitmap) -> Unit,
    /** All that the map should show; null until that's known. */
    points: List<TrailPoint>?,
    /** For the map as it opens, this wide: names on it mustn't touch. */
    marks: (MapStart?, Dp) -> List<MapPoint>,
    trails: List<MapTrail>,
    map: MapSlot,
    mapProvider: MapProvider,
    /** Someone was picked: a line more or less isn't worth moving the map. */
    still: Boolean,
    onBack: () -> Unit,
    onMore: () -> Unit,
    top: @Composable ColumnScope.() -> Unit,
    /** Whose trail to pick, if there's a choice. */
    names: List<Triple<String, String, Boolean>>,
    onPick: (Int) -> Unit,
    bottom: @Composable ColumnScope.(share: () -> Unit) -> Unit,
    card: C?,
    cardName: (C) -> String,
    onDismiss: (C) -> Unit,
    content: @Composable ColumnScope.(C) -> Unit,
) {
    val ink = ink()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val layer = rememberGraphicsLayer()
    var topPx by remember { mutableIntStateOf(0) }
    var bottomPx by remember { mutableIntStateOf(0) }
    var cardPx by remember { mutableIntStateOf(0) }
    var moved by remember { mutableStateOf(false) }
    /** The whole ride back in view, once the map is there. */
    var fitAll by remember { mutableStateOf<(() -> Unit)?>(null) }
    BackHandler(onBack = onBack)

    // What's around the map may still grow, so let it settle before fitting the map to what's left.
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(points != null) {
        if (points != null) {
            repeat(2) { withFrameNanos { } }
            settled = true
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(ink.land).pointerInput(Unit) {}.testTag(tag)) {
        val sizes = remember(maxWidth, maxHeight) { InkSizes.of(maxWidth, maxHeight) }
        CompositionLocalProvider(LocalInkSizes provides sizes) {
            // The picture Share sends: laid out at full size and drawn into a layer, but never onto the screen.
            Box(
                Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).clearAndSetSemantics { }
                    .drawWithContent { layer.record { this@drawWithContent.drawContent() } },
            ) { picture() }

            // Once the trails and what's around the map are known, so the map opens on the whole ride.
            if (settled && points != null) {
                val all by rememberUpdatedState(points)
                /** How much is covered of the map, above and below. From the state each time, so it's never what it was earlier. */
                fun covered(): Pair<Dp, Dp> = with(density) { if (cardPx > 0) 40.dp to cardPx.toDp() else topPx.toDp() to bottomPx.toDp() }
                /** All of it, in what's free of the map. */
                fun whole(): MapStart? {
                    val edge = 36.0 // room for the marks
                    val (above, below) = covered()
                    // Over a tall card hardly any, but the map goes on under the clock and where the card fades in.
                    val height = (maxHeight - above - below).value.coerceAtLeast(130f)
                    // Names are next to the marks, so where there isn't much room, less will do above and below.
                    return MapStart.around(all, maxWidth.value - 2 * edge, height - 2 * (if (height < 240) 14.0 else edge))
                }
                val handle = remember { MapHandle(whole()) }
                /** What it was last told to show: which names fit depends on it. */
                var view by remember { mutableStateOf(handle.start) }
                SideEffect { handle.onTouched = { moved = true } }
                val (above, below) = covered()
                map(handle, emptyList(), marks(view, maxWidth), trails, PaddingValues(top = above, bottom = below), { _, _ -> }, { })

                fun recentre() {
                    moved = false
                    whole()?.let { view = it; handle.show(it) }
                }
                var first by remember { mutableStateOf(true) }
                LaunchedEffect(cardPx > 0) {
                    if (!first) {
                        repeat(2) { withFrameNanos {} } // the map hears about its edges a frame later
                        recentre()
                    }
                    first = false
                }
                SideEffect { fitAll = ::recentre }
            }

            // --- top ---
            if (card == null) Column(
                Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(0f to ink.land, 0.8f to ink.land.copy(alpha = 0.92f), 1f to ink.land.copy(alpha = 0f)))
                    .onSizeChanged { if (!still || topPx == 0) topPx = it.height }.statusBarsPadding().padding(horizontal = sizes.side).padding(bottom = 24.dp),
            ) {
                InkBack(onBack, "ride_back") { InkWord("More", "ride_more", modifier = Modifier.offset(x = 12.dp).padding(horizontal = 12.dp), onClick = onMore) }
                top()
            }

            // --- bottom ---
            if (card == null) Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { if (!still || bottomPx == 0) bottomPx = it.height }
                    .background(Brush.verticalGradient(0f to ink.land.copy(alpha = 0f), 0.25f to ink.land)),
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.Bottom) {
                    if (mapProvider == MapProvider.OPENFREEMAP) MapCredit()
                    Spacer(Modifier.weight(1f))
                    fitAll?.takeIf { moved }?.let { LocateButton(Locate("Show the whole ride", "ride_fit", it)) }
                }
                Spacer(Modifier.height(36.dp))
                if (names.isNotEmpty()) InkOptionsLine(names, Modifier.padding(bottom = 6.dp).testTag("ride_riders"), onPick)
                Column(Modifier.navigationBarsPadding().padding(horizontal = sizes.side).padding(bottom = sizes.below)) {
                    bottom { scope.launch { onShare(layer.toImageBitmap()) } }
                }
            }

            BottomCard(card, cardName, onDismiss, onHeight = { cardPx = it }, content = content)
        }
    }
}

private enum class RideCard { MORE, ODOMETER, RENAME }

/** The rest of [rider]'s numbers, and the ride's name. [rider] is null if their phone hasn't saved the ride. */
@Composable
private fun ColumnScope.RideMoreCard(
    ride: PastRide, rider: RideRider?, whose: String?, myId: String?, now: Long, note: String?,
    onOdometer: () -> Unit, onRename: () -> Unit, onTrip: (() -> Unit)?, onClose: () -> Unit,
) {
    val n = rider?.summary
    InkTop(onClose, { InkName(ride.title, "ride_more_title") }) {
        InkNote((n ?: ride.shown.summary).let { "${RideText.day(it.startedAt, now)}, ${RideText.time(it)}" }, Modifier.padding(top = 5.dp))
        whose?.let { InkNote(it, Modifier.testTag("ride_whose"), ink().ink) }
    }
    Spacer(Modifier.height(LocalInkSizes.current.gap))
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        InkLine("Average", null, n?.let { RideText.speed(it.averageSpeedMs) } ?: "–", "ride_average")
        InkLine("Top speed", null, n?.let { RideText.speed(it.topSpeedMs) } ?: "–", "ride_top")
        InkLine("Stopped", null, n?.let { RideText.duration(it.stoppedMs) } ?: "–", "ride_stopped")
        // Nothing for someone who hasn't told Convoy their mileage.
        rider?.fuel?.let { InkLine("Fuel used", "Worked out at ${FuelText.mileage(it.kmPerLitre)}", FuelText.litres(it.litres), "ride_fuel_used") }
        val mine = rider != null && rider.me && rider.uid == myId
        val range = rider?.let { OdometerText.range(it.odoStart, it.odoEnd) }
        if (range != null || mine) OdometerRow(range, onClick = onOdometer.takeIf { mine })
        note?.let { InkNote(it, Modifier.padding(top = 8.dp).testTag("ride_note")) }
        InkNote("Saved for your group. Anyone with the group code can see it.", Modifier.padding(top = 8.dp, bottom = LocalInkSizes.current.aboveHalt))
    }
    if (onTrip == null) InkBar("Rename", "rename_ride", onClick = onRename)
    else InkPair({ InkBar("Rename", "rename_ride", modifier = it, onClick = onRename) }, { InkBar("Make a trip", "make_trip", modifier = it, onClick = onTrip) })
}

/** A new name for a ride or a trip. Without one it's [empty] again, Convoy's own. */
@Composable
internal fun ColumnScope.RenameCard(title: String, empty: String, onSave: (String) -> Unit, onClose: () -> Unit) {
    var name by remember { mutableStateOf(TextFieldValue(title, TextRange(0, title.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    CardHeader("Rename", "rename_card", "For everyone in the group", onClose)
    InkField(
        name, { name = it.copy(text = it.text.take(MAX_NAME)) }, "Name", "ride_name", Modifier.fillMaxWidth().focusRequester(focus), empty = empty,
        keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), onDone = { onSave(name.text) },
    )
    Spacer(Modifier.height(LocalInkSizes.current.aboveHalt))
    InkBar("Save", "save_name", Bar.MAIN) { onSave(name.text) }
}

internal const val MAX_NAME = 50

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

/**
 * Everyone's trail for the map: [picked]'s in [color] on top, the others' fainter. Each has an edge in the colour of the
 * [land], so that they don't run into each other or the roads. Stretches this phone missed are joined up with a thin line.
 */
internal fun lines(
    riders: List<RiderTrail>, picked: String?, color: String, land: String,
    missedOf: (RiderTrail) -> Trail = { t -> t.trail.zipWithNext { a, b -> listOf(a.last(), b.first()) } },
): List<MapTrail> = riders.sortedBy { it.uid == picked }.flatMap { t ->
    val strength = if (t.uid == picked) 1.0 else 0.45
    val width = if (t.uid == picked) 4f else 3.5f
    val missed = missedOf(t)
    listOfNotNull(
        MapTrail("${t.uid}-edge", land, t.trail, opacity = 1.0, widthDp = if (t.uid == picked) 8f else 7f),
        if (missed.isEmpty()) null else MapTrail("${t.uid}-missed", color, missed, opacity = strength * 0.5, widthDp = 2f),
        MapTrail(t.uid, color, t.trail, opacity = strength, widthDp = width),
    )
}

/** How a rider is called on the page and the map. */
internal val RiderTrail.called: String get() = if (me) "You" else name

/** Ends closer together than this share a mark. So do ends that would be on top of each other on a map of the whole ride. */
private const val SAME_END_M = 150.0

/**
 * Whose trail is whose: a name where each one ends, [picked]'s in black, and a ring where [picked]'s began. Riding alone,
 * just where it began and ended.
 */
internal fun marks(ride: PastRide, riders: List<RiderTrail>, picked: String): List<MapPoint> {
    if (riders.isEmpty() || (ride.others.isEmpty() && riders.all { it.me })) return ends(ride.shown.summary.route)
    val points = riders.flatMap { it.trail.flatten() }
    val (west, east) = points.minOf { it.lng } to points.maxOf { it.lng }
    val near = maxOf(SAME_END_M, Geo.distanceM(points.minOf { it.lat }, west, points.maxOf { it.lat }, east) / 12)
    fun close(a: TrailPoint, b: TrailPoint) = Geo.distanceM(a.lat, a.lng, b.lat, b.lng) < near
    // The picked one first, so a mark it shares is where its own trail ends.
    val together = mutableListOf<MutableList<RiderTrail>>()
    for (r in riders.sortedByDescending { it.uid == picked }) {
        together.firstOrNull { close(it.first().end, r.end) }?.add(r) ?: together.add(mutableListOf(r))
    }
    val start = riders.firstOrNull { it.uid == picked }?.takeUnless { close(it.start, it.end) }?.start
    return listOfNotNull(start?.let { MapPoint("start", it.lat, it.lng, "", place = true) }) + together.map { t ->
        val end = t.first().end
        val names = riders.filter { it in t }.map { it.called }
        MapPoint(
            "end_${t.first().uid}", end.lat, end.lng, RideText.names(if (names.size > 3) names.take(2) + "${names.size - 2} more" else names),
            // The name points inwards, or it would be off the edge.
            place = true, solid = true, faded = t.none { it.uid == picked }, labelLeft = end.lng > (west + east) / 2,
        )
    }
}

private val RiderTrail.start: TrailPoint get() = trail.first().first()
private val RiderTrail.end: TrailPoint get() = trail.last().last()

/** Where my ride began and ended; one mark without a name when it came back to where it started. */
private fun ends(route: List<TrailPoint>): List<MapPoint> {
    val start = route.firstOrNull() ?: return emptyList()
    val end = route.last()
    val across = Geo.distanceM(route.minOf { it.lat }, route.minOf { it.lng }, route.maxOf { it.lat }, route.maxOf { it.lng })
    if (Geo.distanceM(start.lat, start.lng, end.lat, end.lng) < across / 12) return listOf(MapPoint("start", start.lat, start.lng, "", place = true))
    // Their names point inwards, or they'd be off the edge.
    val west = start.lng < end.lng
    return listOf(
        MapPoint("start", start.lat, start.lng, "Start", place = true, labelLeft = !west),
        MapPoint("end", end.lat, end.lng, "End", place = true, labelLeft = west),
    )
}

internal fun hex(c: Color) = String.format(Locale.US, "#%06X", c.toArgb() and 0xFFFFFF)

/** Everything the map should show. The route too: trails can be patchy, and where it began and ended belongs to it. */
private fun whole(riders: List<RiderTrail>, route: List<TrailPoint>): List<TrailPoint> = riders.flatMap { it.trail.flatten() } + route

