package app.convoy

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * The riding screen: the map, when I'm there, Talk, More and Halt. Everything else is one step away, under More. A friend's
 * halt turns all of it red. Drawn in the colours of [ink]; sizes are the design's, smaller on a small phone.
 */

/** The one big thing on the screen: how long until the next place, or how far if that's not known. */
internal data class Headline(
    val big: String, val unit: String? = null,
    /** Where that is. */
    val place: String? = null,
    /** Go leads here; null with nowhere to go yet. */
    val go: RoutePlace? = null,
) {
    companion object {
        fun of(next: PlaceLine?, at: PlaceLine?, me: Fix?): Headline {
            if (next == null) return if (at != null) Headline("Here", place = at.place.shortLabel) else Headline("Where to?")
            val label = next.place.shortLabel
            fun of(big: String, unit: String?) = Headline(big, unit, label, next.place)
            return when (val a = next.arrival) {
                is ArrivalRow.State.OnTheWay -> time(a.seconds, a.rough).let { (big, unit) -> of(big, unit) }
                ArrivalRow.State.There -> of("Here", null)
                // Still being worked out, no signal, or turned off: how far it is always works.
                else -> me?.let { next.place.distanceTo(it.lat, it.lng) }?.let { far(it) }?.let { (big, unit) -> of(big, unit) } ?: of("Next", null)
            }
        }

        /** "12" "min", "1:20" "h"; a rough one to the nearest 5 minutes, as "~25". The same rounding as [EtaText.duration]. */
        fun time(seconds: Long, rough: Boolean): Pair<String, String> {
            val min = if (rough) ((seconds / 300.0).roundToInt() * 5).coerceAtLeast(5) else ceil(seconds / 60.0).toInt().coerceAtLeast(1)
            val about = if (rough) "~" else ""
            return if (min < 60) "$about$min" to "min" else "$about${min / 60}:${"%02d".format(min % 60)}" to "h"
        }

        fun far(m: Double): Pair<String, String> = EtaText.distance(m).split(' ').let { it[0] to it.getOrElse(1) { "" } }
    }
}

/** A friend's halt, or their SOS, filling the screen. */
internal data class Alarm(
    val halt: Halt, val away: String?,
    /** Other friends who called one meanwhile. */
    val others: List<String> = emptyList(),
)

/** How far the panel's fade reaches up over the map. */
internal val FADE_OVER_MAP = 44.dp

/** The way back on a map: what it says to a screen reader, its test tag, and what it does. */
internal class Locate(val label: String, val tag: String, val go: () -> Unit)

/**
 * The usual crosshair, bottom right of the map, and only once there's somewhere to go back to: everyone in view, or
 * me, with north up. The same before, during and after a ride; no words.
 */
@Composable
internal fun LocateButton(locate: Locate, modifier: Modifier = Modifier) {
    val ink = ink()
    Surface(onClick = locate.go, shape = CircleShape, color = ink.tint, contentColor = ink.ink, shadowElevation = 2.dp, modifier = modifier.testTag(locate.tag)) {
        Icon(painterResource(R.drawable.ic_locate), locate.label, Modifier.padding(13.dp).size(24.dp))
    }
}

/** What the riding screen can do. Null: not possible now, so not there. */
internal class InkActions(
    val halt: (Reason) -> Unit, val call: (RoadCall) -> Unit,
    val go: (RoutePlace) -> Unit, val search: () -> Unit, val route: () -> Unit, val share: () -> Unit,
    val settings: () -> Unit, val end: () -> Unit,
    val phone: (() -> Unit)?, val fuel: (() -> Unit)?, val locate: Locate?,
    val talk: (@Composable (Modifier) -> Unit)?,
    val dismiss: () -> Unit, val navigate: (() -> Unit)?, val callThem: (() -> Unit)?, val help: (() -> Unit)?,
)

/** Between Start ride and Halt, which are in the same spot: a double tap shouldn't stop everybody. */
internal const val HALT_WAITS_MS = 1_500L

/**
 * @param before there's no ride yet: what's shown instead of Talk and Halt. Null and not [riding]: only a friend's SOS, with
 * nothing of a ride to show around it
 * @param above a line over the number: no signal, or who we're waiting for
 * @param rest how much there is to see of everything but Halt: nothing while a card is there
 * @param onHeight how much of the map's bottom this covers, and [onTop] a friend's halt of its top
 */
@Composable
internal fun InkRide(
    riding: Boolean, before: Before?, headline: Headline, above: String?, alarm: Alarm?, followed: Boolean, fuelLeft: String?, haltReady: Boolean,
    open: Boolean, onOpen: (Boolean) -> Unit, actions: InkActions, onHeight: (Int) -> Unit, onTop: (Int) -> Unit, modifier: Modifier = Modifier, rest: () -> Float = { 1f }, credit: (@Composable () -> Unit)? = null,
) {
    val ink = ink()
    val whole = riding || before != null
    val fades = Modifier.graphicsLayer { alpha = rest() }
    BackHandler(enabled = open) { onOpen(false) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val sizes = remember(maxWidth, maxHeight) { InkSizes.of(maxWidth, maxHeight) }
        CompositionLocalProvider(LocalInkSizes provides sizes) {
            if (alarm != null && !open) AlarmHeadline(alarm, sizes, ink, actions.dismiss, fades.onSizeChanged { onTop(it.height) })

            if (open || before != null) Row(
                Modifier.align(Alignment.TopCenter).then(fades).fillMaxWidth().background(Brush.verticalGradient(0f to ink.land, 0.7f to ink.land.copy(alpha = 0.9f), 1f to ink.land.copy(alpha = 0f)))
                    .statusBarsPadding().padding(horizontal = 8.dp).padding(bottom = 16.dp),
            ) {
                @Composable fun Small(label: String, tag: String, then: () -> Unit) = InkWord(label, tag, ink.ink, InkText.small, Modifier.padding(horizontal = 16.dp)) { onOpen(false); then() }
                FlowRow(Modifier.weight(1f)) {
                    if (before != null) {
                        Small("Past rides", "past_rides", before.pastRides)
                        Small(if (followed) "Sharing" else "Share", "group_code", actions.share)
                    } else {
                        Small("Route", "route", actions.route)
                        Small("Share", "share_ride", actions.share)
                        if (fuelLeft != null) Small(fuelLeft, "fuel") { actions.fuel?.invoke() }
                    }
                }
                Small("Settings", "settings", actions.settings)
            }

            Column(Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth()) {
                if (!open) Row(fades.fillMaxWidth().padding(horizontal = 12.dp).offset(y = 20.dp), verticalAlignment = Alignment.Bottom) {
                    credit?.invoke()
                    Spacer(Modifier.weight(1f))
                    actions.locate?.let { LocateButton(it) }
                }
                val fade = FADE_OVER_MAP + 12.dp
                val density = LocalDensity.current
                // Up to where the panel's words start: the fade above them still shows the map.
                val below = WindowInsets.navigationBars.getBottom(density) + with(density) { sizes.below.roundToPx() }
                Column(
                    Modifier.fillMaxWidth().drawBehind {
                        val h = fade.toPx()
                        drawRect(Brush.verticalGradient(listOf(ink.land.copy(alpha = 0f), ink.land), startY = 0f, endY = h), size = Size(size.width, h), alpha = rest())
                        drawRect(ink.land, topLeft = Offset(0f, h - 1), size = Size(size.width, size.height - h + 1), alpha = rest())
                    }.padding(top = FADE_OVER_MAP).navigationBarsPadding().padding(horizontal = sizes.side).padding(bottom = sizes.below),
                ) {
                    AnimatedVisibility(open && riding, fades, enter = fadeIn(tween(160)) + expandVertically(tween(200)), exit = fadeOut(tween(100)) + shrinkVertically(tween(160))) {
                        More(sizes, ink, followed, alarm, actions, onPick = { onOpen(false) })
                    }
                    // The map is told about this part only: what's under More covers it for a moment, and shouldn't move it.
                    Column(Modifier.testTag("ride_panel").onSizeChanged { if (!open) onHeight(it.height + below) }) {
                        if (alarm != null && !open) actions.help?.let {
                            InkPill("112 and medical details", "halt_help", sizes.round, ink.ink, ink.land, fades.fillMaxWidth(), it)
                            Spacer(Modifier.height(10.dp))
                        }
                        Row(fades.fillMaxWidth().pulls(open, enabled = riding, onOpen), verticalAlignment = Alignment.Bottom) {
                            Box(Modifier.weight(1f)) {
                                when {
                                    alarm != null && !open -> actions.navigate?.let {
                                        InkPill("Navigate", "halt_navigate", sizes.round, ink.tint, ink.ink, Modifier.fillMaxWidth().padding(end = if (riding) 10.dp else 0.dp), it)
                                    }
                                    open && !sizes.numberStays -> Unit // a small phone needs the room
                                    else -> Arrival(headline, above, before, sizes, ink, actions)
                                }
                            }
                            if (riding) {
                                actions.talk?.let { it(Modifier.size(sizes.round)); Spacer(Modifier.width(10.dp)) }
                                InkCircle(if (open) "Close" else "More", "more") { onOpen(!open) }
                            }
                            if (before != null) {
                                // With nobody here yet, getting them here comes first.
                                actions.phone?.let { InkCircle("Call", "speed_dial", it) } ?: InkCircle("Share", "invite", actions.share)
                                if (before.hasRoute) { Spacer(Modifier.width(10.dp)); InkCircle("Route", "route", actions.route) }
                            }
                        }
                        if (whole) Spacer(Modifier.height(sizes.aboveHalt))
                        // Always there, and always here: a card ends above it. The rest of the panel goes, so it brings what's around it.
                        if (riding) Box(
                            Modifier.drawBehind {
                                val side = sizes.side.toPx()
                                drawRect(ink.land, topLeft = Offset(-side, -2.dp.toPx()), size = Size(size.width + 2 * side, size.height + 200.dp.toPx()))
                            },
                        ) { InkBar("Halt", "halt", Bar.HALT, height = HALT_HEIGHT, large = true) { if (haltReady) { onOpen(false); actions.halt(Reason.HALT) } } }
                        else before?.let { InkBar("Start ride", "start_ride", Bar.MAIN, fades.fillMaxWidth(), height = HALT_HEIGHT, large = true, onClick = it.start) }
                    }
                }
            }
        }
    }
}

/**
 * When I'm there, and where. Tapping it starts directions, or looks for a place if there's nowhere to go yet. Before a ride
 * it opens the place's card, with directions and everything else there is to do about it.
 */
@Composable
private fun Arrival(h: Headline, above: String?, before: Before?, sizes: InkSizes, ink: Ink, actions: InkActions) {
    val go = h.go
    val tap = when {
        go != null -> before?.let { { it.open(go) } } ?: { actions.go(go) }
        h.place == null -> actions.search
        else -> null
    }
    val does = if (go == null) "Search" else if (before != null) "Details" else "Directions"
    Column(
        (if (tap == null) Modifier else Modifier.clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = does, onClick = tap))
            .fillMaxWidth().padding(end = 8.dp).testTag("arrival"),
    ) {
        above?.let { Text(it, style = InkText.plain, color = ink.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 14.dp).testTag("above")) }
        BigText(h.big, h.unit, if (h.unit == null) sizes.ask else sizes.numberFor(h.big), sizes.unit, ink.ink)
        val under = Modifier.padding(top = sizes.underNumber - 2.dp).testTag("under")
        when {
            h.place == null -> Text(
                if (before == null) "Tap to search" else if (before.alone) "No friends here yet" else "Search, or hold the map",
                style = InkText.plain, color = ink.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = under,
            )
            // Before a ride the time there is worth as much as how long it takes.
            before != null -> Text(startingWith(h.place, ink.ink, before.arrival?.let { ", $it" }.orEmpty()), style = InkText.plain, color = ink.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = under)
            else -> Text(h.place, style = InkText.plain, color = ink.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = under)
        }
    }
}

/** What friends should know, why to stop, and the rest: large plain words. */
@Composable
private fun More(sizes: InkSizes, ink: Ink, followed: Boolean, alarm: Alarm?, actions: InkActions, onPick: () -> Unit) {
    val words = InkText.word.copy(fontSize = sizes.word, lineHeight = sizes.word * 1.15f)
    @Composable fun One(label: String, tag: String, color: Color = ink.ink, modifier: Modifier = Modifier, then: () -> Unit) =
        InkWord(label, tag, color, words, modifier.heightIn(min = sizes.row)) { onPick(); then() }
    Column(Modifier.testTag("more_open").padding(bottom = if (sizes.numberStays) 14.dp else 4.dp)) {
        if (followed) Text("Family can follow this ride", style = InkText.plain, color = ink.muted, modifier = Modifier.padding(bottom = 16.dp).testTag("followed"))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Tell them", style = InkText.plain, color = ink.muted, modifier = Modifier.padding(bottom = 6.dp))
                for (c in RoadCall.entries) One(c.label, "call_${c.name}", modifier = Modifier.fillMaxWidth()) { actions.call(c) }
            }
            Column(Modifier.weight(1f)) {
                Text("Halt for", style = InkText.plain, color = ink.muted, modifier = Modifier.padding(bottom = 6.dp))
                for (r in listOf(Reason.FUEL, Reason.BREAK, Reason.ISSUE)) One(r.label, "reason_${r.name}", ink.word, Modifier.fillMaxWidth()) { actions.halt(r) }
            }
        }
        // Apart from the rest: an SOS sets off everyone's siren.
        Spacer(Modifier.height(sizes.aboveLast))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            One("SOS", "reason_SOS") { actions.halt(Reason.SOS) }
            // Someone has just called a halt: that's who to call.
            if (alarm != null && actions.callThem != null) One("Call ${alarm.halt.name}", "halt_call") { actions.callThem.invoke() }
            else actions.phone?.let { One("Call", "speed_dial") { it() } }
            One("End ride", "end_ride") { actions.end() }
        }
    }
}

@Composable
private fun AlarmHeadline(alarm: Alarm, sizes: InkSizes, ink: Ink, onDismiss: () -> Unit, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().background(Brush.verticalGradient(0f to ink.land, 0.72f to ink.land, 1f to ink.land.copy(alpha = 0f)))
            .statusBarsPadding().padding(start = sizes.side, end = 10.dp, top = 12.dp, bottom = 72.dp).testTag("halt_card"),
    ) {
        Column(Modifier.weight(1f).padding(top = 8.dp)) {
            InkHeading(alarm.halt.headline(), "halt_headline")
            alarm.away?.let { Text(it, style = InkText.plain, color = ink.ink, modifier = Modifier.padding(top = 18.dp)) }
            if (alarm.others.isNotEmpty()) Text("${StopText.names(alarm.others)} called one too", style = InkText.plain, color = ink.ink, modifier = Modifier.testTag("halt_others"))
        }
        // Larger than it looks, for a glove.
        Box(Modifier.size(72.dp).clip(CircleShape).clickable(onClick = onDismiss).testTag("halt_ok"), contentAlignment = Alignment.Center) {
            Icon(painterResource(Ic.close), "Dismiss", tint = ink.ink, modifier = Modifier.size(32.dp))
        }
    }
}

/** Pulling up opens More, down closes it. Not on Halt: a press that slips a little is still a press. */
@Composable
private fun Modifier.pulls(open: Boolean, enabled: Boolean, onOpen: (Boolean) -> Unit): Modifier {
    val now by rememberUpdatedState(open)
    val change by rememberUpdatedState(onOpen)
    if (!enabled) return this
    return pointerInput(Unit) {
        val enough = 24.dp.toPx()
        var pulled = 0f
        var done = false
        detectVerticalDragGestures(onDragStart = { pulled = 0f; done = false }) { finger, by ->
            finger.consume()
            pulled += by
            if (!done && kotlin.math.abs(pulled) > enough) {
                done = true
                if (now != pulled < 0) change(pulled < 0)
            }
        }
    }
}
