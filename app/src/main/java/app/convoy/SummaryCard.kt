package app.convoy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A ride as a picture to share, with [rider]'s trail and numbers: black on white whatever the phone is set to, so that it
 * looks the same everywhere it's sent.
 */
@Composable
fun SummaryCard(ride: PastRide, now: Long, rider: RideRider = ride.shown) = ConvoyTheme(dark = false) {
    val ink = ink()
    val s = rider.summary
    Column(Modifier.fillMaxWidth().background(ink.land).padding(horizontal = 28.dp, vertical = 36.dp)) {
        val (n, unit) = RideText.distance(s.distanceM).split(' ')
        BigText(n, unit, 112.dp, 28.dp, ink.ink)
        InkName(ride.title, "card_title", Modifier.padding(top = 20.dp))
        InkNote(RideText.day(s.startedAt, now), Modifier.padding(top = 5.dp))
        RideText.with(ride)?.let { InkNote(it) }
        if (!rider.me) InkNote(RideText.whose(rider), color = ink.ink)
        if (s.route.size >= 2) RouteShape(s.route, Modifier.fillMaxWidth().padding(vertical = 20.dp).aspectRatio(1.1f))
        else InkNote("No route recorded", Modifier.padding(vertical = 40.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            InkName("${RideText.short(s.movingMs)} riding", "card_riding")
            if (ride.halts > 0) InkName(if (ride.halts == 1) "1 halt" else "${ride.halts} halts", "card_halts", color = ink.word)
        }
        InkNote("Average ${RideText.speed(s.averageSpeedMs)}, top speed ${RideText.speed(s.topSpeedMs)}", Modifier.padding(top = 8.dp))
        InkNote("Convoy", Modifier.padding(top = 28.dp))
    }
}

/** The route's shape, fitted to the box: a ring where it began, a dot where it ended. No map, so it needs no tiles. [scale] shrinks the lines for a thumbnail. */
@Composable
internal fun RouteShape(route: List<TrailPoint>, modifier: Modifier, scale: Float = 1f, ends: Boolean = true) {
    val ink = ink()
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
        drawPath(path, ink.ink, style = Stroke(width = stroke(4f), cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (!ends) return@Canvas
        // End under start: on a loop they meet, and both should still show.
        drawCircle(ink.ink, radius = stroke(7f), center = at(route.size - 1))
        drawCircle(ink.land, radius = stroke(10f), center = at(0))
        drawCircle(ink.ink, radius = stroke(8f), center = at(0))
        drawCircle(ink.land, radius = stroke(4f), center = at(0))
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

    /** "7 Dec", with the year if it wasn't this one: in a list. */
    fun date(at: Long, now: Long): String = day(at, now).substringAfter(", ")

    /** "2:20", or "45 min": before "riding". */
    fun short(ms: Long): String = (ms / 60_000).toInt().let { if (it < 60) duration(ms) else "${it / 60}:${"%02d".format(it % 60)}" }

    /** "7:05 to 11:17 AM" */
    fun time(s: RideSummary): String {
        val time = SimpleDateFormat("h:mm a", Locale.ENGLISH)
        val from = time.format(Date(s.startedAt))
        val to = time.format(Date(s.endedAt))
        // AM or PM only once, if it's the same for both.
        return "${if (from.takeLast(2) == to.takeLast(2)) from.dropLast(3) else from} to $to"
    }

    /** "12 rides, you rode 1,240 km": the group's rides, and what you rode of them. */
    fun total(rides: List<PastRide>): String {
        val m = rides.sumOf { it.me?.summary?.distanceM ?: 0.0 }
        val distance = if (m < 100_000) distance(m) else String.format(Locale.US, "%,d km", (m / 1000).roundToInt())
        return "${rides.size} ${if (rides.size == 1) "ride" else "rides"}" + if (m > 0) ", you rode $distance" else ""
    }

    /** "Kabir, Meera and Ravi" */
    fun names(names: List<String>): String =
        if (names.size < 2) names.joinToString() else "${names.dropLast(1).joinToString(", ")} and ${names.last()}"

    /** "With Meera and Ravi", "Meera and Ravi, without you"; null when you rode alone. */
    fun with(ride: PastRide): String? = when {
        ride.others.isEmpty() -> null
        !ride.withMe -> "${names(ride.others)}, without you"
        else -> "With ${names(ride.others)}"
    }

    fun whose(rider: RideRider) = "${rider.name}'s trail and numbers"

    /** On a ride's page: that it's [uid]'s trail and numbers, not mine, and why mine aren't there. Null if they're mine. */
    fun whose(ride: PastRide, uid: String, name: String, riding: Boolean): String? {
        if (uid == ride.me?.uid) return null
        val rider = ride.riders.firstOrNull { it.uid == uid } ?: return "$name's trail, as your phone saw it. $name's phone hasn't saved this ride."
        // While I'm still riding, mine may well be on its way.
        return whose(rider) + if (ride.me == null && ride.withMe && !riding) ". Your phone didn't save yours." else ""
    }
}
