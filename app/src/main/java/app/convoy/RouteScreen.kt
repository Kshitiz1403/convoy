package app.convoy

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import java.util.Date

/** A place on my way, as the panel and the route page show it. */
internal class PlaceLine(
    val place: RoutePlace,
    /** When I get there; null with arrival times off, or without my position. */
    val arrival: ArrivalRow.State?,
    /** "waiting for Ravi", while I'm there. */
    val company: String?,
    /** "Stop · 1.2 km ahead · by Ravi" */
    val about: String,
    val here: Boolean,
    /** Behind me. [left]: when I set off from there, unless I skipped it. */
    val done: Boolean,
    val left: Long?,
    /** The ride to it from the place before it; null if not known. */
    val stretch: RoadTrip?,
    /** What that stretch starts from: "here", "stop 1". */
    val from: String,
    /** Its length in a straight line, for when there's no better. */
    val straightM: Double?,
    /** Stops still to come before it. */
    val stopsBefore: Int,
)

internal fun placeLine(p: RoutePlace, route: Route, state: RideUiState, arrivalTimes: Boolean): PlaceLine {
    val id = state.myId ?: "me"
    val me = state.me
    val here = p.isHere(id)
    val before = route.before(id, p)
    val start = before?.spot ?: me?.spot()
    return PlaceLine(
        place = p,
        arrival = if (!arrivalTimes || me == null) null else EtaText.stateOf(id, me.spot(), p, route, state.times, state.now),
        company = if (here && state.rideActive && state.connected) StopText.company(p, state.riders, state.myId, state.now) else null,
        about = listOfNotNull(
            if (p.kind == PlaceKind.STOP) "Stop ${p.number}" else p.kind.label,
            Geo.describe(me, p.place.lat, p.place.lng), p.place.byName?.let { "by $it" },
        ).joinToString(" · "),
        here = here,
        done = !here && !p.aheadOf(id),
        left = p.visits[id]?.takeIf { it.at != null }?.left,
        stretch = if (arrivalTimes) EtaText.stretchTo(id, me?.spot(), p, route, state.times, state.now) else null,
        from = when (before?.kind) {
            null -> "here"
            PlaceKind.STOP -> "stop ${before.number}"
            PlaceKind.REGROUP -> "the regroup point"
            PlaceKind.DEST -> "the destination"
        },
        straightM = start?.let { p.distanceTo(it.lat, it.lng) },
        stopsBefore = route.wayTo(id, p).count { it.kind == PlaceKind.STOP && it.id != p.id },
    )
}

/**
 * Where to, above the ride buttons: never more than two places. On the way that's the next one, with Go, and the
 * last. At a stop it's where you are, and the next one, with Go for when you set off.
 */
@Composable
internal fun PlacesSection(
    route: Route,
    myId: String,
    line: (RoutePlace) -> PlaceLine,
    onOpen: (RoutePlace) -> Unit,
    onNavigate: (Place) -> Unit,
    onRoute: () -> Unit,
    onSetDestination: () -> Unit,
    /** Only where to go next, or where we are if that's the end of it. */
    short: Boolean = false,
) {
    val at = route.at(myId)
    val ahead = route.ahead(myId)
    if (short) {
        val next = ahead.firstOrNull()
        if (next != null) PlaceRow(line(next), onOpen) { GoButton("go_${tag(next)}") { onNavigate(next.place) } }
        else if (at != null) PlaceRow(line(at), onOpen) {}
        return
    }
    if (at == null && ahead.isEmpty()) {
        SetDestination(onSetDestination)
        return
    }
    val stopsLeft = ahead.any { it.kind == PlaceKind.STOP }
    val go: @Composable (RoutePlace) -> Unit = { GoButton("go_${tag(it)}") { onNavigate(it.place) } }
    val all: @Composable () -> Unit = { RouteButton(onRoute) }
    if (at != null) {
        PlaceRow(line(at), onOpen) { if (stopsLeft && ahead.size > 1) all() }
        ahead.firstOrNull()?.let { PlaceRow(line(it), onOpen) { go(it) } }
    } else {
        PlaceRow(line(ahead.first()), onOpen) { go(ahead.first()) }
        if (ahead.size > 1) PlaceRow(line(ahead.last()), onOpen) { if (stopsLeft) all() else go(ahead.last()) }
    }
}

private fun tag(p: RoutePlace) = if (p.kind == PlaceKind.STOP) "stop${p.number}" else p.kind.key

@Composable
private fun SetDestination(onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick)
            .testTag("set_destination").padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).background(colors.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(Ic.flag), null, tint = colors.onSecondaryContainer, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Set a destination", style = MaterialTheme.typography.titleMedium)
            Text("Search, or long-press the map", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        Icon(painterResource(Ic.search), null, tint = colors.onSurfaceVariant)
    }
}

@Composable
private fun GoButton(tag: String, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 16.dp), modifier = Modifier.testTag(tag)) {
        Icon(painterResource(Ic.navigate), null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Go")
    }
}

@Composable
private fun RouteButton(onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.testTag("route")) {
        Icon(painterResource(Ic.route), null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Route")
    }
}

/** The place's marker, as on the map: the stop's number, or its icon. A tick once you're there. */
@Composable
internal fun PlaceBadge(p: RoutePlace, here: Boolean, done: Boolean, size: Dp = 40.dp) {
    val signals = LocalSignals.current
    val colors = MaterialTheme.colorScheme
    val (bg, fg) = when {
        here -> signals.go to signals.onGo
        done -> colors.surfaceContainerHighest to colors.onSurfaceVariant
        p.kind == PlaceKind.REGROUP -> signals.regroup to signals.onRegroup
        else -> colors.inverseSurface to colors.inverseOnSurface
    }
    @DrawableRes val icon = when {
        here || done -> Ic.check
        p.kind == PlaceKind.REGROUP -> Ic.regroup
        p.kind == PlaceKind.DEST -> Ic.flag
        else -> null
    }
    Box(Modifier.size(size).background(bg, CircleShape), contentAlignment = Alignment.Center) {
        if (icon != null) Icon(painterResource(icon), null, tint = fg, modifier = Modifier.size(size * 0.55f))
        else Text(
            "${p.number}", color = fg, fontWeight = FontWeight.Bold,
            style = if (size > 40.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
        )
    }
}

@Composable
private fun PlaceRow(l: PlaceLine, onOpen: (RoutePlace) -> Unit, button: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable { onOpen(l.place) }.heightIn(min = 52.dp).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaceBadge(l.place, l.here, l.done)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(l.place.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            PlaceStatus(l)
        }
        Spacer(Modifier.width(8.dp))
        button()
    }
}

/**
 * In the panel: how long from now, all the way. "1 h 20 min · 12:36 PM · 58 km", or with stops in between "· 3 stops",
 * so it doesn't read as the way straight there.
 */
@Composable
private fun PlaceStatus(l: PlaceLine) {
    val a = l.arrival
    StatusText(
        bold = l.here || a is ArrivalRow.State.OnTheWay,
        tag = if (a is ArrivalRow.State.OnTheWay) "eta_${tag(l.place)}" else null,
        text = when {
            l.here -> listOfNotNull("You're here", l.company).joinToString(" · ")
            a is ArrivalRow.State.OnTheWay -> listOf(
                EtaText.duration(a.seconds, a.rough), clock(a),
                if (l.stopsBefore > 0) StopText.stops(l.stopsBefore) else EtaText.distance(a.meters),
            ).joinToString(" · ")
            a == ArrivalRow.State.There -> "${l.about.substringBefore(" · ")} · you're there"
            else -> l.about
        },
    )
}

/** On the route page, each stretch by itself: "32 min · 23 km from stop 1". The time you get there is next to it. */
@Composable
private fun StretchStatus(l: PlaceLine) {
    val s = l.stretch
    val from = "from ${l.from}".replace(' ', ' ') // stays together if there's only room for it on a second line
    StatusText(
        bold = l.here,
        maxLines = 2,
        tag = if (s != null) "stretch_${tag(l.place)}" else null,
        text = when {
            l.here -> listOfNotNull("You're here", l.company).joinToString(" · ")
            l.done -> l.left?.let { "Left ${clock(it)}" } ?: "Skipped"
            l.arrival == ArrivalRow.State.There -> "You're there"
            s != null -> "${EtaText.duration(s.seconds, s.rough)} · ${EtaText.distance(s.meters)} $from"
            l.arrival == ArrivalRow.State.Working -> "Working it out…"
            l.arrival is ArrivalRow.State.Unknown -> l.arrival.why
            l.straightM != null -> "${Geo.shortDistance(l.straightM)} $from in a straight line"
            else -> l.about
        },
    )
}

/** One line, the same height whatever it says, so the buttons below don't move when a time arrives. */
@Composable
private fun StatusText(text: String, bold: Boolean, tag: String?, maxLines: Int = 1) {
    Text(
        text,
        style = (if (bold) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall).copy(lineHeight = MaterialTheme.typography.bodyMedium.lineHeight),
        fontWeight = if (bold) FontWeight.Bold else null,
        color = if (bold) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = if (tag != null) Modifier.testTag(tag) else Modifier,
    )
}

/** A time as the phone writes times: "9:46 PM" or "21:46". */
@Composable
internal fun clock(at: Long): String = DateFormat.getTimeFormat(LocalContext.current).format(Date(at))

/** An arrival time; a rough one to the nearest 5 minutes. */
@Composable
internal fun clock(s: ArrivalRow.State.OnTheWay): String = clock(EtaText.arrival(s.at, s.rough))

/** Where the times come from, and what they leave out. */
@Composable
internal fun TimesNote(rough: Boolean, modifier: Modifier = Modifier, /** The times go by way of other places. */ byWay: Boolean = false) {
    val way = if (byWay) "Times go by way of the stops before it. " else ""
    Text(
        way + if (rough) "“About” is a rough time, without traffic. Time at stops isn't counted. Data © OpenStreetMap contributors."
        else "Times from Google Maps, with traffic. Time at stops isn't counted.",
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal, letterSpacing = 0.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/** Big enough for a glove. [onClick] null: it can't go that way. */
@Composable
private fun Arrow(@DrawableRes icon: Int, label: String, tag: String, onClick: (() -> Unit)?) {
    val haptics = LocalHapticFeedback.current
    IconButton(
        onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            onClick?.invoke()
        },
        enabled = onClick != null,
        modifier = Modifier.size(width = 56.dp, height = 48.dp).testTag(tag),
    ) { Icon(painterResource(icon), label, modifier = Modifier.size(32.dp)) }
}

/** All the group's places in riding order, as a full page over the map: to add stops and put them in another order. */
@Composable
internal fun RoutePage(
    route: Route,
    /** How a place is shown on a route: this one, or with the stops in the order they're being dragged into. */
    line: (RoutePlace, Route) -> PlaceLine,
    onOpen: (RoutePlace) -> Unit,
    /** Stops are dragged; otherwise they have arrows, which are easier with gloves on. */
    dragging: Boolean,
    onDragging: (Boolean) -> Unit,
    onOrder: (List<String>) -> Unit,
    onAddStop: () -> Unit,
    onSetDestination: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    BackHandler(onBack = onBack)

    // The order they're being dragged into, and what it was: once that changes (it's been saved, or a friend
    // changed the route meanwhile), this one no longer counts.
    val ids = route.stops.map { it.id }
    val idsNow by rememberUpdatedState(ids)
    var moved by remember { mutableStateOf<Pair<List<String>, List<String>>?>(null) }
    val shown = moved?.takeIf { it.first == ids }?.let { route.reordered(it.second) } ?: route
    // A regroup point is for the moment: an old one isn't part of the route. Stops that are over are, as what's been done.
    val lines = shown.places.filterNot { it.kind == PlaceKind.REGROUP && it.over }.map { line(it, shown) }

    val list = rememberLazyListState()
    val drag = rememberRowDrag(
        list,
        neighbour = { id, by -> shown.movable(id, by) },
        move = { id, by ->
            shown.swapped(id, by)?.let { moved = idsNow to it }
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        },
    )
    LaunchedEffect(ids) { if (drag.id != null && drag.id !in ids) drag.cancel() }
    fun lift(id: String) {
        drag.lift(id)
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }
    /** [save] false: the drag was interrupted, so it goes back to where it was. */
    fun drop(save: Boolean) {
        if (!drag.held) return
        drag.drop()
        val new = moved?.takeIf { save && it.first == idsNow && it.second != idsNow }
        if (new != null) onOrder(new.second) else moved = null
    }

    Surface(Modifier.fillMaxSize().testTag("route_page"), color = colors.surface) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            PageHeader("Route", onBack)
            // All the way, as each line is only about its own stretch.
            when (val a = lines.lastOrNull()?.arrival) {
                is ArrivalRow.State.OnTheWay ->
                    "${EtaText.duration(a.seconds, a.rough)} of riding to go · ${EtaText.distance(a.meters)}".replaceFirstChar { it.uppercase() }
                ArrivalRow.State.Working -> "Working out the times…" // also while dragging: without it, everything would jump up
                else -> null
            }?.let {
                Text(
                    it, style = MaterialTheme.typography.labelLarge, color = colors.primary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp).testTag("route_total"),
                )
            }
            LazyColumn(Modifier.weight(1f).testTag("route_list"), state = list) {
                itemsIndexed(lines, key = { _, l -> l.place.id }) { i, l ->
                    val id = l.place.id
                    val up = drag.id == id
                    RouteRow(
                        l, first = i == 0, last = i == lines.lastIndex, up = up, draggable = dragging,
                        onOpen = { onOpen(l.place) },
                        earlier = shown.swapped(id, -1)?.let { new -> { onOrder(new) } },
                        later = shown.swapped(id, 1)?.let { new -> { onOrder(new) } },
                        onLift = { lift(id) }, onDrag = { drag.by(it) }, onDrop = { save -> drop(save) },
                        shift = { drag.shift(id) },
                        // The others slide out of its way.
                        modifier = if (up) Modifier.zIndex(1f) else Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                    )
                }
                item {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (route.places.none { it.kind == PlaceKind.DEST }) SetDestination(onSetDestination)
                        val times = lines.mapNotNull { it.arrival as? ArrivalRow.State.OnTheWay }
                        if (times.isNotEmpty()) TimesNote(times.any { it.rough })
                    }
                }
                if (ids.any { route.movable(it, 1) != null }) item {
                    SwitchRow_(
                        Ic.drag, "Drag and drop",
                        if (dragging) "Drag a stop by its handle, or hold the row. With gloves on, the arrows are easier: turn this off to get them back."
                        else "Move stops by dragging them instead. The arrows are easier with gloves on.",
                        dragging, onDragging,
                    )
                }
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (route.full) Text("${Route.MOST_STOPS} stops is the most.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                Button(onClick = onAddStop, enabled = !route.full, modifier = Modifier.fillMaxWidth().height(56.dp).testTag("add_stop")) {
                    Icon(painterResource(Ic.add), null, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Add a stop", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
private fun RouteRow(
    l: PlaceLine,
    first: Boolean,
    last: Boolean,
    /** It's being dragged. */
    up: Boolean,
    /** It has a handle; otherwise arrows. */
    draggable: Boolean,
    onOpen: () -> Unit,
    /** Move it one place; null where it can't go. */
    earlier: (() -> Unit)?,
    later: (() -> Unit)?,
    onLift: () -> Unit,
    onDrag: (Float) -> Unit,
    /** True: let go. False: interrupted. */
    onDrop: (Boolean) -> Unit,
    /** How far it's drawn from its place in the list. */
    shift: () -> Float,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val movable = earlier != null || later != null
    // The gestures outlive a change of place, so they must call what's current.
    val lift by rememberUpdatedState(onLift)
    val by by rememberUpdatedState(onDrag)
    val drop by rememberUpdatedState(onDrop)
    Box(
        modifier.fillMaxWidth()
            // The road between the badges.
            .drawBehind {
                val x = 36.dp.toPx()
                drawLine(
                    colors.outlineVariant, Offset(x, if (first) size.height / 2 else 0f), Offset(x, if (last) size.height / 2 else size.height),
                    strokeWidth = 3.dp.toPx(),
                )
            }
            .graphicsLayer { translationY = shift() },
    ) {
        Row(
            Modifier.fillMaxWidth().then(
                if (up) Modifier.padding(horizontal = 6.dp).shadow(8.dp, MaterialTheme.shapes.medium).background(colors.surfaceContainerHigh)
                else Modifier.padding(horizontal = 6.dp)
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).clip(MaterialTheme.shapes.medium).clickable(onClick = onOpen).testTag("route_${tag(l.place)}")
                    .then(
                        if (!movable) Modifier
                        else Modifier
                            .semantics {
                                customActions = listOfNotNull(
                                    earlier?.let { CustomAccessibilityAction("Move earlier") { it(); true } },
                                    later?.let { CustomAccessibilityAction("Move later") { it(); true } },
                                )
                            }
                            .then(
                                if (!draggable) Modifier
                                else Modifier.pointerInput(l.place.id) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = { lift() }, onDragEnd = { drop(true) }, onDragCancel = { drop(false) },
                                    ) { change, amount -> change.consume(); by(amount.y) }
                                }
                            )
                    )
                    .heightIn(min = 72.dp).padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlaceBadge(l.place, l.here, l.done)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f).alpha(if (l.done) 0.6f else 1f)) {
                    Text(l.place.label, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    StretchStatus(l)
                }
                (l.arrival as? ArrivalRow.State.OnTheWay)?.let {
                    Spacer(Modifier.width(8.dp))
                    Text(clock(it), style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("arrive_${tag(l.place)}"))
                }
            }
            // The times stay in one column, with or without a handle.
            if (!movable && l.arrival is ArrivalRow.State.OnTheWay) Spacer(Modifier.width(56.dp))
            if (movable && !draggable) {
                // One above the other: a stop's down arrow is next to the up arrow of the stop below, and both do the
                // same, so missing by a little is fine.
                Column(Modifier.padding(vertical = 3.dp).clip(MaterialTheme.shapes.medium).background(colors.surfaceContainer)) {
                    Arrow(Ic.up, "Move ${l.place.label} earlier", "earlier_${l.place.number}", earlier)
                    Arrow(Ic.down, "Move ${l.place.label} later", "later_${l.place.number}", later)
                }
            }
            if (movable && draggable) {
                Box(
                    Modifier.size(width = 56.dp, height = 64.dp).testTag("drag_${l.place.id}")
                        // A handle is only for this, so it comes up at once and not after the first few millimetres.
                        .pointerInput(l.place.id) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                lift()
                                val letGo = drag(down.id) { change ->
                                    by(change.positionChange().y)
                                    change.consume()
                                }
                                drop(letGo)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) { Icon(painterResource(Ic.drag), null, tint = colors.onSurfaceVariant, modifier = Modifier.size(28.dp)) }
            }
        }
    }
}
