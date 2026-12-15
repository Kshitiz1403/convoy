package app.convoy

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

private const val MIN = 60_000L

/** Arrival times between two requests, and when a new request is worth it. */
class EtaTest {
    private val t0 = 1_765_000_000_000L
    /** [km] north of the start; a straight road with the place 40 km up it. */
    private fun at(km: Double) = Spot(18.0 + km / 111.195, 73.8)
    private val place = at(40.0)
    /** An hour for 48 km of road. */
    private val hour = Eta(at(0.0), place, RoadTrip(3_600, 48_000.0), t0)
    private fun minutesLeft(e: Eta, km: Double, afterMin: Int) = e.secondsLeft(at(km), t0 + afterMin * MIN) / 60

    // --- what's left of a trip ---

    @Test fun `counts down while riding`() = assertEquals(50, minutesLeft(hour, km = 6.5, afterMin = 10))

    @Test fun `standing still, the time left stays the same`() = assertEquals(60, minutesLeft(hour, km = 0.0, afterMin = 10))

    @Test fun `a stop on the way isn't counted as riding`() {
        // 5 km at 48 km/h of road is about 6 to 9 minutes; the other 20 were tea.
        val left = minutesLeft(hour, km = 5.0, afterMin = 29)
        assertTrue("left $left", left in 50..54)
    }

    @Test fun `never sooner than the straight line there`() {
        // Half an hour after it should have been over, still 20 km to go.
        assertEquals(24, minutesLeft(hour, km = 20.0, afterMin = 90)) // 20 km at 48 km/h is 25
    }

    @Test fun `the distance left shrinks along with the time`() =
        assertEquals(40_000.0, hour.metersLeft(at(6.5), t0 + 10 * MIN), 100.0)

    // --- when to ask ---

    private val asked = mutableListOf<Pair<List<Spot>, Spot>>()
    private var answer: (Spot) -> RoadTrip? = { RoadTrip(3_600, 48_000.0) }
    private var offline = false
    private val book = EtaBook { from, to ->
        asked += from to to
        if (offline) throw IOException("offline")
        from.map { answer(it) }
    }

    private fun update(
        min: Int, km: Double = 0.0, friends: Map<String, Spot> = emptyMap(),
        places: Map<String, Spot> = mapOf("dest" to place), mode: Any = "bike", sec: Int = 0, legs: Set<Leg> = emptySet(),
    ) = runBlocking {
        book.update(Trips(places, places.mapValues { friends + ("me" to at(km)) }, legs), mode, t0 + min * MIN + sec * 1000)
    }

    private val dest get() = book.times.value.to.getValue("dest")

    @Test fun `asks once, then not again while it would tell nothing new`() {
        for (m in 0..5) update(m, km = m * 0.8)
        assertEquals(1, asked.size)
        assertEquals(3_600, dest.etas.getValue("me").trip.seconds)
    }

    @Test fun `a long way out it asks every 6 minutes or so, then every 5`() {
        update(0)
        for (m in 1..20) update(m, km = m * 0.65)
        assertTrue("asked ${asked.size} times in 20 minutes", asked.size in 3..5)
    }

    @Test fun `several hours out, every 15 minutes is enough`() {
        answer = { RoadTrip(5 * 3_600, 250_000.0) }
        for (m in 0..60) update(m, km = m * 0.5)
        assertEquals(5, asked.size) // 0, 15, 30, 45, 60
    }

    @Test fun `standing still it only checks the traffic now and then`() {
        for (m in 0..29) update(m)
        assertEquals(2, asked.size)
    }

    @Test fun `friends' times are added when they're looked at, without asking for mine again`() {
        update(0)
        update(1, friends = mapOf("ravi" to at(-2.0), "meera" to at(3.0)))
        assertEquals(2, asked.size)
        assertEquals(listOf(at(-2.0), at(3.0)), asked[1].first)
        assertEquals(setOf("me", "ravi", "meera"), dest.etas.keys)
    }

    @Test fun `a new destination starts over at once`() {
        update(0)
        val goa = at(400.0)
        update(1, places = mapOf("dest" to goa))
        assertEquals(goa, asked.last().second)
        assertEquals(goa, dest.etas.getValue("me").to)
    }

    @Test fun `removing the destination removes its times`() {
        update(0)
        update(1, places = emptyMap())
        assertTrue(book.times.value.to.isEmpty())
        assertEquals(1, asked.size)
    }

    @Test fun `the ways between places are asked for once an hour`() {
        val legs = setOf(Leg(at(40.0), at(60.0)), Leg(at(60.0), at(80.0)))
        for (m in 0..119) update(m, km = 39.9, legs = legs)
        assertEquals(4, asked.size)
        assertEquals(legs, book.times.value.legs.keys)
    }

    @Test fun `offline the ways between places are kept, and tried again every minute`() {
        val leg = Leg(at(40.0), at(60.0))
        update(0, km = 39.9, legs = setOf(leg))
        offline = true
        for (s in 0..120 step 5) update(60, km = 39.9, sec = s, legs = setOf(leg))
        assertEquals("the first, then at 0, 60 and 120 s", 4, asked.size)
        assertTrue(book.times.value.legsFailed)
        assertEquals(3_600L, book.times.value.legs.getValue(leg)?.seconds)
    }

    @Test fun `two places next to each other need no asking`() {
        update(0, km = 39.9, legs = setOf(Leg(at(40.0), at(40.1))))
        assertTrue(asked.isEmpty())
        assertEquals(0L, book.times.value.legs.values.single()?.seconds)
    }

    @Test fun `switching between bike and car starts over`() {
        update(0)
        update(1, mode = "car")
        assertEquals(2, asked.size)
    }

    @Test fun `nothing is asked for someone who's there`() {
        update(0, km = 39.9)
        assertTrue(asked.isEmpty())
    }

    @Test fun `offline it tries again every minute, keeping the last times`() {
        update(0)
        offline = true
        for (s in 0..120 step 5) update(8, km = 6.0, sec = s)
        assertEquals("the first, then at 0, 60 and 120 s", 4, asked.size)
        assertTrue(dest.failed)
        assertEquals(3_600, dest.etas.getValue("me").trip.seconds)
        offline = false
        update(12, km = 7.0)
        assertTrue(!dest.failed)
    }

    @Test fun `no road there is remembered too`() {
        answer = { null }
        for (m in 0..10) update(m, km = m * 0.8)
        assertEquals(1, asked.size)
        assertEquals(setOf("me"), dest.noRoad)
        assertNull(dest.etas["me"])
    }

    // --- what's shown ---

    private fun rider(uid: String, km: Double?, riding: Boolean = true, age: Long = 0) =
        Rider(uid, uid.replaceFirstChar { it.uppercase() }, km?.let { at(it).lat }, km?.let { at(it).lng }, 10.0, 80, t0 - age, null, riding)

    private fun route(dest: Place, stops: List<Place> = emptyList(), visits: Map<String, Map<String, Visit>> = emptyMap()) =
        Route.of(dest, null, stops, visits, t0)
    private val toLonavala = route(Place(place.lat, place.lng, "Lonavala"))
    private val lonavala = toLonavala.places.single()
    private fun times(a: Arrivals?) = Times(if (a == null) emptyMap() else mapOf("dest" to a))

    @Test fun `first to arrive first, and why the rest have no time`() {
        fun eta(km: Double, min: Long) = Eta(at(km), place, RoadTrip(min * 60, 40_000.0), t0)
        val rows = EtaText.rows(
            "me", at(0.0),
            listOf(rider("zoya", 1.0, riding = false), rider("kabir", 2.0, age = 6 * MIN), rider("ravi", -5.0), rider("meera", 39.95), rider("asha", 5.0)),
            lonavala, toLonavala, times(Arrivals(mapOf("me" to eta(0.0, 60), "ravi" to eta(-5.0, 70), "asha" to eta(5.0, 50)))), t0,
        )
        assertEquals(listOf("Meera", "Asha", "You", "Ravi", "Zoya", "Kabir"), rows.map { it.name })
        assertEquals(ArrivalRow.State.There, rows[0].state)
        assertEquals(t0 + 50 * MIN, (rows[1].state as ArrivalRow.State.OnTheWay).at)
        assertEquals(ArrivalRow.State.Unknown("Not riding"), rows[4].state)
        assertEquals(ArrivalRow.State.Unknown("No signal · 6 min"), rows[5].state)
    }

    @Test fun `says what's happening when there's no time yet`() {
        fun me(arrivals: Arrivals?, here: Spot? = at(0.0)) = EtaText.rows("me", here, emptyList(), lonavala, toLonavala, times(arrivals), t0).single().state
        assertEquals(ArrivalRow.State.Working, me(null))
        assertEquals(ArrivalRow.State.Unknown("Couldn't work it out. Trying again…"), me(Arrivals(failed = true)))
        assertEquals(ArrivalRow.State.Unknown("No road found"), me(Arrivals(noRoad = setOf("me"))))
        assertEquals(ArrivalRow.State.Unknown("Location not known yet"), me(null, here = null))
    }

    // --- by way of the stops ---

    private val tea = Place(at(10.0).lat, at(10.0).lng, "Tea", id = "a", order = 1.0)
    private val fuel = Place(at(20.0).lat, at(20.0).lng, "Fuel", id = "b", order = 2.0)
    private val end = Place(place.lat, place.lng, "Lonavala")
    private val teaToFuel = Leg(at(10.0), at(20.0))
    private val fuelToEnd = Leg(at(20.0), at(40.0))

    @Test fun `each rider is asked about once, to their own next place`() {
        val route = route(end, listOf(tea, fuel), mapOf("a" to mapOf("ravi" to Visit(t0 - 2, t0 - 1))))
        val mine = Trips.of(route, "me", at(0.0), friends = mapOf("ravi" to at(12.0)), watched = null)
        assertEquals(mapOf("a" to mapOf("me" to at(0.0))), mine.riders)
        assertEquals(setOf(teaToFuel, fuelToEnd), mine.legs)
        val everyone = Trips.of(route, "me", at(0.0), mapOf("ravi" to at(12.0), "zoya" to at(-3.0)), watched = "dest")
        assertEquals(mapOf("a" to mapOf("me" to at(0.0), "zoya" to at(-3.0)), "b" to mapOf("ravi" to at(12.0))), everyone.riders)
        assertEquals(setOf(teaToFuel, fuelToEnd), everyone.legs)
        val atTea = Trips.of(route, "me", at(0.0), mapOf("ravi" to at(12.0), "zoya" to at(-3.0)), watched = "a")
        assertEquals("Ravi has left there", mapOf("a" to mapOf("me" to at(0.0), "zoya" to at(-3.0))), atTea.riders)
    }

    @Test fun `the time to the destination goes by the stops`() {
        val route = route(end, listOf(tea, fuel))
        val times = Times(
            mapOf("a" to Arrivals(mapOf("me" to Eta(at(0.0), at(10.0), RoadTrip(600, 12_000.0), t0)))),
            mapOf(teaToFuel to RoadTrip(900, 13_000.0), fuelToEnd to RoadTrip(1_500, 25_000.0)),
        )
        fun state(p: String, t: Times = times) = EtaText.stateOf("me", at(0.0), route.find(p)!!, route, t, t0)
        assertEquals(ArrivalRow.State.OnTheWay(600, 12_000.0, t0 + 600_000, false), state("a"))
        assertEquals(ArrivalRow.State.OnTheWay(1_500, 25_000.0, t0 + 1_500_000, false), state("b"))
        assertEquals(ArrivalRow.State.OnTheWay(3_000, 50_000.0, t0 + 3_000_000, false), state("dest"))
        assertEquals(ArrivalRow.State.Working, state("dest", times.copy(legs = times.legs - fuelToEnd)))
        assertEquals(ArrivalRow.State.Unknown("No road found"), state("dest", times.copy(legs = times.legs + (fuelToEnd to null))))
        val rough = times.copy(legs = times.legs + (fuelToEnd to RoadTrip(1_500, 25_000.0, rough = true)))
        assertTrue((state("dest", rough) as ArrivalRow.State.OnTheWay).rough)
        assertTrue(!(state("b", rough) as ArrivalRow.State.OnTheWay).rough)
    }

    @Test fun `who's there, who left, and who skipped it`() {
        val route = route(
            end, listOf(tea, fuel),
            mapOf("a" to mapOf("ravi" to Visit(t0 - 20 * MIN, t0 - 5 * MIN), "meera" to Visit(t0 - 9 * MIN), "zoya" to Visit(left = t0 - 30 * MIN))),
        )
        val rows = EtaText.rows(
            "me", at(0.0), listOf(rider("ravi", 13.0), rider("meera", 10.0, age = 8 * MIN), rider("zoya", 15.0)), route.find("a")!!, route, Times(), t0,
        ).associate { it.name to it.state }
        assertEquals("no signal there doesn't matter", ArrivalRow.State.There, rows["Meera"])
        assertEquals(ArrivalRow.State.Gone(t0 - 5 * MIN), rows["Ravi"])
        assertEquals(ArrivalRow.State.Gone(null), rows["Zoya"])
        assertEquals(ArrivalRow.State.Working, rows["You"])
    }

    @Test fun `only riders with a signal are asked about`() {
        val riders = listOf(rider("me", 9.0), rider("ravi", 1.0), rider("zoya", 2.0, riding = false), rider("kabir", 3.0, age = 5 * MIN), rider("new", null))
        assertEquals(mapOf("ravi" to at(1.0), "me" to at(0.0)), EtaText.travellers("me", at(0.0), riders, t0))
    }

    @Test fun `durations read naturally`() {
        assertEquals("1 min", EtaText.duration(20, rough = false))
        assertEquals("26 min", EtaText.duration(25 * 60 + 10, rough = false))
        assertEquals("1 h", EtaText.duration(3_600, rough = false))
        assertEquals("1 h 33 min", EtaText.duration(5_560, rough = false))
        assertEquals("about 1 h 25 min", EtaText.duration(4_959, rough = true))
        assertEquals("about 5 min", EtaText.duration(60, rough = true))
        assertEquals("64 km", EtaText.distance(63_737.0))
        assertEquals("4.7 km", EtaText.distance(4_700.0))
    }

    @Test fun `a rough arrival is to the nearest 5 minutes`() {
        val fivePast = 1_765_000_200_000L / (5 * MIN) * (5 * MIN)
        assertEquals(fivePast, EtaText.arrival(fivePast + 2 * MIN, rough = true))
        assertEquals(fivePast + 5 * MIN, EtaText.arrival(fivePast + 3 * MIN, rough = true))
        assertEquals(fivePast + 2 * MIN, EtaText.arrival(fivePast + 2 * MIN, rough = false))
    }
}
