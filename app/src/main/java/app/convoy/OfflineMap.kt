package app.convoy

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.os.HandlerCompat
import java.util.Locale
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

/*
 * A map to navigate by without a signal. Google doesn't let other apps save its maps, so Convoy opens Google Maps at its own
 * page for that, with the way there already in the box it offers.
 */

/**
 * What Google Maps is opened at. It only takes a middle and a zoom, and its box is an upright rectangle, so this is the
 * closest view with the whole way in that box, and room around it for a road that doesn't go straight. Pure logic, unit-tested.
 */
data class OfflineArea(
    val lat: Double,
    val lng: Double,
    val zoom: Double,
    /** False: it's too far for one map. This is the first stretch, as much of it as fits. */
    val whole: Boolean,
) {
    /** For a `geo:` link, with points whatever the phone's language. */
    val geo: String get() = String.format(Locale.US, "geo:%.5f,%.5f?z=%.2f", lat, lng, zoom)

    companion object {
        /** Around the box on Google's page, measured there: its margins and what's above and below. A little more, for other phones. */
        private const val BESIDE_DP = 124
        private const val ABOVE_AND_BELOW_DP = 350

        /** The most it saves in one go, in square kilometres: measured at about 117,000. */
        private const val MOST_KM2 = 110_000.0

        /** Room around the way: at least this, and this share of how far it is, as long as that still fits. */
        private const val ROOM_KM = 10.0
        private const val ROOM_SHARE = 0.15

        private const val EQUATOR_KM = 40_075.0
        private const val TILE_DP = 256.0
        private const val STEP_KM = 5.0

        /**
         * For the [way] from where I am to the destination, on a phone of this size. Null without both of them.
         */
        fun of(way: List<Spot>, widthDp: Int, heightDp: Int): OfflineArea? {
            if (way.size < 2) return null
            // As the phone is held upright, also if it isn't just now.
            val box = max(min(widthDp, heightDp) - BESIDE_DP, 100).toDouble()
            val shape = max(max(widthDp, heightDp) - ABOVE_AND_BELOW_DP, 100) / box

            val all = Bounds.of(way)
            val whole = all.fits(shape)
            val covered = if (whole) all else Bounds.of(firstStretch(way, shape))
            val wide = min(covered.wideKm(covered.room(), shape), most(shape))
            return OfflineArea(covered.lat, covered.lng, ln(box * covered.worldKm / (TILE_DP * wide)) / ln(2.0), whole)
        }

        /** How wide a box of this [shape] (its height over its width) can be, in km. */
        private fun most(shape: Double) = sqrt(MOST_KM2 / shape)

        private fun Bounds.fits(shape: Double) = wideKm(ROOM_KM, shape) <= most(shape)

        /** From the start, as far along the way as still fits. */
        private fun firstStretch(way: List<Spot>, shape: Double): List<Spot> {
            val so = mutableListOf(way.first())
            for ((a, b) in way.zipWithNext()) {
                val steps = (Geo.distanceM(a.lat, a.lng, b.lat, b.lng) / 1000 / STEP_KM).toInt() + 1
                for (i in 1..steps) {
                    val next = Spot(a.lat + (b.lat - a.lat) * i / steps, a.lng + (b.lng - a.lng) * i / steps)
                    if (!Bounds.of(so + next).fits(shape)) return so
                    so += next
                }
            }
            return so
        }
    }

    /** What some places span on the map as it's drawn (Web Mercator), where the world is 1 wide. */
    private class Bounds(private val left: Double, private val right: Double, private val top: Double, private val bottom: Double) {
        val lng = (left + right) / 2 * 360 - 180
        val lat = Math.toDegrees(atan(sinh(PI * (1 - (top + bottom)))))
        /** How long the equator is at this [lat]'s scale. */
        val worldKm = EQUATOR_KM * cos(Math.toRadians(lat))

        /** As much as it would like to have; there may not be that much. */
        fun room() = max(ROOM_KM, ROOM_SHARE * worldKm * hypot(right - left, bottom - top))

        /** How wide a box of this [shape] has to be to hold it, with [room] on each side. */
        fun wideKm(room: Double, shape: Double) = max((right - left) * worldKm + 2 * room, ((bottom - top) * worldKm + 2 * room) / shape)

        companion object {
            fun of(spots: List<Spot>): Bounds {
                val xs = spots.map { (it.lng + 180) / 360 }
                val ys = spots.map { (1 - asinh(tan(Math.toRadians(it.lat))) / PI) / 2 }
                return Bounds(xs.min(), xs.max(), ys.min(), ys.max())
            }
        }
    }
}

/**
 * Opens Google Maps' page for saving a map, once [Nav.offlineMap] has Google Maps showing the area it's for.
 *
 * Nothing to see. By the time that page is due Convoy is off the screen, and Android only lets an app open something then if
 * it has just closed a screen of its own. This is that screen: it lies over Google Maps until that's there, and closes. It
 * can't stay until the page is due, as Google Maps doesn't move to the area with anything over it.
 */
class OfflineMapActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val aside = Runnable {
        OfflinePage.soon(application)
        finishAndRemoveTask()
    }

    /** Convoy goes off the screen when Google Maps is on it. */
    private val convoy = object : ActivityWatch() {
        override fun onActivityStopped(a: Activity) { if (a !is OfflineMapActivity) main.post(aside) }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        application.registerActivityLifecycleCallbacks(convoy)
        main.postDelayed(aside, AT_LAST_MS)
    }

    /** Gone to something else meanwhile: then not any more. */
    override fun onStop() {
        super.onStop()
        if (!isFinishing) finishAndRemoveTask()
    }

    override fun onDestroy() {
        main.removeCallbacks(aside)
        application.unregisterActivityLifecycleCallbacks(convoy)
        super.onDestroy()
    }

    private companion object {
        /** If Google Maps doesn't say it's there. */
        const val AT_LAST_MS = 8_000L
    }
}

/** The second half of it: the page itself, unless Convoy is opened again first. */
private object OfflinePage {
    /** Google Maps has moved to the area in this time; asked sooner, it offers the one it came from. */
    private const val MOVES_MS = 2_000L
    private val main = Handler(Looper.getMainLooper())

    fun soon(app: Application) {
        val back = object : ActivityWatch() {
            override fun onActivityStarted(a: Activity) = stop(app, this)
        }
        app.registerActivityLifecycleCallbacks(back)
        HandlerCompat.postDelayed(main, {
            stop(app, back)
            bestEffort { app.startActivity(Nav.offlinePage()) }
        }, back, MOVES_MS)
    }

    private fun stop(app: Application, back: ActivityWatch) {
        main.removeCallbacksAndMessages(back)
        app.unregisterActivityLifecycleCallbacks(back)
    }
}

private open class ActivityWatch : Application.ActivityLifecycleCallbacks {
    override fun onActivityCreated(a: Activity, state: Bundle?) = Unit
    override fun onActivityStarted(a: Activity) = Unit
    override fun onActivityResumed(a: Activity) = Unit
    override fun onActivityPaused(a: Activity) = Unit
    override fun onActivityStopped(a: Activity) = Unit
    override fun onActivitySaveInstanceState(a: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(a: Activity) = Unit
}

/** What to tap in Google Maps, as it can't be done from here. */
@Composable
internal fun ColumnScope.OfflineMapCard(
    /** Where it's for. */
    to: String,
    /** Null: it isn't known yet where I am. */
    area: OfflineArea?,
    /** Downloading needs a signal. */
    online: Boolean,
    /** Google's buttons have their English names. */
    english: Boolean = Locale.getDefault().language == "en",
    onOpen: (OfflineArea) -> Unit,
    onLocate: () -> Unit,
    onClose: () -> Unit,
) {
    val sizes = LocalInkSizes.current
    val small = sizes.small
    InkTop(onClose, { InkHeading("Offline map", "offline_card") })
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        InkNote(
            if (area?.whole != false) "Google Maps can then guide you to $to without signal. Convoy itself still needs it."
            else "$to is too far for one offline map. This one covers the first stretch: Google Maps can guide you to places inside it " +
                "without signal. Convoy itself still needs it.",
            Modifier.padding(top = if (small) 10.dp else 14.dp),
        )
        InkName(
            when {
                !online -> "Downloading needs signal. Try again on Wi\u2011Fi."
                area == null -> "Convoy doesn't know where you are yet."
                // Each name on one line.
                english -> "In Google Maps, tap \u201cSelect\u00a0your\u00a0own\u00a0map\u201d, then \u201cDownload\u201d."
                else -> "In Google Maps, tap the large button, then the next one."
            },
            "offline_how", Modifier.padding(top = if (small) 18.dp else 26.dp), lines = 5,
        )
        InkNote(
            when {
                !online -> "If you already have this map, Google Maps uses it by itself."
                area == null -> "The map starts there."
                area.whole -> "Check that your whole route is inside the box. Use Wi\u2011Fi. Each friend downloads their own."
                else -> "Use Wi\u2011Fi. Each friend downloads their own."
            },
            Modifier.padding(top = if (small) 8.dp else 12.dp),
        )
        Spacer(Modifier.height(sizes.aboveHalt))
    }
    if (online && area == null) InkBar("Find me", "offline_locate", Bar.MAIN, onClick = onLocate)
    else InkBar("Open Google Maps", "offline_open", Bar.MAIN, enabled = online) { area?.let(onOpen) }
}
