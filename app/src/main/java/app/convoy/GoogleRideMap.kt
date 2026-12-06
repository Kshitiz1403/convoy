package app.convoy

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.maps.CameraUpdate
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.ComposeMapColorScheme
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.GoogleMapComposable
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.MarkerComposable
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberUpdatedMarkerState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.graphics.Color as AndroidColor

/**
 * A broken API key or billing account gives a blank grey map with no error callback. If the map
 * hasn't rendered this long after we're online, fall back to OpenFreeMap.
 */
private const val LOAD_TIMEOUT_MS = 20_000L

private val DOT = 18.dp
private val DOT_ME = 22.dp
private val LABEL_HEIGHT = 18.dp
private val LABEL_GAP = 2.dp

@Composable
fun GoogleRideMap(
    handle: MapHandle,
    riders: List<MapPoint>,
    places: List<MapPoint>,
    padding: PaddingValues,
    onLongPress: (lat: Double, lng: Double) -> Unit,
    onLoadFailed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val camera = rememberCameraPositionState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var loaded by remember { mutableStateOf(false) }
    var centered by remember { mutableStateOf(false) }
    val connected by Ride.connected.collectAsStateWithLifecycle()
    val longPress by rememberUpdatedState(onLongPress)
    val loadFailed by rememberUpdatedState(onLoadFailed)

    LaunchedEffect(loaded, connected) {
        if (!loaded && connected) {
            delay(LOAD_TIMEOUT_MS)
            loadFailed() // still not loaded, or this effect would have been cancelled
        }
    }

    DisposableEffect(camera) {
        handle.attach(
            owner = camera,
            focus = { lat, lng, zoom ->
                scope.launch { camera.animateSafely(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lng), zoom.toFloat())) }
            },
            fit = { points ->
                val bounds = LatLngBounds.builder().apply { points.forEach { include(LatLng(it.lat, it.lng)) } }.build()
                val edge = with(density) { 48.dp.roundToPx() }
                scope.launch { camera.animateSafely(CameraUpdateFactory.newLatLngBounds(bounds, edge)) }
            },
        )
        onDispose { handle.detach(camera) }
    }

    // Open centred on me (or anyone) once a position is known. Works before the map has loaded.
    LaunchedEffect(riders) {
        if (centered) return@LaunchedEffect
        (riders.firstOrNull { it.isMe } ?: riders.firstOrNull())?.let {
            centered = true
            camera.position = CameraPosition.fromLatLngZoom(LatLng(it.lat, it.lng), 14f)
        }
    }

    GoogleMap(
        modifier = modifier,
        cameraPositionState = camera,
        uiSettings = MapUiSettings(
            compassEnabled = false,
            indoorLevelPickerEnabled = false,
            mapToolbarEnabled = false,
            myLocationButtonEnabled = false,
            rotationGesturesEnabled = false,
            tiltGesturesEnabled = false,
            zoomControlsEnabled = false,
        ),
        onMapLongClick = { longPress(it.latitude, it.longitude) },
        onMapLoaded = { loaded = true },
        // Keeps the Google logo and fitted views clear of the panels drawn over the map.
        contentPadding = padding,
        mapColorScheme = ComposeMapColorScheme.LIGHT,
    ) {
        for (p in places) key(p.id) { PointMarker(p) }
        for (p in riders) key(p.id) { PointMarker(p) }
    }
}

private suspend fun CameraPositionState.animateSafely(update: CameraUpdate) {
    try {
        animate(update, 600)
    } catch (_: Exception) {
        // Interrupted by a gesture, or the map isn't laid out yet: nothing to do.
    }
}

/** A coloured dot with its name underneath, anchored at the dot's centre. */
@Composable
@GoogleMapComposable
private fun PointMarker(p: MapPoint) {
    val dot = if (p.isMe) DOT_ME else DOT
    MarkerComposable(
        p.label, p.color, p.isMe, // re-render the marker image when these change
        state = rememberUpdatedMarkerState(LatLng(p.lat, p.lng)),
        alpha = p.opacity.toFloat(),
        anchor = Offset(0.5f, (dot / 2) / (dot + LABEL_GAP + LABEL_HEIGHT)),
        zIndex = if (p.isMe) 2f else 1f,
        onClick = { true }, // label is always visible; no info window
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(dot)
                    .background(Color(AndroidColor.parseColor(p.color)), CircleShape)
                    .border(3.dp, Color.White, CircleShape)
            )
            Spacer(Modifier.height(LABEL_GAP))
            Box(
                Modifier.height(LABEL_HEIGHT)
                    .widthIn(max = 180.dp)
                    .background(Color.White.copy(alpha = 0.9f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    p.label,
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF111111),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
