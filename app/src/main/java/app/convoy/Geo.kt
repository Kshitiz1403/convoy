package app.convoy

import android.location.Location
import java.util.Locale
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    fun distanceM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
        return 2 * 6_371_000.0 * asin(sqrt(a))
    }

    private fun bearingDeg(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dl = Math.toRadians(lng2 - lng1)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    /** "ahead" / "behind" relative to my direction of travel; null if I'm not moving or it's off to the side. */
    fun relation(me: Location, lat: Double, lng: Double): String? {
        if (!me.hasBearing() || !me.hasSpeed() || me.speed < 3f) return null
        val toThem = bearingDeg(me.latitude, me.longitude, lat, lng)
        val diff = abs(((toThem - me.bearing + 540) % 360) - 180)
        return when {
            diff <= 60 -> "ahead"
            diff >= 120 -> "behind"
            else -> null
        }
    }

    fun shortDistance(m: Double): String =
        if (m < 1000) "${(m / 10).roundToInt() * 10} m" else String.format(Locale.US, "%.1f km", m / 1000)

    private fun spokenDistance(m: Double): String =
        if (m < 1000) "${(m / 50).roundToInt().coerceAtLeast(1) * 50} meters"
        else String.format(Locale.US, "%.1f kilometers", m / 1000)

    /** For the screen: "1.2 km behind", or null when either position is unknown. */
    fun describe(me: Location?, lat: Double?, lng: Double?): String? {
        if (me == null || lat == null || lng == null) return null
        val d = shortDistance(distanceM(me.latitude, me.longitude, lat, lng))
        return relation(me, lat, lng)?.let { "$d $it" } ?: d
    }

    /** For speech: "1.2 kilometers behind you." or "" when either position is unknown. */
    fun spoken(me: Location?, lat: Double?, lng: Double?): String {
        if (me == null || lat == null || lng == null) return ""
        val d = spokenDistance(distanceM(me.latitude, me.longitude, lat, lng))
        return when (relation(me, lat, lng)) {
            "ahead" -> "$d ahead of you."
            "behind" -> "$d behind you."
            else -> "$d away."
        }
    }

    fun ago(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1000
        return when {
            s < 60 -> "${s}s"
            s < 3600 -> "${s / 60} min"
            else -> "${s / 3600} h ${(s % 3600) / 60} min"
        }
    }
}
