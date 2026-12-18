package app.convoy

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

/** Looks up a readable name for a spot on the map, or null if there isn't one. */
typealias PlaceNamer = suspend (lat: Double, lng: Double) -> String?

/**
 * Names for dropped pins ("Vibhav Co op Society, Kothrud, Pune").
 *
 * Google's Geocoding API when the map on screen is Google's (Google's terms only allow its results on
 * a Google map), else OpenStreetMap via Photon. Google failing (key refused, daily cap reached,
 * offline) or having no name also falls back to OpenStreetMap, so a pin always gets a name if anyone
 * has one.
 */
object PinNames {
    private var google: PlaceNamer? = null

    fun init(context: Context, apiKey: String) {
        google = GoogleGeocoder(apiKey, context.packageName, Sys.signingSha1(context))::name
    }

    suspend fun name(lat: Double, lng: Double, onGoogleMap: Boolean): String? = withFallback(
        google = google.takeIf { onGoogleMap },
        fallback = PlaceSearch::reverse,
        onGoogleFailed = { Diag.error("Google pin name failed; using OpenStreetMap", it) },
    )(lat, lng)

    /** [google] first; [fallback] if it fails or has nothing. */
    fun withFallback(google: PlaceNamer?, fallback: PlaceNamer, onGoogleFailed: (Exception) -> Unit): PlaceNamer =
        { lat, lng ->
            val fromGoogle = google?.let {
                try {
                    it(lat, lng)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onGoogleFailed(e)
                    null
                }
            }
            fromGoogle ?: fallback(lat, lng)
        }
}

/**
 * Google's reverse geocoding. The key is restricted to this app, so requests carry the package name and
 * the signing certificate's SHA-1, which Google checks against the key's allowed apps.
 */
class GoogleGeocoder(private val apiKey: String, private val packageName: String, private val certSha1: String?) {
    suspend fun name(lat: Double, lng: Double): String? = withContext(Dispatchers.IO) {
        val at = String.format(Locale.US, "%.6f,%.6f", lat, lng)
        val headers = buildMap {
            put("X-Android-Package", packageName)
            certSha1?.let { put("X-Android-Cert", it) }
        }
        Usage.count(Use.GOOGLE_PIN)
        val json = Http.get("https://maps.googleapis.com/maps/api/geocode/json?latlng=$at&language=en&key=$apiKey", headers)
        GeocodeLabel.from(JSONObject(json))
    }
}

/**
 * Turns a Geocoding response into a short name: the most specific useful part (a named building,
 * the road, or the neighbourhood), then the area, then the city.
 *
 * Google's own formatted address is too long for a pin ("16, Mahatma Gandhi Society Rd, Vrindavan Park,
 * Mahatma Society, Kothrud, Pune, Maharashtra 411038, India") and its first result is often just a
 * building number or a plus code, so the name is built from the address parts instead.
 */
object GeocodeLabel {
    /** Null when Google has no name for the spot. Throws when Google refuses (bad key, cap reached). */
    fun from(response: JSONObject): String? {
        when (val status = response.optString("status")) {
            "OK" -> Unit
            "ZERO_RESULTS" -> return null
            else -> throw IOException("Geocoding $status: ${response.optString("error_message")}")
        }
        val array = response.optJSONArray("results") ?: return null
        val results = (0 until array.length()).map { array.getJSONObject(it) }
            .filterNot { r -> r.types().all { it == "plus_code" } } // just "GR22+42 Pune, Maharashtra, India"
        // Individual addresses are sometimes filed under the wrong town (an address in Lonavala listed in
        // "Navi Mumbai", 60 km away). Google's own result for the town is reliable: skip addresses that disagree.
        val town = results.firstOrNull { "locality" in it.types() }?.let { parts(it)["locality"] }

        // Nearest first. Prefer the first result that names the spot itself (building, road, neighbourhood);
        // only if none does, settle for the area or town ("Pusane" out on the highway).
        var areaOnly: String? = null
        for (result in results) {
            val parts = parts(result)
            val itsTown = parts["locality"]
            if (town != null && itsTown != null && !sameName(itsTown, town)) continue
            val (label, namesSpot) = label(parts) ?: continue
            if (namesSpot) return label
            if (areaOnly == null) areaOnly = label
        }
        return areaOnly
    }

    /** A result's address parts by type; the first part with a type wins (Google lists the most specific first). */
    private fun parts(result: JSONObject): Map<String, String> {
        val parts = mutableMapOf<String, String>()
        val components = result.optJSONArray("address_components") ?: return parts
        for (i in 0 until components.length()) {
            val c = components.getJSONObject(i)
            val name = c.optString("long_name").trim()
            // We ask for English, but some places are stored only in Marathi or Hindi: skip those parts, and a
            // result with nothing else falls through to the next result.
            if (name.isEmpty() || !isLatin(name)) continue
            for (type in c.types()) parts.putIfAbsent(type, name)
        }
        return parts
    }

    /** The short name from a result's parts, and whether it names the spot itself rather than just the area or town. */
    private fun label(parts: Map<String, String>): Pair<String, Boolean>? {
        fun first(vararg types: String) = types.firstNotNullOfOrNull { parts[it] }

        val spot = parts["premise"]?.takeIf(::isNamed)
            ?: parts["route"]?.takeUnless { it.equals("Unnamed Road", ignoreCase = true) }
            ?: parts["neighborhood"]
            ?: parts["sublocality_level_2"]
        val area = first("sublocality_level_1", "sublocality")
        val city = first("locality", "administrative_area_level_3", "administrative_area_level_2")

        val picked = mutableListOf<String>()
        for (p in listOfNotNull(spot, area, city)) if (picked.none { sameName(it, p) }) picked += p
        if (picked.isEmpty()) return null
        // A "neighbourhood" that's just the town's name ("Hinjawadi, Hinjawadi") doesn't name the spot.
        val namesSpot = spot != null && listOfNotNull(area, city).none { sameName(it, spot) }
        return picked.joinToString(", ") to namesSpot
    }

    /**
     * "Vibhav Co op Society" is a name. "118/12/12" or "B-7" is just a number, "QC44+J9X" is a plus code,
     * and "Cluster_pune (M Corp.) 215" is database junk.
     */
    private fun isNamed(s: String) = s.count { it.isLetter() } >= 3 && '_' !in s && '+' !in s

    private fun isLatin(s: String) =
        s.none { it.isLetter() && Character.UnicodeScript.of(it.code) != Character.UnicodeScript.LATIN }

    /** Google sometimes lists the same area twice with different spellings ("Gawliwada", "Gavliwada"). */
    internal fun sameName(a: String, b: String): Boolean {
        val x = a.lowercase().filter { it.isLetter() }
        val y = b.lowercase().filter { it.isLetter() }
        if (x == y) return true
        return minOf(x.length, y.length) >= 6 && editDistance(x, y) <= 2
    }

    private fun editDistance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return prev[b.length]
    }

    private fun JSONObject.types(): List<String> {
        val t = optJSONArray("types") ?: return emptyList()
        return (0 until t.length()).map { t.getString(it) }
    }
}
