package app.convoy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/** The map from close by, and turned. */
class MapStyleTest {
    private fun me(heading: Float) = MapPoint("me", 18.5, 73.8, "You", isMe = true, rotation = heading)

    @Test fun `my arrow points the way I'm going, however the map is turned`() {
        assertEquals(6, headingStep(me(90f))) // east, on a map with north up: 6 steps of 15 degrees
        assertEquals(0, headingStep(me(90f), mapTurned = 90f)) // the map turned so east is up: straight up
        assertEquals(-6, headingStep(me(0f), mapTurned = 90f)) // going north on that map: to the left
        assertEquals(1, Math.floorMod(headingStep(me(10f), mapTurned = 350f) * 15, 360) / 15) // across north: 20 degrees, 15 near enough
    }

    @Test fun `Google's map widens streets as you zoom in`() {
        // A fixed weight keeps a street a hairline however close you zoom: that's how they disappeared.
        val styles = File("src/main/res/raw").listFiles { f -> f.name.startsWith("map_ink") }!!
        assertEquals(4, styles.size)
        for (f in styles) assertFalse("${f.name} fixes a width", f.readText().contains("\"weight\""))
    }

    @Test fun `only the land is painted, so roads drawn as surfaces close up aren't white on white`() {
        // Google's newer renderer draws city streets close up as surfaces, which a colour for every shape turned white.
        val styles = File("src/main/res/raw").listFiles { f -> f.name.startsWith("map_ink") }!!
        for (f in styles) {
            val rules = f.readLines().filter { it.trim().startsWith("{") } // one rule a line
            for (r in rules) assertFalse("${f.name}: a colour for every shape: $r", "\"featureType\"" !in r && "\"elementType\":\"geometry" in r)
            assertEquals("${f.name}: every road has a colour", 1, rules.count { "{\"featureType\":\"road\",\"elementType\":\"geometry.fill\"" in it })
        }
    }
}
