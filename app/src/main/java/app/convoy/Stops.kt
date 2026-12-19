package app.convoy

import kotlin.math.roundToLong

/*
 * The group's route: an optional regroup point, the stops in riding order, and the destination. Pure logic
 * (unit-tested).
 *
 * Everyone works their way along it on their own: a stop is behind you once you've been there and set off
 * again, whoever is still on the way to it. Each phone notes when its own rider gets to a place and leaves
 * it ([StopWatch]), so friends hear about it and nothing depends on one phone being online.
 */

/** When a rider got to a place and when they set off again (server clock). Only [left]: they skipped it or rode past. */
data class Visit(val at: Long? = null, val left: Long? = null) {
    val here: Boolean get() = at != null && left == null
    val latest: Long get() = maxOf(at ?: 0, left ?: 0)
}

/** One of the group's places, and who has been there. */
data class RoutePlace(
    val kind: PlaceKind,
    val place: Place,
    /** By uid. */
    val visits: Map<String, Visit> = emptyMap(),
    /** 1 for the first stop, as on the map; 0 for the other places. */
    val number: Int = 0,
    /** The group has been and gone a while ago: not on anyone's way any more, also if they never got there. */
    val over: Boolean = false,
) {
    val id: String get() = if (kind == PlaceKind.STOP) place.id else kind.key
    val label: String get() = place.label

    /** "Karla Caves" for "Karla Caves, Ekvira Devi Road, Karla, Lonavala": where there's little room. The card has all of it. */
    val shortLabel: String get() = short(place.label)
    val spot: Spot get() = Spot(place.lat, place.lng)

    /** Still on this rider's way. The destination always is, except while they're there. */
    fun aheadOf(uid: String): Boolean {
        val v = visits[uid]
        return if (kind == PlaceKind.DEST) v?.here != true else v == null && !over
    }

    fun isHere(uid: String): Boolean = visits[uid]?.here == true && !over

    fun distanceTo(lat: Double, lng: Double): Double = Geo.distanceM(place.lat, place.lng, lat, lng)

    companion object {
        private const val SHORT = 26

        /** As much of an address as is short, and at least its first part: "Shell, Somatane Phata" stays as it is. */
        fun short(label: String): String {
            val parts = label.split(", ")
            return parts.indices.reversed().map { parts.take(it + 1).joinToString(", ") }.firstOrNull { it.length <= SHORT } ?: parts.first()
        }
    }
}

/** The group's places in riding order. */
data class Route(val places: List<RoutePlace> = emptyList()) {
    val stops: List<RoutePlace> get() = places.filter { it.kind == PlaceKind.STOP }

    /** No more stops fit. Those the group has left long ago don't count: there may be a ride back. */
    val full: Boolean get() = stops.count { !it.over } >= MOST_STOPS

    fun find(id: String): RoutePlace? = places.firstOrNull { it.id == id }

    /** Stops at least one of [uids] still has to get to. */
    fun toCome(uids: Collection<String>): List<RoutePlace> = stops.filter { s -> uids.any(s::aheadOf) }

    /** What this rider still has to come, next one first. */
    fun ahead(uid: String): List<RoutePlace> = places.filter { it.aheadOf(uid) }

    /** Where this rider is now, until they set off again. */
    fun at(uid: String): RoutePlace? = places.lastOrNull { it.isHere(uid) }

    /** Their way to [to]: the places they still have before it, then [to]. */
    fun wayTo(uid: String, to: RoutePlace): List<RoutePlace> =
        if (to.aheadOf(uid)) ahead(uid).takeWhile { it.id != to.id } + to else listOf(to)

    /** The place this rider comes from when they get to [to]; null if that's where they are now. */
    fun before(uid: String, to: RoutePlace): RoutePlace? = wayTo(uid, to).let { it.getOrNull(it.size - 2) }

    /** The stop before ([by] -1) or after (1) this one, if the two can change places. Stops somebody has been to stay put. */
    fun movable(id: String, by: Int): String? {
        val stops = stops
        val from = stops.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return null
        val other = stops.getOrNull(from + by) ?: return null
        return other.id.takeIf { stops[from].visits.isEmpty() && other.visits.isEmpty() }
    }

    /** The stops' ids with this one moved up (-1) or down (1) one place; null if it can't be. */
    fun swapped(id: String, by: Int): List<String>? {
        movable(id, by) ?: return null
        val from = stops.indexOfFirst { it.id == id }
        return stops.map { it.id }.toMutableList().apply { add(from + by, removeAt(from)) }
    }

    /** The same route with the stops in this order. */
    fun reordered(ids: List<String>): Route {
        val stops = ids.mapNotNull(::find).mapIndexed { i, p -> p.copy(number = i + 1, place = p.place.copy(order = i + 1.0)) }
        if (stops.size != this.stops.size) return this
        val next = stops.iterator()
        return Route(places.map { if (it.kind == PlaceKind.STOP) next.next() else it })
    }

    /**
     * Where a new stop goes: wherever it adds the least distance, measured in straight lines from [from]. Never
     * before a stop somebody has already been to. The result is its [Place.order].
     */
    fun orderFor(new: Spot, from: Spot?): Double {
        val done = stops.indexOfLast { it.visits.isNotEmpty() }
        val start = from ?: stops.getOrNull(done)?.spot
        val rest = stops.drop(done + 1)
        val end = places.firstOrNull { it.kind == PlaceKind.DEST }?.spot
        val way = listOfNotNull(start) + rest.map { it.spot } + listOfNotNull(end)
        val first = if (start == null) 0 else 1 // position in [way] of the first place it could go before
        val added = (0..rest.size).map { i ->
            val before = way.getOrNull(first + i - 1)
            val after = way.getOrNull(first + i)
            metres(before, new) + metres(new, after) - metres(before, after)
        }
        // About as good further along (there and back on the same road, say): the order they were added in.
        val best = added.indexOfLast { it <= added.min() + SAME_M }
        val before = rest.getOrNull(best - 1) ?: stops.getOrNull(done)
        val after = rest.getOrNull(best)
        return when {
            before == null && after == null -> 1.0
            before == null -> after!!.place.order - 1
            after == null -> before.place.order + 1
            else -> (before.place.order + after.place.order) / 2
        }
    }

    private fun metres(a: Spot?, b: Spot?) = if (a == null || b == null) 0.0 else Geo.distanceM(a.lat, a.lng, b.lat, b.lng)

    companion object {
        /** Each one costs some of Google's daily arrival times. */
        const val MOST_STOPS = 9
        private const val SAME_M = 1_000.0
        private const val OVER_MS = 2 * 60 * 60_000L
        private const val OLD_MS = 12 * 60 * 60_000L

        /** This close, it's the same place: a stop that becomes the destination is no stop any more. */
        const val SAME_PLACE_M = 100.0

        /**
         * The group is done with this route: somebody got to the destination, that (or their leaving) is 12 hours ago,
         * nothing was added to the route since, and nobody is riding. Says when they were last there; null: not done.
         * A trip that hasn't got to its end isn't: a tour that stops for the night looks just like one that's forgotten.
         */
        fun finishedAt(dest: Place, regroup: Place?, stops: List<Place>, visits: Map<String, Map<String, Visit>>, riders: Collection<Rider>, now: Long): Long? {
            val last = visits[key(PlaceKind.DEST, dest)].orEmpty().values.filter { it.at != null && it.latest >= dest.ts - 60_000 }.maxOfOrNull { it.latest } ?: return null
            val changed = (stops + listOfNotNull(regroup)).any { it.ts > last }
            // A phone that died on a ride says it's riding for ever.
            val riding = riders.any { it.riding && now - it.ts <= OLD_MS }
            return last.takeIf { now - it > OLD_MS && !changed && !riding }
        }

        fun of(dest: Place?, regroup: Place?, stops: List<Place>, visits: Map<String, Map<String, Visit>>, now: Long): Route {
            fun of(kind: PlaceKind, p: Place, number: Int = 0): RoutePlace {
                var been = visits[key(kind, p)].orEmpty()
                // Known by where they are, so one set there again later is a new one.
                if (kind != PlaceKind.STOP) been = been.filterValues { it.latest >= p.ts - 60_000 }
                if (kind == PlaceKind.DEST) return RoutePlace(kind, p, been.filterValues { now - it.latest < OLD_MS })
                // A regroup point is for now: one that's still there from last week is on nobody's way.
                val forgotten = kind == PlaceKind.REGROUP && p.ts > 0 && now - p.ts > OLD_MS
                val left = quietFor(been, now)?.let { (ms, left) -> ms > if (left) OVER_MS else OLD_MS } == true
                return RoutePlace(kind, p, been, number, over = left || forgotten)
            }
            return Route(
                listOfNotNull(regroup?.let { of(PlaceKind.REGROUP, it) }) +
                    stops.sortedWith(compareBy({ it.order }, { it.id })).mapIndexed { i, p -> of(PlaceKind.STOP, p, i + 1) } +
                    listOfNotNull(dest?.let { of(PlaceKind.DEST, it) }),
            )
        }

        /** What a place's visits are kept under. */
        fun key(kind: PlaceKind, p: Place): String = if (kind == PlaceKind.STOP) p.id
        else "${kind.key}_${(p.lat * 1e5).roundToLong()}_${(p.lng * 1e5).roundToLong()}"

        /** How long since anyone got to a place or left it, and whether somebody has left; null if nobody has been there. */
        private fun quietFor(visits: Map<String, Visit>, now: Long): Pair<Long, Boolean>? {
            val been = visits.values.filter { it.at != null }.ifEmpty { return null }
            return now - been.maxOf { it.latest } to been.any { it.left != null }
        }

        /** Keys in [visits] of places the group was at long ago, to tidy away. */
        fun old(visits: Map<String, Map<String, Visit>>, now: Long): Set<String> =
            visits.filterValues { v -> quietFor(v, now)?.let { it.first > OLD_MS } == true }.keys
    }
}

/** Something that happened on this phone's rider's own way. */
sealed interface StopEvent {
    val place: RoutePlace

    /** Got there. [skipped]: stops before it they left out, and the place they were at until now, if they walked over. */
    data class Reached(override val place: RoutePlace, val skipped: List<RoutePlace> = emptyList(), val leaving: RoutePlace? = null) : StopEvent

    /** Set off again. */
    data class Left(override val place: RoutePlace) : StopEvent

    /** Rode past without stopping. */
    data class Passed(override val place: RoutePlace) : StopEvent
}

/** Notices, fix by fix, when the rider gets to the group's places and when they leave. One per ride. */
class StopWatch {
    /** Places they've been well away from on this ride: a destination where the ride began isn't reached yet. */
    private val away = mutableSetOf<String>()
    private val near = mutableSetOf<String>()

    /** [stillMs]: how long they've stayed in one spot. */
    fun onFix(route: Route, uid: String, lat: Double, lng: Double, speed: Float?, stillMs: Long): StopEvent? {
        val far = route.places.associateWith { it.distanceTo(lat, lng) }
        for ((p, d) in far) if (d > LEFT_M) away += key(p)
        val at = route.at(uid)
        at?.let { if (far.getValue(it) > LEFT_M) return StopEvent.Left(it) }

        val ahead = route.ahead(uid)
        // The regroup point isn't part of the order: it can be anywhere along the way.
        val next = ahead.firstOrNull { it.kind != PlaceKind.REGROUP }
        for (p in ahead.sortedBy { far.getValue(it) }) {
            val d = far.getValue(p)
            if (at != null && d >= far.getValue(at)) continue
            if (p.kind == PlaceKind.DEST && key(p) !in away) continue
            val expected = p == next || p.kind == PlaceKind.REGROUP
            val there = if (expected) d <= NEAR_M && (speed ?: 0f) <= SLOW_M_S || d <= PARKED_M && stillMs >= PARKED_MS
            // Not its turn yet: riding past it on the way out, or a red light there, doesn't count.
            else d <= PARKED_M && stillMs >= OUT_OF_TURN_MS && key(p) in away
            if (there) {
                val skipped = if (p.kind != PlaceKind.STOP) emptyList()
                else ahead.filter { it.kind == PlaceKind.STOP && it.number < p.number }
                return StopEvent.Reached(p, skipped, leaving = at)
            }
            if (expected && p.kind != PlaceKind.DEST) {
                if (d <= NEAR_M) near += key(p)
                else if (d > PASSED_M && key(p) in near) return StopEvent.Passed(p)
            }
        }
        return null
    }

    private fun key(p: RoutePlace) = Route.key(p.kind, p.place)

    companion object {
        /** This close and slow is there. */
        const val NEAR_M = 150.0
        private const val SLOW_M_S = 5f
        /** The pin can be off, or the parking further on: standing still this close counts too. */
        const val PARKED_M = 300.0
        private const val PARKED_MS = 60_000L
        private const val OUT_OF_TURN_MS = 2 * 60_000L
        const val LEFT_M = 500.0
        private const val PASSED_M = 1_500.0
    }
}

/** What to tell riders about each other at a place. */
object StopText {
    /** A rider who hasn't been heard from for this long isn't waited for. */
    private const val LOST_MS = 30 * 60_000L

    /** Friends on this ride who still have to get to [p]. Versions before 0.21.0 don't say, so being near it counts. */
    fun missing(p: RoutePlace, riders: Map<String, Rider>, myId: String?, now: Long): List<Rider> =
        others(riders, myId, now).filter { r ->
            p.visits[r.uid] == null && !(r.lat != null && r.lng != null && p.distanceTo(r.lat, r.lng) <= StopWatch.PARKED_M)
        }.sortedBy { it.name }

    fun others(riders: Map<String, Rider>, myId: String?, now: Long): List<Rider> =
        riders.values.filter { it.uid != myId && it.riding && now - it.ts <= LOST_MS }

    /** "waiting for Ravi and Meera", "everyone's here", or null when riding alone. */
    fun company(p: RoutePlace, riders: Map<String, Rider>, myId: String?, now: Long): String? {
        val missing = missing(p, riders, myId, now)
        return when {
            missing.isNotEmpty() -> "waiting for ${names(missing.map { it.name })}"
            others(riders, myId, now).isNotEmpty() -> "everyone's here"
            else -> null
        }
    }

    /** The group's place this rider is at: "At stop 2". By position, so friends on older versions count too. */
    fun whereabouts(r: Rider, route: Route): String? {
        if (r.lat == null || r.lng == null) return null
        val p = route.places.filter { !it.over && it.distanceTo(r.lat, r.lng) <= StopWatch.PARKED_M }.minByOrNull { it.distanceTo(r.lat, r.lng) }
        return when (p?.kind) {
            null -> null
            PlaceKind.STOP -> "At stop ${p.number}"
            PlaceKind.DEST -> "At the destination"
            PlaceKind.REGROUP -> "At the regroup point"
        }
    }

    /** "Next stop: Tiger Point" */
    fun next(p: RoutePlace): String = when (p.kind) {
        PlaceKind.STOP -> "Next stop: ${p.shortLabel}"
        else -> "Next: ${p.shortLabel}"
    }

    fun names(names: List<String>): String =
        if (names.size <= 1) names.joinToString() else names.dropLast(1).joinToString(", ") + " and " + names.last()

    fun stops(n: Int): String = if (n == 1) "1 stop" else "$n stops"

    /** "Cafe Goodluck, Shell and Karla Caves viewpoint stay on the way": only the start of each name, as they may have commas of their own. */
    fun staying(stops: List<RoutePlace>): String {
        val names = stops.map { it.label.substringBefore(",") }
        val shown = if (names.size > 3) names.take(2) + "${names.size - 2} more" else names
        return "${names(shown)} ${if (names.size == 1) "stays" else "stay"} on the way"
    }
}

/** The notification that leads to the next place, with Go: at a stop, and for a while after leaving it. */
data class NextPrompt(val title: String, val text: String, val go: RoutePlace) {
    companion object {
        fun of(route: Route, riders: Map<String, Rider>, myId: String, connected: Boolean, now: Long): NextPrompt? {
            val next = route.ahead(myId).firstOrNull() ?: return null
            val at = route.at(myId) ?: return NextPrompt(StopText.next(next), "Tap Go for directions.", next)
            val company = if (connected) StopText.company(at, riders, myId, now)?.replaceFirstChar { it.uppercase() } else null
            return NextPrompt("You're at ${at.shortLabel}", listOfNotNull(company, StopText.next(next)).joinToString(". "), next)
        }
    }
}
