package app.convoy

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role

import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import java.util.Date
import kotlinx.coroutines.delay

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

internal fun placeLine(p: RoutePlace, route: Route, state: RideUiState): PlaceLine {
    val id = state.myId ?: "me"
    val me = state.me
    val here = p.isHere(id)
    val before = route.before(id, p)
    val start = before?.spot ?: me?.spot()
    return PlaceLine(
        place = p,
        arrival = if (me == null) null else EtaText.stateOf(id, me.spot(), p, route, state.times, state.now),
        company = if (here && state.rideActive && state.connected) StopText.company(p, state.riders, state.myId, state.now) else null,
        about = listOfNotNull(
            if (p.kind == PlaceKind.STOP) "Stop ${p.number}" else p.kind.label,
            Geo.describe(me, p.place.lat, p.place.lng), p.place.byName?.let { "by $it" },
        ).joinToString(" · "),
        here = here,
        done = !here && !p.aheadOf(id),
        left = p.visits[id]?.takeIf { it.at != null }?.left,
        stretch = EtaText.stretchTo(id, me?.spot(), p, route, state.times, state.now),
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

private fun tag(p: RoutePlace) = if (p.kind == PlaceKind.STOP) "stop${p.number}" else p.kind.key

/** A time as the phone writes times: "9:46 PM" or "21:46". */
@Composable
internal fun clock(at: Long): String = DateFormat.getTimeFormat(LocalContext.current).format(Date(at))

/** An arrival time; a rough one to the nearest 5 minutes. */
@Composable
internal fun clock(s: ArrivalRow.State.OnTheWay): String = clock(EtaText.arrival(s.at, s.rough))

/** Where the times come from, and what they leave out. */
@Composable
internal fun TimesNote(rough: Boolean, modifier: Modifier = Modifier, /** The times go by way of other places. */ byWay: Boolean = false) = InkNote(
    (if (rough) "About, without traffic or time at stops" else "With traffic, without time at stops") + (if (byWay) ", by way of the stops before it" else "") +
        if (rough) ". © OpenStreetMap contributors" else "",
    modifier,
)

/** Big enough for a glove. [onClick] null: it can't go that way. */
@Composable
private fun Arrow(@DrawableRes icon: Int, label: String, tag: String, onClick: (() -> Unit)?) {
    val haptics = LocalHapticFeedback.current
    Box(
        Modifier.size(width = if (LocalInkSizes.current.small) 52.dp else 64.dp, height = 64.dp).clickable(enabled = onClick != null, role = Role.Button) {
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            onClick?.invoke()
        }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Icon(painterResource(icon), label, tint = ink().ink.copy(alpha = if (onClick != null) 1f else 0.28f), modifier = Modifier.size(30.dp)) }
}

/** All the group's places in riding order, as a full page over the map: to add stops and put them in another order. */
@Composable
internal fun RoutePage(
    route: Route,
    me: Fix?,
    /** How a place is shown on a route: this one, or with the stops in the order they're being dragged into. */
    line: (RoutePlace, Route) -> PlaceLine,
    onOpen: (RoutePlace) -> Unit,
    /** Stops are dragged; otherwise they have arrows, which are easier with gloves on. */
    dragging: Boolean,
    onDragging: (Boolean) -> Unit,
    onOrder: (List<String>) -> Unit,
    onAddStop: () -> Unit,
    /** Look for a destination: the first one, or another. */
    onDestination: () -> Unit,
    /** Everything off the route, for everyone. */
    onClear: () -> Unit,
    /** Without a signal the destination stays, and so does the route. */
    online: Boolean,
    /** Friends on a ride now, by name: they're on their way there. */
    riding: List<String>,
    /** My bike's mileage, to say how much fuel the way there takes; null during a ride, or if that's not known. */
    kmPerLitre: Double?,
    /** A map to navigate by without a signal; null when there's none to get. */
    onOffline: (() -> Unit)?,
    onBack: () -> Unit,
) {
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

    val noDest = route.places.none { it.kind == PlaceKind.DEST }
    var sure by remember { mutableStateOf(false) }
    LaunchedEffect(sure) { if (sure) { delay(CLEAR_ASKS_MS); sure = false } }

    InkPage("route_page", foot = {
        if (route.full) InkNote("${Route.MOST_STOPS} stops is the most.", Modifier.padding(bottom = 10.dp))
        if (lines.isEmpty()) InkBar("Set a destination", "set_destination", Bar.MAIN, enabled = online, onClick = onDestination)
        else InkBar("Add a stop", "add_stop", Bar.MAIN, enabled = !route.full, onClick = onAddStop)
    }) {
        val sizes = LocalInkSizes.current
        LazyColumn(Modifier.fillMaxSize().testTag("route_list"), state = list, contentPadding = PaddingValues(bottom = 40.dp)) {
            item(key = "top") {
                Column(Modifier.padding(horizontal = sizes.side)) {
                    InkBack(onBack, corner = onOffline?.let { { Box(Modifier.offset(x = 12.dp)) { InkWord("Offline map", "offline_map", modifier = Modifier.heightIn(min = 64.dp).padding(horizontal = 12.dp), onClick = it) } } })
                    // All the way, as each line is only about its own stretch.
                    val last = lines.lastOrNull()
                    if (last == null) {
                        InkHeading("Route", "route_heading")
                        InkNote("Nowhere to go yet", Modifier.padding(top = 12.dp))
                    } else {
                        val h = Headline.of(last, null, me)
                        Column(Modifier.fillMaxWidth().line(Modifier.clickable { onOpen(last.place) }.testTag("route_end"))) {
                            InkNumber(h.big, h.unit)
                            InkName("To ${last.place.shortLabel}", "route_to", Modifier.padding(top = sizes.underNumber))
                        }
                        when (val a = last.arrival) {
                            is ArrivalRow.State.OnTheWay -> "${EtaText.distance(a.meters)}, ${if (a.rough) "without traffic or stops" else "with traffic, without stops"}" +
                                (kmPerLitre?.let { "\n${FuelText.way(a.meters, it)}" } ?: "")
                            ArrivalRow.State.Working -> "Working out the times…" // also while dragging: without it, everything would jump up
                            else -> null
                        }?.let { InkNote(it, Modifier.padding(top = 5.dp).testTag("route_total")) }
                    }
                    Spacer(Modifier.height(sizes.gap + 8.dp))
                }
            }
            itemsIndexed(lines, key = { _, l -> l.place.id }) { _, l ->
                val id = l.place.id
                val up = drag.id == id
                RouteRow(
                    l, up = up, draggable = dragging,
                    onOpen = { onOpen(l.place) },
                    earlier = shown.swapped(id, -1)?.let { new -> { onOrder(new) } },
                    later = shown.swapped(id, 1)?.let { new -> { onOrder(new) } },
                    onLift = { lift(id) }, onDrag = { drag.by(it) }, onDrop = { save -> drop(save) },
                    shift = { drag.shift(id) },
                    // The others slide out of its way.
                    modifier = if (up) Modifier.zIndex(1f) else Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                    end = if (l.place.kind != PlaceKind.DEST) null else ({ RowButton("Change", "change_destination", online, onDestination) }),
                )
            }
            if (noDest && lines.isNotEmpty()) item(key = "no_dest") {
                Row(Modifier.fillMaxWidth().padding(horizontal = sizes.side).heightIn(min = if (sizes.small) 70.dp else 76.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Destination", style = InkText.item, color = ink().muted)
                        InkNote("Not set yet")
                    }
                    RowButton("Set", "set_destination", online, onDestination)
                }
            }
            item(key = "bottom") {
                Column(Modifier.padding(horizontal = sizes.side)) {
                    val orderly = ids.any { route.movable(it, 1) != null }
                    if (!online) InkNote(NO_ROUTE_CHANGES, Modifier.padding(top = 12.dp))
                    else if (sure && riding.isNotEmpty()) InkNote("${StopText.names(riding)} ${if (riding.size == 1) "is" else "are"} riding there now.", Modifier.padding(top = 12.dp).testTag("route_riding"))
                    if (lines.isNotEmpty()) InkWords(Modifier.heightIn(min = 64.dp)) {
                        val high = Modifier.heightIn(min = 64.dp)
                        val yes = @Composable { InkWord("Yes, clear for all", "route_clear_yes", ink().word, modifier = high, enabled = online) { sure = false; onClear() } }
                        when {
                            !sure -> {
                                if (orderly) InkWord(if (dragging) "Use arrows instead" else "Drag stops instead", "drag_stops", modifier = high) { onDragging(!dragging) }
                                InkWord("Clear route", "route_clear", modifier = high, enabled = online) { sure = true }
                            }
                            // Keep it is where Clear route was, so a double tap changes nothing.
                            orderly -> { yes(); InkWord("Keep it", "route_keep", modifier = high) { sure = false } }
                            else -> { InkWord("Keep it", "route_keep", modifier = high) { sure = false }; yes() }
                        }
                    }
                    if (orderly && dragging) InkNote("Drag a stop by its handle, or hold its name. Arrows are easier with gloves on.")
                    if (lines.any { (it.arrival as? ArrivalRow.State.OnTheWay)?.rough == true }) InkNote("© OpenStreetMap contributors", Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}

/** At the end of the destination's line, as large as a stop's arrows. */
@Composable
private fun RowButton(label: String, tag: String, enabled: Boolean, onClick: () -> Unit) = Surface(
    onClick = onClick, enabled = enabled, shape = InkText.CORNER, color = ink().tint, contentColor = ink().ink,
    modifier = Modifier.size(width = if (LocalInkSizes.current.small) 104.dp else 128.dp, height = 64.dp).alpha(if (enabled) 1f else 0.4f).testTag(tag),
) { Centred { Text(label, style = InkText.small, maxLines = 1) } }

@Composable
private fun RouteRow(
    l: PlaceLine,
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
    /** What's at the end of a line that can't be moved. */
    end: (@Composable () -> Unit)? = null,
) {
    val ink = ink()
    val sizes = LocalInkSizes.current
    val movable = earlier != null || later != null
    // The gestures outlive a change of place, so they must call what's current.
    val lift by rememberUpdatedState(onLift)
    val by by rememberUpdatedState(onDrag)
    val drop by rememberUpdatedState(onDrop)
    Row(
        modifier.fillMaxWidth().graphicsLayer { translationY = shift() }.then(if (up) Modifier.background(ink.tint) else Modifier).padding(horizontal = sizes.side),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.weight(1f).line(Modifier.clickable(onClick = onOpen).testTag("route_${tag(l.place)}")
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
                ))
                .heightIn(min = if (sizes.small) 70.dp else 76.dp).padding(end = 10.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(l.place.shortLabel, style = InkText.item, color = if (l.done) ink.muted else ink.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (l.arrival as? ArrivalRow.State.OnTheWay)?.let {
                    Text(clock(it), style = InkText.small, color = ink.ink, modifier = Modifier.testTag("arrive_${tag(l.place)}"))
                }
                StretchStatus(l)
            }
        }
        end?.invoke()
        if (movable && !draggable) Row(Modifier.clip(InkText.CORNER).background(ink.tint)) {
            Arrow(Ic.up, "Move ${l.place.label} earlier", "earlier_${l.place.number}", earlier)
            Arrow(Ic.down, "Move ${l.place.label} later", "later_${l.place.number}", later)
        }
        if (movable && draggable) Box(
            Modifier.size(64.dp).clip(InkText.CORNER).background(ink.tint).testTag("drag_${l.place.id}")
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
        ) { Icon(painterResource(Ic.drag), "Move ${l.place.label}", tint = ink.ink, modifier = Modifier.size(28.dp)) }
    }
}

/** Each stretch by itself: "32 min, 23 km". The time you get there is next to it. */
@Composable
private fun StretchStatus(l: PlaceLine) {
    val s = l.stretch
    InkNote(
        when {
            l.here -> listOfNotNull("You're here", l.company).joinToString(", ")
            l.done -> l.left?.let { "Left ${clock(it)}" } ?: "Skipped"
            l.arrival == ArrivalRow.State.There -> "You're there"
            s != null -> "${EtaText.duration(s.seconds, s.rough)}, ${EtaText.distance(s.meters)}"
            l.arrival == ArrivalRow.State.Working -> "Working it out…"
            l.arrival is ArrivalRow.State.Unknown -> l.arrival.why
            l.straightM != null -> "${Geo.shortDistance(l.straightM)} from\u00a0${l.from.replace(' ', '\u00a0')} in a straight line"
            else -> l.about
        },
        if (s != null) Modifier.testTag("stretch_${tag(l.place)}") else Modifier,
    )
}
