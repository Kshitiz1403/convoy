package app.convoy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MIN = 60_000L
private const val HOUR = 60 * MIN

/** The group's route: the order of the stops, when a rider gets to one and leaves it, and what everyone hears. */
class StopsTest {
    @Test fun `an address gets short, a name stays whole`() {
        assertEquals("Karla Caves", RoutePlace.short("Karla Caves, Ekvira Devi Road, Karla, Lonavala, Maharashtra, India"))
        assertEquals("Shell, Somatane Phata", RoutePlace.short("Shell, Somatane Phata"))
        assertEquals("Lonavala, Pune", RoutePlace.short("Lonavala, Pune, Maharashtra 410401"))
        assertEquals("its first part, however long", "Mahatma Society Club and Community Hall", RoutePlace.short("Mahatma Society Club and Community Hall, Pune"))
    }

    private val t0 = 1_765_000_000_000L
    private var now = t0
    private val start = t0 - HOUR

    /** [km] north of the start of a straight road. */
    private fun lat(km: Double) = 18.0 + km / 111.195
    private fun at(km: Double) = Spot(lat(km), 73.8)
    private fun stop(id: String, km: Double, order: Double, by: String = "asha", ts: Long = start - HOUR) =
        Place(lat(km), 73.8, id.replaceFirstChar { it.uppercase() }, by, by.replaceFirstChar { it.uppercase() }, ts, id, order)

    private val tea = stop("tea", 10.0, 1.0)
    private val fuel = stop("fuel", 20.0, 2.0)
    private val view = stop("view", 30.0, 3.0)
    private val end = Place(lat(40.0), 73.8, "Lonavala", "asha", "Asha", start)

    /** What's in the database, with "me" riding. */
    private var dest: Place? = end
    private var regroup: Place? = null
    private var stops = listOf(tea, fuel, view)
    private val visits = mutableMapOf<String, MutableMap<String, Visit>>()
    private fun route() = Route.of(dest, regroup, stops, visits, now)
    private fun visit(p: RoutePlace, v: Visit, uid: String = "me") { visits.getOrPut(Route.key(p.kind, p.place)) { mutableMapOf() }[uid] = v }
    private fun visit(id: String, v: Visit, uid: String = "me") = visit(route().find(id)!!, v, uid)
    private fun ahead(uid: String = "me") = route().ahead(uid).map { it.id }

    private val watch = StopWatch()
    private val happened = mutableListOf<String>()
    private var stillSince = t0
    private var lastKm = 0.0

    /** A fix [seconds] after the last one. Does what the ride service does with what comes of it. */
    private fun fix(km: Double, speed: Float = 14f, seconds: Int = 3): StopEvent? {
        now += seconds * 1000L
        if (Math.abs(km - lastKm) > 0.05) { stillSince = now; lastKm = km }
        val e = watch.onFix(route(), "me", lat(km), 73.8, speed, now - stillSince) ?: return null
        happened += "${e.javaClass.simpleName} ${e.place.id}"
        when (e) {
            is StopEvent.Reached -> {
                e.leaving?.let { visit(it, it.visits.getValue("me").copy(left = now)) }
                e.skipped.forEach { visit(it, Visit(left = now)); happened += "skipped ${it.id}" }
                visit(e.place, Visit(at = now))
            }
            is StopEvent.Left -> visit(e.place, e.place.visits.getValue("me").copy(left = now))
            is StopEvent.Passed -> visit(e.place, Visit(left = now))
        }
        return e
    }

    private fun ride(from: Double, to: Double, speed: Float = 14f) {
        val steps = (Math.abs(to - from) / 0.05).toInt()
        for (i in 0..steps) fix(from + (to - from) * i / steps, speed)
    }
    private fun park(km: Double, minutes: Int) = repeat(minutes * 20) { fix(km, speed = 0f) }

    // --- on the way ---

    @Test fun `stop by stop to the destination`() {
        ride(0.0, 10.0)
        assertEquals("not yet: still riding", emptyList<String>(), happened)
        park(10.0, 15)
        assertEquals("tea", route().at("me")?.id)
        assertEquals(listOf("fuel", "view", "dest"), ahead())
        ride(10.0, 20.0)
        park(20.0, 5)
        ride(20.0, 30.0)
        park(30.0, 5)
        ride(30.0, 40.0)
        park(40.0, 5)
        assertEquals(
            listOf("Reached tea", "Left tea", "Reached fuel", "Left fuel", "Reached view", "Left view", "Reached dest"), happened,
        )
        assertEquals("dest", route().at("me")?.id)
        assertTrue(ahead().isEmpty())
    }

    @Test fun `riding past without stopping moves on`() {
        ride(0.0, 12.0)
        assertEquals(listOf("Passed tea"), happened)
        assertEquals(listOf("fuel", "view", "dest"), ahead())
        assertNull(visits["tea"]!!["me"]!!.at)
    }

    @Test fun `parked a little way off the pin counts after a minute`() {
        ride(0.0, 9.75)
        park(9.75, 2)
        assertEquals(listOf("Reached tea"), happened)
    }

    @Test fun `a traffic jam half a kilometre before it doesn't`() {
        ride(0.0, 9.5)
        park(9.5, 20)
        assertTrue(happened.isEmpty())
    }

    @Test fun `walking around at the stop isn't leaving`() {
        ride(0.0, 10.0)
        park(10.0, 5)
        ride(10.0, 10.3, speed = 2f)
        park(10.3, 5)
        ride(10.3, 10.0, speed = 2f)
        assertEquals(listOf("Reached tea"), happened)
    }

    @Test fun `stopping at a later stop leaves out the ones before it, but not the regroup point`() {
        regroup = Place(lat(35.0), 73.8, "Toll", "ravi", "Ravi", start)
        stops = listOf(tea.copy(lng = 73.9), fuel, view) // 10 km off the road they take
        ride(0.0, 20.0)
        park(20.0, 3)
        assertEquals(listOf("Reached fuel", "skipped tea"), happened)
        assertEquals(listOf("regroup", "view", "dest"), ahead())
    }

    @Test fun `there and back - passing a stop that's for the way back doesn't count`() {
        dest = end.copy(lat = lat(0.0))
        stops = listOf(view, tea.copy(order = 4.0))
        ride(0.0, 30.0)
        assertEquals("nothing on the way out", emptyList<String>(), happened)
        park(30.0, 10)
        ride(30.0, 10.0)
        park(10.0, 10)
        ride(10.0, 0.0)
        park(0.0, 3)
        assertEquals(listOf("Reached view", "Left view", "Reached tea", "Left tea", "Reached dest"), happened)
    }

    @Test fun `a round trip doesn't begin by arriving`() {
        dest = end.copy(lat = lat(0.0))
        stops = emptyList()
        park(0.0, 10)
        assertTrue(happened.isEmpty())
        ride(0.0, 2.0)
        ride(2.0, 0.0)
        park(0.0, 2)
        assertEquals(listOf("Reached dest"), happened)
    }

    @Test fun `setting off from the first stop, where everyone met`() {
        stops = listOf(stop("meet", 0.0, 0.5)) + stops
        fix(0.0, speed = 0f)
        assertEquals(listOf("Reached meet"), happened)
        ride(0.0, 1.0)
        assertEquals(listOf("Reached meet", "Left meet"), happened)
    }

    @Test fun `two places close together - only when they go over to the other one`() {
        stops = listOf(tea, stop("pump", 10.25, 1.5), fuel)
        ride(0.0, 10.0)
        park(10.0, 20)
        assertEquals(listOf("Reached tea"), happened)
        ride(10.0, 10.25, speed = 2f)
        park(10.25, 5)
        assertEquals(listOf("Reached tea", "Reached pump"), happened)
        assertFalse("tea is behind them", visits["tea"]!!["me"]!!.here)
        assertEquals(listOf("fuel", "dest"), ahead())
    }

    @Test fun `a ride picked up again at the stop doesn't arrive twice`() {
        visit("tea", Visit(at = now - 40 * MIN))
        park(10.0, 10)
        assertTrue(happened.isEmpty())
        ride(10.0, 11.0)
        assertEquals(listOf("Left tea"), happened)
    }

    @Test fun `put back after being skipped`() {
        visit("tea", Visit(left = now))
        assertEquals(listOf("fuel", "view", "dest"), ahead())
        visits["tea"]!!.remove("me")
        assertEquals("tea", ahead().first())
    }

    // --- everyone on their own way ---

    @Test fun `friends are each on their own way`() {
        visit("tea", Visit(now - 30 * MIN, now - 5 * MIN), "ravi")
        assertEquals("fuel", ahead("ravi").first())
        assertEquals("tea", ahead("me").first())
    }

    @Test fun `once the group left a stop two hours ago it's on nobody's way`() {
        visit("tea", Visit(now - 30 * MIN, now - 5 * MIN), "ravi")
        now += 2 * HOUR
        assertEquals("fuel", ahead("me").first())
        assertTrue(route().find("tea")!!.over)
    }

    @Test fun `two hours at a stop is fine`() {
        visit("tea", Visit(now), "ravi")
        now += 3 * HOUR
        assertEquals("tea", ahead("me").first())
        assertEquals("tea", route().at("ravi")?.id)
    }

    @Test fun `the next day, where the ride ended isn't where they are`() {
        visit("view", Visit(now))
        visit(route().find("dest")!!, Visit(now))
        now += 13 * HOUR
        assertNull(route().at("me"))
        assertTrue("dest" in ahead())
    }

    @Test fun `old stops are tidied away, planned ones stay`() {
        visit("tea", Visit(now - 13 * HOUR, now - 12 * HOUR - MIN), "ravi")
        visit("fuel", Visit(now - 12 * HOUR - MIN), "ravi") // ended the ride there
        visit("view", Visit(left = now - 20 * HOUR), "ravi") // skipped: nobody has been there
        assertEquals(setOf("tea", "fuel"), Route.old(visits, now))
    }

    @Test fun `a regroup point from yesterday is on nobody's way`() {
        regroup = Place(lat(35.0), 73.8, "Toll", "ravi", "Ravi", now)
        assertEquals("regroup", ahead().first())
        now += 13 * HOUR
        assertEquals("tea", ahead().first())
    }

    @Test fun `the same destination set again is a new one`() {
        visit(route().find("dest")!!, Visit(now))
        assertEquals("dest", route().at("me")?.id)
        dest = end.copy(ts = now + HOUR)
        assertNull(route().at("me"))
        dest = end.copy(lat = lat(50.0))
        assertNull(route().at("me"))
    }

    // --- the order ---

    private fun added(km: Double, from: Spot? = at(0.0)): List<String> {
        val order = route().orderFor(at(km), from)
        return Route.of(dest, null, stops + stop("new", km, order), visits, now).stops.map { it.id }
    }

    @Test fun `a new stop goes where it's on the way`() {
        assertEquals(listOf("new", "tea", "fuel", "view"), added(5.0))
        assertEquals(listOf("tea", "new", "fuel", "view"), added(15.0))
        assertEquals(listOf("tea", "fuel", "view", "new"), added(35.0))
        assertEquals("without knowing where I am", listOf("new", "tea", "fuel", "view"), added(5.0, from = null))
    }

    @Test fun `without a destination too`() {
        dest = null
        assertEquals(listOf("tea", "fuel", "view", "new"), added(50.0))
        assertEquals(listOf("tea", "new", "fuel", "view"), added(12.0))
        stops = emptyList()
        assertEquals(listOf("new"), added(12.0))
    }

    @Test fun `never before a stop someone has been to`() {
        visit("fuel", Visit(now), "ravi")
        assertEquals(listOf("tea", "fuel", "new", "view"), added(5.0))
    }

    @Test fun `there and back, stops stay in the order they were added`() {
        dest = end.copy(lat = lat(0.0))
        stops = listOf(view)
        assertEquals(listOf("view", "new"), added(10.0))
    }

    @Test fun `nine at a time, not counting those the group has long left`() {
        stops = (1..9).map { stop("s$it", it.toDouble(), it.toDouble()) }
        assertTrue(route().full)
        visit("s1", Visit(now - 4 * HOUR, now - 3 * HOUR), "ravi")
        assertFalse(route().full)
    }

    @Test fun `stops added by two people at once still have the same order on every phone`() {
        stops = listOf(tea.copy(id = "b"), fuel.copy(id = "a", order = 1.0))
        assertEquals(listOf("a", "b"), route().stops.map { it.id })
        stops = stops.reversed()
        assertEquals(listOf("a", "b"), route().stops.map { it.id })
        assertEquals(listOf(1, 2), route().stops.map { it.number })
    }

    @Test fun `a ride is named after the last place it got to, on a round trip not after home`() {
        fun named(from: Double, to: Double, places: List<Place>) =
            RideNames.place((0..20).map { TrailPoint(lat(from + (to - from) * it / 20), 73.8, now + it * MIN) }, places)
        assertEquals("Lonavala", named(0.0, 40.0, stops + end))
        assertEquals("didn't get that far", "Fuel", named(0.0, 25.0, stops + end))
        val home = end.copy(lat = lat(0.0), label = "Home")
        assertEquals("Fuel", named(0.0, 25.0, stops + home))
        assertEquals("Home", named(25.0, 0.0, listOf(home)))
        assertEquals("nothing else to call it", "Home", named(0.0, 5.0, stops + home))
    }

    // --- what's said ---

    private fun rider(uid: String, km: Double, riding: Boolean = true, age: Long = 0, still: Long? = null) =
        Rider(uid, uid.replaceFirstChar { it.uppercase() }, lat(km), 73.8, 0.0, 80, now - age, still, riding)
    private fun riders(vararg r: Rider) = r.associateBy { it.uid }
    private fun me(km: Double) = Fix(lat(km), 73.8, speed = 0f, time = now)
    private val engine = AlertEngine(start)

    private fun said(e: StopEvent, km: Double, riders: Map<String, Rider>, connected: Boolean = true) =
        engine.onStop(e, route(), riders, "me", me(km), connected, now).map { (it as AlertAction.Say).spoken }

    @Test fun `on arrival it says who to wait for`() {
        val tea = route().find("tea")!!
        visit("tea", Visit(now))
        val arrived = StopEvent.Reached(tea)
        assertEquals(listOf("You've reached Tea."), said(arrived, 10.0, riders(rider("zoya", 0.0, riding = false))))
        assertEquals(listOf("You've reached Tea. Waiting for Ravi. 4.0 kilometers away."), said(arrived, 10.0, riders(rider("ravi", 6.0))))
        assertEquals(listOf("You've reached Tea. Waiting for Meera and Ravi."), said(arrived, 10.0, riders(rider("ravi", 6.0), rider("meera", 5.0))))
        visit("tea", Visit(now - MIN), "ravi")
        assertEquals(listOf("You've reached Tea. Everyone's here."), said(arrived, 10.0, riders(rider("ravi", 10.0))))
        // Meera's Convoy is older and doesn't say she's there; Kabir's phone went quiet an hour ago.
        assertEquals(
            listOf("You've reached Tea. Everyone's here."),
            said(arrived, 10.0, riders(rider("ravi", 10.0), rider("meera", 10.1), rider("kabir", 2.0, age = HOUR))),
        )
    }

    @Test fun `setting off it says where to, and who's not there yet`() {
        visit("tea", Visit(now - 20 * MIN, now))
        val left = StopEvent.Left(route().find("tea")!!)
        assertEquals(listOf("Next stop: Fuel."), said(left, 10.6, riders()))
        assertEquals(listOf("Next stop: Fuel. Ravi hasn't reached Tea yet."), said(left, 10.6, riders(rider("ravi", 6.0))))
        assertEquals(listOf("You passed Tea. Next stop: Fuel."), said(StopEvent.Passed(route().find("tea")!!), 12.0, riders()))
        stops = listOf(tea)
        assertEquals(listOf("Next: Lonavala."), said(left, 10.6, riders()))
        dest = null
        assertEquals(emptyList<String>(), said(left, 10.6, riders()))
    }

    @Test fun `without signal it doesn't claim to know who's there`() {
        visit("tea", Visit(now - 20 * MIN), "ravi") // and may have left since
        visit("tea", Visit(now))
        val tea = route().find("tea")!!
        val friends = riders(rider("ravi", 10.0), rider("meera", 5.0))
        assertEquals(listOf("You've reached Tea."), said(StopEvent.Reached(tea), 10.0, friends, connected = false))
        assertEquals("Next stop: Fuel", NextPrompt.of(route(), friends, "me", false, now)!!.text)
        visit("tea", Visit(now - MIN, now))
        assertEquals(listOf("Next stop: Fuel."), said(StopEvent.Left(tea), 10.6, friends, connected = false))
    }

    @Test fun `regroup here, where I am, says nothing to me`() {
        regroup = Place(lat(3.0), 73.8, "Here", by = "me", byName = "Me", ts = now - 2_000)
        val p = route().find("regroup")!!
        visit(p, Visit(now))
        assertEquals(emptyList<String>(), said(StopEvent.Reached(p), 3.0, riders(rider("ravi", 1.0))))
        assertTrue("nor to friends", engine.onVisits(route(), riders(rider("me", 3.0)), "ravi", now).isEmpty())
    }

    @Test fun `friends' arrivals are announced once, and only while they're news`() {
        val riders = riders(rider("ravi", 10.0), rider("meera", 5.0))
        visit("tea", Visit(now - 5_000), "ravi")
        val chime = engine.onVisits(route(), riders, "me", now).single() as AlertAction.Chime
        assertEquals("Ravi reached Tea.", chime.spoken)
        assertTrue(chime.notify)
        assertTrue(engine.onVisits(route(), riders, "me", now).isEmpty())
        visit("tea", Visit(now - 5_000))
        visit("tea", Visit(now), "meera")
        val last = engine.onVisits(route(), riders, "me", now).single() as AlertAction.Chime
        assertEquals("Meera reached Tea. Everyone's here.", last.spoken)
        assertFalse("the notification I have there says so", last.notify)
        visit("fuel", Visit(now - 10 * MIN), "ravi") // only got through now
        assertTrue(engine.onVisits(route(), riders, "me", now).isEmpty())
        val late = AlertEngine(startedAt = now + 1)
        assertTrue("before my ride began", late.onVisits(route(), riders, "me", now).isEmpty())
    }

    private fun onStops(mine: Boolean = false, km: Double = 5.0) =
        engine.onStops(route(), "me", me(km), mine).map { (it as AlertAction.Chime).spoken }

    @Test fun `a friend's new stop is announced, and whether it's next`() {
        assertEquals("what was there before", emptyList<String>(), onStops())
        stops = stops + stop("cafe", 8.0, 0.5, by = "ravi", ts = now)
        assertEquals(listOf("New stop from Ravi: Cafe. 3.0 kilometers away. It's your next stop."), onStops())
        assertEquals(emptyList<String>(), onStops())
        stops = stops + stop("dam", 35.0, 5.0, by = "ravi", ts = now)
        assertEquals(listOf("New stop from Ravi: Dam. 30.0 kilometers away."), onStops())
        stops = stops + stop("mine", 36.0, 6.0, by = "me", ts = now)
        assertEquals(emptyList<String>(), onStops(mine = true))
    }

    @Test fun `my next stop changing is announced, unless I did it`() {
        onStops()
        stops = listOf(fuel, view)
        assertEquals(listOf("Tea was taken off the route. Next stop: Fuel."), onStops())
        stops = listOf(fuel.copy(order = 9.0), view)
        assertEquals(listOf("The order of the stops changed. Next stop: View."), onStops())
        stops = listOf(fuel, view)
        assertEquals(emptyList<String>(), onStops(mine = true))
        stops = listOf(fuel) // not my next one: no need to say
        assertEquals(emptyList<String>(), onStops())
    }

    // --- another destination, or none ---

    private fun onRoute(mine: Boolean = false, km: Double = 5.0) =
        engine.onRoute(route(), "me", me(km), mine).map { (it as AlertAction.Chime).spoken }
    private fun newEnd(km: Double = 50.0, by: String = "ravi") = Place(lat(km), 73.8, "Fort", by, "Ravi", now)

    @Test fun `another destination, with the stops as they were, is one thing to hear`() {
        dest = end.copy(ts = start - HOUR)
        assertEquals("what was there before", emptyList<String>(), onRoute())
        dest = newEnd()
        assertEquals(listOf("New destination from Ravi: Fort. 45.0 kilometers away."), onRoute())
        assertEquals(emptyList<String>(), onRoute())
    }

    @Test fun `a new trip is one thing to hear as well`() {
        onRoute()
        dest = newEnd()
        stops = emptyList()
        assertEquals(listOf("New destination from Ravi: Fort. 45.0 kilometers away. The old stops are gone."), onRoute())
    }

    @Test fun `stops I'd been to already aren't missed`() {
        for (id in listOf("tea", "fuel", "view")) visit(id, Visit(now - 20 * MIN, now - 10 * MIN))
        onRoute()
        dest = newEnd()
        stops = emptyList()
        assertEquals(listOf("New destination from Ravi: Fort. 45.0 kilometers away."), onRoute())
    }

    @Test fun `ending at my next stop doesn't take it off the route`() {
        onRoute()
        dest = newEnd(10.05)
        stops = listOf(fuel, view)
        assertEquals(listOf("New destination from Ravi: Fort. 5.0 kilometers away."), onRoute())
    }

    @Test fun `a new destination and a new stop are two things`() {
        onRoute()
        dest = newEnd()
        stops = listOf(stop("cafe", 8.0, 1.0, by = "ravi", ts = now))
        assertEquals(
            listOf("New destination from Ravi: Fort. 45.0 kilometers away. The old stops are gone.", "New stop from Ravi: Cafe. 3.0 kilometers away. It's your next stop."),
            onRoute(),
        )
    }

    @Test fun `the route cleared`() {
        onRoute()
        dest = null
        stops = emptyList()
        assertEquals(listOf("The route was cleared."), onRoute())
        assertEquals(emptyList<String>(), onRoute())
        dest = end
        onRoute()
        dest = null
        assertEquals("by me", emptyList<String>(), onRoute(mine = true))
    }

    @Test fun `the last stop taken off has a name`() {
        dest = null
        stops = listOf(tea)
        onRoute()
        stops = emptyList()
        assertEquals(listOf("Tea was taken off the route."), onRoute())
    }

    @Test fun `what's still to come, for me or a friend`() {
        val gone = Visit(now - 20 * MIN, now - 10 * MIN)
        visit("tea", gone)
        visit("tea", gone, "ravi")
        visit("fuel", gone)
        fun toCome(vararg uids: String) = route().toCome(uids.toList()).map { it.id }
        assertEquals(listOf("view"), toCome("me"))
        assertEquals("Ravi hasn't been to Fuel", listOf("fuel", "view"), toCome("me", "ravi"))
        assertEquals("Meera to none", listOf("tea", "fuel", "view"), toCome("me", "meera"))
        now += 3 * HOUR
        assertEquals("long left by the group", listOf("view"), toCome("me", "meera"))
    }

    @Test fun `the stops that stay, in words`() {
        fun words(n: Int) = StopText.staying(route().let { r -> (r.stops + r.stops).take(n) })
        assertEquals("Tea stays on the way", words(1))
        assertEquals("Tea and Fuel stay on the way", words(2))
        assertEquals("Tea, Fuel and View stay on the way", words(3))
        assertEquals("Tea, Fuel and 3 more stay on the way", words(5))
    }

    private fun finished(vararg r: Rider) = Route.finishedAt(dest!!, regroup, stops, visits, r.toList(), now)

    @Test fun `a route is done with twelve hours after somebody got to its end`() {
        assertNull("nobody has been there", finished())
        val there = now
        visit("dest", Visit(there), "ravi")
        now += 12 * HOUR
        assertNull("not yet", finished())
        now += MIN
        assertEquals(there, finished())
        assertEquals(there, finished(rider("ravi", 40.0, riding = false)))
        assertNull("somebody is riding", finished(rider("ravi", 40.0)))
        assertEquals("a phone that died on the way", there, finished(rider("ravi", 40.0, age = 13 * HOUR)))
    }

    @Test fun `but not a plan, a tour that stops for the night, or a route that's been added to`() {
        visit("tea", Visit(now, now), "ravi")
        visit("fuel", Visit(now, now), "ravi")
        now += 14 * HOUR
        assertNull("not at its end yet", finished())
        visit("dest", Visit(now - 13 * HOUR, now - 13 * HOUR + MIN), "ravi")
        assertTrue(finished() != null)
        stops = stops + stop("new", 50.0, 4.0, ts = now - HOUR)
        assertNull("a stop for the next trip", finished())
        stops = stops.dropLast(1)
        dest = end.copy(ts = now - HOUR)
        assertNull("the same place, for the next trip", finished())
    }

    @Test fun `rode past the end or skipped it isn't getting there`() {
        visit("dest", Visit(left = now), "ravi")
        now += 14 * HOUR
        assertNull(finished())
    }

    @Test fun `moving on myself isn't a change of the route`() {
        onStops()
        visit("tea", Visit(now - 20 * MIN, now))
        said(StopEvent.Left(route().find("tea")!!), 10.6, riders())
        stops = stops + stop("mine", 36.0, 6.0, by = "me", ts = now)
        assertEquals(emptyList<String>(), onStops())
    }

    @Test fun `nobody is reported as stopped at a stop`() {
        val moving = Fix(lat(8.0), 73.8, speed = 14f, bearing = 0f, time = now)
        val waiting = riders(rider("ravi", 10.1, still = now - 10 * MIN))
        assertTrue(engine.checkRiders(waiting, "me", moving, now, route().places).isEmpty())
        val stuck = riders(rider("ravi", 9.0, still = now - 10 * MIN))
        assertTrue(engine.checkRiders(stuck, "me", moving, now, route().places).single() is AlertAction.Alarm)
    }

    @Test fun `the notification leads to the next place`() {
        fun prompt(vararg r: Rider) = NextPrompt.of(route(), riders(*r), "me", true, now)!!
        assertEquals("Next stop: Tea", prompt().title)
        visit("tea", Visit(now))
        val p = prompt(rider("ravi", 6.0))
        assertEquals(listOf("You're at Tea", "Waiting for Ravi. Next stop: Fuel", "fuel"), listOf(p.title, p.text, p.go.id))
        assertEquals("Next stop: Fuel", prompt().text)
        stops = listOf(tea)
        dest = null
        assertNull("nowhere to go from here", NextPrompt.of(route(), emptyMap(), "me", true, now))
    }
}
