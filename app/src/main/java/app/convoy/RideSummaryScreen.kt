package app.convoy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt

/** After a ride: what it came to, with Share (as an image) and Close. */
@Composable
fun RideSummaryScreen(summary: RideSummary, onShare: (ImageBitmap) -> Unit, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val card = rememberGraphicsLayer()
    BackHandler(onBack = onClose)

    Surface(Modifier.fillMaxSize().testTag("ride_summary"), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            PageHeader("Your ride", onBack = onClose)
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            ) {
                // The card is drawn into a layer as well as the screen, so Share sends exactly what you see.
                // A solid background behind the card, so the shared image has no see-through corners.
                Box(
                    Modifier.drawWithContent {
                        card.record { this@drawWithContent.drawContent() }
                        drawLayer(card)
                    },
                ) {
                    Box(Modifier.background(MaterialTheme.colorScheme.surface).padding(8.dp)) { SummaryCard(summary) }
                }
            }
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(
                    onClick = { scope.launch { onShare(card.toImageBitmap()) } },
                    modifier = Modifier.weight(1f).height(56.dp).testTag("share_ride"),
                ) {
                    Icon(painterResource(Ic.share), null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Share")
                }
            }
        }
    }
}

/** The shareable part: a self-contained card, on its own background so the image stands alone. */
@Composable
fun SummaryCard(summary: RideSummary) {
    val colors = MaterialTheme.colorScheme
    val signals = LocalSignals.current
    Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).background(colorResource(R.color.ic_launcher_background), CircleShape)) {
                    Icon(painterResource(R.drawable.ic_launcher_foreground), null, tint = Color.White, modifier = Modifier.fillMaxSize())
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Convoy ride", style = MaterialTheme.typography.titleMedium)
                    Text(RideText.when_(summary), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            Text(RideText.distance(summary.distanceM), fontSize = 44.sp, fontWeight = FontWeight.Black, modifier = Modifier.testTag("ride_distance"))
            Row(Modifier.fillMaxWidth()) {
                Stat("Riding", RideText.duration(summary.movingMs), Modifier.weight(1f))
                Stat("Stopped", RideText.duration(summary.stoppedMs), Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth()) {
                Stat("Top speed", RideText.speed(summary.topSpeedMs), Modifier.weight(1f))
                Stat("Average", RideText.speed(summary.averageSpeedMs), Modifier.weight(1f))
            }
            RouteShape(summary.route, colors.primary, signals.go, signals.halt)
            RideText.company(summary)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

/** The route's shape, fitted to the box: green start, red end. No map, so the image needs no tiles. */
@Composable
private fun RouteShape(route: List<TrailPoint>, line: Color, start: Color, end: Color) {
    if (route.size < 2) {
        Text("No route recorded", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Canvas(Modifier.fillMaxWidth().aspectRatio(1.4f).testTag("ride_route")) {
        // Flat projection: fine at the scale of a day's ride.
        val midLat = (route.minOf { it.lat } + route.maxOf { it.lat }) / 2
        val k = cos(midLat * PI / 180)
        val xs = route.map { it.lng * k }
        val ys = route.map { -it.lat }
        val (minX, maxX, minY, maxY) = listOf(xs.min(), xs.max(), ys.min(), ys.max())
        val inset = 12.dp.toPx()
        val scale = minOf((size.width - 2 * inset) / max(maxX - minX, 1e-9), (size.height - 2 * inset) / max(maxY - minY, 1e-9)).toFloat()
        val dx = (size.width - (maxX - minX).toFloat() * scale) / 2
        val dy = (size.height - (maxY - minY).toFloat() * scale) / 2
        fun at(i: Int) = Offset(dx + ((xs[i] - minX).toFloat() * scale), dy + ((ys[i] - minY).toFloat() * scale))
        val path = Path().apply {
            moveTo(at(0).x, at(0).y)
            for (i in 1 until route.size) lineTo(at(i).x, at(i).y)
        }
        drawPath(path, line, style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        // End under start: on a loop they meet, and both should still show.
        drawCircle(end, radius = 8.dp.toPx(), center = at(route.size - 1))
        drawCircle(Color.White, radius = 6.dp.toPx(), center = at(0))
        drawCircle(start, radius = 4.5f.dp.toPx(), center = at(0))
    }
}

/** How a summary reads. */
object RideText {
    fun distance(m: Double): String = when {
        m < 1_000 -> "${m.roundToInt()} m"
        m < 100_000 -> String.format(Locale.US, "%.1f km", m / 1000)
        else -> "${(m / 1000).roundToInt()} km"
    }

    fun duration(ms: Long): String {
        val min = (ms / 60_000).toInt()
        return when {
            ms < 60_000 -> "${ms / 1000} s"
            min < 60 -> "$min min"
            else -> "${min / 60} h ${min % 60} min"
        }
    }

    fun speed(ms: Double) = "${(ms * 3.6).roundToInt()} km/h"

    /** "Sun, 7 Dec · 7:05 AM – 11:17 AM" */
    fun when_(s: RideSummary): String {
        val day = SimpleDateFormat("EEE, d MMM", Locale.ENGLISH).format(Date(s.startedAt))
        val time = SimpleDateFormat("h:mm a", Locale.ENGLISH)
        return "$day · ${time.format(Date(s.startedAt))} – ${time.format(Date(s.endedAt))}"
    }

    /** "With Meera and Ravi · 3 halts", or null when you rode alone without halts. */
    fun company(s: RideSummary): String? {
        val with = when (s.with.size) {
            0 -> null
            1 -> "With ${s.with[0]}"
            else -> "With ${s.with.dropLast(1).joinToString(", ")} and ${s.with.last()}"
        }
        val halts = when (s.halts) {
            0 -> null
            1 -> "1 halt"
            else -> "${s.halts} halts"
        }
        return listOfNotNull(with, halts).joinToString(" · ").ifEmpty { null }
    }
}
