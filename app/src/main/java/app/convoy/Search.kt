package app.convoy

import android.content.Context
import com.google.android.gms.maps.model.LatLng
import com.google.android.libraries.places.api.Places
import com.google.android.libraries.places.api.model.AutocompleteSessionToken
import com.google.android.libraries.places.api.model.CircularBounds
import com.google.android.libraries.places.api.net.FetchPlaceRequest
import com.google.android.libraries.places.api.net.FindAutocompletePredictionsRequest
import com.google.android.libraries.places.api.net.PlacesClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import com.google.android.libraries.places.api.model.Place as GooglePlace

/** One search result. Google suggestions have no coordinates until picked, so [place] is null for them. */
data class Suggestion(
    val id: String,
    val title: String,
    val subtitle: String,
    val distanceM: Double?,
    val fromGoogle: Boolean,
    val place: Place? = null,
) {
    /** "Title, subtitle": the name a picked place gets. */
    val label: String get() = listOf(title, subtitle).filter { it.isNotBlank() }.joinToString(", ")
}

/** Where search results come from. */
interface PlaceSource {
    suspend fun suggest(query: String, near: Fix?): List<Suggestion>

    /** Coordinates for a suggestion this source returned. */
    suspend fun resolve(s: Suggestion): Place?
}

/** Photon (OpenStreetMap): free, no key, results come with coordinates. */
class PhotonSource : PlaceSource {
    override suspend fun suggest(query: String, near: Fix?): List<Suggestion> =
        PlaceSearch.search(query, near).map { p ->
            Suggestion(
                id = "${p.lat},${p.lng}",
                title = p.label.substringBefore(","),
                subtitle = p.label.substringAfter(", ", ""),
                distanceM = near?.let { Geo.distanceM(it.lat, it.lng, p.lat, p.lng) },
                fromGoogle = false,
                place = p,
            )
        }

    override suspend fun resolve(s: Suggestion): Place? = s.place
}

/**
 * Google Places (New) autocomplete. One instance is one billing session: the type-ahead requests
 * share a token, and fetching the picked place's coordinates with that token closes it.
 *
 * Cost (Dec 2026): autocomplete requests are free for 10,000 a month, fetching LOCATION only is
 * "Place Details Essentials", also free for 10,000 a month. Asking for the name (DISPLAY_NAME)
 * would bill the much dearer Enterprise tier, so the name comes from the suggestion instead.
 */
class GooglePlacesSource(private val client: PlacesClient) : PlaceSource {
    private var session = AutocompleteSessionToken.newInstance()

    override suspend fun suggest(query: String, near: Fix?): List<Suggestion> {
        val request = FindAutocompletePredictionsRequest.builder()
            .setQuery(query)
            .setSessionToken(session)
            .apply {
                if (near != null) {
                    val here = LatLng(near.lat, near.lng)
                    setOrigin(here) // gives distanceMeters on each prediction
                    setLocationBias(CircularBounds.newInstance(here, BIAS_RADIUS_M))
                }
            }
            .build()
        return client.findAutocompletePredictions(request).await().autocompletePredictions.map { p ->
            Suggestion(
                id = p.placeId,
                title = p.getPrimaryText(null).toString(),
                subtitle = p.getSecondaryText(null).toString(),
                distanceM = p.distanceMeters?.toDouble(),
                fromGoogle = true,
            )
        }
    }

    override suspend fun resolve(s: Suggestion): Place? {
        val request = FetchPlaceRequest.builder(s.id, listOf(GooglePlace.Field.LOCATION))
            .setSessionToken(session)
            .build()
        session = AutocompleteSessionToken.newInstance() // this call ends the session
        val location = client.fetchPlace(request).await().place.location ?: return null
        return Place(location.latitude, location.longitude, s.label)
    }

    private companion object {
        /**
         * Bias, not a limit. Measured in Pune: at 50 km "dmart" put a branch 16 km away above the one
         * 1.3 km away; at 10 km the nearest came first and "lonavala" (50 km off) was still found; at
         * 3 km a car park outranked real branches.
         */
        const val BIAS_RADIUS_M = 10_000.0
    }
}

/**
 * One visit to the search page. Uses Google when it's set up, and drops to OpenStreetMap for the
 * rest of the visit if Google fails (Places API not enabled on the key, billing, outage), so
 * search keeps working.
 */
class SearchSession(
    private val google: PlaceSource?,
    private val fallback: PlaceSource,
    /** Places picked before, offered again without searching. */
    val history: SearchHistory = SearchHistory.inMemory(),
    private val onGoogleFailed: (Exception) -> Unit = {},
) {
    /** Google search is configured for this build. */
    val googleConfigured: Boolean get() = google != null

    /** Shortest query worth sending: Google bills per request, so wait for a third letter. */
    val minQuery: Int get() = if (google != null) 3 else 2

    private var googleFailed = false

    suspend fun suggest(query: String, near: Fix?): List<Suggestion> {
        val g = google
        if (g != null && !googleFailed) {
            try {
                return g.suggest(query, near)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                googleFailed = true
                onGoogleFailed(e)
            }
        }
        return fallback.suggest(query, near)
    }

    suspend fun resolve(s: Suggestion): Place? = s.place ?: google?.resolve(s)
}

/** The app's Google Places client, when the build has a Maps key. */
object GoogleSearch {
    var client: PlacesClient? = null
        private set

    fun init(context: Context, apiKey: String) {
        bestEffort {
            Places.initializeWithNewPlacesApiEnabled(context, apiKey)
            client = Places.createClient(context)
        }
    }
}
