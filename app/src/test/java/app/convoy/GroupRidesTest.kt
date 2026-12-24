package app.convoy

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.TimeZone
import kotlin.math.sin

/** The group's past rides: one rider's part as it's saved, and putting everyone's parts together into rides. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class GroupRidesTest {
    private val t0 = 1_765_000_000_000L // Sat, 6 Dec 2025, 11:16 AM in India
    private val ist = TimeZone.getTimeZone("Asia/Kolkata")
    private val hour = 3_600_000L

    /** Riding north from [lat], from [from] to [to] hours after [t0]; the ride ended at [ended]. */
    private fun part(
        uid: String, from: Double, to: Double, name: String = uid.replaceFirstChar { it.uppercase() }, lat: Double = 18.5, km: Double = 42.0,
        ended: Double = to, place: String? = null, title: RideTitle? = null, with: List<String> = emptyList(), saved: Boolean = true, halts: Int = 0,
        kmPerLitre: Double? = null, odo: Pair<Int?, Int?> = null to null,
    ): RidePart {
        val start = t0 + (from * hour).toLong()
        val stop = t0 + (to * hour).toLong()
        return RidePart(
            uid, name,
            RideSummary(
                start, t0 + (ended * hour).toLong(), km * 1000, ((to - from) * hour * 0.8).toLong(), ((to - from) * hour * 0.2).toLong(), 20.0,
                listOf(TrailPoint(lat, 73.8, start), TrailPoint(lat + 0.2, 73.8, stop)), halts, with,
            ),
            place, title, saved = saved, odoStart = odo.first, odoEnd = odo.second, kmPerLitre = kmPerLitre,
        )
    }

    private fun rides(vararg parts: RidePart, me: String? = "asha", myName: String = "Asha") = GroupRides.of(parts.toList(), me, myName)

    // --- which parts are one ride ---

    @Test fun `everyone out together is one ride, whenever each of them started and ended`() {
        val ride = rides(part("asha", 0.0, 4.0), part("ravi", 0.2, 2.0), part("meera", 3.0, 5.0)).single()
        assertEquals("me first", listOf("Asha", "Meera", "Ravi"), ride.riders.map { it.name })
        assertEquals(listOf("Meera", "Ravi"), ride.others)
    }

    @Test fun `another ride later that day is another ride`() {
        val rides = rides(part("asha", 0.0, 2.0), part("ravi", 0.0, 2.0), part("asha", 3.0, 4.0), part("ravi", 3.1, 4.0))
        assertEquals(listOf(2, 2), rides.map { it.riders.size })
        assertTrue("newest first", rides[0].startedAt > rides[1].startedAt)
    }

    @Test fun `someone who forgot to end their ride isn't on the next one`() {
        val forgot = part("ravi", 0.0, 2.0, ended = 30.0)
        assertEquals(2, rides(part("asha", 0.0, 2.0), forgot, part("asha", 22.0, 24.0)).size)
    }

    @Test fun `ending a ride at lunch and starting again is still one ride with the others, added up`() {
        val ride = rides(part("asha", 0.0, 5.0), part("ravi", 0.0, 2.0, km = 60.0), part("ravi", 3.0, 5.0, km = 50.0, place = "Lonavala")).single()
        val ravi = ride.riders.single { it.name == "Ravi" }
        assertEquals(2, ravi.parts.size)
        assertEquals(110_000.0, ravi.summary.distanceM, 0.0)
        assertEquals(5 * hour, ravi.summary.endedAt - ravi.summary.startedAt)
        assertEquals("lunch counts as stopped", ravi.summary.movingMs + ravi.summary.stoppedMs, 5 * hour)
        assertEquals("Lonavala", ravi.place)
    }

    @Test fun `out at the same time in another town is another ride`() {
        assertEquals(2, rides(part("asha", 0.0, 4.0), part("ravi", 0.0, 4.0, lat = 19.5)).size)
    }

    @Test fun `setting out from different towns to the same place is one ride`() {
        val fromMumbai = part("ravi", 0.0, 4.0).let { p ->
            p.copy(summary = p.summary.copy(route = listOf(TrailPoint(19.07, 72.87, t0), TrailPoint(18.72, 73.82, t0 + 4 * hour))))
        }
        assertEquals(1, rides(part("asha", 0.0, 4.0), fromMumbai).size)
    }

    // --- me ---

    @Test fun `a ride I wasn't on shows whoever rode the furthest, and adds nothing to what I rode`() {
        val ride = rides(part("ravi", 0.0, 4.0, km = 80.0), part("meera", 0.0, 4.0, km = 90.0)).single()
        assertNull(ride.me)
        assertEquals("Meera", ride.shown.name)
        assertEquals("Meera and Ravi, without you", RideText.with(ride))
        assertEquals("1 ride", RideText.total(listOf(ride)))
        assertEquals("2 rides, you rode 42.0 km", RideText.total(listOf(ride) + rides(part("asha", 0.0, 1.0))))
        assertEquals("30 rides, you rode 1,260 km", RideText.total((1..30).flatMap { rides(part("asha", 0.0, 1.0)) }))
    }

    @Test fun `after a reinstall I'm whoever has my name, unless I'm there myself`() {
        val before = part("old-id", 0.0, 4.0, name = "Asha")
        assertEquals("old-id", rides(before, part("ravi", 0.0, 4.0), myName = "asha").single().me?.uid)
        val both = rides(before, part("asha", 0.0, 4.0)).single()
        assertEquals("asha", both.me?.uid)
        assertNull("no name yet, no match", rides(before, myName = "").single().me)
    }

    @Test fun `friends whose phone hasn't saved the ride are still named`() {
        val ride = rides(part("asha", 0.0, 4.0, with = listOf("Kabir", "Ravi"), halts = 2), part("ravi", 0.0, 4.0, with = listOf("Asha"))).single()
        assertEquals(listOf("Kabir", "Ravi"), ride.others)
        assertEquals("With Kabir and Ravi", RideText.with(ride))
        assertEquals(2, ride.halts)
        assertTrue(note(ride, emptyList())!!.startsWith("Kabir hasn't saved this ride yet"))
        assertNull(RideText.with(rides(part("asha", 0.0, 1.0)).single()))
    }

    @Test fun `a ride I was on but never saved isn't one without me`() {
        val ride = rides(part("ravi", 0.0, 4.0, with = listOf("Asha"))).single()
        assertNull(ride.me)
        assertEquals(listOf("Ravi"), ride.others)
        assertEquals("With Ravi", RideText.with(ride))
    }

    @Test fun `waiting for signal is about my own part`() {
        assertTrue(rides(part("asha", 0.0, 4.0, saved = false), part("ravi", 0.0, 4.0)).single().waiting)
        assertFalse(rides(part("asha", 0.0, 4.0), part("ravi", 0.0, 4.0)).single().waiting)
    }

    // --- fuel ---

    /** Mine, on a ride with Ravi, who was out all day. */
    private fun fuel(vararg parts: RidePart) = rides(*parts, part("ravi", 0.0, 5.0)).single().me!!.fuel

    @Test fun `the fuel a ride took is how far it was, by the mileage the bike had then`() {
        val ride = rides(part("asha", 0.0, 4.0, km = 84.0, kmPerLitre = 38.0), part("ravi", 0.0, 4.0, km = 84.0, kmPerLitre = 30.0), part("meera", 0.0, 4.0)).single()
        assertEquals(2.21, ride.me!!.fuel!!.litres, 0.01)
        assertEquals(38.0, ride.me!!.fuel!!.kmPerLitre, 0.001)
        assertEquals("each by their own bike's", listOf(2.8, null), listOf("Ravi", "Meera").map { n -> ride.riders.single { it.name == n }.fuel?.litres })
    }

    @Test fun `the odometer's kilometres count if both readings are there`() {
        assertEquals("76 km, not the 42 Convoy saw", 2.0, fuel(part("asha", 0.0, 4.0, kmPerLitre = 38.0, odo = 24_318 to 24_394))!!.litres, 0.001)
        assertEquals("only one", 42 / 38.0, fuel(part("asha", 0.0, 4.0, kmPerLitre = 38.0, odo = 24_318 to null))!!.litres, 0.001)
        assertEquals("the same number twice", 42 / 38.0, fuel(part("asha", 0.0, 4.0, kmPerLitre = 38.0, odo = 24_318 to 24_318))!!.litres, 0.001)
    }

    @Test fun `a ride in two parts, with a new mileage from the pump on the way`() {
        val both = fuel(part("asha", 0.0, 2.0, km = 80.0, kmPerLitre = 40.0), part("asha", 3.0, 5.0, km = 60.0, kmPerLitre = 30.0))!!
        assertEquals(4.0, both.litres, 0.001)
        assertEquals("the two together, not halfway between", 35.0, both.kmPerLitre, 0.001)
        val one = fuel(part("asha", 0.0, 2.0, km = 80.0), part("asha", 3.0, 5.0, km = 60.0, kmPerLitre = 35.0))!!
        assertEquals("the one that's known goes for all of it", 4.0, one.litres, 0.001)
    }

    @Test fun `how litres and mileage are written`() {
        assertEquals(listOf("0.1 litres", "1 litre", "2.2 litres", "9.9 litres", "10 litres", "13 litres"), listOf(0.02, 1.04, 2.21, 9.94, 9.96, 13.4).map(FuelText::litres))
        assertEquals(listOf("38\u00A0km/l", "37.5\u00A0km/l"), listOf(38.02, 37.46).map(FuelText::mileage))
    }

    // --- names ---

    @Test fun `named after the place someone got to, or the day`() {
        assertEquals("Lonavala", rides(part("asha", 0.0, 4.0), part("ravi", 0.0, 4.0, place = "Lonavala")).single().title)
        assertEquals("mine first", "Khandala", rides(part("asha", 0.0, 4.0, place = "Khandala"), part("ravi", 0.0, 4.0, place = "Lonavala")).single().title)
        assertEquals(RideNames.day(t0), rides(part("asha", 0.0, 4.0)).single().title)
    }

    @Test fun `the latest name anyone gave it counts, and a blank one means Convoy's own`() {
        val a = part("asha", 0.0, 4.0, place = "Lonavala", title = RideTitle("Asha's name", 10))
        assertEquals("Ravi's name", rides(a, part("ravi", 0.0, 4.0, title = RideTitle("Ravi's name", 20))).single().title)
        assertEquals("Lonavala", rides(a, part("ravi", 0.0, 4.0, title = RideTitle("", 20))).single().title)
    }

    @Test fun `a ride is found by any of its parts, also after someone who started earlier is added`() {
        val mine = part("asha", 1.0, 4.0)
        assertTrue(rides(mine).single().has(mine.id))
        val ride = rides(mine, part("ravi", 0.0, 4.0)).single()
        assertTrue(ride.id != mine.id && ride.has(mine.id))
    }

    @Test fun `places and times of day`() {
        val route = listOf(TrailPoint(18.52, 73.85, t0), TrailPoint(18.75, 73.41, t0 + 1))
        val lonavala = Place(18.752, 73.412, "Lonavala, Maharashtra, India")
        val mahabaleshwar = Place(17.92, 73.66, "Mahabaleshwar, Maharashtra")
        assertEquals("the last one it got to", "Lonavala", RideNames.place(route, listOf(lonavala, mahabaleshwar)))
        assertNull(RideNames.place(route, listOf(mahabaleshwar)))
        assertNull("nobody named it", RideNames.place(route, listOf(lonavala.copy(label = DROPPED_PIN))))
        fun at(hours: Int) = RideNames.day(t0 + hours * hour, ist)
        assertEquals("Saturday morning ride", at(0))
        assertEquals("Saturday afternoon ride", at(4))
        assertEquals("Saturday evening ride", at(8))
        assertEquals("Saturday night ride", at(11))
        assertEquals("Sunday morning ride", at(18))
    }

    // --- as it's saved ---

    @Test fun `a part survives the database, where numbers come back as whole or not as it likes`() {
        val p = part("asha", 0.0, 4.0, place = "Lonavala", with = listOf("Ravi"), halts = 3, kmPerLitre = 37.5)
        val back = p.fields() + mapOf("distanceM" to 42_000.0, "topSpeedMs" to 20L, "halts" to 3L, "changedAt" to 99L, "title" to mapOf("text" to "Run", "ts" to 5L, "by" to "ravi"))
        assertEquals(p.copy(title = RideTitle("Run", 5), changedAt = 99), RidePart.from(back))
    }

    @Test fun `a part that makes no sense is skipped`() {
        val good = part("asha", 0.0, 4.0).fields()
        assertNull(RidePart.from(good - "startedAt"))
        assertNull(RidePart.from(good + ("shape" to "not a shape!")))
        assertNull(RidePart.from(good + ("name" to 7)))
        assertNull(RidePart.from(mapOf("title" to mapOf("text" to "x"))))
        assertNull("no bike does that: the ride still counts", RidePart.from(good + ("kmPerLitre" to 0))!!.kmPerLitre)
    }

    // --- trails as text ---

    @Test fun `a trail survives being packed, to the metre and the second`() {
        val trail = listOf(
            (0..50).map { TrailPoint(18.5 + it * 0.00137, 73.8 - 0.001 * sin(it / 3.0), t0 + it * 3_000L) },
            (0..20).map { TrailPoint(18.7 - it * 0.0002, 73.9 + it * 0.0004, t0 + 900_000 + it * 4_000L) },
        )
        val text = PathCode.encode(trail, t0)
        val back = PathCode.decode(text, t0)
        assertEquals(trail.map { it.size }, back.map { it.size })
        trail.flatten().zip(back.flatten()).forEach { (a, b) ->
            assertEquals(a.lat, b.lat, 0.000006)
            assertEquals(a.lng, b.lng, 0.000006)
            assertEquals(a.ts, b.ts)
        }
        assertTrue("${text.length} for 72 points", text.length < 72 * 10)
    }

    @Test fun `south, west and a clock that went back are fine too`() {
        val trail = listOf(listOf(TrailPoint(-33.86, -70.12345, t0 + 60_000), TrailPoint(-33.87, -70.2, t0 - 1_000)))
        assertEquals(trail, PathCode.decode(PathCode.encode(trail, t0), t0))
        assertEquals(emptyList<List<TrailPoint>>(), PathCode.decode("", t0))
    }

    @Test fun `it's Google's polyline format, so other tools can check it`() {
        // Google's own example, (38.5, -120.2) as "_p~iF~ps|U", then 0 seconds ("?").
        assertEquals("_p~iF~ps|U?", PathCode.encode(listOf(listOf(TrailPoint(38.5, -120.2, t0))), t0))
    }

    @Test fun `text that isn't a trail is refused, not drawn`() {
        assertThrows(IllegalArgumentException::class.java) { PathCode.decode("_p~iF~ps|U", t0) }
        assertThrows(IllegalArgumentException::class.java) { PathCode.decode("_p~iF~ps|", t0) }
        assertThrows(IllegalArgumentException::class.java) { PathCode.decode("{\"a\":1}", t0) }
    }
}
