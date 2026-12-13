package app.convoy

import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/**
 * Reads a location another app handed over: a Google Maps share or link, a geo: location (WhatsApp and
 * others), or plain coordinates or an address. Pure logic, except [open], which follows Google's short links.
 */
object MapLinks {
    sealed interface Found {
        /** Exactly here. [name] is null for a dropped pin. */
        data class At(val lat: Double, val lng: Double, val name: String?) : Found

        /**
         * A name or address without coordinates. Google Maps shares places this way, with their [placeId] to
         * look up the exact spot; without one, it's something to search for.
         */
        data class Named(val query: String, val placeId: String? = null) : Found

        /** A short link (maps.app.goo.gl): what it leads to says where. */
        data class Short(val url: String) : Found
    }

    private const val NUM = """[-+]?\d{1,3}(?:\.\d+)?"""
    /** 18.53,73.84 or 18.53,73.84(Name): the last bracket goes missing if the name has an & in it. */
    private val COORDS = Regex("""^\s*(?:loc:)?($NUM)\s*,\s*($NUM)\s*(?:\((.*?)\)?)?\s*$""", RegexOption.DOT_MATCHES_ALL)
    private val URL = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
    /** The place itself in a Google Maps address: ...!3d18.5312!4d73.8446 */
    private val PIN = Regex("""!3d($NUM)!4d($NUM)""")
    /** Google's own number for the place: ...!1s0x3bc2c1e2226b7b11:0xa4bb8106175ca68b */
    private val FEATURE = Regex("""!1s0x([0-9a-f]{1,16})(?::|%3A)0x([0-9a-f]{1,16})""", RegexOption.IGNORE_CASE)
    /** A stop on a shared route: ...!2m2!1d73.8446!2d18.5312 (longitude first) */
    private val STOP = Regex("""!2m2!1d($NUM)!2d($NUM)""")
    /** What the map was showing: only roughly the place. */
    private val CAMERA = Regex("""/@($NUM),($NUM)""")
    private val GOOGLE = Regex("""^(?:www\.|maps\.)?google\.[a-z]{2,3}(?:\.[a-z]{2})?$""")
    private val SHORT = setOf("maps.app.goo.gl", "goo.gl")
    private const val MAX_TEXT = 200
    private const val MAX_NAME = 60

    /** [text]: what was shared or pasted. A link in it wins; otherwise it's coordinates, a name or an address. */
    fun read(text: String?): Found? {
        val t = text?.trim().orEmpty()
        if (t.startsWith("geo:", ignoreCase = true)) return geo(t)
        val links = URL.findAll(t).map { it.value.trimEnd('.', ',', ')', '>', '"') }.toList()
        if (links.isNotEmpty()) return links.firstNotNullOfOrNull(::link)
        return if (t.length <= MAX_TEXT) place(t) else null
    }

    /** Whether [text] holds a link [read] understands, rather than something to search for. */
    fun isLink(text: String): Boolean = (URL.containsMatchIn(text) || text.trim().startsWith("geo:", ignoreCase = true)) && read(text) != null

    /** geo:18.53,73.84 or geo:0,0?q=18.53,73.84(Name) or geo:0,0?q=address */
    private fun geo(uri: String): Found? {
        val rest = uri.substring(4)
        val here = coords(rest.substringBefore('?').substringBefore(';').split(',').take(2).joinToString(","))
            ?.takeIf { it.lat != 0.0 || it.lng != 0.0 }
        val q = params(rest.substringAfter('?', ""))["q"]?.let(::place)
        return when (q) {
            is Found.At -> q
            is Found.Named -> here?.copy(name = q.query) ?: q
            else -> here
        }
    }

    private fun link(url: String): Found? {
        val uri = runCatching { URI(url.replace("|", "%7C").replace(" ", "%20")) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val path = uri.rawPath.orEmpty()
        val params = params(uri.rawQuery.orEmpty())
        if (host in SHORT) {
            val id = if (host == "goo.gl") path.substringAfter("/maps/", "") else path.trim('/')
            return if (id.isEmpty()) null else Found.Short(url.replaceFirst("http://", "https://"))
        }
        // Google asks about cookies first in some countries; the real address is inside.
        if (host.startsWith("consent.google.")) return params["continue"]?.let(::link)
        if (!GOOGLE.matches(host) || !(host.startsWith("maps.") || path.startsWith("/maps"))) return null

        val named = path.substringAfter("/place/", "").substringBefore('/').ifBlank { null }
            ?: path.substringAfter("/search/", "").substringBefore('/').ifBlank { null }
        val name = named?.let { place(decode(it)) }
        PIN.findAll(path).lastOrNull()?.let { return at(it.groupValues[1], it.groupValues[2], (name as? Found.Named)?.query) }
        if (path.contains("/dir/")) route(path)?.let { return it }
        // q=Name&sll=18.5,73.8 is how WhatsApp writes a named place.
        val id = FEATURE.find(path)?.let { placeId(it.groupValues[1], it.groupValues[2]) }
        val asked = listOf("q", "query", "destination", "daddr").firstNotNullOfOrNull { params[it]?.let(::place) }
            ?: if (name is Found.Named) name.copy(placeId = id) else name
        if (asked is Found.Named) params["sll"]?.let(::coords)?.let { return it.copy(name = asked.query) }
        return asked
            ?: listOf("ll", "center").firstNotNullOfOrNull { params[it]?.let(::coords) }
            ?: CAMERA.find(path)?.let { at(it.groupValues[1], it.groupValues[2], null) }
    }

    /**
     * The Places API's id for a place, from the two numbers Google Maps' links use: the same numbers, packed
     * as a small protobuf and base64-encoded. That's why those ids all start with "ChIJ".
     */
    internal fun placeId(first: String, second: String): String {
        val bytes = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
            .put(0x0A).put(0x12).put(0x09).putLong(first.toULong(16).toLong())
            .put(0x11).putLong(second.toULong(16).toLong())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.array())
    }

    /**
     * A name short enough to say out loud: "McDonald's, Shivajinagar, Pune". Google's address can be a dozen
     * parts long and doesn't always start with the place's name, which [title] says if it was shared along.
     */
    fun shortName(address: String, title: String? = null): String {
        val parts = address.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val name = title?.substringBefore(" - Google Maps")?.trim()?.takeIf { isName(it) && it.length <= MAX_NAME } ?: parts.firstOrNull() ?: address
        var rest = parts.filterNot { it.equals(name, ignoreCase = true) }
        repeat(2) { if (rest.size > 2) rest = rest.dropLast(1) } // the country, then the state and PIN code
        return (listOf(name) + rest.takeLast(2)).joinToString(", ")
    }

    /** A shared route: where it ends. */
    private fun route(path: String): Found? {
        val end = path.substringAfter("/dir/").substringBefore("/@").substringBefore("/data=").trimEnd('/').substringAfterLast('/')
        val name = place(decode(end))
        if (name is Found.At) return name
        return STOP.findAll(path).lastOrNull()?.let { at(it.groupValues[2], it.groupValues[1], (name as? Found.Named)?.query) } ?: name
    }

    private fun place(text: String): Found? = coords(text) ?: text.trim().takeIf(::isName)?.let(Found::Named)

    /** Google calls an unnamed spot 18°31'52.3"N 73°50'40.6"E. */
    private fun isName(text: String) = text.any(Char::isLetter) && '°' !in text

    private fun coords(text: String): Found.At? {
        val (lat, lng, name) = COORDS.find(text)?.destructured ?: return null
        return at(lat, lng, name)
    }

    private fun at(lat: String, lng: String, name: String?): Found.At? {
        val (y, x) = (lat.toDoubleOrNull() ?: return null) to (lng.toDoubleOrNull() ?: return null)
        if (y !in -90.0..90.0 || x !in -180.0..180.0) return null
        return Found.At(y, x, name?.trim()?.takeIf(::isName))
    }

    private fun params(query: String): Map<String, String> =
        query.split('&').filter { '=' in it }.associate { it.substringBefore('=') to decode(it.substringAfter('=')) }

    private fun decode(s: String): String = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    /**
     * Follows a short link to the place it stands for; anything else comes back as it is. Null if it leads
     * nowhere useful. Throws without a connection. [next] answers where an address redirects to.
     */
    suspend fun open(found: Found, next: suspend (String) -> String?): Found? {
        var f: Found? = found
        repeat(4) {
            val short = f as? Found.Short ?: return f
            f = next(short.url)?.let(::link)
        }
        return f.takeIf { it !is Found.Short }
    }
}
