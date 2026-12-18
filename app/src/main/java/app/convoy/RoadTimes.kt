package app.convoy

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

/** A spot on the map, without a name. */
data class Spot(val lat: Double, val lng: Double)

/** A trip by road. [rough]: estimated without traffic, so it can be well off. */
data class RoadTrip(val seconds: Long, val meters: Double, val rough: Boolean = false)

/** The road to a place from each of the given spots, in the same order; null where there's no way. Throws if it can't say. */
typealias RoadTimes = suspend (from: List<Spot>, to: Spot) -> List<RoadTrip?>

/**
 * How long the road takes. Google's Routes API when the map on screen is Google's (its terms only allow its
 * results with a Google map): two-wheeler times with live traffic. If Google fails (daily cap reached, key
 * refused) or has no way there (it knows two-wheeler routes in some countries only), a rough time from
 * OpenStreetMap's free routing server instead.
 *
 * Only positions are sent, never names or who they belong to.
 */
object Roads {
    private var google: GoogleRoadTimes? = null
    private var reported = false

    fun init(context: Context, apiKey: String) {
        google = GoogleRoadTimes(apiKey, context.packageName, Sys.signingSha1(context))
    }

    suspend fun times(from: List<Spot>, to: Spot, twoWheeler: Boolean, onGoogleMap: Boolean): List<RoadTrip?> {
        val g = google.takeIf { onGoogleMap }
        Diag.log("arrival times: asking ${if (g != null) "Google" else "OpenStreetMap"} for ${from.size}")
        return withFallback(
            google = g?.let { { f, t -> it.times(f, t, twoWheeler) } },
            fallback = OsmRoadTimes::times,
            onGoogleFailed = {
                // Once is enough to know about: with the daily cap reached, every later request fails the same way.
                if (reported) Diag.log("Google arrival times failed again: ${it.message}")
                else Diag.error("Google arrival times failed; using OpenStreetMap", it)
                reported = true
            },
        )(from, to)
    }

    /** [google] first; [fallback] for everything if it fails, or for the spots it has no way from. */
    fun withFallback(google: RoadTimes?, fallback: RoadTimes, onGoogleFailed: (Exception) -> Unit): RoadTimes = { from, to ->
        val found = google?.let {
            try {
                it(from, to)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onGoogleFailed(e)
                null
            }
        } ?: from.map { null }
        val missing = from.indices.filter { found[it] == null }
        if (missing.isEmpty()) found
        else {
            val rest = try {
                fallback(missing.map { from[it] }, to)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (missing.size == from.size) throw e // nothing at all to show for it
                missing.map { null }
            }
            found.mapIndexed { i, trip -> trip ?: rest[missing.indexOf(i)] }
        }
    }
}

/**
 * Google's Routes API (Compute Route Matrix). It bills per starting point: with two-wheeler routes that's the
 * Enterprise tier, free for 7,000 a month in India and 1,000 elsewhere (Dec 2026), so [EtaBook] asks sparingly.
 * The key is restricted to this app, hence the package name and certificate.
 */
class GoogleRoadTimes(private val apiKey: String, private val packageName: String, private val certSha1: String?) {
    suspend fun times(from: List<Spot>, to: Spot, twoWheeler: Boolean): List<RoadTrip?> = withContext(Dispatchers.IO) {
        val headers = buildMap {
            put("X-Goog-Api-Key", apiKey)
            put("X-Goog-FieldMask", "originIndex,duration,distanceMeters,condition,status")
            put("X-Android-Package", packageName)
            certSha1?.let { put("X-Android-Cert", it) }
        }
        Usage.count(Use.GOOGLE_TIME, from.size) // what Google counts: one for each way asked about
        parse(Http.post(URL, request(from, to, twoWheeler), headers), from.size)
    }

    companion object {
        private const val URL = "https://routes.googleapis.com/distanceMatrix/v2:computeRouteMatrix"

        fun request(from: List<Spot>, to: Spot, twoWheeler: Boolean): String {
            fun waypoint(s: Spot) = JSONObject().put(
                "waypoint",
                JSONObject().put("location", JSONObject().put("latLng", JSONObject().put("latitude", s.lat).put("longitude", s.lng))),
            )
            return JSONObject()
                .put("origins", JSONArray(from.map(::waypoint)))
                .put("destinations", JSONArray(listOf(waypoint(to))))
                .put("travelMode", if (twoWheeler) "TWO_WHEELER" else "DRIVE")
                .put("routingPreference", "TRAFFIC_AWARE")
                .toString()
        }

        /** The answers come in any order, each naming its starting point. Zeros are left out. */
        fun parse(json: String, count: Int): List<RoadTrip?> {
            val trips = arrayOfNulls<RoadTrip>(count)
            val answers = JSONArray(json)
            for (i in 0 until answers.length()) {
                val a = answers.getJSONObject(i)
                if (a.optString("condition") != "ROUTE_EXISTS" || (a.optJSONObject("status")?.optInt("code") ?: 0) != 0) continue
                val seconds = a.optString("duration", "0s").removeSuffix("s").toDoubleOrNull() ?: continue
                val from = a.optInt("originIndex")
                if (from in trips.indices) trips[from] = RoadTrip(seconds.toLong(), a.optDouble("distanceMeters", 0.0))
            }
            return trips.toList()
        }
    }
}

/**
 * OpenStreetMap's free routing server (OSRM, run by FOSSGIS): no key. Its terms allow small apps that credit
 * OpenStreetMap, name themselves and ask at most once a second.
 *
 * Its distances are right but it assumes empty roads and European speeds. Against Google's two-wheeler times for
 * 14 trips around Pune, Mumbai and Bengaluru (Dec 2026) the real time was 1.0 to 2.5 times longer; [SLOWER] puts
 * 10 of the 14 within 25%. Hence "about".
 */
object OsmRoadTimes {
    private const val SLOWER = 1.6
    private const val APART_MS = 1_100L
    private var lastAsked = 0L

    suspend fun times(from: List<Spot>, to: Spot): List<RoadTrip?> {
        val wait = lastAsked + APART_MS - SystemClock.elapsedRealtime()
        if (lastAsked > 0 && wait > 0) delay(wait)
        lastAsked = SystemClock.elapsedRealtime()
        // It can take 9 seconds to answer.
        return withContext(Dispatchers.IO) { parse(Http.get(url(from, to), answerWithinMs = 20_000)) }
    }

    fun url(from: List<Spot>, to: Spot): String {
        val spots = (from + to).joinToString(";") { String.format(Locale.US, "%.5f,%.5f", it.lng, it.lat) }
        return "https://routing.openstreetmap.de/routed-car/table/v1/driving/$spots" +
            "?sources=${from.indices.joinToString(";")}&destinations=${from.size}&annotations=duration,distance"
    }

    fun parse(json: String): List<RoadTrip?> {
        val answer = JSONObject(json)
        if (answer.optString("code") != "Ok") throw IOException("OSRM: ${answer.optString("code")}")
        val seconds = answer.getJSONArray("durations")
        val meters = answer.getJSONArray("distances")
        return (0 until seconds.length()).map { i ->
            val s = seconds.getJSONArray(i)
            val m = meters.getJSONArray(i)
            if (s.isNull(0) || m.isNull(0)) null // no way there
            else RoadTrip((s.getDouble(0) * SLOWER).toLong(), m.getDouble(0), rough = true)
        }
    }
}
