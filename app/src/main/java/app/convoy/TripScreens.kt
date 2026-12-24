package app.convoy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** The towns that rides began and ended in, by the ride's id. */
typealias RideTowns = SnapshotStateMap<String, Pair<String?, String?>>

/** Finds out which towns these rides began and ended in, a ride at a time in this order. */
@Composable
private fun LookUpTowns(rides: List<PastRide>, found: RideTowns, town: suspend (Double, Double) -> String?) {
    LaunchedEffect(rides.map { it.id }) {
        for (r in rides) if (r.id !in found) {
            val from = r.start?.let { town(it.lat, it.lng) }
            val to = r.end?.let { town(it.lat, it.lng) }
            if (from != null || to != null) found[r.id] = from to to
        }
    }
}

/**
 * Choosing the rides that make up a trip, and naming it. [trip]: one that's there already, to change its days; else a new one
 * around [ride].
 */
@Composable
fun TripPickPage(
    rides: List<PastRide>, ride: PastRide?, trip: Trip?, now: Long, towns: RideTowns, town: suspend (Double, Double) -> String?,
    /** The rides' ids and the trip's name. */ onSave: (List<String>, String) -> Unit, onBack: () -> Unit,
) {
    val group = trip?.group ?: ride?.group
    // Not the ones in another trip, and only from one group: a trip belongs to it.
    val free = remember(rides, trip) {
        val elsewhere = Tours.of(rides).filter { it.id != trip?.id }.flatMap { t -> t.rides.map { it.id } }.toSet()
        rides.filter { it.group == group && it.id !in elsewhere }
    }
    val likely = remember { trip?.rides ?: ride?.let { Tours.likely(free, it) }.orEmpty() }
    var chosen by remember { mutableStateOf(likely.map { it.id }.toSet()) }
    val offered = remember(free) { if (likely.isEmpty()) emptyList() else Tours.near(free, likely) }
    LookUpTowns(likely + (offered - likely.toSet()), towns, town)
    val shown = offered.map { it.copy(towns = towns[it.id]) }
    val picked = shown.filter { it.id in chosen }
    var naming by remember { mutableStateOf<Unit?>(null) }
    BackHandler(onBack = onBack)
    InkColumnPage(
        "trip_pick", onBack,
        foot = {
            val enough = picked.size > 1
            InkBar(
                if (enough) "${if (trip == null) "Next" else "Save"}, ${picked.size} rides" else if (picked.size == 1) "Tick one more ride" else "Tick the rides",
                "trip_next", Bar.MAIN, enabled = enough,
            ) { if (trip == null) naming = Unit else onSave(picked.map { it.id }, trip.given) }
        },
    ) {
        InkHeading(if (trip == null) "Make a trip" else "Change days", "trip_pick_title")
        InkNote(
            if (offered.size > 1) "The rides in it join into one trail. They stay as they are, and you can split it up again."
            else "There's no other ride from the week before or after this one.",
            Modifier.padding(top = 12.dp, bottom = 14.dp),
        )
        for (r in shown) InkSwitch(
            r.title,
            listOfNotNull(
                TripText.day(r.startedAt, now), if (trip == null && r.id == ride?.id) "this ride" else null, RideText.distance(r.shown.summary.distanceM),
                if (r.withMe) null else "without you",
            ).joinToString(", "),
            r.id in chosen, "trip_ride_${r.id}", words = "In" to "Out",
        ) { on -> chosen = if (on) chosen + r.id else chosen - r.id }
    }
    BottomCard(naming, name = { "Name the trip" }, onDismiss = { naming = null }, onHeight = {}) {
        NameTripCard(picked, now, onSave = { onSave(picked.map { it.id }, it) }, onClose = { naming = null })
    }
}

@Composable
private fun ColumnScope.NameTripCard(rides: List<PastRide>, now: Long, onSave: (String) -> Unit, onClose: () -> Unit) {
    val suggested = Tours.name(rides).orEmpty()
    var name by remember { mutableStateOf(TextFieldValue()) }
    var typed by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // The names of the towns may only come in now.
    LaunchedEffect(suggested) { if (!typed) name = TextFieldValue(suggested, TextRange(0, suggested.length)) }
    CardHeader("Name the trip", "trip_name_card", "Everyone in the group sees it, and anyone can change it.", onClose, long = true)
    InkField(
        name, { if (it.text != name.text) typed = true; name = it.copy(text = it.text.take(MAX_NAME)) }, "Name", "trip_name",
        Modifier.fillMaxWidth().focusRequester(focus), empty = suggested.ifBlank { Trip(rides).plainName },
        keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
    )
    InkNote(
        "${rides.size} rides, ${TripText.dates(rides, now)}, ${RideText.distance(rides.sumOf { it.shown.summary.distanceM })}",
        Modifier.padding(top = 10.dp, bottom = LocalInkSizes.current.aboveHalt),
    )
    InkBar("Make the trip", "trip_make", Bar.MAIN) { onSave(name.text.ifBlank { suggested }) }
}

private enum class TripCard { MORE, DAYS, RENAME, SPLIT }

/** A trip: all its days as one trail, with what they came to. */
@Composable
fun TripPage(
    found: Trip,
    now: Long,
    trails: (String) -> Flow<RideTrails>,
    map: MapSlot,
    mapProvider: MapProvider,
    towns: RideTowns,
    town: suspend (Double, Double) -> String?,
    myName: String,
    /** One of its days is open on top of it. It stays as it is, but draws nothing: a map less to keep going. */
    covered: Boolean,
    onDay: (PastRide) -> Unit,
    onRename: (String) -> Unit,
    onChange: () -> Unit,
    onSplit: () -> Unit,
    onShare: (ImageBitmap) -> Unit,
    onClose: () -> Unit,
) {
    LookUpTowns(found.rides, towns, town)
    val trip = found.copy(rides = found.rides.map { it.copy(towns = towns[it.id]) })
    var choice by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<TripCard?>(null) }
    val daysScroll = rememberScrollState()
    // The outlines are there at once; the full trails follow, a day at a time.
    val full = remember { mutableStateMapOf<String, List<RiderTrail>>() }
    LaunchedEffect(found.rides.map { r -> r.riders.flatMap { it.parts }.map { it.id } }) {
        for (r in found.rides) trails(r.id).collect { t ->
            full[r.id] = withContext(Dispatchers.Default) { t.riders.map { it.copy(trail = it.trail.map { s -> Trails.simplify(s, TRIP_WITHIN_M) }) } }
        }
    }
    if (covered) return

    val rider = trip.riders.firstOrNull { it.uid == choice } ?: trip.shown
    val whose = TripText.whose(trip, rider)
    val ink = ink()
    val fontScale = LocalDensity.current.fontScale
    TrailsPage(
        "trip_page", picture = { TripPicture(trip, rider, now) }, onShare = onShare,
        points = trip.rides.flatMap { r -> r.riders.flatMap { it.summary.route } },
        marks = { start, width -> nights(trip, rider, start, width.value.toDouble(), fontScale) },
        trails = tripLines(trip, full, rider, hex(ink.ink), hex(ink.land)),
        map = map, mapProvider = mapProvider, still = choice != null, onBack = onClose, onMore = { open = TripCard.MORE },
        top = {
            val (n, unit) = RideText.distance(rider.summary.distanceM).split(' ')
            PageTop(n, unit, trip.name, "${TripText.dates(trip.rides, now)}, ${TripText.behind(trip)}", TripText.with(trip), whose)
        },
        names = if (trip.riders.size > 1) trip.riders.map { (if (it.me) "You" else it.name).let { n -> Triple(n, "trail_$n", it.uid == rider.uid) } } else emptyList(),
        onPick = { choice = trip.riders[it].uid },
        bottom = { share ->
            PageNumbers(rider.summary.movingMs, fuel = null, trip.halts) // under More: the map needs the room
            InkPair({ InkBar(TripText.behind(trip), "trip_days", modifier = it) { open = TripCard.DAYS } }, { InkBar("Share", "share_ride", modifier = it, onClick = share) })
        },
        card = open, cardName = { it.name }, onDismiss = { open = if (it == TripCard.RENAME || it == TripCard.SPLIT) TripCard.MORE else null },
    ) { card ->
        when (card) {
            TripCard.DAYS -> {
                InkTop({ open = null }, { InkName(trip.name, "trip_days_title") }) {
                    InkNote("${TripText.dates(trip.rides, now)}, ${TripText.behind(trip)}", Modifier.padding(top = 5.dp))
                }
                Spacer(Modifier.height(LocalInkSizes.current.gap))
                Column(Modifier.weight(1f, fill = false).verticalScroll(daysScroll)) {
                    trip.rides.forEachIndexed { i, r ->
                        val part = trip.part(r, rider)
                        KmRow(
                            r.title, "Day ${trip.day(r)}, ${TripText.day(r.startedAt, now)}", (part ?: r.shown).summary.distanceM, mine = part != null, "trip_day_${i + 1}",
                            onClick = { onDay(r) },
                        )
                    }
                }
            }
            TripCard.MORE -> TripMoreCard(
                trip, rider, whose, now, myName, onRename = { open = TripCard.RENAME }, onChange = { open = null; onChange() },
                onSplit = { open = TripCard.SPLIT }, onClose = { open = null },
            )
            TripCard.RENAME -> {
                val own = Tours.name(trip.rides).orEmpty()
                RenameCard(trip.name, own.ifBlank { trip.plainName }, onSave = { open = null; onRename(it.ifBlank { own }) }, onClose = { open = null })
            }
            TripCard.SPLIT -> {
                CardHeader("Split ${trip.name} up?", "trip_split_card", "Its ${trip.rides.size} rides go back into Past rides, as they were. Nothing is lost.", { open = null }, long = true)
                InkAnswers("Keep it", "trip_keep", { open = null }, "Split up", "trip_split_yes", onSplit)
            }
        }
    }
}

@Composable
private fun ColumnScope.TripMoreCard(
    trip: Trip, rider: RideRider, whose: String?, now: Long, myName: String, onRename: () -> Unit, onChange: () -> Unit, onSplit: () -> Unit, onClose: () -> Unit,
) {
    val n = rider.summary
    InkTop(onClose, { InkName(trip.name, "ride_more_title") }) {
        val by = trip.by.ifBlank { null }?.let { if (it.equals(myName, ignoreCase = true)) "made by you" else "made by $it" }
        InkNote(listOfNotNull(TripText.dates(trip.rides, now), by).joinToString(", "), Modifier.padding(top = 5.dp))
        whose?.let { InkNote(it, Modifier.testTag("ride_whose"), ink().ink) }
    }
    Spacer(Modifier.height(LocalInkSizes.current.gap))
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        InkLine("Average", null, RideText.speed(n.averageSpeedMs), "ride_average")
        InkLine("Top speed", null, RideText.speed(n.topSpeedMs), "ride_top")
        InkLine("Stopped", null, RideText.duration(n.stoppedMs), "ride_stopped")
        trip.fuel(rider)?.let { InkLine("Fuel used", "Worked out at ${FuelText.mileage(it.kmPerLitre)}", FuelText.litres(it.litres), "ride_fuel_used") }
        InkWord("Split it up", "trip_split", onClick = onSplit)
        InkNote("Saved for your group. Anyone in it can change the trip.", Modifier.padding(top = 4.dp, bottom = LocalInkSizes.current.aboveHalt))
    }
    InkPair({ InkBar("Rename", "rename_ride", modifier = it, onClick = onRename) }, { InkBar("Change days", "trip_change", modifier = it, onClick = onChange) })
}

/** Finer than a line on a map of a whole trip, and still on the road from close up; a week's trails are a lot to draw. */
private const val TRIP_WITHIN_M = 20.0

/** Everyone's days as one trail each, [rider]'s in black. [full]: the trails that have been loaded, by ride; until then there's an outline. */
internal fun tripLines(trip: Trip, full: Map<String, List<RiderTrail>>, rider: RideRider, color: String, land: String): List<MapTrail> {
    val me = trip.me?.uid
    // A stretch, and which of the rides it's from.
    val theirs = linkedMapOf<String, MutableList<Pair<Int, List<TrailPoint>>>>()
    trip.rides.forEachIndexed { i, r ->
        val day = full[r.id]?.ifEmpty { null } ?: r.riders.map { RiderTrail(it.uid, it.name, "", it.me, listOf(it.summary.route)) }
        // After a reinstall I had another id than on the days before.
        for (t in day) theirs.getOrPut(if (t.me && me != null) me else t.uid) { mutableListOf() } += t.trail.filter { it.size > 1 }.map { i to it }
    }
    val riders = theirs.filterValues { it.isNotEmpty() }.map { (uid, all) -> RiderTrail(uid, "", "", uid == me, all.map { it.second }) }
    return lines(riders, rider.uid, color, land) { t ->
        // Where nothing was recorded on the way, or before the next day began somewhere else. Days they weren't there are someone else's.
        theirs.getValue(t.uid).zipWithNext().filter { (a, b) -> a.first == b.first || (b.first == a.first + 1 && !Tours.near(a.second.last(), b.second.first())) }
            .map { (a, b) -> listOf(a.second.last(), b.second.first()) }
    }
}

/** A place on the way, with its name if that's known. */
private data class Night(val at: TrailPoint, val name: String)

/** Where the trip began, and where each day ended, for [rider] or whoever was there. A place that comes twice only once. */
private fun places(trip: Trip, rider: RideRider): List<Night> {
    val route = trip.rides.flatMap { it.shown.summary.route }
    if (route.isEmpty()) return emptyList()
    val same = NightNames.sameM(Geo.distanceM(route.minOf { it.lat }, route.minOf { it.lng }, route.maxOf { it.lat }, route.maxOf { it.lng }))
    fun route(r: PastRide) = (trip.part(r, rider) ?: r.shown).summary.route
    val all = listOfNotNull(route(trip.rides.first()).firstOrNull()?.let { Night(it, trip.rides.first().towns?.first.orEmpty()) }) +
        trip.rides.mapNotNull { r -> route(r).lastOrNull()?.let { Night(it, r.towns?.second.orEmpty()) } }
    return NightNames.once(all) { a, b -> Geo.distanceM(a.at.lat, a.at.lng, b.at.lat, b.at.lng) < same || (a.name.isNotEmpty() && a.name == b.name) }
}

/** The marks of a trip on a map that opens like [start]: a ring where it began, a dot for each night, and the names that fit. */
internal fun nights(trip: Trip, rider: RideRider, start: MapStart?, width: Double, fontScale: Float): List<MapPoint> {
    val places = places(trip, rider)
    val names = if (start == null) emptyMap() else NightNames.place(
        places.map { p -> start.offset(p.at.lat, p.at.lng).let { (x, y) -> NightNames.Mark(width / 2 + x, y, p.name) } },
        width, letter = 10.0 * fontScale, line = 21.0 * fontScale,
    )
    return places.mapIndexed { i, p ->
        MapPoint("night_$i", p.at.lat, p.at.lng, if (i in names) p.name else "", place = true, solid = i > 0, labelLeft = names[i] == true)
    }
}

/** A trip as a picture to share, with [rider]'s trail and numbers: black on white like a ride's. */
@Composable
fun TripPicture(trip: Trip, rider: RideRider, now: Long) = ConvoyTheme(dark = false) {
    val ink = ink()
    val s = rider.summary
    Column(Modifier.fillMaxWidth().background(ink.land).padding(horizontal = 28.dp, vertical = 36.dp)) {
        val (n, unit) = RideText.distance(s.distanceM).split(' ')
        BigText(n, unit, 112.dp, 28.dp, ink.ink)
        InkName(trip.name, "card_title", Modifier.padding(top = 20.dp))
        InkNote("${TripText.dates(trip.rides, now)}, ${TripText.behind(trip)}", Modifier.padding(top = 5.dp))
        TripText.with(trip)?.let { InkNote(it) }
        if (!rider.me) InkNote(RideText.whose(rider), color = ink.ink)
        TripShape(trip, rider, Modifier.fillMaxWidth().padding(vertical = 24.dp).aspectRatio(1.05f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            InkName("${RideText.short(s.movingMs)} riding", "card_riding")
            if (trip.halts > 0) InkName(if (trip.halts == 1) "1 halt" else "${trip.halts} halts", "card_halts", color = ink.word)
        }
        TripText.route(trip)?.let { InkNote(it, Modifier.padding(top = 8.dp)) }
        InkNote("Convoy", Modifier.padding(top = 28.dp))
    }
}

/** The trip's shape with its nights, fitted to the box. No map, so it needs no tiles. */
@Composable
private fun TripShape(trip: Trip, rider: RideRider, modifier: Modifier) {
    val ink = ink()
    val days = trip.rides.mapNotNull { r -> trip.part(r, rider)?.summary?.route?.takeIf { it.size > 1 } }
    val nights = places(trip, rider)
    val all = days.flatten() + nights.map { it.at }
    if (days.isEmpty()) return
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier) {
        // Flat, as for a ride: a week's tour is still small on the globe.
        val k = cos((all.minOf { it.lat } + all.maxOf { it.lat }) / 2 * PI / 180)
        val (west, north) = all.minOf { it.lng } to all.maxOf { it.lat }
        val (wide, high) = (all.maxOf { it.lng } - west) * k to north - all.minOf { it.lat }
        val (w, h) = maxWidth.value.toDouble() to maxHeight.value.toDouble()
        val inset = 16.0
        val fit = minOf((w - 2 * inset) / max(wide, 1e-9), (h - 2 * inset) / max(high, 1e-9))
        fun x(p: TrailPoint) = (w - wide * fit) / 2 + (p.lng - west) * k * fit
        fun y(p: TrailPoint) = (h - high * fit) / 2 + (north - p.lat) * fit
        Canvas(Modifier.fillMaxSize()) {
            fun at(p: TrailPoint) = Offset(x(p).dp.toPx(), y(p).dp.toPx())
            fun draw(points: List<TrailPoint>, width: Float, alpha: Float = 1f) = drawPath(
                Path().apply { points.forEachIndexed { i, p -> at(p).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } } },
                ink.ink, alpha, Stroke(width.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            days.zipWithNext().filter { (a, b) -> !Tours.near(a.last(), b.first()) }.forEach { (a, b) -> draw(listOf(a.last(), b.first()), 1.5f, 0.5f) }
            days.forEach { draw(it, 3.5f) }
            nights.forEachIndexed { i, n ->
                drawCircle(ink.land, 8.dp.toPx(), at(n.at))
                drawCircle(ink.ink, 5.5.dp.toPx(), at(n.at))
                if (i == 0) drawCircle(ink.land, 2.5.dp.toPx(), at(n.at))
            }
        }
        val names = NightNames.place(nights.map { NightNames.Mark(x(it.at), y(it.at), it.name) }, w, letter = 8.0 * fontScale, line = 20.0 * fontScale, toName = 12.0)
        for ((i, left) in names) Box(
            Modifier.layout { m, _ ->
                val name = m.measure(androidx.compose.ui.unit.Constraints())
                layout(0, 0) {
                    val gap = 12.dp.toPx()
                    name.place((x(nights[i].at).dp.toPx() + if (left) -gap - name.width else gap).roundToInt(), (y(nights[i].at).dp.toPx() - name.height / 2f).roundToInt())
                }
            },
        ) { Outlined(nights[i].name, InkText.plain, ink.ink, ink.land) }
    }
}
