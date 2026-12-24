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

/**
 * About how much fuel a rider used on a past ride. A phone can't see that: it's how far they went by the mileage their
 * bike had then, so it's as good as that number.
 */
data class FuelUsed(val litres: Double, val kmPerLitre: Double) {
    companion object {
        /** What a motorcycle can do. Anything else is a slip, or from a phone that isn't Convoy's. */
        val MILEAGES = 5.0..150.0

        /** Null for someone who hasn't told Convoy their mileage, or was on a version before 0.43.0. */
        fun of(rider: RideRider): FuelUsed? {
            // Whoever ended their ride on the way and started again has more than one part, maybe with a new mileage.
            val known = rider.parts.filter { it.kmPerLitre != null && it.summary.distanceM > 0 }.ifEmpty { return null }
            val mileage = known.sumOf { it.summary.distanceM } / known.sumOf { it.summary.distanceM / it.kmPerLitre!! }
            val from = rider.odoStart
            val to = rider.odoEnd
            // The bike's own count, if they noted it: that also has what they rode before starting Convoy.
            val km = if (from != null && to != null && to > from) (to - from).toDouble() else rider.summary.distanceM / 1000
            return FuelUsed(km / mileage, mileage)
        }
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

    /** An estimate: to a tenth of a litre, or a whole one when it's a lot. Never none: riding takes some. */
    private fun rounded(litres: Double): Double = max(if (litres < 9.95) (litres * 10).roundToInt() / 10.0 else litres.roundToInt().toDouble(), 0.1)

    /** "2.2 litres", "13 litres" */
    fun litres(v: Double): String = rounded(v).let { "${number(it)} ${if (it == 1.0) "litre" else "litres"}" }

    /** What it takes to get somewhere [meters] away by road: "About 4.5 litres, 9 there and back", twice the number that's shown. */
    fun way(meters: Double, kmPerLitre: Double): String =
        (meters / 1000 / kmPerLitre).let { "About ${litres(it)}, ${number(rounded(2 * rounded(it)))} there and back" }

    /** "38 km/l", "37.5 km/l", and never split over two lines */
    fun mileage(kmPerLitre: Double): String = "${number((kmPerLitre * 10).roundToInt() / 10.0)}\u00A0km/l"

    /** Whether it's enough to get somewhere by road, and what's left then; null if that's not known. */
    fun reach(leftKm: Double?, meters: Double?, label: String): Reach? {
        if (leftKm == null || meters == null) return null
        val km = meters / 1000
        val spare = leftKm - km
        return when {
            spare < 0 -> Reach("Not enough for $label, ${EtaText.distance(meters)} away", enough = false, km)
            spare < FuelLevel.VERY_LOW.km -> Reach("Only just enough for $label, ${EtaText.distance(meters)} away", enough = false, km)
            else -> Reach("Enough for $label, ${about(spare)} km to spare", enough = true, km)
        }
    }

    /** @param km how far it is */
    data class Reach(val text: String, val enough: Boolean, val km: Double)

    /** How far friends' tanks go, the smallest first. Only those on a ride who say. */
    fun friends(riders: Collection<Rider>, myId: String?, now: Long): List<Pair<Rider, Int>> = riders
        .filter { it.uid != myId && it.riding && now - it.ts <= Thresholds.STALE_MS }
        .mapNotNull { r -> r.fuelKm?.let { r to about(it.toDouble()) } }
        .sortedBy { it.second }
}
