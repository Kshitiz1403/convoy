package app.convoy

/** Something the ride service should do. Produced by [AlertEngine], carried out by [RideService]. */
sealed interface AlertAction {
    /** Loud: alarm tone and vibration, then speech, plus a notification. */
    data class Alarm(
        val spoken: String, val urgent: Boolean, val title: String, val text: String,
        /** Someone called it: that's what red is for. */ val halt: Boolean = false,
    ) : AlertAction

    /**
     * Soft: a short chime, then speech, plus a notification unless what's on screen says it already.
     * [fuel]: tapping that opens the fuel card.
     */
    data class Chime(
        val spoken: String, val title: String, val text: String, val notify: Boolean = true, val fuel: Boolean = false,
    ) : AlertAction

    /** Speech only, optionally with a short buzz (feedback on something you did). */
    data class Say(val spoken: String, val vibrate: Boolean) : AlertAction

    /** Tell the group this phone received a halt. */
    data class Ack(val haltId: String) : AlertAction
}

/**
 * Decides when to alert the rider, given the group's state. Pure logic with no Android or
 * Firebase, so it's unit-tested; the service feeds it updates and performs what it returns.
 *
 * Each method remembers what it has already announced, so feeding the same state twice
 * produces nothing the second time.
 */
class AlertEngine(
    /** When this ride started, on the server clock. */
    private val startedAt: Long,
    /** Halt ids already reacted to; shared across rides so a restarted service doesn't repeat alerts. */
    private val handledHalts: MutableSet<String> = mutableSetOf(),
) {
    companion object {
        /** Halts sent shortly before the ride started still alert (e.g. you started late). */
        const val GRACE_MS = 2 * 60_000L
        /** Friends' arrivals are announced only this soon. */
        private const val ARRIVAL_FRESH_MS = 5 * 60_000L
        /** A place reached this soon after it was set was set there ("regroup here, where I am"). */
        private const val HERE_ALREADY_MS = 60_000L
        private const val REMIND_AGAIN_MS = 30 * 60_000L
        private const val JUST_FILLED_IN_MS = 30 * 60_000L
        /** Standing this long may be a fuel stop. */
        private const val FUEL_STOP_MS = 2 * 60_000L
    }

    private val gapArmed = mutableMapOf<String, Boolean>()
    private val stopAnnounced = mutableMapOf<String, Long>()
    private val placeSeen = mutableMapOf<PlaceKind, Long>()
    private val acksAnnounced = mutableSetOf<String>()
    private val cancelAnnounced = mutableSetOf<String>()

    fun onHalts(halts: List<Halt>, myId: String?, me: Fix?, connected: Boolean): List<AlertAction> = buildList {
        for (h in halts.sortedBy { it.ts }) {
            val recent = h.ts >= startedAt - GRACE_MS
            if (handledHalts.add(h.id)) {
                if (!recent || h.cancelled) continue
                if (h.uid == myId) {
                    val queued = if (connected) "" else " No signal: it will go out when you're back online."
                    add(AlertAction.Say("${h.reason.label} call sent.$queued", vibrate = true))
                    continue
                }
                add(AlertAction.Ack(h.id))
                add(
                    AlertAction.Alarm(
                        spoken = "${h.spoken()} ${Geo.spoken(me, h.lat, h.lng)}".trim(),
                        urgent = h.reason == Reason.SOS,
                        title = h.headline(), // the same words as on the screen
                        text = Geo.describe(me, h.lat, h.lng) ?: "Tap to open Convoy",
                        halt = true,
                    )
                )
            } else if (h.cancelled && recent && h.uid != myId && cancelAnnounced.add(h.id)) {
                add(AlertAction.Say("${h.name} cancelled the ${h.reason.label.lowercase()} call.", vibrate = true))
            }
        }
    }

    private val callsHandled = mutableSetOf<String>()

    /**
     * Road calls: a chime and the call, with how far away it was sent ("Ravi: police. 800 meters ahead
     * of you."). One that arrives late (sent from a dead zone a while ago) is dropped rather than
     * announced as if it were happening now.
     */
    fun onCalls(calls: List<Call>, myId: String?, me: Fix?, connected: Boolean, now: Long): List<AlertAction> = buildList {
        for (c in calls.sortedBy { it.ts }) {
            if (!callsHandled.add(c.id)) continue
            if (c.sentAt < startedAt || now - c.sentAt > Thresholds.CALL_FRESH_MS) continue
            if (c.uid == myId) {
                val queued = if (connected) "" else " No signal: it goes out if you're back online soon."
                add(AlertAction.Say("${c.kind.label} sent.$queued", vibrate = true))
                continue
            }
            add(
                AlertAction.Chime(
                    spoken = "${c.kind.spoken(c.name)} ${Geo.spoken(me, c.lat, c.lng)}".trim(),
                    title = "${c.name}: ${c.kind.label}",
                    text = Geo.describe(me, c.lat, c.lng) ?: "Tap to open Convoy",
                )
            )
        }
    }

    /** Tells the rider who called a halt as each friend's phone receives it. */
    fun onAcks(
        halts: List<Halt>,
        acks: Map<String, Map<String, Long>>,
        riders: Map<String, Rider>,
        myId: String?,
    ): List<AlertAction> = buildList {
        if (myId == null) return@buildList
        for (h in halts) {
            if (h.uid != myId || h.ts < startedAt - GRACE_MS) continue
            for (uid in acks[h.id]?.keys.orEmpty()) {
                if (uid == myId || !acksAnnounced.add("${h.id}/$uid")) continue
                // Without a ride running (an SOS reaches them too) the phone may be lying on a table.
                val who = riders[uid]?.let { if (it.riding) it.name else "${it.name}'s phone" } ?: "Someone"
                add(AlertAction.Say("$who got it.", vibrate = false))
            }
        }
    }

    /** A new destination or regroup point set by someone else during the ride. */
    fun onPlace(kind: PlaceKind, p: Place?, myId: String?, me: Fix?): List<AlertAction> {
        if (p == null) {
            placeSeen.remove(kind)
            return emptyList()
        }
        val previous = placeSeen.put(kind, p.ts)
        if (previous == p.ts || p.ts < startedAt || p.by == myId) return emptyList()
        val by = p.byName ?: "the group"
        return listOf(
            AlertAction.Chime(
                spoken = "New ${kind.spoken} from $by: ${RoutePlace.short(p.label)}. ${Geo.spoken(me, p.lat, p.lng)}".trim(),
                title = "New ${kind.spoken}: ${RoutePlace.short(p.label)}",
                text = "Set by $by. Open Convoy to navigate.",
            )
        )
    }

    // --- the route ---

    private val stopsSeen = mutableSetOf<String>()
    private val visitsSeen = mutableMapOf<Pair<String, String>, Long>()
    private var lastNext: RoutePlace? = null
    /** The stops I still had to get to when the route was last looked at, and whether it had a destination. */
    private var lastStops = emptyList<RoutePlace>()
    private var hadDest = false
    /** Leaving aside the regroup point, which can be anywhere along the way. */
    private fun nextOnRoute(route: Route, myId: String?) =
        myId?.let { route.ahead(it).firstOrNull { p -> p.kind != PlaceKind.REGROUP } }

    private fun noteProgress(route: Route, myId: String?) {
        lastNext = nextOnRoute(route, myId)
        lastStops = if (myId == null) emptyList() else route.ahead(myId).filter { it.kind == PlaceKind.STOP }
    }

    /**
     * The destination or the stops changed, once that has settled: a friend can change both in one go, and that's one
     * thing to hear. [mine]: I changed it myself just now.
     */
    fun onRoute(route: Route, myId: String?, me: Fix?, mine: Boolean): List<AlertAction> {
        val dest = route.places.firstOrNull { it.kind == PlaceKind.DEST }
        val had = hadDest
        val before = lastStops
        hadDest = dest != null
        val set = onPlace(PlaceKind.DEST, dest?.place, myId, me)
        // A stop that became the destination isn't lost.
        val lost = before.filter { route.find(it.id) == null }
        val gone = lost.filterNot { dest != null && it.distanceTo(dest.place.lat, dest.place.lng) <= Route.SAME_PLACE_M }
        val allGone = gone.isNotEmpty() && lost.size == before.size
        val nextGone = lost.any { it.id == lastNext?.id }
        // The new destination says it already.
        val stops = onStops(route, myId, me, mine || set.isNotEmpty() && (allGone || nextGone && gone.isEmpty()))
        return when {
            // Only one stop, and that's gone: its own name says more.
            route.places.none { !it.over && it.kind != PlaceKind.REGROUP } && (had || before.size > 1) ->
                if (mine) emptyList() else listOf(AlertAction.Chime("The route was cleared.", "The route was cleared", "Tap to open Convoy"))
            set.isNotEmpty() && allGone -> {
                val more = if (gone.size == 1) "The old stop is gone." else "The old stops are gone."
                set.filterIsInstance<AlertAction.Chime>().map { it.copy(spoken = "${it.spoken} $more", text = "$more ${it.text}") } + stops
            }
            else -> set + stops
        }
    }

    /**
     * The stops changed. A friend's new stop is announced, and so is any other change that leaves me with another
     * next stop, since the directions I'm following still go to the old one. [mine]: I changed it myself just now.
     */
    fun onStops(route: Route, myId: String?, me: Fix?, mine: Boolean): List<AlertAction> = buildList {
        val next = nextOnRoute(route, myId)
        val before = lastNext
        noteProgress(route, myId)
        val added = route.stops.filter { stopsSeen.add(it.id) && it.place.ts >= startedAt && it.place.by != myId }
        for (p in added) {
            val by = p.place.byName ?: "the group"
            val first = if (p.id == next?.id) " It's your next stop." else ""
            add(
                AlertAction.Chime(
                    spoken = "New stop from $by: ${p.shortLabel}. ${Geo.spoken(me, p.place.lat, p.place.lng)}".trim() + first,
                    title = "New stop: ${p.shortLabel}",
                    text = "Added by $by.$first Open Convoy to navigate.",
                )
            )
        }
        // My own progress also changes what's next; that's [onStop]'s to say.
        if (mine || added.isNotEmpty() || before?.kind != PlaceKind.STOP || before.id == next?.id) return@buildList
        val now = route.find(before.id)
        val said = next?.let(StopText::next)
        when {
            now == null -> add(
                AlertAction.Chime(
                    spoken = listOfNotNull("${before.shortLabel} was taken off the route.", said?.let { "$it." }).joinToString(" "),
                    title = "${before.shortLabel} is off the route", text = said ?: "Tap to open Convoy",
                )
            )
            myId != null && now.aheadOf(myId) && said != null -> add(
                AlertAction.Chime(spoken = "The order of the stops changed. $said.", title = said, text = "The order of the stops changed.")
            )
        }
    }

    /**
     * I got to a place, left it, or rode past. [route] already knows. Without a connection, nothing is said about
     * friends: where they were last heard of may be long out of date.
     */
    fun onStop(
        event: StopEvent, route: Route, riders: Map<String, Rider>, myId: String?, me: Fix?, connected: Boolean, now: Long,
    ): List<AlertAction> {
        val p = event.place
        val next = myId?.let { route.ahead(it).firstOrNull() }
        noteProgress(route, myId)
        val said = next?.let { "${StopText.next(it)}." }
        val spoken = when (event) {
            is StopEvent.Reached -> {
                // Set where I already was.
                if (p.place.by == myId && now - p.place.ts < HERE_ALREADY_MS) return emptyList()
                val missing = StopText.missing(p, riders, myId, now)
                val company = if (!connected) null else when (missing.size) {
                    0 -> if (StopText.others(riders, myId, now).isEmpty()) null else "Everyone's here."
                    1 -> "Waiting for ${missing[0].name}. ${Geo.spoken(me, missing[0].lat, missing[0].lng)}".trim()
                    else -> "Waiting for ${StopText.names(missing.map { it.name })}."
                }
                listOfNotNull("You've reached ${p.shortLabel}.", company)
            }
            is StopEvent.Left -> {
                if (p.kind == PlaceKind.DEST) return emptyList()
                val missing = StopText.missing(p, riders, myId, now).map { it.name }
                val behind = if (!connected) null else when (missing.size) {
                    0 -> null
                    1 -> "${missing[0]} hasn't reached ${p.shortLabel} yet."
                    else -> "${StopText.names(missing)} haven't reached ${p.shortLabel} yet."
                }
                listOfNotNull(said, behind)
            }
            is StopEvent.Passed -> listOfNotNull("You passed ${p.shortLabel}.", said)
        }
        return if (spoken.isEmpty()) emptyList() else listOf(AlertAction.Say(spoken.joinToString(" "), vibrate = true))
    }

    /** Friends getting to the group's places. Arrivals that only get through much later (no signal there) aren't news. */
    fun onVisits(route: Route, riders: Map<String, Rider>, myId: String?, now: Long): List<AlertAction> = buildList {
        for (p in route.places) for ((uid, visit) in p.visits) {
            val at = visit.at ?: continue
            if (uid == myId || visitsSeen.put(Route.key(p.kind, p.place) to uid, at) == at) continue
            if (at < startedAt || now - at > ARRIVAL_FRESH_MS || !visit.here) continue
            if (p.place.by == uid && at - p.place.ts < HERE_ALREADY_MS) continue // set where they already were
            val name = riders[uid]?.name ?: continue
            val all = myId != null && p.isHere(myId) && StopText.missing(p, riders, myId, now).isEmpty()
            add(
                AlertAction.Chime(
                    spoken = "$name reached ${p.shortLabel}." + if (all) " Everyone's here." else "",
                    title = "$name reached ${p.shortLabel}",
                    text = if (p.kind == PlaceKind.STOP) "Stop ${p.number}" else p.kind.label,
                    // Where I am too: the notification for the next place says who's missing.
                    notify = myId == null || !p.isHere(myId),
                )
            )
        }
    }

    // --- breaks ---

    /** How long I'd been on the road when last reminded. */
    private var remindedAtMs = 0L

    /**
     * Time for a break? Once after [everyMs] on the road, then every half hour until there's one. Only while riding:
     * someone who has just stopped needn't hear it.
     *
     * @param roadMs time on the road since the last break ([RideRecorder.onTheRoadMs]); null during one
     */
    fun checkBreak(roadMs: Long?, everyMs: Long, route: Route, myId: String?, me: Fix?, now: Long): List<AlertAction> {
        if (roadMs == null || roadMs < remindedAtMs) remindedAtMs = 0 // had one
        if (roadMs == null || everyMs <= 0 || roadMs < everyMs) return emptyList()
        if (remindedAtMs > 0 && roadMs < remindedAtMs + REMIND_AGAIN_MS) return emptyList()
        if (me == null || (me.speed ?: 0f) < 5f || now - me.time > 30_000) return emptyList()
        remindedAtMs = roadMs
        val next = myId?.let { route.ahead(it).firstOrNull { p -> p.kind != PlaceKind.DEST } }
        val where = next?.let { "${StopText.next(it)}, ${Geo.spoken(me, it.place.lat, it.place.lng)}" } ?: "Time to stop for one?"
        val hours = BreakText.hours(roadMs)
        return listOf(
            AlertAction.Chime(
                spoken = "You've been on the road for ${BreakText.spoken(roadMs)} without a break. $where",
                title = "$hours without a break",
                text = next?.let(StopText::next) ?: "Open Convoy and tap Break to ask your friends to stop.",
            )
        )
    }

    // --- fuel ---

    private var fuelNoted: Long? = null
    private var fuelLevel = FuelLevel.FINE
    /** When I stood still and was asked whether I'm filling up. */
    private var askedAtStop = 0L

    /**
     * My own tank: tells me once at 50 and 20 km, and when it should be empty. Also asks for the new number when I'm
     * standing somewhere that looks like a fuel stop.
     *
     * @param stillSince since when I've been in one spot
     * @param askedFor someone has asked for a fuel stop in the last half hour
     */
    fun checkFuel(fuel: Fuel?, riddenM: Double, stillSince: Long?, askedFor: Boolean, now: Long): List<AlertAction> {
        if (fuel == null) {
            fuelNoted = null
            return emptyList()
        }
        val left = fuel.leftKm(riddenM)
        val level = FuelLevel.of(left)
        if (fuel.at != fuelNoted) {
            fuelNoted = fuel.at
            // Filled in just now: they know. From a while before this ride, they may have forgotten.
            fuelLevel = if (fuel.at >= startedAt - JUST_FILLED_IN_MS) level else FuelLevel.FINE
        }
        val about = FuelText.about(left)
        if (level > fuelLevel) {
            fuelLevel = level
            return listOf(
                when (level) {
                    FuelLevel.EMPTY -> AlertAction.Chime(
                        "By Convoy's count your tank is empty. If you've filled up, tell Convoy.",
                        "Your tank should be empty", "Filled up? Tap to update it.", fuel = true,
                    )
                    FuelLevel.VERY_LOW -> AlertAction.Chime(
                        "Only about $about kilometers of fuel left. Look for a petrol pump.",
                        "Fuel for about $about km", "Tap to find a petrol pump", fuel = true,
                    )
                    else -> AlertAction.Chime(
                        "You have fuel for about $about kilometers.", "Fuel for about $about km", "Tap to find a petrol pump, or to update it", fuel = true,
                    )
                }
            )
        }
        val fuelStop = stillSince != null && now - stillSince >= FUEL_STOP_MS && (askedFor || level > FuelLevel.FINE)
        if (fuelStop && askedAtStop != stillSince && fuel.at < stillSince) {
            askedAtStop = stillSince
            return listOf(
                AlertAction.Chime("If you're filling up, tell Convoy how much is in the tank.", "Filling up?", "Tap to update your fuel", fuel = true)
            )
        }
        return emptyList()
    }

    private val friendsFuel = mutableMapOf<String, FuelLevel>()

    /** A friend's tank is getting low: told once at 50 and 20 km, again after they've filled up. */
    fun checkFriendsFuel(riders: Map<String, Rider>, myId: String?, now: Long): List<AlertAction> = buildList {
        for (r in riders.values) {
            val left = r.fuelKm
            if (r.uid == myId || !r.riding || now - r.ts > Thresholds.STALE_MS || left == null) continue
            val level = FuelLevel.of(left.toDouble())
            val before = friendsFuel.put(r.uid, level) ?: FuelLevel.FINE
            if (level > before) {
                add(AlertAction.Chime("${r.name} has fuel for about $left kilometers.", "${r.name}: fuel for about $left km", "Plan a petrol pump soon"))
            }
        }
    }

    /** Runs every few seconds: has anyone stopped for a while, or drifted far away? Stopping at one of [places] is what they're for. */
    fun checkRiders(
        riders: Map<String, Rider>, myId: String?, me: Fix?, now: Long, places: List<RoutePlace> = emptyList(),
    ): List<AlertAction> = buildList {
        if (me == null) return@buildList
        val iAmMoving = (me.speed ?: 0f) > 5f && now - me.time < 30_000
        for (r in riders.values) {
            if (r.uid == myId || !r.riding || r.lat == null || r.lng == null) continue
            if (now - r.ts > Thresholds.STALE_MS) continue
            val d = Geo.distanceM(me.lat, me.lng, r.lat, r.lng)

            // Only alert about a gap after they've been close, so a friend still on the way
            // to the meeting point doesn't set it off.
            if (d < Thresholds.GAP_REARM_M) {
                gapArmed[r.uid] = true
            } else if (d > Thresholds.GAP_ALERT_M && gapArmed[r.uid] == true) {
                gapArmed[r.uid] = false
                add(
                    AlertAction.Chime(
                        spoken = "${r.name} is ${Geo.spoken(me, r.lat, r.lng)}",
                        title = "${r.name} is far from you",
                        text = Geo.describe(me, r.lat, r.lng) ?: "",
                    )
                )
            }

            // Stopped while I'm still riding: maybe a breakdown or a fall. Once per stop.
            val since = r.stillSince
            if (since != null && iAmMoving && now - since > Thresholds.STOPPED_ALERT_MS &&
                stopAnnounced[r.uid] != since && places.none { it.distanceTo(r.lat, r.lng) <= StopWatch.PARKED_M }
            ) {
                stopAnnounced[r.uid] = since
                val mins = (now - since) / 60_000
                add(
                    AlertAction.Alarm(
                        spoken = "${r.name} has been stopped for $mins minutes, ${Geo.spoken(me, r.lat, r.lng)}",
                        urgent = false,
                        title = "${r.name} has stopped",
                        text = listOfNotNull("For $mins min", Geo.describe(me, r.lat, r.lng)).joinToString(", "),
                    )
                )
            }
        }
    }
}
