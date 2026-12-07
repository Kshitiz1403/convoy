package app.convoy

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Recently picked places: newest first, no copies, a fixed number, and Google's 30-day limit. */
@RunWith(RobolectricTestRunner::class) // for a real org.json
@Config(application = Application::class, sdk = [36])
class SearchHistoryTest {
    private var now = 1_765_000_000_000L
    private var saved: String? = null
    private val store = object : SearchHistory.Store {
        override fun read() = saved
        override fun write(json: String) { saved = json }
    }
    private val history = SearchHistory(store) { now }

    private val lonavala = Place(18.7546, 73.4062, "Lonavala, Maharashtra, India")
    private val dmart = Place(18.5074, 73.8077, "DMart, Karve Nagar, Pune")
    private val dmartElsewhere = Place(18.5590, 73.7868, "DMart, Karve Nagar, Pune") // same name, 6 km away

    private fun labels() = history.all().map { it.place.label }

    @Test fun `newest first, and picking a place again moves it up instead of copying it`() {
        history.add(lonavala, fromGoogle = true)
        history.add(dmart, fromGoogle = true)
        history.add(lonavala.copy(lat = 18.7547), fromGoogle = true) // the same place, a few metres off
        assertEquals(listOf(lonavala.label, dmart.label), labels())
    }

    @Test fun `a chain's other branch is a different place`() {
        history.add(dmart, fromGoogle = false)
        history.add(dmartElsewhere, fromGoogle = false)
        assertEquals(2, history.all().size)
    }

    @Test fun `keeps the latest twelve`() {
        repeat(15) { i -> history.add(Place(18.0 + i, 73.0, "Place $i"), fromGoogle = false) }
        assertEquals(SearchHistory.MAX, history.all().size)
        assertEquals("Place 14", history.all().first().place.label)
    }

    @Test fun `Google places are forgotten after 30 days, OpenStreetMap places are kept`() {
        history.add(lonavala, fromGoogle = true)
        history.add(dmart, fromGoogle = false)
        now += SearchHistory.GOOGLE_KEEP_MS - 60_000
        assertEquals(2, history.all().size)
        now += 120_000
        assertEquals(listOf(dmart.label), labels())
    }

    @Test fun `picking a recent again doesn't restart Google's 30 days`() {
        history.add(lonavala, fromGoogle = true)
        history.add(dmart, fromGoogle = false)
        now += 20L * 24 * 60 * 60_000
        history.pickedAgain(history.all().last())
        assertEquals(lonavala.label, history.all().first().place.label)
        now += 11L * 24 * 60 * 60_000 // 31 days after it was fetched
        assertEquals(listOf(dmart.label), labels())
    }

    @Test fun `forgetting one`() {
        history.add(lonavala, fromGoogle = true)
        history.add(dmart, fromGoogle = true)
        history.forget(history.all().first())
        assertEquals(listOf(lonavala.label), labels())
    }

    @Test fun `matching what's typed`() {
        history.add(lonavala, fromGoogle = true)
        history.add(dmart, fromGoogle = true)
        assertEquals(listOf(lonavala.label), history.matching("lona").map { it.place.label })
        assertEquals(listOf(dmart.label), history.matching("karve").map { it.place.label })
        assertEquals(emptyList<Recent>(), history.matching("  "))
    }

    @Test fun `survives being read back, and an unreadable list starts afresh`() {
        history.add(lonavala, fromGoogle = true)
        val again = SearchHistory(store) { now }
        assertEquals(listOf(Recent(lonavala, fromGoogle = true, savedAt = now)), again.all())
        saved = "not json"
        assertEquals(emptyList<Recent>(), again.all())
    }
}
