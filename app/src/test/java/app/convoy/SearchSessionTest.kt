package app.convoy

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SearchSessionTest {
    private val pune = Fix(18.52, 73.85)
    private val lonavalaG = Suggestion("g1", "Lonavala", "Maharashtra", 49_600.0, fromGoogle = true)
    private val lonavalaOsm = Place(18.75, 73.41, "Lonavala, Pune")

    private fun google(fail: Exception? = null) =
        FakeSource(google = true, answer = { listOf(lonavalaG) }, coordinates = { Place(18.7546, 73.4062, it.title) })
            .apply { failWith = fail }

    private fun osm() = FakeSource(answer = {
        listOf(Suggestion("osm1", "Lonavala", "Pune", null, fromGoogle = false, place = lonavalaOsm))
    })

    @Test fun `uses Google when it works`() = runBlocking {
        val g = google()
        val o = osm()
        val results = SearchSession(g, o).suggest("lonavala", pune)
        assertTrue(results.all { it.fromGoogle })
        assertEquals(listOf("lonavala"), g.asked)
        assertEquals(emptyList<String>(), o.asked)
    }

    @Test fun `falls back to OpenStreetMap when Google fails, for the rest of the visit`() = runBlocking {
        val g = google(fail = IOException("PERMISSION_DENIED: Places API (New) has not been used in project"))
        val o = osm()
        val failures = mutableListOf<Exception>()
        val session = SearchSession(g, o) { failures += it }

        assertEquals(listOf("osm1"), session.suggest("lonavala", pune).map { it.id })
        session.suggest("lonavala lake", pune)

        assertEquals("Google tried once, not on every keystroke", listOf("lonavala"), g.asked)
        assertEquals(listOf("lonavala", "lonavala lake"), o.asked)
        assertEquals(1, failures.size)
    }

    @Test fun `without a key it's OpenStreetMap only, from two letters`() = runBlocking {
        val o = osm()
        val session = SearchSession(google = null, fallback = o)
        assertEquals(2, session.minQuery)
        session.suggest("go", pune)
        assertEquals(listOf("go"), o.asked)
    }

    @Test fun `Google waits for a third letter (it bills per request)`() {
        assertEquals(3, SearchSession(google(), osm()).minQuery)
    }

    @Test fun `picking a Google result fetches its coordinates once, OSM results already have them`() = runBlocking {
        val g = google()
        val session = SearchSession(g, osm())
        val picked = session.resolve(lonavalaG)
        assertEquals(18.7546, picked!!.lat, 1e-9)
        assertEquals(listOf("g1"), g.resolved)

        val osmPick = Suggestion("osm1", "Lonavala", "Pune", null, fromGoogle = false, place = lonavalaOsm)
        assertEquals(lonavalaOsm, session.resolve(osmPick))
        assertEquals("no Google call for an OSM result", listOf("g1"), g.resolved)
    }
}
