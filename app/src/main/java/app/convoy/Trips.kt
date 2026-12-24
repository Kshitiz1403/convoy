package app.convoy

import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/*
 * A tour of several days: past rides that were joined into one afterwards. The rides stay as they are, each only knows which
 * trip it's in. What the trip comes to is worked out from them, the same way on every phone.
 */

/** Which trip a ride is in. Everyone in the group sees it, like the ride's name. */
data class TripTag(
    /** Blank: in none, because it was taken out again. */
    val id: String,
    /** What someone called the trip; blank if nobody did. */
    val name: String,
    /** Who made it, by name. */
    val by: String,
    val ts: Long,
)

data class Trip(
    /** Oldest first, two at least. */
    val rides: List<PastRide>,
) {
    private val tag = rides.mapNotNull { it.trip }.maxByOrNull { it.ts } ?: TripTag("", "", "", 0)
    val id: String get() = tag.id
    val by: String get() = tag.by
    val group: String? get() = rides.first().group
    val startedAt: Long get() = rides.first().startedAt

    /** From 1. A day without riding counts too, so it's the day of the tour, as people would say it. */
    fun day(ride: PastRide): Int = ChronoUnit.DAYS.between(date(startedAt), date(ride.startedAt)).toInt() + 1
    val days: Int get() = day(rides.last())
    /** What someone called it; blank if nobody did. */
    val given: String get() = tag.name
    val name: String get() = given.ifBlank { plainName }
    val plainName: String get() = if (days > 1) "$days-day trip" else "${rides.size} rides"

    /** Everyone who saved a part of it, each with what all their days came to. Me first, then by name. */
    val riders: List<RideRider> = rides.flatMap { it.riders }.groupBy { if (it.me) "" else it.uid }.values.map { theirs ->
        val all = theirs.map { it.summary }
        RideRider(
            theirs.last().uid, theirs.last().name, theirs.last().me,
            RideSummary(
                all.first().startedAt, all.last().endedAt, all.sumOf { it.distanceM }, all.sumOf { it.movingMs },
                // Not the nights, only the stops on the way.
                all.sumOf { it.stoppedMs }, all.maxOf { it.topSpeedMs }, all.flatMap { it.route }, all.sumOf { it.halts }, all.flatMap { it.with }.distinct(),
            ),
            place = null, theirs.flatMap { it.parts },
        )
    }.sortedWith(compareBy({ !it.me }, { it.name.lowercase() }))

    val me: RideRider? get() = riders.firstOrNull { it.me }

    /** Whose numbers stand for the trip: mine, or if I have none, whoever rode the furthest. */
    val shown: RideRider get() = me ?: riders.maxBy { it.summary.distanceM }
    val withMe: Boolean get() = rides.any { it.withMe }
    val halts: Int get() = rides.sumOf { it.halts }

    /** [rider]'s part of a ride, if their phone saved one. After a reinstall I have another id than before. */
    fun part(ride: PastRide, rider: RideRider): RideRider? = ride.riders.firstOrNull { if (rider.me) it.me else it.uid == rider.uid }

    /** Null unless it's known for each of their days: a part of it would look like all of it. */
    fun fuel(rider: RideRider): FuelUsed? {
        val daily = rides.mapNotNull { part(it, rider) }.map { it.fuel ?: return null }
        val litres = daily.sumOf { it.litres }
        return if (litres > 0) FuelUsed(litres, daily.sumOf { it.litres * it.kmPerLitre } / litres) else null
    }

    private fun date(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
}

object Tours {
    /** A ride that starts this close to where the last one ended follows on from it. */
    const val NEAR_M = 10_000.0
    private const val DAY_MS = 24 * 3_600_000L

    /** With a few days of rest in between it's still the same tour. */
    private const val REST_MS = 3 * DAY_MS

    /** Newest first. A ride alone isn't a trip, even if it says it's in one. */
    fun of(rides: List<PastRide>): List<Trip> = rides.filter { it.trip != null }.groupBy { it.group.orEmpty() to it.trip?.id }.values
        .filter { it.size > 1 }.map { Trip(it.sortedBy(PastRide::startedAt)) }.sortedByDescending { it.rides.last().startedAt }

    /** A line in Past rides: a ride, or a trip instead of its rides. */
    data class Listed(val key: String, val at: Long, val ride: PastRide? = null, val trip: Trip? = null)

    /** Newest first. A trip is where its last day would be. */
    fun listed(rides: List<PastRide>): List<Listed> {
        val trips = of(rides)
        val inTrips = trips.flatMap { t -> t.rides.map { it.id } }.toSet()
        return (trips.map { Listed("trip ${it.group} ${it.id}", it.rides.last().startedAt, trip = it) } +
            rides.filter { it.id !in inTrips }.map { Listed(it.id, it.startedAt, ride = it) }).sortedByDescending { it.at }
    }

    /**
     * The rides that make up a tour with [base], as far as a phone can tell: each starts near where the one before ended, within
     * a few days. Back where it began, a tour is over, so a round from home the day before isn't part of it.
     */
    fun likely(rides: List<PastRide>, base: PastRide): List<PastRide> {
        val all = rides.sortedBy { it.startedAt }
        val at = all.indexOfFirst { it.id == base.id }
        if (at < 0) return listOf(base)
        var first = at
        while (first > 0 && follows(all[first - 1], all[first])) first--
        var last = at
        while (last < all.lastIndex && follows(all[last], all[last + 1])) last++
        // From the start of the chain, one tour after the other, until the one with this ride in it.
        var from = first
        for (i in first..last) {
            if (!near(all[from].start, all[i].end)) continue
            if (i >= at) return all.subList(from, i + 1)
            from = i + 1
        }
        return all.subList(from, last + 1)
    }

    /** What to choose from: the rides from a week before [around] to a week after, oldest first. */
    fun near(rides: List<PastRide>, around: List<PastRide>): List<PastRide> {
        val times = around.minOf { it.startedAt } - 7 * DAY_MS..around.maxOf { it.startedAt } + 7 * DAY_MS
        return rides.filter { it.startedAt in times }.sortedBy { it.startedAt }
    }

    private fun follows(a: PastRide, b: PastRide) = b.startedAt - a.shown.summary.endedAt <= REST_MS && near(a.end, b.start)

    fun near(a: TrailPoint?, b: TrailPoint?): Boolean = a != null && b != null && Geo.distanceM(a.lat, a.lng, b.lat, b.lng) <= NEAR_M

    /** What to call it before anyone has: "Manali to Kargil". A round trip is called after the furthest night. Null if no names are known. */
    fun name(rides: List<PastRide>): String? {
        val from = rides.firstOrNull()?.towns?.first ?: return null
        val start = rides.first().start ?: return null
        val last = rides.last()
        if (!near(start, last.end)) return last.towns?.second?.let { if (it == from) it else "$from to $it" }
        return rides.dropLast(1).maxByOrNull { r -> r.end?.let { Geo.distanceM(start.lat, start.lng, it.lat, it.lng) } ?: 0.0 }?.towns?.second
    }
}

val PastRide.start: TrailPoint? get() = shown.summary.route.firstOrNull()
val PastRide.end: TrailPoint? get() = shown.summary.route.lastOrNull()

/** How a trip reads. */
object TripText {
    /** "11 to 17 Jun", "28 May to 3 Jun", "28 Dec 2025 to 3 Jan" */
    fun dates(rides: List<PastRide>, now: Long): String {
        val from = RideText.date(rides.first().startedAt, now)
        val to = RideText.date(rides.last().startedAt, now)
        return when {
            from == to -> to
            from.substringAfter(' ') == to.substringAfter(' ') -> "${from.substringBefore(' ')} to $to"
            else -> "$from to $to"
        }
    }

    fun days(n: Int) = if (n == 1) "1 day" else "$n days"

    /** What the days are behind: "7 days". More than one ride on the same day: "2 rides". */
    fun behind(trip: Trip) = if (trip.days > 1) days(trip.days) else "${trip.rides.size} rides"

    /** "day 3 of Ladakh", for the page of one of its rides. */
    fun dayOf(trip: Trip, ride: PastRide) = if (trip.days > 1) "day ${trip.day(ride)} of ${trip.name}" else "part of ${trip.name}"

    /** "Tue 16 Jun" */
    fun day(at: Long, now: Long) = RideText.day(at, now).replace(",", "")

    /** "With Meera and Ravi, Kabir from day 3"; null when I rode alone. */
    fun with(trip: Trip): String? {
        val names = trip.rides.flatMap { it.others }.distinctBy { it.lowercase() }.sorted()
        if (names.isEmpty()) return null
        val spans = names.map { name -> part(trip, trip.rides.filter { r -> r.others.any { it.equals(name, ignoreCase = true) } }) }
        val always = names.filterIndexed { i, _ -> spans[i] == null }
        val who = listOfNotNull(always.takeIf { it.isNotEmpty() }?.let(RideText::names)) + names.zip(spans).mapNotNull { (n, w) -> w?.let { "$n $it" } }
        return if (trip.withMe) "With ${who.joinToString(", ")}" else "${who.joinToString(", ")}, without you"
    }

    /** "from day 3", "until day 5", "on days 3 to 5"; null for all of it, or if there's only a day missing on the way. */
    private fun part(trip: Trip, rides: List<PastRide>): String? {
        val (from, to) = trip.day(rides.first()) to trip.day(rides.last())
        val early = rides.first() == trip.rides.first()
        val late = rides.last() == trip.rides.last()
        return when {
            early && late -> null
            late -> "from day $from"
            early -> "until day $to"
            from == to -> "on day $from"
            else -> "on days $from to $to"
        }
    }

    /** Whose trail and numbers they are if not mine, and which of my days aren't in them. Null if there's nothing to say. */
    fun whose(trip: Trip, rider: RideRider): String? {
        val without = trip.rides.filter { trip.part(it, rider) == null }
        if (rider.me) {
            if (without.isEmpty()) return null
            val lost = without.filter { it.withMe }
            return listOfNotNull(
                lost.takeIf { it.isNotEmpty() }?.let { l ->
                    val one = l.size == 1
                    "${listed(trip, l)} ${if (one) "isn't" else "aren't"} in your numbers: your phone didn't save ${if (one) "it" else "them"}."
                },
                (without - lost.toSet()).takeIf { it.isNotEmpty() }?.let { "You weren't there on ${listed(trip, it).lowercase()}." },
            ).joinToString(" ")
        }
        val with = trip.rides - without.toSet()
        val which = when {
            without.isEmpty() -> ""
            // Only the first days missing, or the last ones: easier said that way.
            else -> part(trip, with)?.takeIf { trip.rides.indexOf(with.last()) - trip.rides.indexOf(with.first()) == with.size - 1 }?.let { ", $it" }
                ?: ", without ${listed(trip, without).lowercase()}"
        }
        return RideText.whose(rider) + which + if (trip.me == null && trip.withMe) ". Your phone didn't save yours." else ""
    }

    /** "Day 2", "Days 2 and 4" */
    private fun listed(trip: Trip, rides: List<PastRide>): String {
        val days = rides.map { trip.day(it) }.distinct()
        return if (days.size == 1) "Day ${days.single()}" else "Days ${RideText.names(days.map { "$it" })}"
    }

    /** Where it went, night by night: "Manali, Jispa, Sarchu, Leh". Null if no names are known. */
    fun route(trip: Trip): String? {
        val places = listOf(trip.rides.first().towns?.first) + trip.rides.map { it.towns?.second }
        val names = places.filterNotNull().fold(emptyList<String>()) { all, p -> if (all.lastOrNull() == p) all else all + p }
        return names.takeIf { it.size > 1 }?.joinToString(", ")
    }
}

/**
 * Which town a place on a trip is in, from OpenStreetMap: free, and unlike Google's names these may be kept. So each phone asks
 * once for a place and then knows it, also without signal.
 */
object Towns {
    private var file: File? = null
    private var lookUp: suspend (Double, Double) -> String? = PlaceSearch::town
    /** Blank: there's no name for it. */
    private var known: MutableMap<String, String>? = null
    /** One at a time: a long trip asks for many, and it's someone's free service. */
    private val asking = Mutex()

    fun init(filesDir: File, lookUp: suspend (Double, Double) -> String? = PlaceSearch::town) {
        file = File(filesDir, "towns.json")
        this.lookUp = lookUp
        known = null
    }

    /** Null if there's none, or no signal to ask. */
    suspend fun name(lat: Double, lng: Double): String? = asking.withLock {
        withContext(Dispatchers.IO) {
            val all = known ?: read().also { known = it }
            val key = String.format(Locale.US, "%.2f,%.2f", lat, lng) // to a kilometre or so
            val name = all[key] ?: try {
                lookUp(lat, lng).orEmpty().also {
                    all[key] = it
                    bestEffort { file?.replace(JSONObject(all as Map<*, *>).toString()) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.log("no town name (${e.javaClass.simpleName})")
                null
            }
            name?.ifBlank { null }
        }
    }

    private fun read(): MutableMap<String, String> = runCatching {
        val o = JSONObject(file!!.readText())
        o.keys().asSequence().associateWith { o.getString(it) }.toMutableMap()
    }.getOrDefault(mutableMapOf())
}

/** Names next to marks on a map of a whole trip, where they'd often end up on top of each other. Pure logic, unit-tested. */
object NightNames {
    /** A mark, in dp from the top left. */
    data class Mark(val x: Double, val y: Double, val name: String)

    private const val MARK = 11.0 // from its middle to its edge
    private const val TO_NAME = 26.0
    private const val EDGE = 6.0

    private class Box(val left: Double, val top: Double, val right: Double, val bottom: Double) {
        infix fun hits(o: Box) = left < o.right && o.left < right && top < o.bottom && o.top < bottom
    }

    /**
     * Which of the names fit, by mark, and whether they go on the left of it. The last one comes first, then the start, then the
     * rest along the way. [letter] and [line]: how wide a letter and how high a line is, about.
     */
    fun place(marks: List<Mark>, width: Double, letter: Double, line: Double, toName: Double = TO_NAME): Map<Int, Boolean> {
        val dots = marks.map { Box(it.x - MARK, it.y - MARK, it.x + MARK, it.y + MARK) }
        val taken = mutableListOf<Box>()
        val placed = mutableMapOf<Int, Boolean>()
        for (i in (listOf(marks.lastIndex, 0) + marks.indices).distinct()) {
            val m = marks.getOrNull(i)?.takeIf { it.name.isNotBlank() } ?: continue
            val wide = m.name.length * letter
            fun box(left: Boolean) =
                if (left) Box(m.x - toName - wide, m.y - line / 2, m.x - toName, m.y + line / 2) else Box(m.x + toName, m.y - line / 2, m.x + toName + wide, m.y + line / 2)
            val side = listOf(false, true).firstOrNull { left ->
                val b = box(left)
                b.left >= EDGE && b.right <= width - EDGE && taken.none { it hits b } && dots.withIndex().none { (j, d) -> j != i && d hits b }
            } ?: continue
            taken += box(side)
            placed[i] = side
        }
        return placed
    }

    /** The marks of a trip, the start first: a place that comes twice only once. */
    fun <T> once(places: List<T>, near: (T, T) -> Boolean): List<T> =
        places.fold(emptyList()) { all, p -> if (all.any { near(it, p) }) all else all + p }

    /** How close two nights are to be drawn as one: a town, or what's a dot on a map this large. */
    fun sameM(acrossM: Double): Double = max(3_000.0, acrossM / 40)
}
