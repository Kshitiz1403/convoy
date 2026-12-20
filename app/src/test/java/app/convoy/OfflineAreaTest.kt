package app.convoy

import java.util.Locale
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.tan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which part of the map Google Maps is opened at, so that the box it offers to save has the whole way in it. */
class OfflineAreaTest {
    private val pune = Spot(18.5204, 73.8567)
    private val lonavala = Spot(18.75, 73.41)
    private val mahabaleshwar = Spot(17.9237, 73.6586)
    private val bengaluru = Spot(12.9716, 77.5946)
    private val madikeri = Spot(12.4244, 75.7382)

    /** How far inside Google's box a place is, in km: the nearest side. The box as measured on a 411 x 914 dp phone. */
    private fun OfflineArea.inside(s: Spot, wide: Double = 291.0, high: Double = 590.0): Double {
        fun x(lng: Double) = (lng + 180) / 360
        fun y(lat: Double) = (1 - asinh(tan(Math.toRadians(lat))) / PI) / 2
        val world = 256 * 2.0.pow(zoom)
        val kmPerDp = 40_075 * cos(Math.toRadians(lat)) / world
        val besides = wide / 2 - kotlin.math.abs(x(s.lng) - x(lng)) * world
        val above = high / 2 - kotlin.math.abs(y(s.lat) - y(lat)) * world
        return minOf(besides, above) * kmPerDp
    }
    private fun OfflineArea.km2(wide: Double = 291.0, high: Double = 590.0) = wide * high * (40_075 * cos(Math.toRadians(lat)) / (256 * 2.0.pow(zoom))).pow(2)
    private fun of(vararg way: Spot) = OfflineArea.of(way.toList(), 411, 914)!!

    @Test fun `the whole way is in the box, with room around it`() {
        for (way in listOf(listOf(pune, lonavala), listOf(pune, mahabaleshwar), listOf(mahabaleshwar, pune), listOf(pune, lonavala, mahabaleshwar))) {
            val a = of(*way.toTypedArray())
            assertTrue(a.whole)
            for (s in way) assertTrue("$s is ${a.inside(s)} km inside", a.inside(s) >= 10)
        }
    }

    @Test fun `a stop that isn't on the straight line counts`() {
        val panvel = Spot(18.99, 73.11)
        assertTrue(of(pune, mahabaleshwar).inside(panvel) < 0)
        assertTrue(of(pune, panvel, mahabaleshwar).inside(panvel) >= 10)
    }

    @Test fun `further away gets more room`() {
        val near = of(pune, lonavala)
        val far = of(pune, Spot(16.705, 74.2433)) // Kolhapur
        assertTrue(far.whole)
        assertTrue("${far.inside(pune)} km", far.inside(pune) > 25)
        assertTrue(near.zoom > far.zoom)
    }

    @Test fun `200 km from east to west still fits, with less room`() {
        val a = of(bengaluru, madikeri)
        assertTrue(a.whole)
        assertTrue("${a.inside(bengaluru)} km", a.inside(bengaluru) >= 10)
        assertTrue("${a.km2()} km2", a.km2() < 117_000)
    }

    @Test fun `a short ride isn't a map of a few streets`() {
        val a = of(pune, Spot(18.53, 73.86))
        assertTrue(a.inside(pune) >= 10)
        assertTrue("zoom ${a.zoom}", a.zoom < 11.5)
    }

    @Test fun `too far for one map, it's the first stretch, as much as fits`() {
        val a = of(pune, bengaluru)
        assertFalse(a.whole)
        assertTrue("${a.inside(pune)} km", a.inside(pune) >= 10)
        assertTrue(a.inside(bengaluru) < 0)
        assertTrue("${a.km2()} km2", a.km2() in 90_000.0..117_000.0)
        // Along the way and not just around where I am.
        assertTrue(a.lat < pune.lat - 1 && a.lng > pune.lng)
    }

    @Test fun `too far by way of a stop nearby`() {
        val a = of(pune, mahabaleshwar, bengaluru)
        assertFalse(a.whole)
        for (s in listOf(pune, mahabaleshwar)) assertTrue(a.inside(s) >= 10)
    }

    @Test fun `on other phones, and held sideways`() {
        for ((w, h) in listOf(360 to 640, 360 to 800, 384 to 832, 480 to 1040, 673 to 841)) {
            val a = OfflineArea.of(listOf(pune, mahabaleshwar), w, h)!!
            for (s in listOf(pune, mahabaleshwar)) assertTrue("${w}x$h: ${a.inside(s, w - 120.0, h - 324.0)}", a.inside(s, w - 120.0, h - 324.0) >= 10)
            assertEquals(a, OfflineArea.of(listOf(pune, mahabaleshwar), h, w))
        }
    }

    @Test fun `south of the equator`() {
        val sydney = Spot(-33.87, 151.21)
        val canberra = Spot(-35.28, 149.13)
        val a = of(sydney, canberra)
        assertTrue(a.whole)
        for (s in listOf(sydney, canberra)) assertTrue("${a.inside(s)} km", a.inside(s) >= 10)
    }

    @Test fun `there's no way without both ends`() {
        assertNull(OfflineArea.of(listOf(pune), 411, 914))
        assertNull(OfflineArea.of(emptyList(), 411, 914))
    }

    @Test fun `already there it's still a map`() {
        assertTrue(of(pune, pune).inside(pune) >= 10)
    }

    @Test fun `the link has points in any language`() {
        val before = Locale.getDefault()
        try {
            for (l in listOf(Locale.GERMANY, Locale.forLanguageTag("ar-EG"), Locale.forLanguageTag("hi-IN-u-nu-deva"))) {
                Locale.setDefault(l)
                assertEquals("geo:18.75000,-73.41000?z=9.50", OfflineArea(18.75, -73.41, 9.5, true).geo)
            }
        } finally {
            Locale.setDefault(before)
        }
    }
}
