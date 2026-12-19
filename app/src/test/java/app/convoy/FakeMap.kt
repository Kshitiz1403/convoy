package app.convoy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Stands in for the map, which needs a real device: made-up roads in the app's map colours, with the real marks and
 * trails where they belong. It goes where it's told, like the real one. Marks are tagged "mark_<name>".
 */
internal val FakeMap: MapSlot = { handle, riders, places, trails, padding, _, onTap ->
    val ink = ink()
    val alarm = LocalMapAlarm.current
    val dark = LocalDarkTheme.current
    BoxWithConstraints(Modifier.fillMaxSize().background(ink.land)) {
        val top = padding.calculateTopPadding().value
        val bottom = padding.calculateBottomPadding().value
        val w = maxWidth.value.toDouble()
        val h = maxHeight.value.toDouble()
        var view by remember { mutableStateOf<MapStart?>(null) }
        DisposableEffect(Unit) {
            handle.attach("fake", { _, _, _ -> }, { }, { null }, { view = it })
            onDispose { handle.detach("fake") }
        }
        val all = (riders + places).filter { !it.isPlace }.map { TrailPoint(it.lat, it.lng, 0) }.ifEmpty { listOf(TrailPoint(18.5, 73.8, 0)) }
        val at = view ?: handle.start ?: MapStart.around(all, w - 160, h - top - bottom - 120)!!
        val dpPerLng = 256 * 2.0.pow(at.zoom) / 360
        val dpPerLat = dpPerLng / cos(at.lat * PI / 180)
        fun x(lng: Double) = (w / 2 + (lng - at.lng) * dpPerLng).toFloat()
        fun y(lat: Double) = (top + (h - top - bottom) / 2 - (lat - at.lat) * dpPerLat).toFloat()
        val (main, lane) = if (alarm) Color(0xFFF1B9B6) to Color(0xFFDD514A) else if (dark) Color(0xFF5C5C5C) to Color(0xFF3A3A3A) else Color(0xFF949494) to Color(0xFFBFBFBF)

        Canvas(Modifier.fillMaxSize()) {
            fun line(points: List<Offset>, color: Color, width: Float) {
                if (points.size < 2) return
                val path = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
                drawPath(path, color, style = Stroke(width.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            fun on(lat: Double, lng: Double) = Offset(x(lng).dp.toPx(), y(lat).dp.toPx())
            for (k in -9..9) {
                val big = k % 4 == 0
                val bend = { t: Double -> 0.0022 * sin(t * 700 + k * 1.7) + 0.004 * sin(t * 190 + k) }
                line((-60..60).map { i -> (i * 0.001).let { on(18.5 + k * 0.0062 + bend(it), 73.8 + it) } }, if (big) main else lane, if (big) 2.6f else 1.3f)
                line((-60..60).map { i -> (i * 0.001).let { on(18.5 + it, 73.8 + k * 0.0071 + bend(it + 0.3)) } }, if (big) main else lane, if (big) 2.6f else 1.3f)
            }
            for (t in trails) for (s in t.segments) {
                line(s.map { on(it.lat, it.lng) }, Color(android.graphics.Color.parseColor(t.color)).copy(alpha = t.opacity.toFloat()), t.widthDp)
            }
        }
        val density = LocalDensity.current
        for (p in places + riders.sortedBy { it.isMe }) {
            val shape = markShape(p)
            Box(
                Modifier.layout { m, _ ->
                    val mark = m.measure(Constraints())
                    layout(0, 0) {
                        with(density) { mark.place((x(p.lng).dp.toPx() - shape.anchor.x * mark.width).roundToInt(), (y(p.lat).dp.toPx() - mark.height / 2f).roundToInt()) }
                    }
                }.clickable { onTap(p.id) }.clearAndSetSemantics {
                    testTag = "mark_${p.label.ifEmpty { p.id }}"
                    onClick { onTap(p.id); true }
                },
            ) { MapMark(p, shape, ink) }
        }
    }
}
