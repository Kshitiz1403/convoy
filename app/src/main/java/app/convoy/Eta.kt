package app.convoy

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A rider's trip to a place, as it was when last asked for ([at], epoch ms). What's left of it now is worked
 * out from that, so Convoy doesn't have to ask again every time the screen is drawn.
 */
data class Eta(val from: Spot, val to: Spot, val trip: RoadTrip, val at: Long) {
    /** Metres per second over the whole trip. */
    private val pace = max(trip.meters / max(trip.seconds, 1L), 1.0)

    /**
     * Seconds left for a rider who's [here] now. Time only counts while they get somewhere: a rider who stops for
     * tea 2 km in arrives later, not on time. And never less than the straight line there takes at the trip's pace.
     */
    fun secondsLeft(here: Spot, now: Long): Long {
        val elapsed = max(now - at, 0L) / 1000.0
        val ridden = metres(from, here) * ROAD_PER_STRAIGHT / pace
        return max(trip.seconds - min(elapsed, ridden), metres(here, to) / pace).toLong()
    }

    /** Road left, in step with [secondsLeft]. */
    fun metersLeft(here: Spot, now: Long): Double =
        if (trip.seconds <= 0) metres(here, to) else max(trip.meters * secondsLeft(here, now) / trip.seconds, metres(here, to))

    private companion object {
        /** Roads are longer than the straight line: 1.2 to 1.5 times on the trips tried. The high end, so a steady ride counts in full. */
        const val ROAD_PER_STRAIGHT = 1.5
    }
}

private fun metres(a: Spot, b: Spot) = Geo.distanceM(a.lat, a.lng, b.lat, b.lng)

/** Who gets to one place when, by uid. */
data class Arrivals(
    val etas: Map<String, Eta> = emptyMap(),
    /** Riders for whom there's no road to the place. */
    val noRoad: Set<String> = emptySet(),
    /** The last try got no answer (offline, usually); it's tried again soon. */
    val failed: Boolean = false,
)

/** The road from one of the group's places to the next. */
data class Leg(val from: Spot, val to: Spot)

/** What has been worked out so far. Places are known by [RoutePlace.id]. */
data class Times(
    val to: Map<String, Arrivals> = emptyMap(),
    /** Null where there's no road. */
    val legs: Map<Leg, RoadTrip?> = emptyMap(),
    /** The last try for one of [legs] got no answer. */
    val legsFailed: Boolean = false,
)

/**
 * What to ask for: each rider's way to the place they get to next, and the ways between the places after
 * that. Those are the same for everyone, so someone's arrival at the fourth place takes one question about
 * them, not four.
 */
data class Trips(
    val places: Map<String, Spot>,
    /** Who's on their way to a place first, and where they are. */
    val riders: Map<String, Map<String, Spot>>,
    val legs: Set<Leg>,
) {
    companion object {
        /** Mine along the whole route; friends' ([uid to where they are][friends]) as far as the place being looked at. */
        fun of(route: Route, myId: String, me: Spot?, friends: Map<String, Spot>, watched: String?): Trips {
            val riders = mutableMapOf<String, MutableMap<String, Spot>>()
            val legs = mutableSetOf<Leg>()
            fun add(uid: String, here: Spot, way: List<RoutePlace>) {
                riders.getOrPut(way.firstOrNull()?.id ?: return) { mutableMapOf() }[uid] = here
                legs += way.zipWithNext { a, b -> Leg(a.spot, b.spot) }
            }
            me?.let { add(myId, it, route.ahead(myId)) }
            route.find(watched.orEmpty())?.let { to ->
                for ((uid, here) in friends) if (to.aheadOf(uid)) add(uid, here, route.wayTo(uid, to))
            }
            return Trips(route.places.associate { it.id to it.spot }, riders, legs)
        }
    }
}

/**
 * Keeps arrival times for the group's places, asking for new ones only when they'd matter: Google's are
 * limited per day (see the README). Your own are kept up while Convoy is on screen; everyone's only while
 * you're looking at them.
 */
class EtaBook(private val roads: RoadTimes) {
    private class Entry(val from: Spot, val at: Long, val trip: RoadTrip?)

    private class Page(val to: Spot) {
        val entries = mutableMapOf<String, Entry>()
        var failedAt: Long? = null
    }

    private val pages = mutableMapOf<String, Page>()
    private val legs = mutableMapOf<Leg, Entry>()
    private var legsFailedAt: Long? = null
    private var mode: Any? = null

    private val _times = MutableStateFlow(Times())
    val times: StateFlow<Times> = _times.asStateFlow()

    /**
     * Brings the times up to date, asking for those that are due.
     *
     * @param mode how times are worked out (two-wheeler or car, Google or not): a change starts over
     */
    suspend fun update(trips: Trips, mode: Any, now: Long) {
        if (mode != this.mode) {
            this.mode = mode
            pages.clear()
            legs.clear()
            legsFailedAt = null
        }
        pages.entries.removeAll { (id, page) -> trips.places[id] != page.to }
        publish()
        for ((id, riders) in trips.riders) {
            val to = trips.places[id] ?: continue
            val page = pages.getOrPut(id) { Page(to) }
            if (page.failedAt?.let { now - it < RETRY_MS } == true) continue
            val due = riders.filter { (uid, here) ->
                metres(here, to) > ARRIVED_M && isDue(page.entries[uid], here, to, now)
            }.toList()
            if (due.isEmpty()) continue
            try {
                val trips = roads(due.map { it.second }, to)
                page.failedAt = null
                due.forEachIndexed { i, (uid, here) -> page.entries[uid] = Entry(here, now, trips[i]) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                page.failedAt = now
            }
            publish()
        }
        updateLegs(trips.legs, now)
    }

    /** The places don't move, so once an hour is plenty, for the traffic. */
    private suspend fun updateLegs(wanted: Set<Leg>, now: Long) {
        // Those not on anyone's way now are kept a while: a friend's card opened again shouldn't ask again.
        legs.entries.removeAll { (leg, e) -> leg !in wanted && now - e.at >= LEG_MS }
        for (leg in wanted) {
            if (legs[leg]?.let { now - it.at < LEG_MS } == true) continue
            if (legsFailedAt?.let { now - it < RETRY_MS } == true) break
            try {
                val trip = if (metres(leg.from, leg.to) <= ARRIVED_M) RoadTrip(0, 0.0) else roads(listOf(leg.from), leg.to).single()
                legs[leg] = Entry(leg.from, now, trip)
                legsFailedAt = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                legsFailedAt = now
            }
            publish()
        }
    }

    private fun isDue(e: Entry?, here: Spot, to: Spot, now: Long): Boolean {
        if (e == null) return true
        val age = now - e.at
        if (age >= LONGEST_MS) return true
        if (e.trip == null || metres(e.from, here) < MOVED_M) return false
        // The further away, the less a few minutes matter: every 5 minutes near the end, every 15 on a long ride.
        val left = Eta(e.from, to, e.trip, e.at).secondsLeft(here, now) * 1000
        return age >= (left / 10).coerceIn(SHORTEST_MS, LONGEST_MS)
    }

    private fun publish() {
        _times.value = Times(
            to = pages.mapValues { (_, page) ->
                Arrivals(
                    etas = page.entries.mapNotNull { (uid, e) -> e.trip?.let { uid to Eta(e.from, page.to, it, e.at) } }.toMap(),
                    noRoad = page.entries.filterValues { it.trip == null }.keys.toSet(),
                    failed = page.failedAt != null,
                )
            },
            legs = legs.mapValues { it.value.trip },
            legsFailed = legsFailedAt != null,
        )
    }

    companion object {
        /** This close counts as being there. */
        const val ARRIVED_M = 150.0
        private const val MOVED_M = 300.0
        private const val SHORTEST_MS = 5 * 60_000L
        private const val LONGEST_MS = 15 * 60_000L
        private const val RETRY_MS = 60_000L
        private const val LEG_MS = 60 * 60_000L
    }
}

/** One line of "who gets there when". */
data class ArrivalRow(
    val uid: String,
    val name: String,
    val state: State,
) {
    sealed interface State {
        /** [at]: epoch ms. */
        data class OnTheWay(val seconds: Long, val meters: Double, val at: Long, val rough: Boolean) : State
        data object There : State
        /** Been there and set off again ([at]: when), or null: went past or skipped it. */
        data class Gone(val at: Long?) : State
        /** Being worked out. */
        data object Working : State
        /** No time for them, and why. */
        data class Unknown(val why: String) : State
    }
}

object EtaText {
    private val noRoad = ArrivalRow.State.Unknown("No road found")
    private val failed = ArrivalRow.State.Unknown("Couldn't work it out. Trying again…")

    /** When a rider who's [here] gets to [to], by way of the places they still have before it. */
    fun stateOf(uid: String, here: Spot?, to: RoutePlace, route: Route, times: Times, now: Long): ArrivalRow.State {
        if (to.isHere(uid)) return ArrivalRow.State.There
        if (!to.aheadOf(uid)) return ArrivalRow.State.Gone(to.visits[uid]?.takeIf { it.at != null }?.left)
        if (here == null) return ArrivalRow.State.Unknown("Location not known yet")
        if (metres(here, to.spot) <= EtaBook.ARRIVED_M) return ArrivalRow.State.There
        val way = route.wayTo(uid, to)
        val next = way.first()
        val arrivals = times.to[next.id]
        val eta = arrivals?.etas?.get(uid)
        var rough = false
        var seconds = 0L
        var meters = 0.0
        when {
            metres(here, next.spot) <= EtaBook.ARRIVED_M -> Unit
            eta != null -> {
                seconds = eta.secondsLeft(here, now)
                meters = eta.metersLeft(here, now)
                rough = eta.trip.rough
            }
            arrivals != null && uid in arrivals.noRoad -> return noRoad
            arrivals?.failed == true -> return failed
            else -> return ArrivalRow.State.Working
        }
        for (leg in way.zipWithNext { a, b -> Leg(a.spot, b.spot) }) {
            if (leg !in times.legs) return if (times.legsFailed) failed else ArrivalRow.State.Working
            val trip = times.legs[leg] ?: return noRoad
            seconds += trip.seconds
            meters += trip.meters
            rough = rough || trip.rough
        }
        return ArrivalRow.State.OnTheWay(seconds, meters, now + seconds * 1000, rough)
    }

    /** The last stretch of a rider's way to [to]: from the place before it, or from [here] if it's their next one. Null if not known. */
    fun stretchTo(uid: String, here: Spot?, to: RoutePlace, route: Route, times: Times, now: Long): RoadTrip? {
        if (here == null || !to.aheadOf(uid)) return null
        route.before(uid, to)?.let { return times.legs[Leg(it.spot, to.spot)] }
        val eta = times.to[to.id]?.etas?.get(uid) ?: return null
        return RoadTrip(eta.secondsLeft(here, now), eta.metersLeft(here, now), eta.trip.rough)
    }

    /** Whose times to ask for, and where they are: you, and friends on a ride with a signal. */
    fun travellers(myId: String, me: Spot?, riders: Collection<Rider>, now: Long): Map<String, Spot> = buildMap {
        for (r in riders) {
            if (r.uid != myId && r.lat != null && r.lng != null && r.riding && now - r.ts <= Thresholds.STALE_MS) put(r.uid, Spot(r.lat, r.lng))
        }
        me?.let { put(myId, it) }
    }

    /** You and your friends, first to arrive first; whoever has no time comes last. */
    fun rows(myId: String, me: Spot?, friends: List<Rider>, to: RoutePlace, route: Route, times: Times, now: Long): List<ArrivalRow> {
        val mine = ArrivalRow(myId, "You", stateOf(myId, me, to, route, times, now))
        val theirs = friends.map { r ->
            val here = if (r.lat != null && r.lng != null) Spot(r.lat, r.lng) else null
            val state = when {
                !r.riding -> ArrivalRow.State.Unknown("Not riding")
                // They've been there, whatever their signal is now.
                to.visits[r.uid] == null && r.ts > 0 && now - r.ts > Thresholds.STALE_MS ->
                    ArrivalRow.State.Unknown("No signal · ${Geo.ago(now - r.ts)}")
                else -> stateOf(r.uid, here, to, route, times, now)
            }
            ArrivalRow(r.uid, r.name, state)
        }
        return (listOf(mine) + theirs).sortedWith(
            compareBy({ rank(it.state) }, { (it.state as? ArrivalRow.State.OnTheWay)?.seconds ?: 0L })
        )
    }

    private fun rank(s: ArrivalRow.State) = when (s) {
        ArrivalRow.State.There -> 0
        is ArrivalRow.State.OnTheWay -> 1
        ArrivalRow.State.Working -> 2
        is ArrivalRow.State.Gone -> 3
        is ArrivalRow.State.Unknown -> 4
    }

    /** "25 min", "1 h 5 min"; a rough one is "about 1 h 5 min", to the nearest 5 minutes. */
    fun duration(seconds: Long, rough: Boolean): String {
        var min = ceil(seconds / 60.0).toInt().coerceAtLeast(1)
        if (rough) min = roughMinutes(seconds)
        val text = when {
            min < 60 -> "$min min"
            min % 60 == 0 -> "${min / 60} h"
            else -> "${min / 60} h ${min % 60} min"
        }
        return if (rough) "about $text" else text
    }

    /** The arrival time to show (epoch ms): a rough one to the nearest 5 minutes. */
    fun arrival(at: Long, rough: Boolean): Long = if (!rough) at else (at + FIVE_MIN / 2) / FIVE_MIN * FIVE_MIN

    fun distance(m: Double): String = if (m < 9_950) Geo.shortDistance(m) else "${(m / 1000).roundToInt()} km"

    private fun roughMinutes(seconds: Long) = ((seconds / 300.0).roundToInt() * 5).coerceAtLeast(5)

    private const val FIVE_MIN = 5 * 60_000L
}
