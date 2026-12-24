package app.convoy

import android.util.Log
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tan
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A friend's halt is on screen: the map turns red with it. */
val LocalMapAlarm = compositionLocalOf { false }

/** Something drawn on the map: a rider, the destination, the regroup point, or a halt. */
data class MapPoint(
    /** Stable identity (rider uid, [RoutePlace.id], "halt-<id>"). */
    val id: String,
    val lat: Double,
    val lng: Double,
    val label: String,
    val isMe: Boolean = false,
    /** A ring, not someone's initial. */
    val place: Boolean = false,
    /** Degrees clockwise; used for my heading arrow. */
    val rotation: Float = 0f,
    /** Under the name: "1.1 km", "Stopped 4 min". */
    val note: String? = null,
    /** An outline only: not riding, no signal, or been and gone. */
    val faded: Boolean = false,
    val lowBattery: Boolean = false,
    /** Their halt is on screen. */
    val calling: Boolean = false,
    /** The card that's open is about this one: it says the rest. */
    val chosen: Boolean = false,
    /** The name goes on the left of it. */
    val labelLeft: Boolean = false,
    /** Just a red dot: where a halt was called. */
    val dot: Boolean = false,
    /** A place that's filled in, not a ring: where someone's trail ends. */
    val solid: Boolean = false,
) {
    /** What's under the name, a line each. */
    val notes: List<String> get() = listOfNotNull(note, if (lowBattery) "Battery low" else null)
    val hasLabel: Boolean get() = !isMe && !calling && !chosen && !dot && label.isNotBlank()
}

/** Tells once for every time a finger moves over this, and leaves the movement to whatever is underneath. */
internal fun Modifier.dragged(onDrag: () -> Unit): Modifier = pointerInput(onDrag) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.any { (it.position - down.position).getDistance() > viewConfiguration.touchSlop }) {
                onDrag()
                return@awaitEachGesture
            }
        } while (event.changes.any { it.pressed })
    }
}

/** A rider's path, drawn under the markers. Later ones in a list are drawn over earlier ones. */
data class MapTrail(val id: String, val color: String, val segments: Trail, val opacity: Double = 0.75, val widthDp: Float = 5f)

/** Where a map opens. [zoom] is Google's scale (MapLibre's is one less for the same view). */
data class MapStart(val lat: Double, val lng: Double, val zoom: Double) {
    /** How far right of the middle and below it a spot is on the map, in dp. */
    fun offset(lat: Double, lng: Double): Pair<Double, Double> {
        val world = 256 * 2.0.pow(zoom)
        return (lng - this.lng) / 360 * world to (mercator(this.lat) - mercator(lat)) * world
    }

    companion object {
        /** Shows all of [points] in a map of [widthDp] by [heightDp], not closer than street level. */
        fun around(points: List<TrailPoint>, widthDp: Double, heightDp: Double): MapStart? {
            if (points.isEmpty()) return null
            val west = points.minOf { it.lng }
            val east = points.maxOf { it.lng }
            val south = mercator(points.minOf { it.lat })
            val north = mercator(points.maxOf { it.lat })
            // At zoom 0 the whole world is 256 dp wide, and each step doubles it.
            fun zoomFor(share: Double, dp: Double) = if (share <= 0) MAX_ZOOM else ln(dp.coerceAtLeast(1.0) / 256 / share) / ln(2.0)
            val zoom = min(zoomFor((east - west) / 360, widthDp), zoomFor(north - south, heightDp))
            return MapStart(unmercator((south + north) / 2), (west + east) / 2, zoom.coerceIn(2.0, MAX_ZOOM))
        }

        private const val MAX_ZOOM = 16.0

        /** Latitude as a share of the (square) world map, which stretches towards the poles. */
        private fun mercator(lat: Double) = ln(tan(PI / 4 + Math.toRadians(lat) / 2)) / (2 * PI)
        private fun unmercator(y: Double) = Math.toDegrees(2 * atan(exp(y * 2 * PI)) - PI / 2)
    }
}

enum class MapProvider(val label: String) {
    GOOGLE("Google Maps"),
    OPENFREEMAP("OpenFreeMap"),
}

/**
 * Which map to show. Google Maps is preferred; OpenFreeMap is used when there's no API key in the
 * build, when the rider picks it in Settings, or when Google Maps fails to load (bad key or billing).
 */
object MapChoice {
    /** Google Maps needs MAPS_API_KEY in local.properties at build time. */
    val googleAvailable: Boolean = BuildConfig.HAS_MAPS_KEY

    private lateinit var prefs: Prefs
    private val _preferred = MutableStateFlow(MapProvider.GOOGLE)
    val preferred: StateFlow<MapProvider> = _preferred.asStateFlow()
    private val _googleFailed = MutableStateFlow(false)
    /** Google Maps didn't load this session, so we fell back to OpenFreeMap. */
    val googleFailed: StateFlow<Boolean> = _googleFailed.asStateFlow()
    private val _effective = MutableStateFlow(MapProvider.OPENFREEMAP)
    /** The map actually being shown. */
    val effective: StateFlow<MapProvider> = _effective.asStateFlow()

    fun init(prefs: Prefs) {
        this.prefs = prefs
        _preferred.value = MapProvider.entries.firstOrNull { it.name == prefs.mapProvider } ?: MapProvider.GOOGLE
        update()
    }

    /** Picking Google Maps again also retries it after a failure. */
    fun choose(provider: MapProvider) {
        prefs.mapProvider = provider.name
        _preferred.value = provider
        if (provider == MapProvider.GOOGLE) _googleFailed.value = false
        update()
    }

    fun markGoogleFailed() {
        Log.w("Convoy", "Google Maps didn't load; falling back to OpenFreeMap")
        _googleFailed.value = true
        update()
    }

    private fun update() {
        _effective.value =
            if (googleAvailable && _preferred.value == MapProvider.GOOGLE && !_googleFailed.value) MapProvider.GOOGLE
            else MapProvider.OPENFREEMAP
    }
}

/**
 * Where to centre the camera when the map opens: on anyone with a known position straight away,
 * then once more on me when my own GPS fix arrives (a friend's position may be stale).
 */
class InitialCamera {
    private var onMe = false
    private var onAnyone = false

    /** The point to centre on now, or null to leave the camera where it is. */
    fun next(riders: List<MapPoint>): MapPoint? {
        if (onMe) return null
        riders.firstOrNull { it.isMe }?.let {
            onMe = true
            onAnyone = true
            return it
        }
        if (onAnyone) return null
        return riders.firstOrNull()?.also { onAnyone = true }
    }
}

/** Lets buttons outside the map move the camera, whichever map is showing. It opens at [start], or on the riders ([InitialCamera]). */
class MapHandle(val start: MapStart? = null) {
    private var owner: Any? = null
    private var focusImpl: ((lat: Double, lng: Double, zoom: Double?) -> Unit)? = null
    private var fitImpl: ((List<MapPoint>) -> Unit)? = null
    private var centerImpl: (() -> Fix?)? = null
    private var showImpl: ((MapStart) -> Unit)? = null

    /** A finger moved the map. */
    var onTouched: () -> Unit = {}

    fun attach(
        owner: Any,
        focus: (Double, Double, Double?) -> Unit,
        fit: (List<MapPoint>) -> Unit,
        center: () -> Fix?,
        show: (MapStart) -> Unit,
    ) {
        this.owner = owner
        focusImpl = focus
        fitImpl = fit
        centerImpl = center
        showImpl = show
    }

    /** The middle of what the map shows, if it's zoomed in enough to mean "around here". */
    fun center(): Fix? = centerImpl?.invoke()

    /** Only detaches if [owner] is still the attached map, so a map being swapped out can't clear its replacement. */
    fun detach(owner: Any) {
        if (this.owner !== owner) return
        this.owner = null
        focusImpl = null
        fitImpl = null
        centerImpl = null
        showImpl = null
    }

    /** Goes to exactly this view; on either map it shows the same. False if there's no map yet. */
    fun show(view: MapStart): Boolean = showImpl?.let { it(view); true } ?: false

    /** [zoom] null: as it is. */
    fun focus(lat: Double, lng: Double, zoom: Double? = 15.0) {
        focusImpl?.invoke(lat, lng, zoom)
    }

    fun fit(points: List<MapPoint>) {
        when (points.size) {
            0 -> Unit
            1 -> focus(points[0].lat, points[0].lng)
            else -> fitImpl?.invoke(points)
        }
    }
}

/**
 * The ride map. [padding] is the screen area covered by the panels drawn over the map, so fitted
 * views and the Google logo stay visible.
 */
@Composable
fun RideMap(
    handle: MapHandle,
    riders: List<MapPoint>,
    places: List<MapPoint>,
    trails: List<MapTrail>,
    padding: PaddingValues,
    onLongPress: (lat: Double, lng: Double) -> Unit,
    onTap: (id: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val provider by MapChoice.effective.collectAsStateWithLifecycle()
    when (provider) {
        MapProvider.GOOGLE -> GoogleRideMap(
            handle, riders, places, trails, padding, onLongPress, onTap,
            onLoadFailed = MapChoice::markGoogleFailed,
            modifier = modifier,
        )
        MapProvider.OPENFREEMAP -> LibreRideMap(handle, riders, places, trails, padding, onLongPress, onTap, modifier)
    }
}
