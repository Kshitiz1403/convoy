package app.convoy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GeoTest {
    /** Heading north at 36 km/h. */
    private val north = Fix(lat = 18.5, lng = 73.8, speed = 10f, bearing = 0f)

    @Test fun `one degree of latitude is about 111 km`() {
        assertEquals(111_195.0, Geo.distanceM(18.0, 73.8, 19.0, 73.8), 100.0)
    }

    @Test fun `ahead and behind follow my direction of travel`() {
        assertEquals("ahead", Geo.relation(north, 18.51, 73.8))
        assertEquals("behind", Geo.relation(north, 18.49, 73.8))
        assertNull("off to the side", Geo.relation(north, 18.5, 73.81))
        assertNull("not moving", Geo.relation(north.copy(speed = 0f), 18.51, 73.8))
    }

    @Test fun `distances read naturally`() {
        assertEquals("1.1 km behind", Geo.describe(north, 18.49, 73.8))
        assertEquals("1.1 kilometers behind you.", Geo.spoken(north, 18.49, 73.8))
        assertEquals(listOf("990 m", "1.0 km", "1.0 km", "1.1 km"), listOf(994.0, 996.0, 1_004.0, 1_060.0).map(Geo::shortDistance))
        assertEquals("300 meters ahead of you.", Geo.spoken(north, 18.5027, 73.8))
        assertEquals("", Geo.spoken(null, 18.49, 73.8))
    }

    @Test fun `durations`() {
        assertEquals("45s", Geo.ago(45_000))
        assertEquals("4 min", Geo.ago(4 * 60_000 + 10_000))
        assertEquals("1 h 5 min", Geo.ago(65 * 60_000))
    }
}
