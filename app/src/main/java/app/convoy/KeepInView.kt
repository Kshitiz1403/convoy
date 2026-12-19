package app.convoy

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow

/**
 * During a ride the map keeps me and my friends in view by itself, so there are no buttons for it. Touching the map hands
 * it over, until a while after the last touch. Pure logic, unit-tested.
 */
object KeepInView {
    /** After the last touch: long enough to look at something, short enough to be back by itself with gloves on. */
    const val HANDS_OFF_MS = 20_000L

    /** Not closer than this, however close together we ride. */
    private const val CLOSEST = 15.5

    /** Further out than this, the roads are gone: then whoever is furthest away is left out. */
    private const val FURTHEST = 11.0

    /** Fewer moves are easier on the eyes, and on the battery. */
    private const val WORTH_MOVING_DP = 24.0
    private const val WORTH_ZOOMING = 0.35

    /**
     * Where the map should look, in a visible part of [widthDp] by [heightDp] (without what's drawn over it, and room for
     * names). Me and as many friends as fit, the nearest first. [calling]: someone who called a halt, who comes before all.
     */
    fun of(me: Fix?, friends: List<Spot>, calling: Spot?, widthDp: Double, heightDp: Double): MapStart? {
        val mine = me?.let { Spot(it.lat, it.lng) }
        val first = listOfNotNull(mine, calling)
        val near = friends.sortedBy { f -> mine?.let { Geo.distanceM(it.lat, it.lng, f.lat, f.lng) } ?: 0.0 }
        var shown = first.ifEmpty { near.take(1) }
        var view = around(shown, widthDp, heightDp) ?: return null
        for (f in near) {
            val more = around(shown + f, widthDp, heightDp) ?: break
            if (more.zoom < FURTHEST) break
            shown = shown + f
            view = more
        }
        return view
    }

    private fun around(spots: List<Spot>, widthDp: Double, heightDp: Double): MapStart? =
        MapStart.around(spots.map { TrailPoint(it.lat, it.lng, 0) }, widthDp, heightDp)?.let { it.copy(zoom = it.zoom.coerceAtMost(CLOSEST)) }

    /** Is going from [from] (null: not set yet) to [to] a difference you'd see? */
    fun worthIt(from: MapStart?, to: MapStart): Boolean {
        if (from == null || abs(from.zoom - to.zoom) > WORTH_ZOOMING) return true
        val metresPerDp = EQUATOR_M * cos(to.lat * PI / 180) / (256 * 2.0.pow(to.zoom))
        val north = (to.lat - from.lat) * EQUATOR_M / 360
        val east = (to.lng - from.lng) * EQUATOR_M / 360 * cos(to.lat * PI / 180)
        return hypot(north, east) / metresPerDp > WORTH_MOVING_DP
    }

    private const val EQUATOR_M = 40_075_017.0
}
