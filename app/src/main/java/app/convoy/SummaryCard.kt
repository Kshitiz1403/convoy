package app.convoy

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt

/** A ride as a picture to share: a self-contained card, on its own background so the image stands alone. */
@Composable
fun SummaryCard(ride: PastRide, now: Long) {
    val summary = ride.shown.summary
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
                    Text(ride.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(RideText.when_(summary, now), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            Text(RideText.distance(summary.distanceM), fontSize = 44.sp, fontWeight = FontWeight.Black)
            Row(Modifier.fillMaxWidth()) {
                Stat("Riding", RideText.duration(summary.movingMs), Modifier.weight(1f))
                Stat("Stopped", RideText.duration(summary.stoppedMs), Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth()) {
                Stat("Top speed", RideText.speed(summary.topSpeedMs), Modifier.weight(1f))
                Stat("Average", RideText.speed(summary.averageSpeedMs), Modifier.weight(1f))
            }
            if (summary.route.size < 2) {
                Text("No route recorded", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            } else {
                RouteShape(summary.route, Modifier.fillMaxWidth().aspectRatio(1.4f))
            }
            RideText.company(ride)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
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

/** The route's shape, fitted to the box: green start, red end. No map, so it needs no tiles. [scale] shrinks the lines for a thumbnail. */
@Composable
internal fun RouteShape(route: List<TrailPoint>, modifier: Modifier, scale: Float = 1f, line: Color = MaterialTheme.colorScheme.primary) {
    val start = LocalSignals.current.go
    val end = LocalSignals.current.halt
    if (route.size < 2) return
    Canvas(modifier) {
        val stroke = { dp: Float -> dp.dp.toPx() * scale }
        // Flat projection: fine at the scale of a day's ride.
        val midLat = (route.minOf { it.lat } + route.maxOf { it.lat }) / 2
        val k = cos(midLat * PI / 180)
        val xs = route.map { it.lng * k }
        val ys = route.map { -it.lat }
        val (minX, maxX, minY, maxY) = listOf(xs.min(), xs.max(), ys.min(), ys.max())
        val inset = stroke(12f)
        val fit = minOf((size.width - 2 * inset) / max(maxX - minX, 1e-9), (size.height - 2 * inset) / max(maxY - minY, 1e-9)).toFloat()
        val dx = (size.width - (maxX - minX).toFloat() * fit) / 2
        val dy = (size.height - (maxY - minY).toFloat() * fit) / 2
        fun at(i: Int) = Offset(dx + ((xs[i] - minX).toFloat() * fit), dy + ((ys[i] - minY).toFloat() * fit))
        val path = Path().apply {
            moveTo(at(0).x, at(0).y)
            for (i in 1 until route.size) lineTo(at(i).x, at(i).y)
        }
        drawPath(path, line, style = Stroke(width = stroke(5f), cap = StrokeCap.Round, join = StrokeJoin.Round))
        // End under start: on a loop they meet, and both should still show.
        drawCircle(end, radius = stroke(8f), center = at(route.size - 1))
        drawCircle(Color.White, radius = stroke(6f), center = at(0))
        drawCircle(start, radius = stroke(4.5f), center = at(0))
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

    /** "Sun, 7 Dec", with the year if it wasn't this one. */
    fun day(at: Long, now: Long): String {
        val year = SimpleDateFormat("yyyy", Locale.ENGLISH)
        val thisYear = year.format(Date(at)) == year.format(Date(now))
        return SimpleDateFormat(if (thisYear) "EEE, d MMM" else "EEE, d MMM yyyy", Locale.ENGLISH).format(Date(at))
    }

    /** "Sun, 7 Dec · 7:05 – 11:17 AM" */
    fun when_(s: RideSummary, now: Long): String = "${day(s.startedAt, now)} · ${time(s)}"

    /** "7:05 – 11:17 AM" */
    fun time(s: RideSummary): String {
        val time = SimpleDateFormat("h:mm a", Locale.ENGLISH)
        val from = time.format(Date(s.startedAt))
        val to = time.format(Date(s.endedAt))
        // AM or PM only once, if it's the same for both.
        return "${if (from.takeLast(2) == to.takeLast(2)) from.dropLast(3) else from} – $to"
    }

    /** "12 rides · you rode 1,240 km": the group's rides, and what you rode of them. */
    fun total(rides: List<PastRide>): String {
        val m = rides.sumOf { it.me?.summary?.distanceM ?: 0.0 }
        val distance = if (m < 100_000) distance(m) else String.format(Locale.US, "%,d km", (m / 1000).roundToInt())
        return "${rides.size} ${if (rides.size == 1) "ride" else "rides"}" + if (m > 0) " · you rode $distance" else ""
    }

    /** "Kabir, Meera and Ravi" */
    fun names(names: List<String>): String =
        if (names.size < 2) names.joinToString() else "${names.dropLast(1).joinToString(", ")} and ${names.last()}"

    /** "With Meera and Ravi · 3 halts", or null when you rode alone without halts. */
    fun company(ride: PastRide): String? {
        val with = when {
            ride.others.isEmpty() -> null
            !ride.withMe -> "${names(ride.others)}, without you"
            else -> "With ${names(ride.others)}"
        }
        val halts = when (ride.halts) {
            0 -> null
            1 -> "1 halt"
            else -> "${ride.halts} halts"
        }
        return listOfNotNull(with, halts).joinToString(" · ").ifEmpty { null }
    }
}
