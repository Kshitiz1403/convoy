package app.convoy

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Someone a rider wants texted their SOS: family, usually. Kept on this phone only. */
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

    /** Who each SOS (by its id) was texted to. */
    fun parseTexted(json: String?): Map<String, List<SosContact>> = runCatching {
        val all = JSONObject(json ?: return emptyMap())
        all.keys().asSequence().associateWith { parse(all.getJSONArray(it).toString()) }
    }.getOrDefault(emptyMap())

    /** The latest few are enough: it's for telling them that one was cancelled. */
    fun textedToJson(texted: Map<String, List<SosContact>>): String =
        JSONObject().apply { texted.entries.toList().takeLast(5).forEach { (id, list) -> put(id, JSONArray(toJson(list))) } }.toString()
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

    /** Group members (not me) who shared a number, and whose phone doesn't have the SOS yet. */
    fun friends(riders: Collection<Rider>, myId: String?, got: Set<String>): List<SosContact> =
        riders.filter { it.uid != myId && it.uid !in got }.mapNotNull { r -> r.phone?.let { SosContact(r.name, it) } }

    /**
     * Everyone once, not me, and nobody in [already]. Numbers are compared without spaces, dashes or brackets,
     * and the last 10 digits decide ("+91 98765 43210" = "098765-43210").
     */
    fun recipients(people: List<SosContact>, myNumber: String, already: List<SosContact> = emptyList()): List<SosContact> {
        val seen = (already.map { key(it.number) } + key(myNumber)).toMutableSet()
        return people.map { it.copy(number = clean(it.number)) }
            .filter { it.number.count(Char::isDigit) >= 3 && seen.add(key(it.number)) }
    }

    /** On the card of my own SOS before its texts go out. Null: nothing will be texted to [contacts]. */
    fun soon(h: Halt, texting: Boolean, contacts: List<SosContact>, now: Long): String? =
        if (!texting || contacts.isEmpty() || h.crash || now - h.ts > SosTexting.WAIT_MS) null
        else "${who(contacts)} will be texted in a moment, unless you cancel"

    /** "Mum and Ravi", or how many if that gets long or someone has no name. */
    fun who(people: List<SosContact>): String = when {
        people.size <= 3 && people.all { it.name.isNotBlank() } -> StopText.names(people.map { it.name })
        people.size == 1 -> "1 person"
        else -> "${people.size} people"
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

/** It's time to text [sos]: to my own contacts, or to the friends whose phone doesn't have it. */
data class SosTextDue(val sos: Halt, val contacts: Boolean, val friends: Boolean)

/**
 * Decides when an SOS is texted. My own contacts (family) always get it: after [waitMs], so a tap by mistake can be
 * taken back first, or at once after a crash, which has had its own countdown. Friends get it if their phone hasn't
 * confirmed it within [waitMs]: no data here or there, or an older Convoy that's closed. And decides when a texted
 * SOS was cancelled. Pure logic, unit-tested; the ride service checks it every few seconds.
 */
class SosTexting(private val startedAt: Long, private val waitMs: Long = WAIT_MS) {
    companion object {
        const val WAIT_MS = 30_000L
    }

    private val firstSeen = mutableMapOf<String, Long>()
    private val settled = mutableSetOf<String>()
    private val contactsDone = mutableSetOf<String>()
    private val cancelTold = mutableSetOf<String>()

    /** What's due now, each once. */
    fun due(halts: List<Halt>, myId: String?, now: Long): List<SosTextDue> = buildList {
        for (h in halts) {
            if (h.uid != myId || h.reason != Reason.SOS || h.id in settled) continue
            if (h.ts < startedAt - AlertEngine.GRACE_MS || h.cancelled) {
                settled += h.id
                continue
            }
            val waited = now - firstSeen.getOrPut(h.id) { now } >= waitMs
            val contacts = (h.crash || waited) && contactsDone.add(h.id)
            if (waited) settled += h.id
            if (contacts || waited) add(SosTextDue(h, contacts, friends = waited))
        }
    }

    /** SOS calls in [texted] that have since been cancelled: tell the same people (each once). */
    fun cancelledAfterTexting(halts: List<Halt>, texted: Set<String>): List<Halt> =
        halts.filter { it.id in texted && it.cancelled && cancelTold.add(it.id) }
}
