package app.convoy

import android.app.Application
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/** Where road times come from: what's asked of Google and OpenStreetMap, and what's made of their answers. */
@RunWith(RobolectricTestRunner::class) // for real JSON
@Config(application = Application::class, sdk = [36])
class RoadTimesTest {
    private val pune = Spot(18.5204, 73.8567)
    private val wakad = Spot(18.60, 73.75)
    private val lonavala = Spot(18.7546, 73.4072)

    // --- Google ---

    @Test fun `asks Google for two-wheeler times with traffic, from everyone at once`() {
        val r = JSONObject(GoogleRoadTimes.request(listOf(pune, wakad), lonavala, twoWheeler = true))
        assertEquals("TWO_WHEELER", r.getString("travelMode"))
        assertEquals("TRAFFIC_AWARE", r.getString("routingPreference"))
        assertEquals(2, r.getJSONArray("origins").length())
        assertEquals(1, r.getJSONArray("destinations").length())
        val second = r.getJSONArray("origins").getJSONObject(1).getJSONObject("waypoint").getJSONObject("location").getJSONObject("latLng")
        assertEquals(18.60, second.getDouble("latitude"), 0.0)
        assertEquals(73.75, second.getDouble("longitude"), 0.0)
    }

    @Test fun `asks for car times with two-wheeler routing off`() {
        assertEquals("DRIVE", JSONObject(GoogleRoadTimes.request(listOf(pune), lonavala, twoWheeler = false)).getString("travelMode"))
    }

    @Test fun `reads Google's answer, whatever order it comes in`() {
        val trips = GoogleRoadTimes.parse(
            """[{"originIndex": 1, "status": {}, "distanceMeters": 49022, "duration": "4082s", "condition": "ROUTE_EXISTS"},
                {"originIndex": 0, "status": {}, "distanceMeters": 63737, "duration": "5609s", "condition": "ROUTE_EXISTS"}]""",
            2,
        )
        assertEquals(listOf(RoadTrip(5609, 63_737.0), RoadTrip(4082, 49_022.0)), trips)
    }

    @Test fun `no road for one rider doesn't lose the other's time`() {
        val trips = GoogleRoadTimes.parse(
            """[{"originIndex": 0, "status": {}, "condition": "ROUTE_NOT_FOUND"},
                {"originIndex": 1, "status": {}, "distanceMeters": 7367, "duration": "1345s", "condition": "ROUTE_EXISTS"}]""",
            2,
        )
        assertEquals(listOf(null, RoadTrip(1345, 7_367.0)), trips)
    }

    @Test fun `Google leaves out a distance of zero`() {
        assertEquals(
            listOf(RoadTrip(0, 0.0)),
            GoogleRoadTimes.parse("""[{"originIndex": 0, "status": {}, "duration": "0s", "condition": "ROUTE_EXISTS"}]""", 1),
        )
    }

    // --- OpenStreetMap ---

    @Test fun `asks OpenStreetMap with longitude first, and only for what's needed`() {
        assertEquals(
            "https://routing.openstreetmap.de/routed-car/table/v1/driving/73.85670,18.52040;73.75000,18.60000;73.40720,18.75460" +
                "?sources=0;1&destinations=2&annotations=duration,distance",
            OsmRoadTimes.url(listOf(pune, wakad), lonavala),
        )
    }

    @Test fun `OpenStreetMap's empty-road times are stretched and marked rough`() {
        val trips = OsmRoadTimes.parse("""{"code":"Ok","distances":[[63233.5],[null]],"durations":[[3099.7],[null]]}""")
        val trip = trips[0]!!
        assertEquals(63_233.5, trip.meters, 0.0)
        assertTrue("1 h 20 to 1 h 25, was ${trip.seconds}", trip.seconds in 4_800..5_100) // Google said 1 h 26 to 1 h 33
        assertTrue(trip.rough)
        assertNull("no way there", trips[1])
    }

    @Test fun `an error from OpenStreetMap is an error`() {
        assertThrows(IOException::class.java) { OsmRoadTimes.parse("""{"code":"InvalidQuery","message":"…"}""") }
    }

    // --- both ---

    private val failures = mutableListOf<String>()
    private val osmAsked = mutableListOf<List<Spot>>()
    private val osm: RoadTimes = { from, _ -> osmAsked += from; from.map { RoadTrip(100, 1_000.0, rough = true) } }
    private fun times(google: RoadTimes?, fallback: RoadTimes = osm) = runBlocking {
        Roads.withFallback(google, fallback) { failures += it.message!! }(listOf(pune, wakad), lonavala)
    }

    @Test fun `Google's times are enough on their own`() {
        val g = RoadTrip(90, 900.0)
        assertEquals(listOf(g, g), times({ from, _ -> from.map { g } }))
        assertTrue(osmAsked.isEmpty())
    }

    @Test fun `with Google's daily limit reached, rough times for everyone`() {
        assertTrue(times({ _, _ -> throw IOException("HTTP 429") }).all { it!!.rough })
        assertEquals(listOf("HTTP 429"), failures)
    }

    @Test fun `only riders Google has no way for are asked elsewhere`() {
        val g = RoadTrip(90, 900.0)
        assertEquals(listOf(g, RoadTrip(100, 1_000.0, rough = true)), times({ _, _ -> listOf(g, null) }))
        assertEquals(listOf(listOf(wakad)), osmAsked)
    }

    @Test fun `what Google did know survives the other one failing`() {
        val g = RoadTrip(90, 900.0)
        assertEquals(listOf(g, null), times({ _, _ -> listOf(g, null) }, fallback = { _, _ -> throw IOException("offline") }))
    }

    @Test fun `offline, it says so`() {
        assertThrows(IOException::class.java) {
            times({ _, _ -> throw IOException("offline") }, fallback = { _, _ -> throw IOException("offline") })
        }
    }

    @Test fun `without a Google map, only OpenStreetMap is asked`() {
        assertTrue(times(google = null).all { it!!.rough })
        assertTrue(failures.isEmpty())
    }
}
