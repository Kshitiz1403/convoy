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
        places: Map<PlaceKind, Spot> = mapOf(PlaceKind.DEST to place), mode: Any = "bike", sec: Int = 0,
    ) = runBlocking { book.update(places, { friends + ("me" to at(km)) }, mode, t0 + min * MIN + sec * 1000) }

    private val dest get() = book.arrivals.value.getValue(PlaceKind.DEST)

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
        update(1, places = mapOf(PlaceKind.DEST to goa))
        assertEquals(goa, asked.last().second)
        assertEquals(goa, dest.etas.getValue("me").to)
    }

    @Test fun `removing the destination removes its times`() {
        update(0)
        update(1, places = emptyMap())
        assertTrue(book.arrivals.value.isEmpty())
        assertEquals(1, asked.size)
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

    private val lonavala = Place(place.lat, place.lng, "Lonavala")

    @Test fun `first to arrive first, and why the rest have no time`() {
        fun eta(km: Double, min: Long) = Eta(at(km), place, RoadTrip(min * 60, 40_000.0), t0)
        val rows = EtaText.rows(
            "me", at(0.0),
            listOf(rider("zoya", 1.0, riding = false), rider("kabir", 2.0, age = 6 * MIN), rider("ravi", -5.0), rider("meera", 39.95), rider("asha", 5.0)),
            lonavala, Arrivals(mapOf("me" to eta(0.0, 60), "ravi" to eta(-5.0, 70), "asha" to eta(5.0, 50))), t0,
        )
        assertEquals(listOf("Meera", "Asha", "You", "Ravi", "Zoya", "Kabir"), rows.map { it.name })
        assertEquals(ArrivalRow.State.There, rows[0].state)
        assertEquals(t0 + 50 * MIN, (rows[1].state as ArrivalRow.State.OnTheWay).at)
        assertEquals(ArrivalRow.State.Unknown("Not riding"), rows[4].state)
        assertEquals(ArrivalRow.State.Unknown("No signal · 6 min"), rows[5].state)
    }

    @Test fun `says what's happening when there's no time yet`() {
        fun me(arrivals: Arrivals?, here: Spot? = at(0.0)) = EtaText.rows("me", here, emptyList(), lonavala, arrivals, t0).single().state
        assertEquals(ArrivalRow.State.Working, me(null))
        assertEquals(ArrivalRow.State.Unknown("Couldn't work it out. Trying again…"), me(Arrivals(failed = true)))
        assertEquals(ArrivalRow.State.Unknown("No road found"), me(Arrivals(noRoad = setOf("me"))))
        assertEquals(ArrivalRow.State.Unknown("Location not known yet"), me(null, here = null))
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
