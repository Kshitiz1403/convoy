package app.convoy

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Bike care: when the chain, the service, the insurance and the pollution certificate (PUC) are due. From the
 * kilometres and odometer readings Convoy has anyway. Kept on this phone only, and nothing happens for what
 * the rider hasn't filled in.
 */

enum class CareItem(val key: String, val label: String, val byKm: Boolean) {
    CHAIN("chain", "Chain", byKm = true),
    SERVICE("service", "Service", byKm = true),
    INSURANCE("insurance", "Insurance", byKm = false),
    PUC("puc", "PUC", byKm = false);

    /** Kilometres to choose from; the first one to start with. */
    val kmChoices: List<Int>
        get() = when (this) {
            CHAIN -> listOf(500, 300, 700, 1_000)
            SERVICE -> listOf(3_000, 5_000, 6_000, 10_000)
            else -> emptyList()
        }

    /** A paper takes longer to renew than a chain does to oil. */
    val soonDays: Int get() = if (this == INSURANCE) 30 else 14
}

/** What the rider filled in for one [CareItem]. Days are counted from 1970 ([LocalDate.toEpochDay]). */
data class CareRecord(
    /** Chain and service: every so many kilometres, since when. */
    val everyKm: Int? = null,
    /** Service: or after this many months, whichever comes first. 0: only by kilometres. */
    val everyMonths: Int = 0,
    val doneDay: Long = 0,
    /** Every metre ridden with Convoy by then ([Prefs.riddenM]); less than nothing if it was before Convoy knew. */
    val doneRiddenM: Double = 0.0,
    /** What the odometer said then, if that was known: it also counts kilometres without Convoy. */
    val doneOdoKm: Int? = null,
    /** Insurance and PUC: the last day they're good for. */
    val untilDay: Long? = null,
)

enum class CareLevel { FINE, SOON, DUE }

/** How one of them stands today. */
data class CareState(
    val item: CareItem, val record: CareRecord, val level: CareLevel,
    /** Less than nothing: overdue. */
    val kmLeft: Int?, val daysLeft: Int?,
)

/** Pure logic, unit-tested. */
object Care {
    fun today(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay()

    /** Kilometres since it was done: by Convoy's count or by the odometer, whichever knows of more. */
    fun kmSince(r: CareRecord, riddenM: Double, odometer: Odometer?): Int {
        val ridden = ((riddenM - r.doneRiddenM) / 1000).roundToInt()
        val read = if (r.doneOdoKm != null && odometer != null) odometer.expectedKm(riddenM) - r.doneOdoKm else 0
        return maxOf(ridden, read, 0)
    }

    fun state(item: CareItem, r: CareRecord, riddenM: Double, odometer: Odometer?, today: Long): CareState {
        val kmLeft = if (item.byKm && r.everyKm != null) r.everyKm - kmSince(r, riddenM, odometer) else null
        val until = r.untilDay ?: if (item.byKm && r.everyMonths > 0) LocalDate.ofEpochDay(r.doneDay).plusMonths(r.everyMonths.toLong()).toEpochDay() else null
        val daysLeft = until?.let { (it - today).toInt() }
        // A paper is still good on its last day.
        val overdue = (kmLeft != null && kmLeft <= 0) || (daysLeft != null && daysLeft < 0)
        val soon = (kmLeft != null && kmLeft <= (r.everyKm ?: 0) / 10) || (daysLeft != null && daysLeft <= item.soonDays)
        return CareState(item, r, if (overdue) CareLevel.DUE else if (soon) CareLevel.SOON else CareLevel.FINE, kmLeft, daysLeft)
    }

    /**
     * What to bring up when Convoy is opened, the most pressing first. The chain only once it's due: it takes ten
     * minutes, the others need planning. [later]: put off until then (epoch ms).
     */
    fun toMention(states: List<CareState>, later: Map<CareItem, Long>, now: Long): List<CareState> = states
        .filter { it.level == CareLevel.DUE || it.level == CareLevel.SOON && it.item != CareItem.CHAIN }
        .filter { now >= (later[it.item] ?: 0) }
        .sortedWith(compareBy({ it.level != CareLevel.DUE }, { it.item.byKm }, { it.daysLeft ?: Int.MAX_VALUE }, { it.item }))

    /** Done just now. */
    fun done(r: CareRecord, riddenM: Double, odometer: Odometer?, today: Long): CareRecord =
        r.copy(doneDay = today, doneRiddenM = riddenM, doneOdoKm = odometer?.expectedKm(riddenM))

    /** Done [kmAgo] kilometres ago, on [day]. */
    fun doneEarlier(r: CareRecord, kmAgo: Int, day: Long, riddenM: Double, odometer: Odometer?): CareRecord =
        r.copy(doneDay = day, doneRiddenM = riddenM - kmAgo * 1000.0, doneOdoKm = odometer?.let { it.expectedKm(riddenM) - kmAgo })

    const val LATER_MS = 3 * 24 * 60 * 60_000L

    fun toJson(all: Map<CareItem, CareRecord>): String = JSONObject().apply {
        for ((item, r) in all) put(
            item.key,
            JSONObject().put("everyMonths", r.everyMonths).put("doneDay", r.doneDay).put("doneRiddenM", r.doneRiddenM)
                .apply { r.everyKm?.let { put("everyKm", it) }; r.doneOdoKm?.let { put("doneOdoKm", it) }; r.untilDay?.let { put("untilDay", it) } },
        )
    }.toString()

    fun parse(json: String?): Map<CareItem, CareRecord> = runCatching {
        val all = JSONObject(json ?: return emptyMap())
        CareItem.entries.filter { all.has(it.key) }.associateWith { item ->
            val o = all.getJSONObject(item.key)
            fun int(key: String) = if (o.has(key)) o.getInt(key) else null
            CareRecord(int("everyKm"), o.optInt("everyMonths"), o.optLong("doneDay"), o.optDouble("doneRiddenM", 0.0), int("doneOdoKm"), if (o.has("untilDay")) o.getLong("untilDay") else null)
        }
    }.getOrDefault(emptyMap())
}

/** How it reads. */
object CareText {
    private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    fun date(day: Long): String = LocalDate.ofEpochDay(day).format(DAY)

    fun days(n: Int): String = if (n == 1) "1 day" else "$n days"

    /** "380 km to go", "40 km overdue", "Runs out in 9 days" */
    fun status(s: CareState): String {
        val km = s.kmLeft
        val days = s.daysLeft
        if (!s.item.byKm) return when {
            days == null -> ""
            days < 0 -> "Ran out ${if (days == -1) "yesterday" else "${days(-days)} ago"}"
            days == 0 -> "Runs out today"
            s.level == CareLevel.SOON -> "Runs out in ${days(days)}"
            else -> "Good until ${date(s.record.untilDay ?: 0)}"
        }
        return when {
            km != null && km <= 0 -> if (km == 0) "Due now" else "${OdometerText.km(abs(km))} km overdue"
            days != null && days < 0 -> "${days(-days)} overdue"
            km == null -> ""
            days != null -> "${OdometerText.km(km)} km or ${days(days)} to go"
            else -> "${OdometerText.km(km)} km to go"
        }
    }

    /** For the banner: "Your chain is due", "Your PUC ran out 3 days ago". */
    fun headline(s: CareState): String = when (s.item) {
        CareItem.CHAIN -> "Your chain needs cleaning and oil"
        CareItem.SERVICE -> if (s.level == CareLevel.DUE) "Your bike is due for a service" else "Your bike's service is coming up"
        else -> "Your ${if (s.item == CareItem.PUC) "PUC" else "insurance"} ${status(s).replaceFirstChar { it.lowercase() }}"
    }

    /** Under it, if the headline doesn't say everything. */
    fun detail(s: CareState): String? = if (s.item.byKm) status(s) else if (s.level == CareLevel.DUE) "Best sorted before you ride" else null

    /** For Settings: the most pressing one, or that all is well. */
    fun summary(states: List<CareState>): String {
        if (states.isEmpty()) return "Reminds you of the chain, the service, insurance and PUC in time"
        val pressing = states.filter { it.level != CareLevel.FINE }.ifEmpty { return "${StopText.names(states.map { it.item.label })}: all fine" }
        return pressing.joinToString(" · ") { "${it.item.label}: ${status(it).replaceFirstChar { c -> c.lowercase() }}" }
    }

    /** What Material's date picker gives and takes: midnight in London. */
    fun fromPicker(ms: Long): Long = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
    fun toPicker(day: Long): Long = LocalDate.ofEpochDay(day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
}
