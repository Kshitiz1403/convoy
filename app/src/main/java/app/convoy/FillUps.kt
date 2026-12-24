package app.convoy

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * My bike's real mileage, from what went into the tank: from one full tank to the next, the kilometres in between by the
 * litres that went in. Pure logic, unit-tested. Kept on this phone only.
 */

/** Something happened to the tank. */
data class FillUp(
    val at: Long,
    /** Where [Ride.riddenM] stood. */
    val riddenM: Double,
    /** Up to the brim: what a measurement goes from and to. */
    val full: Boolean,
    /** How much went in; null if that's not known. */
    val litres: Double? = null,
    /** What the odometer said, if that's known. It also has the kilometres without Convoy. */
    val odoKm: Int? = null,
)

/** What it goes from: a full tank before. */
data class Since(
    /** When that was. */
    val at: Long,
    val km: Double,
    /** By the bike's own odometer. Otherwise only what was ridden with Convoy. */
    val byOdometer: Boolean,
    /** 1: the full tank just before this one. */
    val tanks: Int,
)

/** What a tank came to. */
data class Measured(
    val km: Double, val litres: Double,
    /** By the bike's own odometer. Otherwise only what was ridden with Convoy. */
    val byOdometer: Boolean,
    /** Over how many tanks: more than one if they were short. */
    val tanks: Int = 1,
) {
    /** To the nearest one: a tank is never filled to exactly the same height. */
    val kmPerLitre: Double get() = (km / litres).let { if (it >= 10) it.roundToInt().toDouble() else (it * 10).roundToInt() / 10.0 }

    val possible: Boolean get() = kmPerLitre in FuelUsed.MILEAGES

    /** More than a third off [before]: kilometres or a fill-up will be missing, or a number was mistyped. */
    fun doubtful(before: Double): Boolean = !possible || kmPerLitre / before !in 2 / 3.0..4 / 3.0
}

/** What the card says about it. */
object MileageText {
    /** [based]: what it's worked out from. [but]: why it may be off. */
    data class Said(val based: String, val but: String?)

    private fun by(odometer: Boolean) = if (odometer) "by the odometer" else "with Convoy"
    private fun km(km: Double) = "${OdometerText.km(km.roundToInt())}\u00A0km"

    /** As the pump shows them: "8.2", "8.23" */
    private fun litres(v: Double) = "${BigDecimal(v).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()} litres"

    /** Under the question, before there's an answer. */
    fun since(s: Since, locale: Locale = Locale.getDefault()): String {
        val day = SimpleDateFormat("d MMM", locale).format(Date(s.at))
        val from = if (s.tanks > 1) "the full tank on $day" else "your last full tank on $day"
        val far = if (s.byOdometer) "${km(s.km)} by the odometer" else "you rode ${km(s.km)} with Convoy"
        return "Since $from${if (s.byOdometer) ":" else ","} $far." +
            if (s.km < FillUps.ENOUGH_KM) " That's too short to tell, so it counts towards the next one." else ""
    }

    fun said(m: Measured, before: Double, wasMeasured: Boolean): Said {
        val then = FuelText.number(before)
        val based = "${km(m.km)} ${by(m.byOdometer)}, ${litres(m.litres)} at the pump."
        val same = FuelText.number(m.kmPerLitre) == then
        if (!same && m.doubtful(before)) {
            val low = m.kmPerLitre < before
            val old = if (wasMeasured) "$then from last time" else "$then you typed"
            val why = when {
                !low -> "Maybe Convoy didn't hear about a fill-up in between."
                m.byOdometer -> "Maybe the tank wasn't full last time."
                else -> "Maybe some rides weren't counted, or last time the tank wasn't full."
            }
            return Said(based, "Far ${if (low) "below" else "above"} the $old. $why")
        }
        val compared = when {
            same -> if (wasMeasured) "The same as last time." else "Just what you typed."
            else -> if (wasMeasured) "Last time it was $then." else "You had typed $then."
        }
        return Said("$based $compared", if (m.byOdometer) null else "Any ride without Convoy makes this too low.")
    }
}

object FillUps {
    /** The last few are enough: a measurement goes back to the full tank before, or the one before that. */
    private const val MOST = 12

    /** Shorter than this, how high the tank was filled matters more than the mileage. */
    const val ENOUGH_KM = 100.0

    /** Less than this since the last full tank, and there's nothing to ask about. */
    private const val WORTH_ASKING_KM = 10.0

    /** Told twice at the same pump. */
    private const val SAME_MS = 60 * 60_000L
    private const val SAME_M = 1_000.0

    /** An odometer reading this close in time still holds for a fill-up, give or take what Convoy measured in between. */
    private const val READING_MS = 6 * 60 * 60_000L

    fun add(all: List<FillUp>, new: FillUp, odometer: Odometer? = null): List<FillUp> {
        val last = all.lastOrNull()
        val again = last != null && last.full && new.full && new.at - last.at < SAME_MS && abs(new.riddenM - last.riddenM) < SAME_M
        val fill = if (again) new.copy(litres = new.litres ?: last.litres, odoKm = new.odoKm ?: last.odoKm) else new
        return ((if (again) all.dropLast(1) else all) + fill.read(odometer)).takeLast(MOST)
    }

    /** Something may have gone in that Convoy wasn't told about, or not how much: nothing can be measured across it. */
    fun lost(all: List<FillUp>, at: Long, riddenM: Double): List<FillUp> =
        if (all.isEmpty()) all else add(all, FillUp(at, riddenM, full = false))

    /** The rider says how much the last full tank took, and maybe what the odometer said. */
    fun answered(all: List<FillUp>, litres: Double, odoKm: Int?): List<FillUp> {
        val last = all.lastOrNull()?.takeIf { it.full } ?: return all
        return all.dropLast(1) + last.copy(litres = litres, odoKm = odoKm ?: last.odoKm)
    }

    /** An odometer reading soon after filling up also says what it was then. */
    fun read(all: List<FillUp>, odometer: Odometer): List<FillUp> = if (all.isEmpty()) all else all.dropLast(1) + all.last().read(odometer)

    private fun FillUp.read(o: Odometer?): FillUp =
        if (o == null || odoKm != null || abs(at - o.at) > READING_MS) this
        else copy(odoKm = max(o.readingKm + ((riddenM - o.atRiddenM) / 1000).roundToInt(), 0))

    /**
     * Whether it helps to know how much went in, now that the tank is full again: there was a full tank before, and
     * everything that went in since is known. [odometer]: they note its readings, so it may know of kilometres Convoy doesn't.
     */
    fun worthAsking(all: List<FillUp>, odometer: Boolean): Boolean {
        val now = all.lastOrNull()?.takeIf { it.full && it.litres == null } ?: return false
        val before = all.dropLast(1)
        val from = before.lastOrNull { it.full } ?: return false
        return before.takeLastWhile { it !== from }.all { it.litres != null } && (odometer || distance(from, now).first >= WORTH_ASKING_KM)
    }

    /**
     * Where a measurement of the last full tank starts: at the full tank before it, or at an earlier one if that's too short.
     * Null without one. [odoKm]: what the odometer says now, if that's not with the fill-up yet.
     */
    fun since(all: List<FillUp>, odoKm: Int? = null): Since? {
        val end = all.lastOrNull()?.takeIf { it.full }?.let { it.copy(odoKm = odoKm ?: it.odoKm) } ?: return null
        var short: Since? = null
        var tanks = 0
        for (f in all.dropLast(1).asReversed()) {
            if (f.full) {
                val (km, byOdometer) = distance(f, end)
                val since = Since(f.at, km, byOdometer, ++tanks)
                if (km >= ENOUGH_KM) return since
                if (short == null) short = since
            }
            if (f.litres == null) break
        }
        return short
    }

    /** The mileage of the last full tank. Null if it can't be told, or not yet. */
    fun measure(all: List<FillUp>): Measured? {
        val s = since(all)?.takeIf { it.km >= ENOUGH_KM } ?: return null
        val litres = all.takeLastWhile { it.at > s.at }.map { it.litres ?: return null }.sum()
        return if (litres <= 0) null else Measured(s.km, litres, s.byOdometer, s.tanks)
    }

    private fun distance(from: FillUp, to: FillUp): Pair<Double, Boolean> =
        if (from.odoKm != null && to.odoKm != null && to.odoKm > from.odoKm) (to.odoKm - from.odoKm).toDouble() to true
        else (to.riddenM - from.riddenM).coerceAtLeast(0.0) / 1000 to false

    fun toJson(all: List<FillUp>): String = JSONArray().apply {
        for (f in all) put(
            JSONObject().put("at", f.at).put("riddenM", f.riddenM.toLong()).put("full", f.full).putOpt("litres", f.litres).putOpt("odoKm", f.odoKm),
        )
    }.toString()

    fun parse(json: String?): List<FillUp> = runCatching {
        val a = JSONArray(json ?: return emptyList())
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            FillUp(
                o.getLong("at"), o.getDouble("riddenM"), o.getBoolean("full"),
                if (o.has("litres")) o.getDouble("litres") else null, if (o.has("odoKm")) o.getInt("odoKm") else null,
            )
        }
    }.getOrDefault(emptyList())
}
