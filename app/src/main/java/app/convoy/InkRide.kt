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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.times
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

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
            if (next == null) return if (at != null) Headline("Here", place = at.place.label) else Headline("Where to?")
            val label = next.place.label
            fun of(big: String, unit: String?) = Headline(big, unit, label, next.place)
            return when (val a = next.arrival) {
                is ArrivalRow.State.OnTheWay -> of(a.seconds, a.rough).let { (big, unit) -> of(big, unit) }
                ArrivalRow.State.There -> of("Here", null)
                // Still being worked out, no signal, or turned off: how far it is always works.
                else -> me?.let { next.place.distanceTo(it.lat, it.lng) }?.let { far(it) }?.let { (big, unit) -> of(big, unit) } ?: of("Next", null)
            }
        }

        /** "12" "min", "1:20" "h"; a rough one to the nearest 5 minutes, as "~25". The same rounding as [EtaText.duration]. */
        private fun of(seconds: Long, rough: Boolean): Pair<String, String> {
            val min = if (rough) ((seconds / 300.0).roundToInt() * 5).coerceAtLeast(5) else ceil(seconds / 60.0).toInt().coerceAtLeast(1)
            val about = if (rough) "~" else ""
            return if (min < 60) "$about$min" to "min" else "$about${min / 60}:${"%02d".format(min % 60)}" to "h"
        }

        private fun far(m: Double): Pair<String, String> = EtaText.distance(m).split(' ').let { it[0] to it.getOrElse(1) { "" } }
    }
}

/** A friend's halt, or their SOS, filling the screen. */
internal data class Alarm(
    val halt: Halt, val away: String?,
    /** Other friends who called one meanwhile. */
    val others: List<String> = emptyList(),
)

/** What the riding screen can do. Null: not possible now, so not there. */
internal class InkActions(
    val halt: (Reason) -> Unit, val call: (RoadCall) -> Unit,
    val go: (RoutePlace) -> Unit, val search: () -> Unit, val route: () -> Unit, val share: () -> Unit,
    val settings: () -> Unit, val end: () -> Unit,
    val phone: (() -> Unit)?, val fuel: (() -> Unit)?, val everyone: (() -> Unit)?,
    val talk: (@Composable (Modifier) -> Unit)?,
    val dismiss: () -> Unit, val navigate: (() -> Unit)?, val callThem: (() -> Unit)?, val help: (() -> Unit)?,
)

private class InkSizes(small: Boolean) {
    val side = 24.dp
    val round = if (small) 64.dp else 72.dp
    val number = if (small) 84.dp else 112.dp
    val unit = if (small) 24.dp else 28.dp
    val ask = if (small) 44.dp else 60.dp
    val underNumber = if (small) 14.dp else 20.dp
    val aboveHalt = if (small) 16.dp else 26.dp
    val below = if (small) 12.dp else 16.dp
    val headline = if (small) 44.dp else 60.dp
    val word = if (small) 26.sp else 30.sp
    val row = if (small) 56.dp else 58.dp
    val aboveLast = if (small) 10.dp else 26.dp
    val numberStays = !small
}

internal val HALT_HEIGHT = 76.dp
private val CORNER = RoundedCornerShape(22.dp)
private val WORDS = TextStyle(fontFamily = Geist, fontWeight = FontWeight(550), fontSize = 20.sp, lineHeight = 24.sp, letterSpacing = (-0.02).em)
private val BIG_WORD = TextStyle(fontFamily = Geist, fontWeight = FontWeight(500), letterSpacing = (-0.04).em)
private val PLAIN = TextStyle(fontFamily = Geist, fontWeight = FontWeight(450), fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.01).em)
private val SMALL = PLAIN.copy(fontWeight = FontWeight(550), letterSpacing = (-0.02).em)

/** Between Start ride and Halt, which are in the same spot: a double tap shouldn't stop everybody. */
internal const val HALT_WAITS_MS = 1_500L

/**
 * @param riding false: only a friend's SOS, with nothing of a ride to show around it
 * @param above a line over the number: no signal, or who we're waiting for
 * @param onHeight how much of the map's bottom this covers, and [onTop] a friend's halt of its top
 */
@Composable
internal fun InkRide(
    riding: Boolean, headline: Headline, above: String?, alarm: Alarm?, followed: Boolean, fuelLeft: String?, haltReady: Boolean,
    open: Boolean, onOpen: (Boolean) -> Unit, actions: InkActions, onHeight: (Int) -> Unit, onTop: (Int) -> Unit, modifier: Modifier = Modifier, credit: (@Composable () -> Unit)? = null,
) {
    val ink = ink()
    BackHandler(enabled = open) { onOpen(false) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val sizes = remember(maxWidth, maxHeight) { InkSizes(small = maxHeight < 740.dp || maxWidth < 380.dp) }
        // A faint edge under the status bar, so the clock can be read over the map.
        if (alarm == null) Box(Modifier.fillMaxWidth().height(64.dp).background(Brush.verticalGradient(listOf(ink.land.copy(alpha = 0.85f), ink.land.copy(alpha = 0f)))))
        else if (!open) AlarmHeadline(alarm, sizes, ink, actions.dismiss, Modifier.onSizeChanged { onTop(it.height) })

        if (open) Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Brush.verticalGradient(0f to ink.land, 0.7f to ink.land.copy(alpha = 0.9f), 1f to ink.land.copy(alpha = 0f)))
                .statusBarsPadding().padding(horizontal = 8.dp).padding(bottom = 16.dp),
        ) {
            @Composable fun Small(label: String, tag: String, then: () -> Unit) = Word(label, tag, ink.ink, SMALL, Modifier.padding(horizontal = 16.dp)) { onOpen(false); then() }
            FlowRow(Modifier.weight(1f)) {
                Small("Route", "route", actions.route)
                Small("Share", "share_ride", actions.share)
                if (fuelLeft != null) Small(fuelLeft, "fuel") { actions.fuel?.invoke() }
            }
            Small("Settings", "settings", actions.settings)
        }

        Column(Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth()) {
            if (!open) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).offset(y = 20.dp), verticalAlignment = Alignment.Bottom) {
                credit?.invoke()
                Spacer(Modifier.weight(1f))
                actions.everyone?.let { back ->
                    Surface(onClick = back, shape = CircleShape, color = ink.tint, contentColor = ink.ink, shadowElevation = 2.dp, modifier = Modifier.testTag("everyone")) {
                        Text("Everyone", style = SMALL, modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = 18.dp, vertical = 13.dp))
                    }
                }
            }
            val fade = 56.dp
            val density = LocalDensity.current
            val below = WindowInsets.navigationBars.getBottom(density) + with(density) { (sizes.below + fade - 12.dp).roundToPx() }
            Column(
                Modifier.fillMaxWidth().drawBehind {
                    val h = fade.toPx()
                    drawRect(Brush.verticalGradient(listOf(ink.land.copy(alpha = 0f), ink.land), startY = 0f, endY = h), size = Size(size.width, h))
                    drawRect(ink.land, topLeft = Offset(0f, h - 1), size = Size(size.width, size.height - h + 1))
                }.padding(top = fade - 12.dp).navigationBarsPadding().padding(horizontal = sizes.side).padding(bottom = sizes.below),
            ) {
                AnimatedVisibility(open && riding, enter = fadeIn(tween(160)) + expandVertically(tween(200)), exit = fadeOut(tween(100)) + shrinkVertically(tween(160))) {
                    More(sizes, ink, followed, alarm, actions, onPick = { onOpen(false) })
                }
                // The map is told about this part only: what's under More covers it for a moment, and shouldn't move it.
                Column(Modifier.onSizeChanged { if (!open) onHeight(it.height + below) }) {
                    if (alarm != null && !open) actions.help?.let {
                        Choice("112 and medical details", "halt_help", sizes.round, ink.ink, ink.land, Modifier.fillMaxWidth(), it)
                        Spacer(Modifier.height(10.dp))
                    }
                    Row(Modifier.fillMaxWidth().pulls(open, enabled = riding, onOpen), verticalAlignment = Alignment.Bottom) {
                        Box(Modifier.weight(1f)) {
                            when {
                                alarm != null && !open -> actions.navigate?.let {
                                    Choice("Navigate", "halt_navigate", sizes.round, ink.tint, ink.ink, Modifier.fillMaxWidth().padding(end = if (riding) 10.dp else 0.dp), it)
                                }
                                open && !sizes.numberStays -> Unit // a small phone needs the room
                                else -> Arrival(headline, above, sizes, ink, actions)
                            }
                        }
                        if (riding) {
                            actions.talk?.let { it(Modifier.size(sizes.round)); Spacer(Modifier.width(10.dp)) }
                            Surface(
                                onClick = { onOpen(!open) }, shape = CircleShape, color = ink.tint, contentColor = ink.ink, modifier = Modifier.size(sizes.round).testTag("more"),
                            ) { Centred { Text(if (open) "Close" else "More", style = inACircle(), maxLines = 1) } }
                        }
                    }
                    if (riding) {
                        Spacer(Modifier.height(sizes.aboveHalt))
                        Surface(
                            onClick = { if (haltReady) { onOpen(false); actions.halt(Reason.HALT) } }, shape = CORNER, color = ink.halt, contentColor = ink.onHalt,
                            modifier = Modifier.fillMaxWidth().height(HALT_HEIGHT).testTag("halt"),
                        ) { Centred { Text("Halt", style = WORDS.copy(fontSize = 28.sp, lineHeight = 32.sp, fontWeight = FontWeight(600), letterSpacing = (-0.03).em)) } }
                    }
                }
            }
        }
    }
}

/** When I'm there, and where. Tapping it starts directions, or looks for a place if there's nowhere to go yet. */
@Composable
private fun Arrival(h: Headline, above: String?, sizes: InkSizes, ink: Ink, actions: InkActions) {
    val go = h.go
    val tap = if (go != null) ({ actions.go(go) }) else if (h.place == null) actions.search else null
    Column(
        (if (tap == null) Modifier else Modifier.clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = if (go != null) "Directions" else "Search", onClick = tap))
            .fillMaxWidth().padding(end = 8.dp).testTag("arrival"),
    ) {
        above?.let { Text(it, style = PLAIN, color = ink.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 14.dp).testTag("above")) }
        BigText(h.big, h.unit, if (h.unit == null) sizes.ask else sizes.number, sizes.unit, ink.ink)
        Text(h.place ?: "Tap to search", style = PLAIN, color = ink.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = sizes.underNumber - 2.dp))
    }
}

/** How high Geist's figures and capitals are, as a share of its size. */
private const val CAP = 0.72f

/** A number as large as the design has it, or as large as fits. It's big enough not to grow with the phone's text size. */
@Composable
internal fun BigText(big: String, unit: String?, size: Dp, unitSize: Dp, color: Color, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        fun bigStyle(s: Dp) = with(density) {
            TextStyle(
                fontFamily = Geist, fontWeight = FontWeight(if (unit == null) 500 else 450), fontSize = s.toSp(), letterSpacing = (-0.06).em,
            )
        }
        fun unitStyle(s: Dp) = with(density) { TextStyle(fontFamily = Geist, fontWeight = FontWeight(500), fontSize = s.toSp(), letterSpacing = (-0.02).em) }
        val fits = remember(big, unit, size, constraints.maxWidth, density) {
            val wide = measurer.measure(big, bigStyle(size), maxLines = 1, softWrap = false).size.width +
                (unit?.let { measurer.measure(it, unitStyle(unitSize), maxLines = 1).size.width + with(density) { 8.dp.toPx() } } ?: 0f)
            min(1f, constraints.maxWidth / wide * 0.98f)
        }
        // Exactly as high as the figures: the room a font keeps above and below them is a lot at this size.
        Row(
            Modifier.layout { row, room ->
                val placed = row.measure(room)
                val figures = (size * fits * CAP).roundToPx()
                layout(placed.width, figures) { placed.place(0, figures - placed[FirstBaseline]) }
            },
        ) {
            Text(big, style = bigStyle(size * fits), color = color, maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline().testTag("big"))
            unit?.let {
                Spacer(Modifier.width(2.dp))
                Text(it, style = unitStyle(unitSize * fits.coerceAtLeast(0.8f)), color = color, maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline())
            }
        }
    }
}

/** What friends should know, why to stop, and the rest: large plain words. */
@Composable
private fun More(sizes: InkSizes, ink: Ink, followed: Boolean, alarm: Alarm?, actions: InkActions, onPick: () -> Unit) {
    val words = BIG_WORD.copy(fontSize = sizes.word, lineHeight = sizes.word * 1.15f)
    @Composable fun One(label: String, tag: String, color: Color = ink.ink, modifier: Modifier = Modifier, then: () -> Unit) =
        Word(label, tag, color, words, modifier.heightIn(min = sizes.row)) { onPick(); then() }
    Column(Modifier.testTag("more_open").padding(bottom = if (sizes.numberStays) 14.dp else 4.dp)) {
        if (followed) Text("Family can follow this ride", style = PLAIN, color = ink.muted, modifier = Modifier.padding(bottom = 16.dp).testTag("followed"))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Tell them", style = PLAIN, color = ink.muted, modifier = Modifier.padding(bottom = 6.dp))
                for (c in RoadCall.entries) One(c.label, "call_${c.name}", modifier = Modifier.fillMaxWidth()) { actions.call(c) }
            }
            Column(Modifier.weight(1f)) {
                Text("Halt for", style = PLAIN, color = ink.muted, modifier = Modifier.padding(bottom = 6.dp))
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

/** As large as the phone's text size makes it, as long as the word still fits in the circle. */
@Composable
internal fun inACircle(): TextStyle = with(LocalDensity.current) { SMALL.copy(letterSpacing = (-0.02).em, fontSize = minOf(17.sp.toDp(), 19.dp).toSp()) }

/** A button that's only a word. */
@Composable
private fun Word(label: String, tag: String, color: Color, style: TextStyle, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(Modifier.clip(CORNER).clickable(onClick = onClick).heightIn(min = 56.dp).then(modifier).testTag(tag), contentAlignment = Alignment.CenterStart) {
        Text(label, style = style, color = color, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun Choice(label: String, tag: String, height: Dp, color: Color, onColor: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = color, contentColor = onColor, modifier = modifier.height(height).testTag(tag)) {
        Centred { Text(label, style = WORDS, maxLines = 1) }
    }
}

@Composable
private fun Centred(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }

@Composable
private fun AlarmHeadline(alarm: Alarm, sizes: InkSizes, ink: Ink, onDismiss: () -> Unit, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().background(Brush.verticalGradient(0f to ink.land, 0.72f to ink.land, 1f to ink.land.copy(alpha = 0f)))
            .statusBarsPadding().padding(start = sizes.side, end = 10.dp, top = 12.dp, bottom = 72.dp).testTag("halt_card"),
    ) {
        Column(Modifier.weight(1f).padding(top = 8.dp)) {
            val largest = with(LocalDensity.current) { sizes.headline.toSp() }
            BasicText(
                alarm.halt.headline(),
                style = TextStyle(fontFamily = Geist, fontWeight = FontWeight(500), letterSpacing = (-0.055).em, lineHeight = 0.98.em, color = ink.ink),
                maxLines = 3, overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(minFontSize = 30.sp, maxFontSize = if (largest > 30.sp) largest else 31.sp, stepSize = 2.sp),
                modifier = Modifier.heightIn(max = sizes.headline * 2.4f).testTag("halt_headline"),
            )
            alarm.away?.let { Text(it, style = PLAIN, color = ink.ink, modifier = Modifier.padding(top = 18.dp)) }
            if (alarm.others.isNotEmpty()) Text("${StopText.names(alarm.others)} called one too", style = PLAIN, color = ink.ink, modifier = Modifier.testTag("halt_others"))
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
