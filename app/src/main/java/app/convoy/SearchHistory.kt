package app.convoy

import org.json.JSONArray
import org.json.JSONObject

/** A place picked from search before. */
data class Recent(val place: Place, val fromGoogle: Boolean, val savedAt: Long) {
    val title: String get() = place.label.substringBefore(", ")
    val subtitle: String get() = place.label.substringAfter(", ", "")
}

/**
 * Places you picked from search, newest first, kept on this phone. Picking one again needs no search
 * at all, so it's instant and costs no Google requests.
 *
 * Google's terms allow keeping a place's coordinates for 30 days, so places that came from Google are
 * forgotten after that. OpenStreetMap places stay until newer picks push them out.
 */
class SearchHistory(private val store: Store, private val now: () -> Long = System::currentTimeMillis) {
    /** Where the list is kept: a JSON array. */
    interface Store {
        fun read(): String?
        fun write(json: String)
    }

    /** Everything still kept, newest first. */
    fun all(): List<Recent> {
        val kept = load()
        val fresh = kept.filter { !it.fromGoogle || now() - it.savedAt < GOOGLE_KEEP_MS }
        if (fresh.size != kept.size) save(fresh)
        return fresh
    }

    /** Recent places whose name contains [query] (as typed), newest first. */
    fun matching(query: String, max: Int = 3): List<Recent> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return all().filter { it.place.label.contains(q, ignoreCase = true) }.take(max)
    }

    /** Puts [place] at the top; picking the same place again moves it rather than adding a copy. */
    fun add(place: Place, fromGoogle: Boolean) {
        val entry = Recent(Place(place.lat, place.lng, place.label), fromGoogle, now())
        save((listOf(entry) + all().filterNot { it.isSamePlace(entry) }).take(MAX))
    }

    /** Picked again: back to the top. Its age stays from when its coordinates were fetched. */
    fun pickedAgain(recent: Recent) = save((listOf(recent) + all().filterNot { it.isSamePlace(recent) }).take(MAX))

    fun forget(recent: Recent) = save(all().filterNot { it.isSamePlace(recent) })

    private fun Recent.isSamePlace(other: Recent) =
        place.label.equals(other.place.label, ignoreCase = true) &&
            Geo.distanceM(place.lat, place.lng, other.place.lat, other.place.lng) < SAME_PLACE_M

    private fun load(): List<Recent> = runCatching {
        val array = JSONArray(store.read() ?: return emptyList())
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            Recent(Place(o.getDouble("lat"), o.getDouble("lng"), o.getString("label")), o.optBoolean("google"), o.getLong("at"))
        }
    }.getOrDefault(emptyList()) // unreadable (shouldn't happen): start afresh rather than break search

    private fun save(list: List<Recent>) {
        val array = JSONArray()
        for (r in list) {
            array.put(
                JSONObject().put("lat", r.place.lat).put("lng", r.place.lng).put("label", r.place.label)
                    .put("google", r.fromGoogle).put("at", r.savedAt),
            )
        }
        store.write(array.toString())
    }

    companion object {
        const val MAX = 12
        const val GOOGLE_KEEP_MS = 30 * 24 * 60 * 60_000L
        /** Same name within this distance: the same place (a chain's other branch is further away). */
        private const val SAME_PLACE_M = 200.0

        /** Kept only while the app runs: for tests and previews. */
        fun inMemory(): SearchHistory = SearchHistory(object : Store {
            private var json: String? = null
            override fun read() = json
            override fun write(json: String) { this.json = json }
        })
    }
}
