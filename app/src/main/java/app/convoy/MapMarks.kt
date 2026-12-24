package app.convoy

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/*
 * What's drawn on the map: friends as black circles with their initial, and beside them who and how far; me as an arrow;
 * places as small rings, so they can't be taken for a friend. What the open card is about is larger.
 */

private val CIRCLE = 36.dp
private val PLACE = 16.dp
private val CHOSEN_PLACE = 26.dp
private val LARGE = 60.dp
private val RING = 3.dp
private val GLOW = 18.dp
private val GAP = 8.dp
private val LABEL_MAX = 190.dp

private val NAME = TextStyle(fontFamily = Geist, fontWeight = FontWeight(600), fontSize = 17.sp, lineHeight = 21.sp, letterSpacing = (-0.01).em)
private val NOTE = TextStyle(fontFamily = Geist, fontWeight = FontWeight(450), fontSize = 17.sp, lineHeight = 21.sp, letterSpacing = (-0.01).em)

/** How big a mark is, and where on it the place on the map is. Worked out beforehand: the label can be on either side. */
internal class MarkShape(val round: Dp, val label: Dp, val left: Boolean) {
    private val width = round + if (label > 0.dp) GAP + label else 0.dp
    private val centre = if (left && label > 0.dp) label + GAP + round / 2 else round / 2
    val anchor = Offset(centre / width, 0.5f)
}

@Composable
internal fun markShape(p: MapPoint): MarkShape {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(p.label, p.note, p.lowBattery, p.labelLeft, p.calling, p.chosen, p.isMe, p.dot, density) {
        val round = when {
            p.isMe -> 52.dp
            p.place && p.chosen -> CHOSEN_PLACE + 12.dp
            p.calling || p.chosen -> LARGE + GLOW * 2
            p.dot -> 20.dp
            // Larger to tap than to see.
            p.place -> 36.dp
            else -> CIRCLE + RING * 2
        }
        val label = if (!p.hasLabel) 0.dp else with(density) {
            (listOf(p.label to NAME) + p.notes.map { it to NOTE }).maxOf { (text, style) -> measurer.measure(text, style, maxLines = 1).size.width.toDp() }.coerceAtMost(LABEL_MAX) + 4.dp // room for the outline
        }
        MarkShape(round, label, p.labelLeft)
    }
}

@Composable
internal fun MapMark(p: MapPoint, shape: MarkShape, ink: Ink, headingStep: Int = headingStep(p)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (shape.left) MarkLabel(p, shape.label, ink)
        if (shape.left && shape.label > 0.dp) Spacer(Modifier.width(GAP))
        Box(Modifier.size(shape.round), contentAlignment = Alignment.Center) {
            when {
                p.isMe -> {
                    val turned = Modifier.rotate(headingStep * HEADING_STEP)
                    Icon(painterResource(R.drawable.ic_me), null, tint = ink.land, modifier = turned.size(50.dp))
                    Icon(painterResource(R.drawable.ic_me), null, tint = ink.ink, modifier = turned.size(40.dp))
                }
                p.dot -> Box(Modifier.size(20.dp).background(ink.land, CircleShape), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(14.dp).background(ink.halt, CircleShape))
                }
                p.place && p.chosen -> Box(
                    Modifier.size(CHOSEN_PLACE + 11.dp).background(ink.land, CircleShape).border(1.5.dp, ink.ink, CircleShape), contentAlignment = Alignment.Center,
                ) { Box(Modifier.size(CHOSEN_PLACE).background(ink.ink, CircleShape)) }
                p.place -> Box(Modifier.size(PLACE + RING * 2).background(ink.land, CircleShape), contentAlignment = Alignment.Center) {
                    val color = if (p.faded) ink.muted else ink.ink
                    Box(Modifier.size(PLACE).then(if (p.solid) Modifier.background(color, CircleShape) else Modifier.border(4.dp, color, CircleShape)))
                }
                p.calling || p.chosen -> {
                    Box(Modifier.size(shape.round).background(ink.ink.copy(alpha = if (p.calling) 0.2f else 0.1f), CircleShape))
                    Initial(p, LARGE, ink, 26.sp)
                }
                else -> Box(Modifier.size(CIRCLE + RING * 2).background(ink.land, CircleShape), contentAlignment = Alignment.Center) { Initial(p, CIRCLE, ink, 17.sp) }
            }
        }
        if (!shape.left && shape.label > 0.dp) Spacer(Modifier.width(GAP))
        if (!shape.left) MarkLabel(p, shape.label, ink)
    }
}

/** An outline only: not riding, or no signal. */
@Composable
private fun Initial(p: MapPoint, size: Dp, ink: Ink, text: androidx.compose.ui.unit.TextUnit) {
    val circle = if (p.faded) Modifier.background(ink.land, CircleShape).border(2.dp, ink.muted, CircleShape) else Modifier.background(ink.ink, CircleShape)
    Box(Modifier.size(size).then(circle), contentAlignment = Alignment.Center) {
        Text(p.label.take(1).uppercase(), style = NAME.copy(fontSize = text, lineHeight = text), color = if (p.faded) ink.muted else ink.land)
    }
}

@Composable
private fun MarkLabel(p: MapPoint, width: Dp, ink: Ink) {
    if (width <= 0.dp) return
    Column(Modifier.width(width), horizontalAlignment = if (p.labelLeft) Alignment.End else Alignment.Start) {
        Outlined(p.label, NAME, if (p.faded) ink.muted else ink.ink, ink.land)
        for (note in p.notes) Outlined(note, NOTE, ink.muted, ink.land)
    }
}

/** Text that stays readable over roads: the same letters, thicker and in the colour of the land, behind it. */
@Composable
internal fun Outlined(text: String, style: TextStyle, color: Color, land: Color) {
    val around = with(LocalDensity.current) { 5.dp.toPx() }
    Box {
        Text(text, style = style.copy(drawStyle = Stroke(width = around, join = StrokeJoin.Round)), color = land, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(text, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private const val HEADING_STEP = 15f

/** Turned in steps, not redrawn at every jitter of the compass. [mapTurned]: how far the map itself is turned, in degrees. */
internal fun headingStep(p: MapPoint, mapTurned: Float = 0f): Int = ((p.rotation - mapTurned) / HEADING_STEP).roundToInt()

/**
 * Labels point away from me, so they don't end up on top of each other, or on my way. Unless that's off the screen: then
 * they point inwards. [view] is what the map shows in [widthDp], if that's known; [room] what a label needs.
 */
internal fun labelLeft(me: Fix?, lng: Double, view: MapStart?, widthDp: Double, room: Double): Boolean {
    val away = me != null && lng < me.lng
    val middle = view ?: return away
    val fromMiddle = (lng - middle.lng) * 256 * 2.0.pow(middle.zoom) / 360
    return if (away) widthDp / 2 + fromMiddle >= room else widthDp / 2 - fromMiddle < room
}

/** Beside a friend on the map: the one thing worth knowing. Null with nothing to say. */
internal fun mapNote(r: Rider, me: Fix?, now: Long, route: Route): String? {
    if (!r.riding) return "Not riding"
    if (r.ts == 0L) return "No GPS yet"
    val age = now - r.ts
    if (age > Thresholds.STALE_MS) return "No signal" + minutes(age)
    val stillFor = r.stillSince?.let { now - it } ?: 0L
    if (stillFor > 60_000) return StopText.whereabouts(r, route) ?: "Stopped${minutes(stillFor)}"
    if (me == null || r.lat == null || r.lng == null) return null
    return Geo.shortDistance(Geo.distanceM(me.lat, me.lng, r.lat, r.lng))
}

/** " 4 min", " 1 h 20 min"; nothing under a minute, which would change every second. */
private fun minutes(ms: Long): String = max(0L, ms / 60_000).let { if (it == 0L) "" else if (it < 60) " $it min" else " ${it / 60} h ${it % 60} min" }
