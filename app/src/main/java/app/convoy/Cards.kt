package app.convoy

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/*
 * Cards about something on the map: a place just picked, one of the group's places, a friend. They sit at the
 * bottom of the screen, in reach of a thumb, with the map still visible above them. Their buttons are at the
 * bottom too, so nothing under your finger moves when a name or an arrival time comes in.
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
    content: @Composable ColumnScope.(T) -> Unit,
) {
    // What was there last, while it slides away.
    val kept = remember { arrayOfNulls<Any>(1) }
    if (card != null) kept[0] = card
    val dragged = remember { Animatable(0f) }
    LaunchedEffect(card) { if (card != null) dragged.snapTo(0f) }
    LaunchedEffect(card == null) { if (card == null) onHeight(0) }

    AnimatedVisibility(card != null, enter = fadeIn(tween(FADE_MS)), exit = fadeOut(tween(FADE_MS))) {
        @Suppress("UNCHECKED_CAST")
        val shown = card ?: kept[0] as? T ?: return@AnimatedVisibility
        val scope = rememberCoroutineScope()
        val density = LocalDensity.current
        BackHandler(enabled = card != null) { onDismiss(shown) }
        Box(
            // Answered already: a second tap while it slides away does nothing.
            if (card != null) Modifier.fillMaxSize()
            else Modifier.fillMaxSize().pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
            },
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                    .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Close") { onDismiss(shown) }
                    .testTag("card_beside")
            )
            Surface(
                Modifier
                    .animateEnterExit(enter = slideInVertically(tween(SLIDE_MS)) { it }, exit = slideOutVertically(tween(FADE_MS)) { it })
                    .statusBarsPadding().padding(top = 24.dp) // never all of the map
                    .offset { IntOffset(0, dragged.value.roundToInt()) }
                    .widthIn(max = 560.dp).fillMaxWidth()
                    .onSizeChanged { if (card != null) onHeight(it.height) }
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
                    .testTag("card"),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 12.dp,
            ) {
                Column(Modifier.navigationBarsPadding().imePadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                    Box(
                        Modifier.align(Alignment.CenterHorizontally).padding(vertical = 10.dp).size(width = 36.dp, height = 4.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant, CircleShape)
                    )
                    content(shown)
                }
            }
        }
    }
}

private const val FADE_MS = 160
private const val SLIDE_MS = 220

@Composable
internal fun CardHeader(
    title: String,
    titleTag: String,
    about: String?,
    onClose: () -> Unit,
    more: String? = null,
    aboutColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    badge: @Composable () -> Unit,
) {
    Row(Modifier.padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        badge()
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title, style = MaterialTheme.typography.titleLarge, color = titleColor, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(titleTag),
            )
            if (!about.isNullOrBlank()) Text(about, style = MaterialTheme.typography.bodyMedium, color = aboutColor)
            if (!more.isNullOrBlank()) Text(more, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onClose, modifier = Modifier.size(48.dp).testTag("card_close")) {
            Icon(painterResource(Ic.close), "Close", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun Badge(@DrawableRes icon: Int, color: Color, onColor: Color) {
    Box(Modifier.size(48.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, tint = onColor, modifier = Modifier.size(26.dp))
    }
}

@Composable
private fun NavigateButton(tag: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, shape = MaterialTheme.shapes.medium, modifier = modifier.height(56.dp).testTag(tag)) {
        Icon(painterResource(Ic.navigate), null, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Text("Navigate", style = MaterialTheme.typography.titleMedium)
    }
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
    /** No more stops fit. */
    stopsFull: Boolean,
    onSet: (PlaceKind, Place) -> Unit,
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
    val signals = LocalSignals.current
    val colors = MaterialTheme.colorScheme
    CardHeader(
        title = if (lookingUp) "Finding the place name…" else label,
        titleTag = "pin_title",
        titleColor = if (lookingUp) colors.onSurfaceVariant else colors.onSurface,
        about = Geo.describe(me, place.lat, place.lng),
        onClose = onClose,
    ) { Badge(Ic.place, colors.primary, colors.onPrimary) }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        fun set(kind: PlaceKind) = onSet(kind, place.copy(label = label))
        Choice(
            Ic.flag, colors.inverseSurface, colors.inverseOnSurface,
            title = if (dest == null) "Set as destination" else "Make it the destination",
            about = if (dest == null) "Where you're all heading" else "Instead of ${dest.label}",
            likely = dest == null, tag = "pin_dest",
        ) { set(PlaceKind.DEST) }
        Choice(
            Ic.route, colors.inverseSurface, colors.inverseOnSurface,
            title = "Add as a stop",
            about = when {
                stopsFull -> "${Route.MOST_STOPS} stops is the most"
                dest == null -> "Somewhere on the way"
                else -> "On the way to ${dest.label}"
            },
            likely = dest != null, enabled = !stopsFull, tag = "pin_stop",
        ) { set(PlaceKind.STOP) }
        Choice(
            Ic.regroup, signals.regroup, signals.onRegroup,
            title = "Regroup here", about = "Everyone meets up here now", likely = false, tag = "pin_regroup",
        ) { set(PlaceKind.REGROUP) }
        Text(
            "Your friends get an alert and a Go button.",
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        )
    }
}

/** One big row to tap. [likely]: it stands out; the order never changes. */
@Composable
internal fun Choice(
    @DrawableRes icon: Int, color: Color, onColor: Color, title: String, about: String, likely: Boolean, tag: String,
    enabled: Boolean = true, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val strong = likely && enabled
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        color = if (strong) colors.primaryContainer else colors.surfaceContainer,
        contentColor = if (strong) colors.onPrimaryContainer else colors.onSurface,
        modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp).alpha(if (enabled) 1f else 0.5f).testTag(tag),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), null, tint = onColor, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    about, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (strong) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant,
                )
            }
        }
    }
}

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
    rowColor: (String) -> Color,
    /** Called with true while this is open. */
    watch: (Boolean) -> Unit,
    onNavigate: () -> Unit,
    onShow: () -> Unit,
    onAddStop: () -> Unit,
    /** True: not for me. False: for me after all. */
    onSkip: (Boolean) -> Unit,
    onRemove: () -> Unit,
    onClose: () -> Unit,
) {
    DisposableEffect(p.id) {
        watch(true)
        onDispose { watch(false) }
    }
    val colors = MaterialTheme.colorScheme
    val here = p.isHere(myId)
    val behind = !here && !p.aheadOf(myId)
    CardHeader(
        title = p.label,
        titleTag = "place_card",
        about = listOfNotNull(
            if (p.kind == PlaceKind.STOP) "Stop ${p.number}" else p.kind.label,
            // With arrival times, each line has the distance by road.
            if (rows.isEmpty()) Geo.describe(me, p.place.lat, p.place.lng) else null,
            p.place.byName?.let { if (p.kind == PlaceKind.STOP) "added by $it" else "set by $it" },
        ).joinToString(" · "),
        onClose = onClose,
    ) { PlaceBadge(p, here, behind, 48.dp) }

    if (rows.isNotEmpty()) {
        ArrivalList(rows, rowColor, byWay, Modifier.weight(1f, fill = false))
        Spacer(Modifier.height(14.dp))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tile(Ic.map, "Show on map", "place_show", onClick = onShow)
        when {
            p.kind == PlaceKind.DEST -> Tile(Ic.add, "Add a stop", "place_add_stop", onClick = onAddStop)
            p.aheadOf(myId) -> Tile(Ic.skip, "Skip for me", "place_skip") { onSkip(true) }
            // Riding past too close can look like having been there.
            behind && !p.over -> Tile(Ic.undo, "Put it back", "place_unskip") { onSkip(false) }
        }
        // It's gone for everyone, and right next to the others: ask first.
        var sure by remember(p.id) { mutableStateOf(false) }
        LaunchedEffect(sure) { if (sure) { delay(4_000); sure = false } }
        Tile(
            Ic.delete, if (sure) "Tap again" else "Remove for all", "place_remove",
            color = if (sure) colors.error else colors.surfaceContainerHigh, onColor = if (sure) colors.onError else colors.error,
        ) { if (sure) onRemove() else sure = true }
    }
    if (!here) {
        Spacer(Modifier.height(8.dp))
        NavigateButton("place_navigate", Modifier.fillMaxWidth(), onClick = onNavigate)
    }
}

/** An equal share of a row of buttons, like the reasons under HALT. */
@Composable
private fun RowScope.Tile(
    @DrawableRes icon: Int, label: String, tag: String,
    color: Color = MaterialTheme.colorScheme.surfaceContainerHigh, onColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        contentPadding = PaddingValues(4.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = onColor),
        modifier = Modifier.weight(1f).height(68.dp).testTag(tag),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(painterResource(icon), null, modifier = Modifier.size(24.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Who gets there when, first to arrive first. */
@Composable
private fun ArrivalList(rows: List<ArrivalRow>, color: (String) -> Color, /** Someone still has stops before it. */ byWay: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = colors.surfaceContainer) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp).testTag("arrivals"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            for (r in rows) {
                val unsure = r.state is ArrivalRow.State.Unknown || r.state is ArrivalRow.State.Gone
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("arrival_${r.name}")) {
                    Avatar(r.name, color(r.uid), 36.dp, faded = unsure)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            when (val s = r.state) {
                                is ArrivalRow.State.OnTheWay -> "${EtaText.duration(s.seconds, s.rough)} · ${EtaText.distance(s.meters)}"
                                ArrivalRow.State.There -> "There now"
                                ArrivalRow.State.Working -> "Working it out…"
                                is ArrivalRow.State.Gone -> s.at?.let { "Left ${clock(it)}" } ?: "Skipped it"
                                is ArrivalRow.State.Unknown -> s.why
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    when (val s = r.state) {
                        is ArrivalRow.State.OnTheWay -> Text(clock(s), style = MaterialTheme.typography.titleMedium)
                        ArrivalRow.State.There -> Icon(painterResource(Ic.check), null, tint = LocalSignals.current.go, modifier = Modifier.size(24.dp))
                        else -> Unit
                    }
                }
            }
            val times = rows.mapNotNull { it.state as? ArrivalRow.State.OnTheWay }
            if (times.isNotEmpty()) TimesNote(times.any { it.rough }, byWay = byWay)
        }
    }
}

// --- a friend ---

/** A friend: how far and how they're doing, Call, and Navigate to where they are now. */
@Composable
internal fun ColumnScope.FriendCard(
    r: Rider, color: Color, me: Fix?, now: Long, route: Route, myVersion: String, number: FriendNumber?,
    onCall: () -> Unit, /** Choose their number from the contacts. */ onPickNumber: () -> Unit, onNavigate: () -> Unit,
    /** 112, medical details and the rest, also without an SOS: their phone may not have been able to send one. */
    onHelp: () -> Unit, onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val status = friendStatus(r, me, now, route)
    val located = r.lat != null && r.lng != null
    val age = now - r.ts
    val fresh = r.riding && r.ts > 0 && age <= Thresholds.STALE_MS
    val details = listOfNotNull(
        // The status only gives the distance while they're riding with a signal.
        Geo.describe(me, r.lat, r.lng)?.takeUnless { fresh },
        if (located && r.ts > 0 && !r.riding) "location from ${Geo.ago(age)} ago" else null, // riding: the status says it
        r.battery?.takeIf { fresh }?.let { "battery $it%" },
        r.fuelKm?.takeIf { fresh }?.let { "fuel for about $it km" },
        if (r.version == myVersion) null else r.version?.let { "Convoy $it" } ?: "an older Convoy",
    ).joinToString(" · ").replaceFirstChar { it.uppercase() }
    CardHeader(
        title = r.name, titleTag = "rider_card", about = status.text, more = details, onClose = onClose,
        aboutColor = if (status.alarming) colors.error else colors.onSurfaceVariant,
    ) { Avatar(r.name, color, 48.dp, faded = status.faded) }
    val note = when {
        !located -> "${r.name}'s location isn't known yet."
        // Google Maps gets a fixed point; it can't follow someone who's moving.
        fresh && r.speed >= MOVING_M_S -> "Navigate takes you to where ${r.name} is now. It won't follow them as they ride."
        else -> null
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = if (number != null) onCall else onPickNumber,
            shape = MaterialTheme.shapes.medium,
            contentPadding = PaddingValues(horizontal = 12.dp),
            colors = if (number != null) ButtonDefaults.buttonColors(LocalSignals.current.go, LocalSignals.current.onGo) else ButtonDefaults.filledTonalButtonColors(),
            modifier = Modifier.weight(1f).height(56.dp).testTag("rider_call"),
        ) {
            Icon(painterResource(if (number != null) Ic.call else Ic.add), null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(if (number != null) "Call" else "Add number", style = MaterialTheme.typography.titleMedium, maxLines = 1)
        }
        NavigateButton("rider_navigate", Modifier.weight(1f), enabled = located, onClick = onNavigate)
    }
    // Picked by hand, so it can be the wrong one.
    number?.pickedAs?.let {
        TextButton(onClick = onPickNumber, modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp).testTag("rider_number")) {
            Text("Calls $it from your contacts. Change", textAlign = TextAlign.Center)
        }
    }
    TextButton(
        onClick = onHelp, colors = ButtonDefaults.textButtonColors(contentColor = colors.error),
        modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp).testTag("rider_help"),
    ) { Text("Emergency: 112 and medical details") }
    note?.let {
        Text(
            it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        )
    }
}

/** Faster than walking pace: about 7 km/h. */
private const val MOVING_M_S = 2.0
