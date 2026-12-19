package app.convoy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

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

        /** "31 rides, 62 hours" */
        fun line(y: YearInRides): String {
            val hours = y.movingMs / 3_600_000.0
            val time = if (hours < 1) RideText.duration(y.movingMs) else "${hours.roundToInt()} ${if (hours.roundToInt() == 1) "hour" else "hours"}"
            return "${y.rides} ${if (y.rides == 1) "ride" else "rides"}, $time"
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
    val ink = ink()
    val years = remember(rides) { YearInRides.years(rides) }
    var year by remember { mutableIntStateOf(years.firstOrNull() ?: YearInRides.year(now)) }
    val y = remember(rides, year) { YearInRides.of(rides, year) }
    val picture = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onBack)
    InkColumnPage(
        "year_page", onBack,
        foot = { if (y != null) InkBar("Share", "year_share", Bar.MAIN) { scope.launch { onShare(picture.toImageBitmap()) } } },
    ) {
        if (y != null) {
            YearCard(y, now)
            // The picture Share sends: laid out, but never onto the screen. Black on white whatever the phone is set to.
            Box(Modifier.fillMaxWidth().height(0.dp).clearAndSetSemantics {}) {
                Box(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).drawWithContent { picture.record { this@drawWithContent.drawContent() } }) {
                    ConvoyTheme(dark = false) {
                        Column(Modifier.background(ink().land).padding(horizontal = 28.dp, vertical = 36.dp)) {
                            YearCard(y, now)
                            InkNote("Convoy", Modifier.padding(top = 28.dp))
                        }
                    }
                }
            }
        }
        if (years.size > 1) {
            InkNote("Other years", Modifier.padding(top = 24.dp), color = ink.muted)
            InkOptions(years.take(6).map { Triple("$it", "year_$it", it == year) }) { year = years[it] }
        }
    }
}

/** The year itself: on the page, and on the picture. */
@Composable
internal fun YearCard(y: YearInRides, now: Long) {
    val ink = ink()
    val sizes = LocalInkSizes.current
    Column(Modifier.fillMaxWidth().testTag("year_card")) {
        val (n, unit) = YearInRides.km(y.distanceM).split(' ')
        InkNumber(n, unit)
        InkName(if (y.year == YearInRides.year(now)) "My ${y.year} so far" else "My ${y.year}", "year_title", Modifier.padding(top = sizes.underNumber + 6.dp))
        InkNote(listOfNotNull(YearInRides.line(y), YearInRides.best(y)?.let { (name, m) -> "Most in $name, ${YearInRides.km(m)}" }).joinToString(". "), Modifier.padding(top = 5.dp))
        if (y.distanceM > 0) Months(y)
        Spacer(Modifier.height(sizes.gap + 8.dp))
        y.longest?.let { ride ->
            ride.me?.summary?.let { InkLine(ride.title, "The longest, ${RideText.day(it.startedAt, now)}", RideText.distance(it.distanceM), "year_longest") }
        }
        if (y.riders.size > 1) for (r in y.riders.take(5)) Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(r.name, style = InkText.small, color = ink.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(YearInRides.km(r.distanceM), style = InkText.plain, color = ink.ink, maxLines = 1)
        }
        if (y.places.isNotEmpty()) InkNote(y.places.take(6).joinToString(", "), Modifier.padding(top = 14.dp))
        if (y.shapes.size >= 4) Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (shape in y.shapes.take(6)) RouteShape(shape, Modifier.weight(1f).aspectRatio(1f), scale = 0.6f, ends = false)
        }
    }
}

/** A bar a month; the best one is black. */
@Composable
private fun Months(y: YearInRides) {
    val ink = ink()
    val most = y.months.max()
    val rest = if (LocalDarkTheme.current) Color(0xFF444444) else Color(0xFFCFCFCF)
    Column(Modifier.padding(top = 22.dp).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().height(104.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            y.months.forEach { m ->
                Box(Modifier.weight(1f).height((if (m > 0) 6 + 98 * (m / most).toFloat() else 3f).dp).background(if (m == most) ink.ink else rest, RoundedCornerShape(5.dp)))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (c in "JFMAMJJASOND") Text("$c", style = InkText.plain.copy(fontSize = 13.sp, lineHeight = 16.sp), color = ink.muted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        }
    }
}
