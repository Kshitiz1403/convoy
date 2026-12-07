package app.convoy

import android.app.Application
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * Pin names from Google's reverse geocoding. The sample responses are hand-written in the shape the
 * real API returned around Pune (building first, then plus codes, numbers and repeated areas).
 */
@RunWith(RobolectricTestRunner::class) // for a real org.json
@Config(application = Application::class, sdk = [36])
class PlaceNamesTest {
    private fun part(name: String, vararg types: String) =
        """{"long_name":"$name","short_name":"$name","types":[${types.joinToString(",") { "\"$it\"" }}]}"""

    private fun result(types: List<String>, vararg parts: String) =
        """{"types":[${types.joinToString(",") { "\"$it\"" }}],"formatted_address":"…","address_components":[${parts.joinToString(",")}]}"""

    private fun response(vararg results: String, status: String = "OK") =
        JSONObject("""{"status":"$status","results":[${results.joinToString(",")}]}""")

    private val kothrud = part("Kothrud", "political", "sublocality", "sublocality_level_1")
    private val pune = part("Pune", "locality", "political")
    private val state = part("Maharashtra", "administrative_area_level_1", "political")
    private val india = part("India", "country", "political")

    @Test fun `named building, then area, then city`() {
        val r = response(
            result(
                listOf("street_address", "subpremise"),
                part("Vibhav Co op Society", "premise"), part("16", "street_number"),
                part("Mahatma Gandhi Society Road", "route"), part("Vrindavan Park", "neighborhood", "political"),
                part("Mahatma Society", "political", "sublocality", "sublocality_level_2"),
                kothrud, pune, state, india, part("411038", "postal_code"),
            ),
        )
        assertEquals("Vibhav Co op Society, Kothrud, Pune", GeocodeLabel.from(r))
    }

    @Test fun `a numbered building is skipped for the road`() {
        val r = response(
            result(listOf("premise"), part("118/12/12", "premise"), part("Cipla Foundation Road", "route"), kothrud, pune),
        )
        assertEquals("Cipla Foundation Road, Kothrud, Pune", GeocodeLabel.from(r))
    }

    @Test fun `no building or road - the neighbourhood`() {
        val r = response(
            result(
                listOf("premise", "street_address"), part("118/12/12", "premise"),
                part("Motiram Nagar", "political", "sublocality", "sublocality_level_2"),
                part("Warje", "political", "sublocality", "sublocality_level_1"), pune,
            ),
        )
        assertEquals("Motiram Nagar, Warje, Pune", GeocodeLabel.from(r))
    }

    @Test fun `plus codes are never a name, and a twice-spelled area appears once`() {
        val r = response(
            result(listOf("plus_code"), part("GR22+42", "plus_code"), pune), // a bare plus code result: skipped
            result(
                listOf("establishment", "lodging", "point_of_interest"), part("QC34+RFX", "plus_code"),
                part("Gawliwada", "political", "sublocality", "sublocality_level_2"),
                part("Gavliwada", "political", "sublocality", "sublocality_level_1"),
                part("Lonavala", "locality", "political"), state, india,
            ),
        )
        assertEquals("Gawliwada, Lonavala", GeocodeLabel.from(r))
    }

    @Test fun `a result stored only in Marathi is skipped for the next English one`() {
        // Seen in Kothrud: language=en, yet the nearest result's parts were all in Devanagari.
        val r = response(
            result(
                listOf("street_address"), part("बुध्द विहार", "establishment", "point_of_interest"), part("83/1/50", "premise"),
                part("शास्त्री नगर", "political", "sublocality", "sublocality_level_2"),
                part("कोथरूड", "political", "sublocality", "sublocality_level_1"), part("पुणे", "locality", "political"),
            ),
            result(
                listOf("street_address", "subpremise"), part("B-7", "premise"), part("Cluster_pune (M Corp.) 215", "premise"),
                part("Chintamani Paradise", "political", "sublocality", "sublocality_level_2"), kothrud, pune,
            ),
        )
        assertEquals("Chintamani Paradise, Kothrud, Pune", GeocodeLabel.from(r))
    }

    @Test fun `a result naming only the town is passed over for one naming the spot`() {
        val lonavala = part("Lonavala", "locality", "political")
        val r = response(
            result(listOf("establishment", "point_of_interest"), part("QC34+RFX", "plus_code"), lonavala, state),
            result(listOf("route"), part("Old Mumbai - Pune Highway", "route"), part("Gawliwada", "political", "sublocality", "sublocality_level_1"), lonavala),
        )
        assertEquals("Old Mumbai - Pune Highway, Gawliwada, Lonavala", GeocodeLabel.from(r))
    }

    @Test fun `an address filed under the wrong town is skipped`() {
        // Seen in Lonavala: a rooftop address 31 m away whose town was "Navi Mumbai", 60 km off. Google's own
        // town result for the spot said Lonavala. A building "named" with a plus code isn't a name either.
        val gawliwada = part("Gawliwada", "political", "sublocality", "sublocality_level_2")
        val gavliwada = part("Gavliwada", "political", "sublocality", "sublocality_level_1")
        val lonavala = part("Lonavala", "locality", "political")
        val r = response(
            result(
                listOf("street_address"), part("1", "street_number"),
                part("Ghansoli Gaon", "political", "sublocality", "sublocality_level_2"), gavliwada,
                part("Navi Mumbai", "locality", "political"),
            ),
            result(listOf("premise", "street_address"), part("QC44+J9X", "premise"), gawliwada, gavliwada, lonavala),
            result(listOf("locality", "political"), lonavala, part("Mawal", "administrative_area_level_4", "political")),
        )
        assertEquals("Gawliwada, Lonavala", GeocodeLabel.from(r))
    }

    @Test fun `a neighbourhood that is just the town's name doesn't count as naming the spot`() {
        // Seen in Hinjewadi: early results' "neighbourhood" was "Hinjawadi", the town itself.
        val hinjawadi = part("Hinjawadi", "locality", "political")
        val r = response(
            result(listOf("establishment"), part("Hinjawadi", "neighborhood", "political"), hinjawadi),
            result(listOf("street_address"), part("Hinjawadi Phase 2 Road", "route"), hinjawadi),
        )
        assertEquals("Hinjawadi Phase 2 Road, Hinjawadi", GeocodeLabel.from(r))
    }

    @Test fun `only the town is known - the town`() {
        val r = response(result(listOf("locality"), part("Pusane", "locality", "political"), state))
        assertEquals("Pusane", GeocodeLabel.from(r))
    }

    @Test fun `a building name that is database junk is skipped`() {
        val r = response(
            result(listOf("premise"), part("Cluster_pune (M Corp.) 215", "premise"), part("Suraj Nagar Road", "route"), kothrud, pune),
        )
        assertEquals("Suraj Nagar Road, Kothrud, Pune", GeocodeLabel.from(r))
    }

    @Test fun `out on a highway - unnamed road skipped, village and district`() {
        val r = response(
            result(
                listOf("route"), part("Unnamed Road", "route"),
                part("Kusgaon", "locality", "political"), part("Maval", "administrative_area_level_3", "political"), state,
            ),
        )
        assertEquals("Kusgaon", GeocodeLabel.from(r))
    }

    @Test fun `nothing here is not an error`() {
        assertNull(GeocodeLabel.from(response(status = "ZERO_RESULTS")))
    }

    @Test fun `refused (key, cap reached) is an error, so the caller falls back`() {
        val denied = JSONObject("""{"status":"OVER_QUERY_LIMIT","error_message":"You have exceeded your daily request quota","results":[]}""")
        try {
            GeocodeLabel.from(denied)
            fail("expected an error")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("OVER_QUERY_LIMIT"))
        }
    }

    @Test fun `same area spelled differently`() {
        assertTrue(GeocodeLabel.sameName("Gawliwada", "Gavliwada"))
        assertTrue(GeocodeLabel.sameName("Pune", "pune"))
        assertFalse(GeocodeLabel.sameName("Kothrud", "Karve Nagar"))
        assertFalse("short names must match exactly", GeocodeLabel.sameName("Wai", "Wadi"))
    }

    // --- Google first, OpenStreetMap when Google can't help ---

    private val osm: PlaceNamer = { _, _ -> "From OpenStreetMap" }

    @Test fun `Google's name when it has one`() = runBlocking {
        val name = PinNames.withFallback({ _, _ -> "From Google" }, osm, onGoogleFailed = { fail("no failure") })(18.5, 73.8)
        assertEquals("From Google", name)
    }

    @Test fun `OpenStreetMap when Google fails, and the failure is reported`() = runBlocking {
        val failures = mutableListOf<Exception>()
        val name = PinNames.withFallback({ _, _ -> throw IOException("Geocoding REQUEST_DENIED") }, osm, failures::add)(18.5, 73.8)
        assertEquals("From OpenStreetMap", name)
        assertEquals(1, failures.size)
    }

    @Test fun `OpenStreetMap when Google has no name, or isn't in use (not on Google's map)`() = runBlocking {
        assertEquals("From OpenStreetMap", PinNames.withFallback({ _, _ -> null }, osm, { fail("not a failure") })(18.5, 73.8))
        assertEquals("From OpenStreetMap", PinNames.withFallback(null, osm, { fail("not a failure") })(18.5, 73.8))
    }
}
