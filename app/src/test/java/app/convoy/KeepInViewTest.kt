package app.convoy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the map looks during a ride, without anybody touching it. */
class KeepInViewTest {
    private val me = Fix(18.500, 73.800, 14f, 0f, 0)
    private val near = Spot(18.510, 73.800) // 1.1 km
    private val further = Spot(18.540, 73.800) // 4.4 km
    private val far = Spot(19.500, 73.800) // 111 km
    private fun view(friends: List<Spot>, calling: Spot? = null, me: Fix? = this.me) = KeepInView.of(me, friends, calling, 260.0, 420.0)
    /** How many dp from the middle a spot is, up or down. */
    private fun MapStart.offset(s: Spot) = kotlin.math.abs(s.lat - lat) * 256 * Math.pow(2.0, zoom) / 360 / kotlin.math.cos(Math.toRadians(lat))

    @Test fun `everyone fits`() {
        val v = view(listOf(near, further))!!
        for (s in listOf(Spot(me.lat, me.lng), near, further)) assertTrue("$s is ${v.offset(s)} away", v.offset(s) <= 211)
    }

    @Test fun `alone, or close together, it doesn't go down to the doorstep`() {
        assertEquals(me.lat, view(emptyList())!!.lat, 1e-6)
        assertTrue(view(emptyList())!!.zoom <= 15.5)
        assertTrue(view(listOf(Spot(18.5001, 73.8001)))!!.zoom <= 15.5)
    }

    @Test fun `someone a hundred kilometres off is left out, the others stay`() {
        val v = view(listOf(far, near))!!
        assertEquals(view(listOf(near)), v)
        assertTrue(v.zoom >= 11)
    }

    @Test fun `but not if they're the one calling a halt`() = assertTrue(view(listOf(near), calling = far)!!.let { it.offset(far) <= 211 })

    @Test fun `without my position, a friend's`() = assertEquals(near.lat, view(listOf(near), me = null)!!.lat, 1e-6)
    @Test fun `nobody's known - nothing to show`() = assertNull(view(emptyList(), me = null))

    @Test fun `it only moves when you'd see the difference`() {
        val here = MapStart(18.5, 73.8, 15.0)
        assertTrue("the first time", KeepInView.worthIt(null, here))
        assertFalse(KeepInView.worthIt(here, here))
        assertFalse("20 metres on", KeepInView.worthIt(here, here.copy(lat = 18.50018)))
        assertTrue("150 metres on", KeepInView.worthIt(here, here.copy(lat = 18.50135)))
        assertFalse("the same 150 metres, from much further up", KeepInView.worthIt(here.copy(zoom = 12.0), here.copy(lat = 18.50135, zoom = 12.0)))
        assertTrue(KeepInView.worthIt(here, here.copy(zoom = 14.5)))
    }
}
