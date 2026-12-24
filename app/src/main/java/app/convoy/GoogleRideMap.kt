package app.convoy

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.maps.CameraUpdate
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMapOptions
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.JointType
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.android.gms.maps.model.RoundCap
import com.google.maps.android.compose.CameraMoveStartedReason
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.ComposeMapColorScheme
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.GoogleMapComposable
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.MarkerComposable
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberUpdatedMarkerState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * A broken API key or billing account gives a blank grey map with no error callback. If the map
 * hasn't rendered this long after we're online, fall back to OpenFreeMap.
 */
private const val LOAD_TIMEOUT_MS = 20_000L


@Composable
fun GoogleRideMap(
    handle: MapHandle,
    riders: List<MapPoint>,
    places: List<MapPoint>,
    trails: List<MapTrail>,
    padding: PaddingValues,
    onLongPress: (lat: Double, lng: Double) -> Unit,
    onTap: (id: String) -> Unit,
    onLoadFailed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val camera = rememberCameraPositionState {
        handle.start?.let { position = CameraPosition.fromLatLngZoom(LatLng(it.lat, it.lng), it.zoom.toFloat()) }
    }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var loaded by remember { mutableStateOf(false) }
    val initialCamera = remember { InitialCamera() }
    val connected by Ride.connected.collectAsStateWithLifecycle()
    val longPress by rememberUpdatedState(onLongPress)
    val tap by rememberUpdatedState(onTap)
    val loadFailed by rememberUpdatedState(onLoadFailed)

    LaunchedEffect(loaded, connected) {
        if (!loaded && connected) {
            delay(LOAD_TIMEOUT_MS)
            loadFailed() // still not loaded, or this effect would have been cancelled
        }
    }

    // Whenever the app moves the map, north is up again: a turned map is for looking around, and fitting everyone in
    // works on a map with north up. A fit with bounds is always north up on Google's.
    fun northUp(lat: Double, lng: Double, zoom: Float) = CameraUpdateFactory.newCameraPosition(CameraPosition(LatLng(lat, lng), zoom, 0f, 0f))

    DisposableEffect(camera) {
        handle.attach(
            owner = camera,
            focus = { lat, lng, zoom ->
                scope.launch { camera.animateSafely(northUp(lat, lng, zoom?.toFloat() ?: camera.position.zoom)) }
            },
            fit = { points ->
                val bounds = LatLngBounds.builder().apply { points.forEach { include(LatLng(it.lat, it.lng)) } }.build()
                val edge = with(density) { 48.dp.roundToPx() }
                scope.launch { camera.animateSafely(CameraUpdateFactory.newLatLngBounds(bounds, edge)) }
            },
            center = {
                camera.position.takeIf { it.zoom >= 6f }?.target?.let { Fix(it.latitude, it.longitude) }
            },
            show = { scope.launch { camera.animateSafely(northUp(it.lat, it.lng, it.zoom.toFloat())) } },
        )
        onDispose { handle.detach(camera) }
    }

    // A pinch, a fling or a double tap. Short ones can come and go between two frames: that's what [dragged] is for.
    LaunchedEffect(camera.isMoving) {
        if (camera.isMoving && camera.cameraMoveStartedReason == CameraMoveStartedReason.GESTURE) handle.onTouched()
    }

    // Open centred on someone, then on me once my fix arrives. Works before the map has loaded.
    LaunchedEffect(riders) {
        if (handle.start == null) initialCamera.next(riders)?.let {
            camera.position = CameraPosition.fromLatLngZoom(LatLng(it.lat, it.lng), 14f)
        }
    }

    // Black and white, with only roads, water and place names. A JSON style works with both Google renderers (the built-in
    // dark scheme needs the latest one, which older phones and emulators may not load). Free: no map ID involved.
    val context = LocalContext.current
    val dark = LocalDarkTheme.current
    val alarm = LocalMapAlarm.current
    val ink = ink()
    val style = remember(dark, alarm) {
        MapStyleOptions.loadRawResourceStyle(
            context,
            when {
                alarm -> if (dark) R.raw.map_ink_red_night else R.raw.map_ink_red
                else -> if (dark) R.raw.map_ink_night else R.raw.map_ink
            },
        )
    }

    GoogleMap(
        modifier = modifier.dragged { handle.onTouched() },
        cameraPositionState = camera,
        // Until there's a map to see, ours rather than Google's beige.
        googleMapOptionsFactory = { GoogleMapOptions().backgroundColor(ink.land.toArgb()) },
        properties = MapProperties(mapStyleOptions = style),
        uiSettings = MapUiSettings(
            compassEnabled = false,
            indoorLevelPickerEnabled = false,
            mapToolbarEnabled = false,
            myLocationButtonEnabled = false,
            rotationGesturesEnabled = true, // two fingers; Recentre or Everyone puts north up again
            tiltGesturesEnabled = false,
            zoomControlsEnabled = false,
        ),
        onMapLongClick = { longPress(it.latitude, it.longitude) },
        onMapLoaded = { loaded = true; Diag.log("Google map loaded") },
        // Keeps the Google logo and fitted views clear of the panels drawn over the map.
        contentPadding = padding,
        mapColorScheme = if (dark) ComposeMapColorScheme.DARK else ComposeMapColorScheme.LIGHT,
    ) {
        // How far the map is turned, so my arrow still points the way I'm going. Whole degrees: not redrawn more often.
        val turned by remember { derivedStateOf { camera.position.bearing.roundToInt() } }
        // Trails first, so the markers sit on top of them.
        trails.forEachIndexed { order, t ->
            t.segments.forEachIndexed { i, segment ->
                if (segment.size >= 2) key(t.id, i) {
                    Polyline(
                        points = segment.map { LatLng(it.lat, it.lng) },
                        color = Color(AndroidColor.parseColor(t.color)).copy(alpha = t.opacity.toFloat()),
                        width = with(density) { t.widthDp.dp.toPx() },
                        jointType = JointType.ROUND,
                        startCap = RoundCap(),
                        endCap = RoundCap(),
                        zIndex = order.toFloat(), // else which one is on top is up to Google
                    )
                }
            }
        }
        for (p in places) key(p.id) { PointMarker(p, ink) { tap(p.id) } }
        for (p in riders) key(p.id) { PointMarker(p, ink, turned) { tap(p.id) } }
    }
}

private suspend fun CameraPositionState.animateSafely(update: CameraUpdate) {
    try {
        animate(update, 600)
    } catch (_: Exception) {
        // Interrupted by a gesture, or the map isn't laid out yet: nothing to do.
    }
}

/** Redrawn only when what it shows changes. */
@Composable
@GoogleMapComposable
private fun PointMarker(p: MapPoint, ink: Ink, mapTurned: Int = 0, onClick: () -> Unit) {
    val shape = markShape(p)
    val heading = headingStep(p, mapTurned.toFloat())
    MarkerComposable(
        p.label, p.note.orEmpty(), p.isMe, p.place, p.chosen, heading, p.faded, p.lowBattery, p.calling, p.labelLeft, p.solid, ink,
        state = rememberUpdatedMarkerState(LatLng(p.lat, p.lng)),
        anchor = shape.anchor,
        zIndex = when {
            p.calling || p.chosen -> 4f
            p.isMe -> 3f
            p.place || p.dot -> 1f
            else -> 2f
        },
        onClick = { onClick(); true }, // true: no info window (the label is always visible)
    ) { MapMark(p, shape, ink, heading) }
}
