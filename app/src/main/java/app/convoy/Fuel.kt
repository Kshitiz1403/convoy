package app.convoy

import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * How far the tank takes me: [rangeKm] when it was noted, less what's been ridden since.
 *
 * @param atRiddenM where [Prefs.riddenM] (and the ride in progress) stood then
 * @param at when it was noted (epoch ms)
 */
data class Fuel(val rangeKm: Double, val atRiddenM: Double, val at: Long) {
    /** Below zero: by this count the tank is empty, so most likely they've filled up since. */
    fun leftKm(riddenM: Double): Double = rangeKm - max(riddenM - atRiddenM, 0.0) / 1000

    /**
     * An odometer reading shows how far the bike really went since the one before: without Convoy too, or a bit more
     * or less than GPS said. Null if that uses up the tank: it must have been filled since.
     *
     * Only if the reading before that is from after the fuel was noted. Otherwise some of those kilometres may be from
     * before.
     */
    fun corrected(before: Odometer?, now: Odometer): Fuel? {
        if (before == null || before.at < at) return this
        val unseenKm = now.readingKm - before.expectedKm(now.atRiddenM)
        val new = copy(atRiddenM = atRiddenM - unseenKm * 1000.0)
        return new.takeIf { it.leftKm(now.atRiddenM) > 0 }
    }
}

/** How urgent it is. Later is worse. */
enum class FuelLevel(val km: Double) {
    FINE(Double.MAX_VALUE), LOW(50.0), VERY_LOW(20.0), EMPTY(0.0);

    companion object {
        /** By the rounded number, which is all friends get: so everyone hears it at the same time. */
        fun of(leftKm: Double): FuelLevel = FuelText.about(leftKm).let { about -> entries.last { about <= it.km } }
    }
}

object FuelText {
    /** It's an estimate: to the nearest 5 km, or the nearest one when there's little left. */
    fun about(km: Double): Int = if (km >= 20) (km / 5).roundToInt() * 5 else max(km.roundToInt(), 0)

    /** What was typed for litres or km per litre: "12.5" or "12,5". Null if it can't be one. */
    fun parse(text: String): Double? = text.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 }

    /** "12.5", "13" */
    fun number(v: Double): String = if (v % 1.0 == 0.0) "${v.toInt()}" else String.format(Locale.US, "%.1f", v)

    /** Whether it's enough to get somewhere by road, and what's left then; null if that's not known. */
    fun reach(leftKm: Double?, meters: Double?, label: String): Reach? {
        if (leftKm == null || meters == null) return null
        val km = meters / 1000
        val spare = leftKm - km
        return when {
            spare < 0 -> Reach("Not enough for $label, ${EtaText.distance(meters)} away. You'll need fuel on the way.", enough = false, km)
            spare < FuelLevel.VERY_LOW.km -> Reach("Only just enough for $label, ${EtaText.distance(meters)} away.", enough = false, km)
            else -> Reach("Enough for $label, ${EtaText.distance(meters)} away, with about ${about(spare)} km to spare.", enough = true, km)
        }
    }

    /** @param km how far it is */
    data class Reach(val text: String, val enough: Boolean, val km: Double)

    /** How far friends' tanks go, the smallest first. Only those on a ride who say. */
    fun friends(riders: Collection<Rider>, myId: String?, now: Long): List<Pair<Rider, Int>> = riders
        .filter { it.uid != myId && it.riding && now - it.ts <= Thresholds.STALE_MS }
        .mapNotNull { r -> r.fuelKm?.let { r to about(it.toDouble()) } }
        .sortedBy { it.second }

    /**
     * How many km the full width of the bars stands for: everyone's tank fits, and so does the destination. Null if there's
     * nothing to compare my tank with.
     */
    fun scale(left: Double?, friends: List<Int>, destKm: Double?, fullRange: Double?): Double? =
        (friends.map(Int::toDouble) + listOfNotNull(destKm, fullRange)).maxOrNull()?.let { maxOf(it, left ?: 0.0, 1.0) }
}
