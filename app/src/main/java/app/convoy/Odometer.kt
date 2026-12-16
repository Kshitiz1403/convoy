package app.convoy

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What the bike's odometer should say now: the last reading, plus what Convoy has measured since. Kilometres
 * ridden without Convoy are missing until the next reading.
 *
 * [riddenM]: every metre ridden with Convoy on this phone, so a reading can be tied to a moment.
 */
data class Odometer(
    val readingKm: Int, val atRiddenM: Double,
    /** When it was read (epoch ms). */
    val at: Long = 0,
) {
    fun expectedKm(riddenM: Double): Int = readingKm + ((riddenM - atRiddenM).coerceAtLeast(0.0) / 1000).roundToInt()
}

/** Readings typed in, and how they're written. */
object OdometerText {
    const val MAX_DIGITS = 7

    /** "24,318", the way the phone groups numbers. */
    fun km(km: Int): String = NumberFormat.getIntegerInstance(Locale.getDefault()).format(km)

    /** What was typed, or null if that's no number. */
    fun parse(text: String): Int? = text.filter { it.isDigit() }.take(MAX_DIGITS).toIntOrNull()

    /** "24,318 → 24,401 km"; with only one of them, "24,318 km at the start". Null with neither. */
    fun range(start: Int?, end: Int?): String? = when {
        start != null && end != null -> "${km(start)} → ${km(end)} km"
        start != null -> "${km(start)} km at the start"
        end != null -> "${km(end)} km at the end"
        else -> null
    }

    /** Can't be: it has to be put right. */
    fun problem(start: Int?, end: Int?): String? =
        if (start != null && end != null && end < start) "That's less than at the start" else null

    /**
     * Probably a slip: worth another look, but it may be right (Convoy started late, say). GPS and a bike's odometer
     * easily differ by a few per cent.
     */
    fun doubt(start: Int?, end: Int?, distanceM: Double): String? {
        if (start == null || end == null || end < start) return null
        val odo = end - start
        val gps = distanceM / 1000
        return if (abs(odo - gps) <= maxOf(5.0, gps * 0.15)) null
        else "That makes ${km(odo)} km. Convoy measured ${RideText.distance(distanceM)}."
    }
}
