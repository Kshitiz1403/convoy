package app.convoy

import android.app.Application
import java.io.File
import java.io.IOException
import java.util.TimeZone
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a trip is made of: which rides, what they come to, and how that reads. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class TripsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone = TimeZone.getDefault()
    @Before fun india() = TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
    @After fun back() = TimeZone.setDefault(zone)

    private val day = 86_400_000L
    private val t0 = 1_749_612_600_000L // Wed, 11 June 2025, 9 AM

    private val home = 18.52 to 73.85
    private val manali = 32.243 to 77.189
    private val jispa = 32.639 to 77.175
    private val leh = 34.152 to 77.577

    private fun part(
        uid: String, at: Long, from: Pair<Double, Double>, to: Pair<Double, Double>, km: Double = 100.0, hours: Int = 4, with: List<String> = emptyList(), trip: String? = null,
        tagAt: Long = 1, name: String = uid.replaceFirstChar { it.uppercase() }, perLitre: Double? = null,
    ) = RidePart(
        uid, name,
        RideSummary(
            at, at + hours * 3_600_000L, km * 1000, hours * 3_000_000L, hours * 600_000L, 20.0 + hours,
            listOf(TrailPoint(from.first, from.second, at), TrailPoint(to.first, to.second, at + hours * 3_600_000L)), 1, with,
        ),
        trip = trip?.let { TripTag(it, "Ladakh", "Meera", tagAt) }, kmPerLitre = perLitre,
    )

    private fun rides(vararg parts: RidePart) = GroupRides.of(parts.toList(), "asha", "Asha")
    private fun trip(vararg parts: RidePart) = Tours.of(rides(*parts)).single()

    // --- which rides ---

    @Test fun `rides with the same trip are one, a ride alone isn't`() {
        val all = rides(part("asha", t0, manali, jispa, trip = "a"), part("asha", t0 + day, jispa, leh, trip = "a"), part("asha", t0 + 9 * day, leh, manali, trip = "b"))
        assertEquals(listOf(2), Tours.of(all).map { it.rides.size })
        assertEquals("the one that lost its other days is an ordinary ride", listOf(null, "Ladakh"), Tours.listed(all).map { it.trip?.name })
    }

    @Test fun `the latest word on a ride counts, also that it's in no trip`() {
        val all = rides(
            part("asha", t0, manali, jispa, trip = "a"), part("asha", t0 + day, jispa, leh, trip = "a"),
            part("asha", t0 + 2 * day, leh, manali, trip = "a", tagAt = 1), part("ravi", t0 + 2 * day, leh, manali, trip = "", tagAt = 2),
        )
        assertEquals(2, Tours.of(all).single().rides.size)
    }

    @Test fun `a trip is in the list where its last day would be`() {
        val all = rides(
            part("asha", t0, manali, jispa, trip = "a"), part("asha", t0 + 3 * day, jispa, leh, trip = "a"),
            part("asha", t0 + 2 * day, home, home), part("asha", t0 + 5 * day, home, home),
        )
        assertEquals(listOf(t0 + 5 * day, t0 + 3 * day, t0 + 2 * day), Tours.listed(all).map { it.at })
        assertEquals(3, Tours.listed(all).map { it.key }.distinct().size)
    }

    // --- a guess at a tour ---

    private fun likely(base: Int, vararg parts: RidePart): List<Int> {
        val all = rides(*parts).sortedBy { it.startedAt }
        return Tours.likely(all.reversed(), all[base]).map(all::indexOf)
    }

    @Test fun `each day starts where the last one ended`() {
        val tour = arrayOf(part("asha", t0, manali, jispa), part("asha", t0 + day, jispa, leh), part("asha", t0 + 2 * day, leh, manali))
        for (base in 0..2) assertEquals(listOf(0, 1, 2), likely(base, *tour))
    }

    @Test fun `fifteen days, from any of them`() {
        val tour = (0..14).map { part("asha", t0 + it * day, 30.0 + it to 77.0, 31.0 + it to 77.0) }.toTypedArray()
        assertEquals((0..14).toList(), likely(0, *tour))
        assertEquals((0..14).toList(), likely(9, *tour))
    }

    @Test fun `rounds from home before and after aren't part of it`() {
        val all = arrayOf(
            part("asha", t0 - day, home, home), part("asha", t0, home, jispa), part("asha", t0 + day, jispa, leh), part("asha", t0 + 2 * day, leh, home),
            part("asha", t0 + 3 * day, home, home),
        )
        assertEquals(listOf(1, 2, 3), likely(2, *all))
        assertEquals("a round alone", listOf(0), likely(0, *all))
        assertEquals(listOf(4), likely(4, *all))
    }

    @Test fun `two days of rest are fine, two weeks aren't, nor somewhere else`() {
        assertEquals(listOf(0, 1), likely(0, part("asha", t0, manali, leh), part("asha", t0 + 3 * day, leh, jispa)))
        assertEquals(listOf(0), likely(0, part("asha", t0, manali, leh), part("asha", t0 + 14 * day, leh, jispa)))
        assertEquals(listOf(0), likely(0, part("asha", t0, manali, jispa), part("asha", t0 + day, home, jispa)))
    }

    @Test fun `to choose from - a week before the first to a week after the last`() {
        val all = rides(*listOf(-9, -6, 0, 1, 8, 9).map { part("asha", t0 + it * day, home, home) }.toTypedArray())
        val around = all.filter { it.startedAt in t0..t0 + day }
        assertEquals(listOf(-6, 0, 1, 8), Tours.near(all, around).map { ((it.startedAt - t0) / day).toInt() })
    }

    // --- what it comes to ---

    @Test fun `days are counted through, also those without a ride`() {
        val t = trip(part("asha", t0, manali, jispa, trip = "a"), part("asha", t0 + 2 * day, jispa, leh, trip = "a"))
        assertEquals(listOf(1, 3), t.rides.map(t::day))
        assertEquals("3 days", TripText.behind(t))
        assertEquals("day 3 of Ladakh", TripText.dayOf(t, t.rides.last()))
    }

    @Test fun `past midnight it's still the day it began`() {
        val evening = t0 + 14 * 3_600_000 // 11 PM
        val t = trip(part("asha", evening, manali, jispa, hours = 3, trip = "a"), part("asha", evening + 10 * 3_600_000, jispa, leh, trip = "a"))
        assertEquals(listOf(1, 2), t.rides.map(t::day))
    }

    @Test fun `two rides on one day`() {
        val t = trip(part("asha", t0, home, jispa, hours = 1, trip = "a"), part("asha", t0 + 4 * 3_600_000, jispa, home, hours = 1, trip = "a"))
        assertEquals("2 rides", TripText.behind(t))
        assertEquals("part of Ladakh", TripText.dayOf(t, t.rides.last()))
        assertEquals("11 Jun", TripText.dates(t.rides, t0))
    }

    @Test fun `each rider's days add up, without the nights`() {
        val t = trip(
            part("asha", t0, manali, jispa, 98.0, hours = 4, trip = "a"), part("ravi", t0, manali, jispa, 99.0, trip = "a"),
            part("asha", t0 + day, jispa, leh, 251.0, hours = 9, trip = "a"),
        )
        val me = t.me!!.summary
        assertEquals(349_000.0, me.distanceM, 0.1)
        assertEquals(13 * 3_000_000L, me.movingMs)
        assertEquals(13 * 600_000L, me.stoppedMs)
        assertEquals("the fastest of all days", 29.0, me.topSpeedMs, 0.01)
        assertEquals(listOf("Asha" to 349_000.0, "Ravi" to 99_000.0), t.riders.map { it.name to it.summary.distanceM })
        assertEquals(2, t.halts)
    }

    @Test fun `with another id after a reinstall, I'm still one rider`() {
        val t = trip(part("old", t0, manali, jispa, name = "Asha", trip = "a"), part("asha", t0 + day, jispa, leh, trip = "a"))
        assertEquals(1, t.riders.size)
        assertEquals(200_000.0, t.me!!.summary.distanceM, 0.1)
        assertTrue(t.rides.all { t.part(it, t.me!!) != null })
    }

    @Test fun `fuel only if it's known for every day`() {
        val one = part("asha", t0, manali, jispa, 100.0, trip = "a", perLitre = 40.0)
        val t = trip(one, part("asha", t0 + day, jispa, leh, 200.0, trip = "a", perLitre = 40.0))
        assertEquals(7.5, t.fuel(t.me!!)!!.litres, 0.01)
        assertEquals(40.0, t.fuel(t.me!!)!!.kmPerLitre, 0.01)
        val without = trip(one, part("asha", t0 + day, jispa, leh, 200.0, trip = "a"))
        assertNull(without.fuel(without.me!!))
    }

    // --- how it reads ---

    @Test fun `dates - the month and year only once if they're the same`() {
        fun dates(from: Long, to: Long, now: Long = t0) = TripText.dates(rides(part("asha", from, manali, jispa), part("asha", to, jispa, leh)).sortedBy { it.startedAt }, now)
        assertEquals("11 to 17 Jun", dates(t0, t0 + 6 * day))
        assertEquals("30 May to 3 Jun", dates(t0 - 12 * day, t0 - 8 * day))
        assertEquals("11 to 17 Jun 2025", dates(t0, t0 + 6 * day, now = t0 + 400 * day))
        assertEquals("30 Dec 2024 to 2 Jan", dates(t0 - 163 * day, t0 - 160 * day))
    }

    @Test fun `who was there, and from when`() {
        val t = Tours.of(Fake.inTrip()).single()
        assertEquals("With Meera, Kabir from day 3, Ravi until day 5", TripText.with(t))
        assertEquals("With Ravi", TripText.with(trip(part("asha", t0, manali, jispa, with = listOf("Ravi"), trip = "a"), part("asha", t0 + day, jispa, leh, with = listOf("Ravi"), trip = "a"))))
        assertNull("alone", TripText.with(trip(part("asha", t0, manali, jispa, trip = "a"), part("asha", t0 + day, jispa, leh, trip = "a"))))
        assertEquals("Ravi, without you", TripText.with(trip(part("ravi", t0, manali, jispa, trip = "a"), part("ravi", t0 + day, jispa, leh, trip = "a"))))
    }

    @Test fun `whose trail and numbers, and which days aren't in them`() {
        val t = Tours.of(Fake.inTrip()).single()
        fun whose(name: String) = TripText.whose(t, t.riders.single { it.name == name })
        assertNull(whose("Asha"))
        assertEquals("Meera's trail and numbers", whose("Meera"))
        assertEquals("Kabir's trail and numbers, from day 3", whose("Kabir"))
        assertEquals("Ravi's trail and numbers, until day 5", whose("Ravi"))
    }

    @Test fun `days of mine that are missing`() {
        val both = arrayOf(part("asha", t0, manali, jispa, trip = "a"), part("asha", t0 + 2 * day, leh, manali, trip = "a"))
        val lost = trip(*both, part("ravi", t0 + day, jispa, leh, with = listOf("Asha"), trip = "a"))
        assertEquals("Day 2 isn't in your numbers: your phone didn't save it.", TripText.whose(lost, lost.me!!))
        val away = trip(*both, part("ravi", t0 + day, jispa, leh, trip = "a"))
        assertEquals("You weren't there on day 2.", TripText.whose(away, away.me!!))
        val none = trip(part("ravi", t0, manali, jispa, with = listOf("Asha"), trip = "a"), part("ravi", t0 + day, jispa, leh, trip = "a"))
        assertEquals("Ravi's trail and numbers. Your phone didn't save yours.", TripText.whose(none, none.shown))
    }

    @Test fun `a friend who missed a day in the middle`() {
        val t = trip(
            *(0..3).map { part("asha", t0 + it * day, manali, jispa, trip = "a") }.toTypedArray(),
            *listOf(0, 1, 3).map { part("ravi", t0 + it * day, manali, jispa, trip = "a") }.toTypedArray(),
        )
        assertEquals("Ravi's trail and numbers, without day 3", TripText.whose(t, t.riders.last()))
        assertEquals("With Ravi", TripText.with(t))
    }

    private fun named(vararg towns: Pair<String?, String?>) = towns.mapIndexed { i, t ->
        val at = mapOf("Manali" to manali, "Jispa" to jispa, "Leh" to leh)
        rides(part("asha", t0 + i * day, at[t.first] ?: home, at[t.second] ?: home, trip = "a")).single().copy(towns = t)
    }

    @Test fun `a trip is named after where it went, a round after its furthest night`() {
        assertEquals("Manali to Leh", Tours.name(named("Manali" to "Jispa", "Jispa" to "Leh")))
        assertEquals("Leh", Tours.name(named("Manali" to "Jispa", "Jispa" to "Leh", "Leh" to "Manali")))
        assertNull("no names known", Tours.name(named(null to null, null to null)))
        assertNull(Tours.name(emptyList()))
    }

    @Test fun `without a name it's how long it was`() {
        fun plain(vararg p: RidePart) = Trip(rides(*p).sortedBy { it.startedAt }).name
        assertEquals("3-day trip", plain(part("asha", t0, manali, jispa), part("asha", t0 + 2 * day, jispa, leh)))
        assertEquals("2 rides", plain(part("asha", t0, manali, jispa, hours = 1), part("asha", t0 + 7_200_000, jispa, leh, hours = 1)))
    }

    @Test fun `the places along the way, each once in a row`() {
        assertEquals("Manali, Jispa, Leh, Manali", TripText.route(Trip(named("Manali" to "Jispa", "Jispa" to "Leh", "Leh" to "Leh", "Leh" to "Manali"))))
        assertNull(TripText.route(Trip(named(null to null, null to "Leh"))))
    }

    @Test fun `a day is called after its towns, unless someone named it`() {
        val r = named("Manali" to "Jispa").single()
        assertEquals("Manali to Jispa", r.title)
        assertEquals("a round stays what it was", "Leh", r.copy(towns = "Leh" to "Leh").title)
        assertEquals("Wet", r.copy(riders = r.riders.map { p -> p.copy(parts = p.parts.map { it.copy(title = RideTitle("Wet", 1)) }) }).title)
    }

    // --- its trail ---

    @Test fun `between days only a thin line, and only if the next began somewhere else`() {
        fun gaps(vararg p: RidePart) = trip(*p).let { t -> tripLines(t, emptyMap(), t.me!!, "#000", "#FFF") }.filter { it.id.endsWith("-missed") }
        assertEquals(0, gaps(part("asha", t0, manali, jispa, trip = "a"), part("asha", t0 + day, jispa, leh, trip = "a")).size)
        assertTrue(gaps(part("asha", t0, manali, jispa, trip = "a"), part("asha", t0 + day, leh, manali, trip = "a")).isNotEmpty())
        val without = gaps(
            part("asha", t0, manali, jispa, trip = "a"), part("ravi", t0 + day, jispa, leh, trip = "a"), part("asha", t0 + 2 * day, leh, manali, trip = "a"),
        )
        assertEquals("the day I wasn't there is Ravi's line", 0, without.size)
    }

    @Test fun `the picked rider's trail is on top`() {
        val t = Tours.of(Fake.inTrip()).single()
        val kabir = t.riders.single { it.name == "Kabir" }
        assertEquals("kabir", tripLines(t, emptyMap(), kabir, "#000", "#FFF").last().id)
        assertEquals(4, tripLines(t, emptyMap(), kabir, "#000", "#FFF").count { !it.id.endsWith("-edge") })
    }

    // --- names on the map ---

    private fun place(vararg marks: NightNames.Mark) = NightNames.place(marks.toList(), 400.0, letter = 8.0, line = 20.0)
    private fun mark(x: Double, y: Double, name: String = "Leh") = NightNames.Mark(x, y, name)

    @Test fun `names go right of their mark, or left at the edge`() {
        assertEquals(mapOf(0 to false, 1 to true), place(mark(50.0, 50.0), mark(390.0, 300.0)))
    }

    @Test fun `the last night keeps its name, then the start, and one in between gives way`() {
        val close = place(mark(100.0, 100.0, "Manali"), mark(104.0, 104.0, "Jispa"), mark(108.0, 100.0, "Kargil"))
        assertTrue(2 in close)
        assertFalse(1 in close)
        assertEquals(emptyMap<Int, Boolean>(), place(mark(100.0, 100.0, "")))
        assertEquals(emptyMap<Int, Boolean>(), place())
    }

    @Test fun `no name runs over another mark`() {
        assertEquals("on the left instead", mapOf(0 to true), place(mark(200.0, 100.0, "Manali"), mark(250.0, 100.0, "")))
    }

    @Test fun `a night on the map is a dot, the start a ring, and a place twice only once`() {
        val t = Tours.of(Fake.inTrip()).single().let { t -> t.copy(rides = t.rides.map { r -> r.copy(towns = r.start!!.let { Fake.town(it.lat, it.lng) } to r.end!!.let { Fake.town(it.lat, it.lng) }) }) }
        val start = MapStart.around(t.rides.flatMap { it.shown.summary.route }, 340.0, 340.0)
        val nights = nights(t, t.me!!, start, 411.0, 1f)
        assertEquals("Manali, Jispa, Sarchu, Leh, Hundar, Spangmik, Kargil", 7, nights.size)
        assertEquals(listOf(false) + List(6) { true }, nights.map { it.solid })
        assertEquals("Kargil", nights.last().label)
        assertEquals("Manali", nights.first().label)
        assertEquals(nights.size, nights.map { it.id }.distinct().size)
    }

    @Test fun `where a spot is on a map as it opens`() {
        val at = MapStart(34.0, 77.0, 7.0)
        assertEquals(0.0 to 0.0, at.offset(34.0, 77.0))
        val (x, y) = at.offset(33.0, 78.0)
        assertTrue("east is right, south is down", x > 0 && y > 0)
        assertEquals(256 * 128 / 360.0, x, 0.01)
    }

    // --- towns ---

    @Test fun `a town is asked for once, and known without signal after that`() = runBlocking {
        var asked = 0
        var online = true
        val lookUp: suspend (Double, Double) -> String? = { lat, _ -> asked++; if (!online) throw IOException("offline") else if (lat > 34) "Leh" else "" }
        Towns.init(tmp.root, lookUp)
        assertEquals("Leh", Towns.name(34.1521, 77.5771))
        assertEquals("Leh", Towns.name(34.1539, 77.5768))
        assertNull("no name there", Towns.name(20.0, 60.0))
        assertNull(Towns.name(20.0, 60.0))
        assertEquals(2, asked)
        online = false
        assertNull(Towns.name(34.5, 76.1))
        Towns.init(tmp.root, lookUp) // Convoy opened again
        assertEquals("Leh", Towns.name(34.1521, 77.5771))
        online = true
        assertEquals("not given up on", "Leh", Towns.name(34.5, 76.1))
    }

    @Test fun `a damaged file only means asking again`() = runBlocking {
        File(tmp.root, "towns.json").writeText("{")
        Towns.init(tmp.root) { _, _ -> "Leh" }
        assertEquals("Leh", Towns.name(34.15, 77.57))
    }

    @Test fun `the town in what the map service answers`() {
        fun town(vararg p: Pair<String, String>) =
            PlaceSearch.townIn("""{"features":[{"properties":{${p.joinToString { (k, v) -> "\"$k\":\"$v\"" }}}}]}""")
        assertEquals("Leh", town("name" to "NH3", "city" to "Leh", "county" to "Leh Tehsil"))
        assertEquals("Spangmik", town("district" to "Spangmik", "county" to "Durbuk"))
        assertEquals("Lahaul", town("county" to "Lahaul", "state" to "Himachal Pradesh"))
        assertEquals("", town("state" to "Ladakh"))
        assertEquals("", PlaceSearch.townIn("""{"features":[]}"""))
    }
}
