package app.convoy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

/** A year of rides, added up from the group's past rides. Pure logic, unit-tested. */
data class YearInRides(
    val year: Int,
    /** Rides I was on, with my own numbers. */
    val rides: Int,
    val distanceM: Double,
    val movingMs: Long,
    /** My metres in each month, January first. */
    val months: List<Double>,
    /** My longest ride. */
    val longest: PastRide?,
    /** Who rode most: name, metres and whether it's me. Everyone in the group, most first. */
    val riders: List<Total>,
    /** Where the rides went, the most often first. */
    val places: List<String>,
    /** Shapes of my rides, the longest first. */
    val shapes: List<List<TrailPoint>>,
) {
    /** One rider over the whole year. */
    data class Total(val name: String, val distanceM: Double, val me: Boolean)

    companion object {
        private const val SHAPES = 8

        fun year(at: Long, zone: ZoneId = ZoneId.systemDefault()): Int = Instant.ofEpochMilli(at).atZone(zone).year

        /** The years with a ride in them, the latest first. */
        fun years(rides: List<PastRide>, zone: ZoneId = ZoneId.systemDefault()): List<Int> = rides.map { year(it.startedAt, zone) }.distinct().sortedDescending()

        /** Null if nobody rode that year. A ride on New Year's Eve belongs to the year it set off in. */
        fun of(rides: List<PastRide>, year: Int, zone: ZoneId = ZoneId.systemDefault()): YearInRides? {
            val all = rides.filter { year(it.startedAt, zone) == year }.ifEmpty { return null }
            val mine = all.filter { it.me != null }
            val months = DoubleArray(12)
            for (r in mine) months[Instant.ofEpochMilli(r.startedAt).atZone(zone).monthValue - 1] += r.me!!.summary.distanceM
            // By Convoy ID, as two friends can have the same name. Me is me, also from before I reinstalled.
            val riders = all.flatMap { it.riders }.groupBy { if (it.me) "me" else it.uid }
                .map { (_, parts) -> Total(parts.first().name, parts.sumOf { it.summary.distanceM }, parts.first().me) }
                .sortedWith(compareByDescending<Total> { it.distanceM }.thenBy { it.name })
            return YearInRides(
                year, mine.size, mine.sumOf { it.me!!.summary.distanceM }, mine.sumOf { it.me!!.summary.movingMs }, months.toList(),
                longest = mine.maxByOrNull { it.me!!.summary.distanceM }, riders = riders,
                places = all.mapNotNull { r -> r.riders.firstNotNullOfOrNull { it.place } }.groupingBy { it }.eachCount().entries
                    .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key },
                shapes = mine.map { it.me!!.summary }.filter { it.route.size >= 2 }.sortedByDescending { it.distanceM }.take(SHAPES).map { it.route },
            )
        }

        /** "1,240 km" */
        fun km(m: Double): String = if (m < 9_950) RideText.distance(m) else String.format(Locale.US, "%,d km", (m / 1000).roundToInt())

        /** "31 rides · 62 hours riding" */
        fun line(y: YearInRides): String {
            val hours = y.movingMs / 3_600_000.0
            val time = if (hours < 1) RideText.duration(y.movingMs) else "${hours.roundToInt()} ${if (hours.roundToInt() == 1) "hour" else "hours"}"
            return "${y.rides} ${if (y.rides == 1) "ride" else "rides"} · $time riding"
        }

        /** The month with the most, by name; null without any. */
        fun best(y: YearInRides): Pair<String, Double>? {
            val i = y.months.indices.maxByOrNull { y.months[it] } ?: return null
            return if (y.months[i] <= 0) null else java.time.Month.of(i + 1).getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) to y.months[i]
        }
    }
}

/** A year of rides, to look at and to share as a picture. */
@Composable
fun YearPage(rides: List<PastRide>, now: Long, onShare: (ImageBitmap) -> Unit, onBack: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val years = remember(rides) { YearInRides.years(rides) }
    var year by remember { mutableIntStateOf(years.firstOrNull() ?: YearInRides.year(now)) }
    val y = remember(rides, year) { YearInRides.of(rides, year) }
    val picture = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onBack)
    Surface(Modifier.fillMaxSize().testTag("year_page"), color = colors.surface) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            PageHeader("Your year in rides", onBack)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                if (years.size > 1) {
                    Row(Modifier.padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (n in years.take(4)) FilterChip(selected = n == year, onClick = { year = n }, label = { Text("$n") }, modifier = Modifier.testTag("year_$n"))
                    }
                }
                if (y != null) {
                    // What's drawn here is also what Share sends, on its own background so that it has no see-through corners.
                    Box(Modifier.drawWithContent { picture.record { this@drawWithContent.drawContent() }; drawLayer(picture) }.background(colors.surface).padding(vertical = 8.dp)) {
                        YearCard(y, now)
                    }
                }
            }
            if (y != null) {
                Button(
                    onClick = { scope.launch { onShare(picture.toImageBitmap()) } }, shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).height(60.dp).testTag("year_share"),
                ) {
                    Icon(painterResource(Ic.share), null, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Share", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

private val INK = Color(0xFF17181C)
private val PAPER = Color(0xFFFFF3EC)
private val ORANGE = Color(0xFFFF7A45)
private val DIM = Color(0xB3FFF3EC)
private val FAINT = Color(0x24FFF3EC)

/** The picture: always dark with Convoy's orange, whatever the phone is set to, so that it looks the same everywhere it's sent. */
@Composable
internal fun YearCard(y: YearInRides, now: Long) {
    Surface(shape = RoundedCornerShape(32.dp), color = INK, contentColor = PAPER, modifier = Modifier.fillMaxWidth().testTag("year_card")) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).background(colorResource(R.color.ic_launcher_background), CircleShape)) {
                    Icon(painterResource(R.drawable.ic_launcher_foreground), null, tint = Color.White, modifier = Modifier.fillMaxSize())
                }
                Spacer(Modifier.width(12.dp))
                Text(if (y.year == YearInRides.year(now)) "My ${y.year} so far" else "My ${y.year}", style = MaterialTheme.typography.titleLarge)
            }
            Column {
                Text(YearInRides.km(y.distanceM), fontSize = 56.sp, lineHeight = 60.sp, fontWeight = FontWeight.Black, color = ORANGE, maxLines = 1)
                Text(YearInRides.line(y), style = MaterialTheme.typography.titleMedium, color = DIM)
            }
            if (y.distanceM > 0) Months(y)
            y.longest?.let { ride ->
                val s = ride.me?.summary ?: return@let
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Label("Longest ride")
                        Text(ride.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${RideText.distance(s.distanceM)} · ${RideText.day(s.startedAt, now)}", style = MaterialTheme.typography.bodyMedium, color = DIM)
                    }
                    if (s.route.size >= 2) RouteLine(s.route, Modifier.padding(start = 12.dp).size(96.dp), 1f)
                }
            }
            if (y.riders.size > 1) WhoRode(y)
            if (y.places.isNotEmpty()) {
                Column {
                    Label("Places")
                    Text(y.places.take(6).joinToString(" · "), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (y.shapes.size >= 4) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (shape in y.shapes.drop(1).take(6)) {
                        Box(Modifier.weight(1f).aspectRatio(1f).background(FAINT, RoundedCornerShape(12.dp)).padding(4.dp)) { RouteLine(shape, Modifier.fillMaxSize(), 0.55f) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Label(text: String) = Text(text, style = MaterialTheme.typography.labelLarge, color = DIM)

/** The same shape as on a ride's own card, in this picture's colour. */
@Composable
private fun RouteLine(route: List<TrailPoint>, modifier: Modifier, scale: Float) = RouteShape(route, modifier, scale, line = ORANGE)

/** A bar a month. */
@Composable
private fun Months(y: YearInRides) {
    val most = y.months.max()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        YearInRides.best(y)?.let { (name, m) -> Label("Most in $name: ${YearInRides.km(m)}") }
        Row(Modifier.fillMaxWidth().height(72.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
            y.months.forEach { m ->
                val share = (m / most).toFloat()
                Box(
                    Modifier.weight(1f).height((if (m > 0) 8 + 64 * share else 4f).dp)
                        .background(if (m == most) ORANGE else if (m > 0) ORANGE.copy(alpha = 0.55f) else FAINT, RoundedCornerShape(4.dp))
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (c in "JFMAMJJASOND") Text("$c", style = MaterialTheme.typography.labelSmall, color = DIM, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        }
    }
}

/** Who rode most, as bars. */
@Composable
private fun WhoRode(y: YearInRides) {
    val most = y.riders.first().distanceM.coerceAtLeast(1.0)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label("Who rode most")
        for (r in y.riders.take(5)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    r.name, style = MaterialTheme.typography.titleSmall, color = if (r.me) ORANGE else PAPER, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(84.dp),
                )
                Bar((r.distanceM / most).toFloat(), if (r.me) ORANGE else PAPER.copy(alpha = 0.6f))
                Text(YearInRides.km(r.distanceM), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(88.dp))
            }
        }
    }
}

@Composable
private fun RowScope.Bar(share: Float, color: Color) {
    Box(Modifier.weight(1f).height(10.dp).background(FAINT, CircleShape)) {
        Box(Modifier.fillMaxWidth(share.coerceIn(0.02f, 1f)).height(10.dp).background(color, CircleShape))
    }
}
