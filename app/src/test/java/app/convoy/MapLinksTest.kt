package app.convoy

import app.convoy.MapLinks.Found
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading locations that other apps share. The Google addresses are real ones, from Google Maps' Share button. */
class MapLinksTest {
    private val place = "https://www.google.com/maps/place/Shaniwar+Wada,+Shaniwar+Peth,+Pune,+Maharashtra+411011,+India/" +
        "data=!4m2!3m1!1s0x3bc2c1e2226b7b11:0xa4bb8106175ca68b?utm_source=mstt_1&entry=gps&coh=192189"
    private val pin = "https://www.google.com/maps/place/18.531200,73.844600/data=!4m6!3m5!1s0!7e2!8m2!3d18.5312!4d73.8446?utm_source=mstt_1&entry=gps"

    @Test fun `what Google Maps shares is a short link`() {
        assertEquals(Found.Short("https://maps.app.goo.gl/nb9tSzQ3Qx3WrsWs5"), MapLinks.read("https://maps.app.goo.gl/nb9tSzQ3Qx3WrsWs5"))
        assertEquals("among other words", Found.Short("https://maps.app.goo.gl/nb9t"), MapLinks.read("Shaniwar Wada\nhttps://maps.app.goo.gl/nb9t."))
        assertEquals("the older kind", Found.Short("https://goo.gl/maps/abc"), MapLinks.read("http://goo.gl/maps/abc"))
        assertNull("half typed", MapLinks.read("https://maps.app.goo.gl/"))
    }

    @Test fun `a place leads to its name and address, a dropped pin to its coordinates`() = runBlocking {
        val leadsTo = mapOf("https://maps.app.goo.gl/place" to place, "https://maps.app.goo.gl/pin" to pin)
        suspend fun open(id: String) = MapLinks.open(MapLinks.read("https://maps.app.goo.gl/$id")!!) { leadsTo[it] }
        assertEquals(
            Found.Named("Shaniwar Wada, Shaniwar Peth, Pune, Maharashtra 411011, India", placeId = "ChIJEXtrIuLBwjsRi6ZcFwaBu6Q"),
            open("place"),
        )
        assertEquals(Found.At(18.5312, 73.8446, name = null), open("pin"))
        assertNull("a dead link", open("gone"))
    }

    @Test fun `Google's number for a place is its Places API id`() {
        // Sydney, the example in Google's own documentation.
        assertEquals("ChIJP3Sa8ziYEmsRUKgyFmh9AQM", MapLinks.placeId("6b129838f39a743f", "3017d681632a850"))
    }

    @Test fun `a name short enough to say out loud`() {
        assertEquals("Shaniwar Wada, Shaniwar Peth, Pune", MapLinks.shortName("Shaniwar Wada, Shaniwar Peth, Pune, Maharashtra 411011, India", "Shaniwar Wada"))
        assertEquals("without its title", "Shaniwar Wada, Shaniwar Peth, Pune", MapLinks.shortName("Shaniwar Wada, Shaniwar Peth, Pune, Maharashtra 411011, India"))
        val long = "CTS No. 1197, Bhamburda, McDonald's, One Place Final, Shop No. 19 to 37, Lower Ground Floor, Plot No. 560, " +
            "Ferguson College Rd, Shivajinagar, Pune, Maharashtra 411005, India"
        assertEquals("McDonald's, Shivajinagar, Pune", MapLinks.shortName(long, "McDonald's"))
        assertEquals("Lonavala, Maharashtra, India", MapLinks.shortName("Lonavala, Maharashtra, India", "Lonavala"))
        assertEquals("a browser tab's title", "Cafe Goodluck, Deccan Gymkhana, Pune", MapLinks.shortName("Cafe Goodluck, FC Rd, Deccan Gymkhana, Pune, Maharashtra 411004, India", "Cafe Goodluck - Google Maps"))
        assertEquals("a title that isn't a name", "Cafe Goodluck, Pune", MapLinks.shortName("Cafe Goodluck, Pune", "18°31'52.3\"N 73°50'40.6\"E"))
    }

    @Test fun `short links that lead to each other end somewhere`() = runBlocking {
        assertNull(MapLinks.open(Found.Short("https://maps.app.goo.gl/a")) { "https://maps.app.goo.gl/a" })
    }

    @Test fun `a short link is only followed to Google Maps`() = runBlocking {
        assertNull(MapLinks.open(Found.Short("https://maps.app.goo.gl/a")) { "https://example.com/maps/place/18.5,73.8" })
    }

    @Test fun `Google's cookie question on the way`() {
        val asked = "https://consent.google.com/ml?continue=https://www.google.com/maps/place/18.53,73.84/data%3D!3d18.53!4d73.84&gl=DE"
        assertEquals(Found.At(18.53, 73.84, null), MapLinks.read(asked))
    }

    @Test fun `addresses from a browser`() {
        assertEquals(
            "the place, not the middle of the map",
            Found.At(18.5194654, 73.8553467, "Shaniwar Wada"),
            MapLinks.read("https://www.google.co.in/maps/place/Shaniwar+Wada/@18.5194,73.8527,17z/data=!3m1!4b1!4m6!3m5!1s0x3bc2:0xa4!8m2!3d18.5194654!4d73.8553467!16s"),
        )
        assertEquals(Found.At(18.52, 73.85, null), MapLinks.read("https://www.google.com/maps/search/?api=1&query=18.52%2C73.85"))
        assertEquals(Found.Named("petrol pump"), MapLinks.read("https://www.google.com/maps/search/petrol+pump/@18.5,73.8,14z"))
        assertEquals("just a map", Found.At(18.5, 73.8, null), MapLinks.read("https://www.google.com/maps/@18.5,73.8,14z"))
        assertEquals(
            "an unnamed spot", Found.At(18.53119, 73.84461, null),
            MapLinks.read("https://www.google.com/maps/place/18%C2%B031'52.3%22N+73%C2%B050'40.6%22E/@18.5,73.8,17z/data=!3d18.53119!4d73.84461"),
        )
    }

    @Test fun `a shared route - where it ends`() {
        assertEquals(
            Found.At(18.7546, 73.4062, "Lonavala"),
            MapLinks.read("https://www.google.com/maps/dir/Pune/Lonavala/@18.6,73.6,11z/data=!4m13!1m5!1m1!1s0x1:0x2!2m2!1d73.8567!2d18.5204!1m5!1m1!1s0x3:0x4!2m2!1d73.4062!2d18.7546"),
        )
        assertEquals(Found.Named("Lonavala, Maharashtra"), MapLinks.read("https://www.google.com/maps/dir/?api=1&destination=Lonavala%2C+Maharashtra"))
    }

    @Test fun `WhatsApp - a location it opens in a map app`() {
        assertEquals(Found.At(18.52, 73.85, "Tea stall"), MapLinks.read("geo:18.52,73.85?q=18.52,73.85(Tea%20stall)"))
        assertEquals(Found.At(18.52, 73.85, null), MapLinks.read("geo:18.52,73.85?q=18.52,73.85()"))
        assertEquals("an & it didn't encode", Found.At(18.52, 73.85, "Tea"), MapLinks.read("geo:0,0?q=18.52,73.85(Tea & more)"))
        assertEquals("an address in a message", Found.Named("FC Road, Pune"), MapLinks.read("geo:0,0?q=FC%20Road%2C%20Pune"))
    }

    @Test fun `WhatsApp - the link in a copied location`() {
        assertEquals(Found.At(18.52, 73.85, null), MapLinks.read("Location: https://maps.google.com/?q=18.52,73.85"))
        assertEquals(Found.At(18.52, 73.85, "Tea stall"), MapLinks.read("https://maps.google.com/maps?q=Tea%2Bstall&sll=18.52,73.85".replace("%2B", "+")))
    }

    @Test fun `other geo links`() {
        assertEquals(Found.At(18.52, 73.85, null), MapLinks.read("geo:18.52,73.85"))
        assertEquals(Found.At(18.52, 73.85, null), MapLinks.read("geo:18.52,73.85,560;u=35?z=15"))
        assertEquals(Found.At(-33.86, 151.21, "Opera House"), MapLinks.read("geo:-33.86,151.21?q=Opera+House"))
        assertNull(MapLinks.read("geo:0,0"))
        assertNull(MapLinks.read("geo:"))
    }

    @Test fun `plain text`() {
        assertEquals(Found.At(18.52, 73.85, null), MapLinks.read("18.52, 73.85"))
        assertEquals(Found.Named("Hotel Sunny, Lonavala"), MapLinks.read("Hotel Sunny, Lonavala"))
        assertNull("not on Earth", MapLinks.read("118.52, 73.85"))
    }

    @Test fun `things that aren't a location`() {
        for (t in listOf(null, "", "  ", "12345", "https://example.com/maps/place/18.5,73.8", "https://www.google.com/search?q=pune", "https://maps.google.evil.com/?q=18.5,73.8", "x".repeat(500))) {
            assertNull("$t", MapLinks.read(t))
        }
    }

    @Test fun `what the search box treats as a link`() {
        assertTrue(MapLinks.isLink("https://maps.app.goo.gl/nb9t"))
        assertTrue(MapLinks.isLink("Shaniwar Wada https://maps.app.goo.gl/nb9t"))
        assertFalse(MapLinks.isLink("Shaniwar Wada"))
        assertFalse(MapLinks.isLink("https://example.com"))
    }
}
