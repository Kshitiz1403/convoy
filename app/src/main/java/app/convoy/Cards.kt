package app.convoy

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * Cards about something: a place just picked, one of the group's places, a friend. Not a sheet: the map fades out, and then
 * there's one big thing, what there is to know, and what to do about it. The buttons are at the bottom, in reach of a thumb,
 * so nothing under your finger moves when a name or an arrival time comes in.
 *
 * During a ride they end above Halt. That one is the ride screen's own: it doesn't move or change when a card comes or goes.
 */

/** Shows [card] (null: nothing) over the rest of the screen. Back, a tap beside it or a swipe down dismisses it. */
@Composable
internal fun <T : Any> BottomCard(
    card: T?,
    /** What it is, for screen readers. */
    name: (T) -> String,
    onDismiss: (T) -> Unit,
    /** How much of the screen's bottom it covers, in pixels; 0 once it's gone. */
    onHeight: (Int) -> Unit,
    /** Takes the whole screen: there's nothing on the map to see with it. */
    whole: (T) -> Boolean = { false },
    /** Halt is on the screen: leave it there, to see and to tap. Not for a card that takes the whole screen. */
    overHalt: Boolean = false,
    /** A friend's halt is on the screen: above Halt it's red with everything else. */
    alarm: Boolean = false,
    content: @Composable ColumnScope.(T) -> Unit,
) {
    // What was there last, while it slides away.
    val kept = remember { arrayOfNulls<Any>(1) }
    val wasOverHalt = remember { booleanArrayOf(false) }
    if (card != null) {
        kept[0] = card
        wasOverHalt[0] = overHalt
    }
    val dragged = remember { Animatable(0f) }
    LaunchedEffect(card) { if (card != null) dragged.snapTo(0f) }
    LaunchedEffect(card == null) { if (card == null) onHeight(0) }

    AnimatedVisibility(card != null, enter = fadeIn(tween(FADE_MS)), exit = fadeOut(tween(FADE_MS))) {
        @Suppress("UNCHECKED_CAST")
        val shown = card ?: kept[0] as? T ?: return@AnimatedVisibility
        val scope = rememberCoroutineScope()
        val density = LocalDensity.current
        BackHandler(enabled = card != null) { onDismiss(shown) }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val sizes = remember(maxWidth, maxHeight) { InkSizes.of(maxWidth, maxHeight) }
            // On a phone held sideways there's no room for both, and a card without its buttons is no use.
            val foot = if (wasOverHalt[0] && !whole(shown) && maxHeight >= ROOM_FOR_HALT) sizes.haltTop() else 0.dp
            val red = alarm && foot > 0.dp
            val land = Ink.of(LocalDarkTheme.current, red).land
            // It comes up from behind Halt, and a keyboard only pushes it up by what's above that.
            Box(
                (if (foot > 0.dp) Modifier.fillMaxSize().padding(bottom = foot).consumeWindowInsets(PaddingValues(bottom = foot)).clipToBounds() else Modifier.fillMaxSize())
                    // Answered already: a second tap while it slides away does nothing.
                    .then(
                        if (card != null) Modifier
                        else Modifier.pointerInput(Unit) {
                            awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
                        },
                    ),
                contentAlignment = Alignment.BottomCenter,
            ) {
                val fade = if (whole(shown)) 0.dp else if (sizes.small) 54.dp else 86.dp
                // What opened it may be beside it: the second tap of a double tap doesn't close it again.
                var settled by remember { mutableStateOf(false) }
                LaunchedEffect(card == null) { settled = false; if (card != null) { delay(DOUBLE_TAP_MS); settled = true } }
                Box(
                    Modifier.fillMaxSize()
                        .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Close") { if (settled) onDismiss(shown) }
                        .testTag("card_beside")
                )
                Column(
                    Modifier
                        .animateEnterExit(enter = slideInVertically(tween(SLIDE_MS)) { it / 4 }, exit = slideOutVertically(tween(FADE_MS)) { it / 4 })
                        .then(if (fade > 0.dp) Modifier.statusBarsPadding() else Modifier)
                        .offset { IntOffset(0, dragged.value.roundToInt()) }
                        .widthIn(max = 560.dp).fillMaxWidth()
                        .then(if (fade > 0.dp) Modifier else Modifier.fillMaxHeight())
                        .onSizeChanged { if (card != null) onHeight(it.height + with(density) { foot.roundToPx() }) }
                        .drawBehind {
                            val h = fade.toPx()
                            if (h > 0) drawRect(Brush.verticalGradient(listOf(land.copy(alpha = 0f), land), startY = 0f, endY = h), size = Size(size.width, h))
                            drawRect(land, topLeft = Offset(0f, h), size = Size(size.width, size.height - h + 200.dp.toPx())) // also below it, while it's pulled up
                        }
                        // What it says takes no taps from the buttons, but the map underneath doesn't get them either.
                        .pointerInput(Unit) {}
                        .draggable(
                            rememberDraggableState { d -> scope.launch { dragged.snapTo((dragged.value + d).coerceAtLeast(0f)) } },
                            Orientation.Vertical,
                            onDragStopped = { velocity ->
                                with(density) {
                                    if (dragged.value > 96.dp.toPx() || velocity > 900.dp.toPx()) onDismiss(shown) else dragged.animateTo(0f)
                                }
                            },
                        )
                        .semantics { paneTitle = name(shown) }
                        .testTag("card")
                        .then(if (fade > 0.dp) Modifier else Modifier.statusBarsPadding())
                        .padding(top = fade + if (sizes.small) 10.dp else 14.dp)
                        .navigationBarsPadding()
                        // Above Halt, or above the keyboard if that comes higher: with no gap for a Halt that's under it.
                        .then(
                            if (foot > 0.dp) Modifier.windowInsetsPadding(WindowInsets.ime.add(WindowInsets(bottom = sizes.below)).union(WindowInsets(bottom = foot + sizes.aboveHaltCard)))
                            else Modifier.imePadding().padding(bottom = sizes.below),
                        )
                        .padding(horizontal = sizes.side),
                ) {
                    CompositionLocalProvider(LocalInkSizes provides if (foot > 0.dp) InkSizes(sizes.small, overHalt = true) else sizes, LocalMapAlarm provides red) { content(shown) }
                }
            }
        }
    }
}

/** From this height on a card fits above Halt. The smallest phones are 640 high. */
private val ROOM_FOR_HALT = 560.dp
private const val FADE_MS = 160
private const val SLIDE_MS = 220
internal const val DOUBLE_TAP_MS = 400L

/** The top of a card about no place or person: what it's for, in a few large words. */
@Composable
internal fun CardHeader(title: String, titleTag: String, about: String?, onClose: () -> Unit, /** Longer than a few words. */ long: Boolean = false) {
    val sizes = LocalInkSizes.current
    InkTop(onClose, { InkHeading(title, titleTag, size = if (long) sizes.headline * 0.7f else sizes.headline) }) {
        if (!about.isNullOrBlank()) InkNote(about, Modifier.padding(top = 12.dp))
    }
    Spacer(Modifier.height(sizes.gap + 4.dp))
}

// --- a place just picked ---

/** Found, dropped or shared: what should it be for the group? */
@Composable
internal fun ColumnScope.PickedPlaceCard(
    place: Place,
    me: Fix?,
    placeName: suspend (Double, Double) -> String?,
    /** Where the group is going already: another place is then more likely on the way there. */
    dest: Place?,
    /** The stops somebody still has to get to. */
    stops: List<RoutePlace>,
    /** No more stops fit. */
    stopsFull: Boolean,
    /** It was looked for as the destination, so that's not a question any more. */
    asDest: Boolean,
    /** Without a signal the route stays as it is: a change that arrives much later would undo what friends did meanwhile. */
    online: Boolean,
    /** Friends on a ride now, by name. */
    riding: List<String>,
    onSet: (PlaceKind, Place) -> Unit,
    /** The destination, and nothing else stays on the route. */
    onNewTrip: (Place) -> Unit,
    onClose: () -> Unit,
) {
    var label by remember(place) { mutableStateOf(place.label) }
    var lookingUp by remember(place) { mutableStateOf(place.label == DROPPED_PIN) }
    LaunchedEffect(place) {
        if (place.label == DROPPED_PIN) {
            placeName(place.lat, place.lng)?.let { label = it }
            lookingUp = false
        }
    }
    val ink = ink()
    val sizes = LocalInkSizes.current
    val name = if (lookingUp) "Finding the place name…" else label
    var going by remember(place) { mutableStateOf(asDest) }
    // A stop at that same place isn't on the way there.
    val onTheWay = if (dest == null) emptyList() else stops.filter { it.distanceTo(place.lat, place.lng) > Route.SAME_PLACE_M }
    val title: @Composable () -> Unit = {
        Column {
            InkName(name, "pin_title", color = if (lookingUp) ink.muted else ink.ink)
            if (going && dest != null) InkNote("Instead of ${RoutePlace.short(dest.label)}", Modifier.padding(top = 5.dp))
        }
    }
    if (me == null) InkTop(onClose, title)
    else {
        val (far, unit) = Headline.far(Geo.distanceM(me.lat, me.lng, place.lat, place.lng))
        InkTop(onClose, { InkNumber(far, unit) }) {
            Spacer(Modifier.height(sizes.underNumber))
            title()
        }
    }
    Spacer(Modifier.height(sizes.gap))
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        fun set(kind: PlaceKind) = onSet(kind, place.copy(label = label))
        if (going) {
            if (onTheWay.isNotEmpty()) {
                val one = onTheWay.size == 1
                // Keeping them is where Destination was, so a double tap there changes the least.
                InkExplained(if (one) "Keep the stop" else "Keep ${onTheWay.size} stops", "The same ride. ${StopText.staying(onTheWay)}.", "pin_keep", enabled = online) { set(PlaceKind.DEST) }
                InkExplained(if (one) "Drop the stop" else "Drop ${onTheWay.size} stops", "A new trip. ${if (one) "It goes" else "They go"} for everyone.", "pin_drop", color = ink.word, enabled = online) {
                    onNewTrip(place.copy(label = label))
                }
            }
            InkNote(
                when {
                    !online -> NO_ROUTE_CHANGES
                    riding.isNotEmpty() -> "${StopText.names(riding)} ${if (riding.size == 1) "is riding and hears" else "are riding and hear"} it at once."
                    else -> "Friends get an alert and a Go button."
                },
                Modifier.padding(top = 7.dp, bottom = if (onTheWay.isEmpty()) 18.dp else 8.dp),
            )
            return@Column
        }
        InkChoice("Destination", if (dest == null) "Where you're all heading" else "Instead of ${RoutePlace.short(dest.label)}", "pin_dest") {
            if (onTheWay.isEmpty()) set(PlaceKind.DEST) else going = true
        }
        InkChoice(
            "Stop",
            when {
                stopsFull -> "${Route.MOST_STOPS} stops is the most"
                dest == null -> "Somewhere on the way"
                else -> "On the way to ${RoutePlace.short(dest.label)}"
            },
            "pin_stop", enabled = !stopsFull,
        ) { set(PlaceKind.STOP) }
        InkChoice("Regroup", "Everyone meets here", "pin_regroup") { set(PlaceKind.REGROUP) }
        InkNote("Friends get an alert and a Go button.", Modifier.padding(top = 7.dp, bottom = 8.dp))
    }
    if (going && onTheWay.isEmpty()) {
        InkBar(if (dest == null) "Set for all" else "Change for all", "pin_change", Bar.MAIN, enabled = online) { onSet(PlaceKind.DEST, place.copy(label = label)) }
    }
}

internal const val NO_ROUTE_CHANGES = "No signal. The route can change once it's back."
/** How long "Yes, clear for all" stays. There's a line to read with it. */
internal const val CLEAR_ASKS_MS = 8_000L

// --- one of the group's places ---

/** One of the group's places: who gets there when, and what to do about it. */
@Composable
internal fun ColumnScope.GroupPlaceCard(
    p: RoutePlace,
    myId: String,
    me: Fix?,
    /** When everyone gets there; empty with arrival times off. */
    rows: List<ArrivalRow>,
    /** There are stops to come before it. */
    byWay: Boolean,
    /** Called with true while this is open. */
    watch: (Boolean) -> Unit,
    /** The stops somebody still has to get to. */
    stops: Int,
    /** Without a signal the destination stays. */
    online: Boolean,
    onNavigate: () -> Unit,
    onShow: () -> Unit,
    /** Go somewhere else instead of this destination. */
    onChange: () -> Unit,
    /** Everything off the route. */
    onClear: () -> Unit,
    /** True: not for me. False: for me after all. */
    onSkip: (Boolean) -> Unit,
    onRemove: () -> Unit,
    onClose: () -> Unit,
) {
    DisposableEffect(p.id) {
        watch(true)
        onDispose { watch(false) }
    }
    val ink = ink()
    val sizes = LocalInkSizes.current
    val here = p.isHere(myId)
    val behind = !here && !p.aheadOf(myId)
    val mine = rows.firstOrNull { it.uid == myId }?.state
    val there = rows.count { it.state == ArrivalRow.State.There }
    val big = when {
        here && rows.size > 1 && there > 0 -> "$there" to "of ${rows.size}"
        here -> "Here" to null
        mine is ArrivalRow.State.OnTheWay -> Headline.time(mine.seconds, mine.rough)
        else -> me?.let { Headline.far(p.distanceTo(it.lat, it.lng)) }
    }
    val label: @Composable () -> Unit = { InkName(p.label, "place_card") }
    InkTop(onClose, { if (big != null) InkNumber(big.first, big.second) else label() }) {
        if (big != null) {
            Spacer(Modifier.height(sizes.underNumber))
            label()
        }
        InkNote(
            listOfNotNull(
                if (p.kind == PlaceKind.STOP) "Stop ${p.number}" else p.kind.label,
                p.place.byName?.let { if (p.kind == PlaceKind.STOP) "added by $it" else "set by $it" },
            ).joinToString(", "),
            Modifier.padding(top = 5.dp),
        )
    }
    if (rows.isNotEmpty()) {
        Spacer(Modifier.height(sizes.gap))
        ArrivalList(rows, byWay, Modifier.weight(1f, fill = false))
    }
    // It's gone for everyone, and right next to the others: ask first. The answer is at the other end, so a double tap keeps it.
    val dest = p.kind == PlaceKind.DEST
    var sure by remember(p.id) { mutableStateOf(false) }
    LaunchedEffect(sure) { if (sure) { delay(if (dest) CLEAR_ASKS_MS else 4_000); sure = false } }
    if (dest && (sure || !online)) InkNote(
        when {
            !online -> NO_ROUTE_CHANGES
            stops == 0 -> "${p.shortLabel} goes for everyone"
            else -> "${p.shortLabel} and ${StopText.stops(stops)} go for everyone"
        },
        Modifier.padding(top = 12.dp).testTag("place_about"),
    )
    InkWords(Modifier.heightIn(min = 64.dp)) {
        val end = Modifier.heightIn(min = 64.dp)
        if (sure) {
            if (dest) InkWord("Yes, clear for all", "route_clear_yes", ink.word, modifier = end, enabled = online, onClick = onClear)
            else InkWord("Yes, remove for all", "place_remove_yes", ink.word, modifier = end, onClick = onRemove)
            InkWord("Keep it", "place_keep", modifier = end) { sure = false }
        } else {
            InkWord(if (sizes.small) "Map" else "Show on map", "place_show", modifier = end, onClick = onShow)
            when {
                dest -> InkWord("Change", "place_change", modifier = end, enabled = online, onClick = onChange)
                p.aheadOf(myId) -> InkWord(if (sizes.small) "Skip" else "Skip for me", "place_skip", modifier = end) { onSkip(true) }
                // Riding past too close can look like having been there.
                behind && !p.over -> InkWord("Put it back", "place_unskip", modifier = end) { onSkip(false) }
            }
            if (dest) InkWord(if (sizes.small) "Clear" else "Clear route", "route_clear", modifier = end, enabled = online) { sure = true }
            else InkWord(if (sizes.small) "Remove" else "Remove for all", "place_remove", modifier = end) { sure = true }
        }
    }
    if (!here) InkBar("Navigate", "place_navigate", Bar.MAIN, onClick = onNavigate)
}

/** Who gets there when, first to arrive first. */
@Composable
private fun ArrivalList(rows: List<ArrivalRow>, /** Someone still has stops before it. */ byWay: Boolean, modifier: Modifier) {
    Column(modifier.verticalScroll(rememberScrollState()).testTag("arrivals")) {
        for (r in rows) {
            val s = r.state
            InkLine(
                r.name,
                when (s) {
                    is ArrivalRow.State.OnTheWay -> "${EtaText.duration(s.seconds, s.rough)}, ${EtaText.distance(s.meters)}"
                    is ArrivalRow.State.Gone -> s.at?.let { "Left ${clock(it)}" } ?: "Skipped it"
                    is ArrivalRow.State.Unknown -> s.why
                    ArrivalRow.State.There, ArrivalRow.State.Working -> null
                },
                value = when (s) {
                    is ArrivalRow.State.OnTheWay -> clock(s)
                    ArrivalRow.State.There -> "There"
                    else -> null
                },
                note = if (s == ArrivalRow.State.Working) "Working it out" else null,
                tag = "arrival_${r.name}",
            )
        }
        val times = rows.mapNotNull { it.state as? ArrivalRow.State.OnTheWay }
        if (times.isNotEmpty()) TimesNote(times.any { it.rough }, Modifier.padding(top = 7.dp), byWay = byWay)
    }
}

// --- a friend ---

/** What a friend's card says: one big thing, how long they've stopped or how far they are, and the rest in a line. */
internal class FriendLook(
    /** Null if there's nothing to measure: no location. */
    val big: Pair<String, String?>?,
    /** The line starts with this, in red. */
    val alarming: String?,
    val line: String,
)

internal fun friendLook(r: Rider, me: Fix?, now: Long, route: Route, myVersion: String): FriendLook {
    val lat = r.lat
    val lng = r.lng
    val age = now - r.ts
    val fresh = r.riding && r.ts > 0 && age <= Thresholds.STALE_MS
    val stillFor = if (fresh) r.stillSince?.let { now - it } ?: 0L else 0L
    val away = Geo.describe(me, lat, lng)
    val far = if (me != null && lat != null && lng != null) Headline.far(Geo.distanceM(me.lat, me.lng, lat, lng)) else null
    var big: Pair<String, String?>? = far
    var alarming: String? = null
    val first = when {
        lat == null || lng == null -> "${if (r.riding) "Riding" else "Not riding"}, location isn't known yet"
        stillFor > 60_000 -> {
            big = Headline.time(stillFor / 60_000 * 60, rough = false)
            // Stopped where the group stops is nothing to worry about.
            val at = StopText.whereabouts(r, route)
            if (at == null && stillFor >= Thresholds.STOPPED_ALERT_MS) alarming = "Stopped"
            listOfNotNull(at ?: "Stopped", away).joinToString(", ")
        }
        !r.riding -> "Not riding" + if (r.ts > 0) ", seen ${Geo.ago(age)} ago" else ""
        !fresh -> "No signal, seen ${Geo.ago(age)} ago"
        else -> when (me?.let { Geo.relation(it, lat, lng) }) {
            "ahead" -> "Ahead of you"
            "behind" -> "Behind you"
            else -> "Riding"
        }
    }
    val rest = listOfNotNull(
        r.battery?.takeIf { fresh }?.let { "Battery $it%" },
        r.fuelKm?.takeIf { fresh }?.let { "Fuel for about $it km" },
        if (r.version == myVersion) null else r.version?.let { "Convoy $it" } ?: "An older Convoy",
    )
    return FriendLook(big, alarming, (listOf(if (alarming == null) first else first.removePrefix(alarming)) + rest).joinToString(". "))
}

/** A friend: how far and how they're doing, Call, and Navigate to where they are now. */
@Composable
internal fun ColumnScope.FriendCard(
    r: Rider, me: Fix?, now: Long, route: Route, myVersion: String, number: FriendNumber?,
    onCall: () -> Unit, /** Choose their number from the contacts. */ onPickNumber: () -> Unit, onNavigate: () -> Unit,
    /** 112, medical details and the rest, also without an SOS: their phone may not have been able to send one. */
    onHelp: () -> Unit, onClose: () -> Unit,
) {
    val ink = ink()
    val sizes = LocalInkSizes.current
    val look = friendLook(r, me, now, route, myVersion)
    InkTop(onClose, { if (look.big != null) InkNumber(look.big.first, look.big.second) else InkHeading(r.name, "rider_card", lines = 1) }) {
        if (look.big != null) {
            Spacer(Modifier.height(sizes.underNumber))
            InkName(r.name, "rider_card", lines = 1)
        }
        InkNote(look.alarming?.let { startingWith(it, ink.word, look.line) } ?: AnnotatedString(look.line), Modifier.padding(top = 5.dp).testTag("rider_about"))
    }
    Spacer(Modifier.height(4.dp))
    // Picked by hand, so it can be the wrong one.
    number?.pickedAs?.let { InkWord("Calls $it from your contacts. Change", "rider_number", onClick = onPickNumber) }
    InkWord("112 and medical details", "rider_help", ink.word, modifier = Modifier.heightIn(min = 60.dp), onClick = onHelp)
    InkPair(
        { InkBar(if (number != null) "Call" else "Add number", "rider_call", modifier = it, onClick = if (number != null) onCall else onPickNumber) },
        { InkBar("Navigate", "rider_navigate", Bar.MAIN, it, enabled = r.lat != null && r.lng != null, onClick = onNavigate) },
    )
}

/** Google Maps gets a fixed point: it can't follow someone who's moving. Worth saying when they are. */
internal fun wontFollow(r: Rider, now: Long): String? =
    if (r.riding && r.ts > 0 && now - r.ts <= Thresholds.STALE_MS && r.speed >= MOVING_M_S) "Maps takes you to where ${r.name} is now. It won't follow them as they ride." else null

/** Faster than walking pace: about 7 km/h. */
private const val MOVING_M_S = 2.0
