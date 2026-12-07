package app.convoy

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Someone a rider wants texted when their SOS doesn't get through. Kept on this phone only. */
data class SosContact(val name: String, val number: String)

object SosContacts {
    fun parse(json: String?): List<SosContact> = runCatching {
        val array = JSONArray(json ?: return emptyList())
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            SosContact(o.optString("name"), o.getString("number"))
        }
    }.getOrDefault(emptyList())

    fun toJson(list: List<SosContact>): String =
        JSONArray().apply { list.forEach { put(JSONObject().put("name", it.name).put("number", it.number)) } }.toString()
}

/**
 * What an SOS text says and who gets it. Pure logic, unit-tested; the ride service sends them.
 *
 * Every text carries the time of the SOS: without mobile network a text can arrive long after it was
 * sent (Convoy keeps retrying), and the time tells the reader how old the news is.
 */
object SosText {
    /** A location this much older than the SOS gets its own time. */
    private const val STALE_FIX_MS = 2 * 60_000L

    /** "SOS from Asha (Convoy) at 4:43 PM, 7 Dec: may have crashed. Location: https://maps.google.com/?q=…" */
    fun message(
        name: String,
        crash: Boolean,
        sosAt: Long,
        lat: Double?,
        lng: Double?,
        fixAt: Long?,
        zone: TimeZone = TimeZone.getDefault(),
    ): String {
        val what = if (crash) "may have crashed" else "needs help"
        val where = if (lat != null && lng != null) {
            val stale = fixAt != null && sosAt - fixAt > STALE_FIX_MS
            "Location: https://maps.google.com/?q=%.5f,%.5f".format(Locale.US, lat, lng) +
                (if (stale) " (as of ${time(fixAt!!, zone)})" else "")
        } else {
            "Location unknown."
        }
        return "SOS from $name (Convoy) at ${dateTime(sosAt, zone)}: $what. $where"
    }

    /** After a texted SOS is cancelled, the same people are told, so nobody panics over a resolved alarm. */
    fun cancelled(name: String, at: Long, zone: TimeZone = TimeZone.getDefault()) =
        "$name cancelled their Convoy SOS at ${dateTime(at, zone)}."

    /**
     * Group members' numbers (not mine) and this phone's extra contacts, each once. Numbers are compared
     * without spaces, dashes or brackets, and the last 10 digits decide ("+91 98765 43210" = "098765-43210").
     */
    fun recipients(riders: Collection<Rider>, myId: String?, myNumber: String, contacts: List<SosContact>): List<String> {
        val mine = key(myNumber)
        val seen = mutableSetOf<String>()
        return (riders.filter { it.uid != myId }.mapNotNull { it.phone } + contacts.map { it.number })
            .map(::clean)
            .filter { it.count(Char::isDigit) >= 3 }
            .filter { key(it) != mine && seen.add(key(it)) }
    }

    /** Dialable: digits, and a leading +. */
    fun clean(number: String): String {
        val digits = number.filter { it.isDigit() }
        return if (number.trim().startsWith("+")) "+$digits" else digits
    }

    private fun key(number: String) = number.filter { it.isDigit() }.takeLast(10)

    private fun time(at: Long, zone: TimeZone) = SimpleDateFormat("h:mm a", Locale.ENGLISH).apply { timeZone = zone }.format(Date(at))

    private fun dateTime(at: Long, zone: TimeZone) =
        SimpleDateFormat("h:mm a, d MMM", Locale.ENGLISH).apply { timeZone = zone }.format(Date(at))
}

/**
 * Decides when an SOS needs texting: when no friend's phone has confirmed receiving it within [waitMs]
 * (no data here, or on their side, or nobody else riding). And when a texted SOS is later cancelled.
 * Pure logic, unit-tested; the ride service checks it every few seconds.
 */
class SosFallback(private val startedAt: Long, private val waitMs: Long = WAIT_MS) {
    companion object {
        const val WAIT_MS = 30_000L
    }

    private val firstSeen = mutableMapOf<String, Long>()
    private val settled = mutableSetOf<String>()
    private val texted = mutableSetOf<String>()
    private val cancelTold = mutableSetOf<String>()

    /** My SOS calls that nobody has confirmed after [waitMs]: text them now (each once). */
    fun due(halts: List<Halt>, acks: Map<String, Map<String, Long>>, myId: String?, now: Long): List<Halt> = buildList {
        for (h in halts) {
            if (h.uid != myId || h.reason != Reason.SOS || h.id in settled) continue
            val delivered = acks[h.id].orEmpty().keys.any { it != myId }
            if (h.ts < startedAt - AlertEngine.GRACE_MS || h.cancelled || delivered) {
                settled += h.id
                continue
            }
            val seen = firstSeen.getOrPut(h.id) { now }
            if (now - seen >= waitMs) {
                settled += h.id
                texted += h.id
                add(h)
            }
        }
    }

    /** SOS calls that were texted and have since been cancelled: tell the same people (each once). */
    fun cancelledAfterTexting(halts: List<Halt>): List<Halt> =
        halts.filter { it.id in texted && it.cancelled && cancelTold.add(it.id) }
}
