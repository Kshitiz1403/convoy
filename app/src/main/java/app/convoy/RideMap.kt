package app.convoy

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.PropertyValue
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/** Free OpenStreetMap vector tiles, no API key: https://openfreemap.org */
private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
private const val SRC_RIDERS = "riders"
private const val SRC_PLACES = "places"

data class MapPoint(
    val lat: Double,
    val lng: Double,
    val label: String,
    val color: String,
    val opacity: Double = 1.0,
    val isMe: Boolean = false,
)

/** Lets buttons outside the map move the camera. */
class MapHandle(private val density: Float) {
    var map: MapLibreMap? = null
    var centered = false

    fun focus(lat: Double, lng: Double, zoom: Double = 15.0) {
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lng), zoom), 600)
    }

    fun fit(points: List<MapPoint>) {
        val m = map ?: return
        when (points.size) {
            0 -> return
            1 -> focus(points[0].lat, points[0].lng)
            else -> {
                val bounds = LatLngBounds.Builder().apply { points.forEach { include(LatLng(it.lat, it.lng)) } }.build()
                // Leave room for the panels drawn over the top and bottom of the map.
                val px = { dp: Int -> (dp * density).toInt() }
                m.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, px(40), px(190), px(40), px(330)), 600)
            }
        }
    }
}

@Composable
fun RideMap(
    handle: MapHandle,
    riders: List<MapPoint>,
    places: List<MapPoint>,
    onLongPress: (LatLng) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember { MapView(context).also { it.onCreate(null) } }
    var style by remember { mutableStateOf<Style?>(null) }
    val longPress by rememberUpdatedState(onLongPress)

    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
            handle.map = null
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { map ->
            map.uiSettings.isRotateGesturesEnabled = false
            map.uiSettings.isTiltGesturesEnabled = false
            // Attribution is shown in the Compose UI instead, where the panels don't cover it.
            map.uiSettings.isAttributionEnabled = false
            map.uiSettings.isLogoEnabled = false
            map.addOnMapLongClickListener { point -> longPress(point); true }
            map.setStyle(Style.Builder().fromUri(STYLE_URL)) { loaded ->
                addLayers(loaded)
                handle.map = map
                style = loaded
            }
        }
    }

    LaunchedEffect(style, riders, places) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>(SRC_RIDERS)?.setGeoJson(riders.toFeatures())
        s.getSourceAs<GeoJsonSource>(SRC_PLACES)?.setGeoJson(places.toFeatures())
        if (!handle.centered) {
            (riders.firstOrNull { it.isMe } ?: riders.firstOrNull())?.let {
                handle.centered = true
                handle.map?.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(it.lat, it.lng), 14.0))
            }
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

private fun addLayers(s: Style) {
    s.addSource(GeoJsonSource(SRC_PLACES))
    s.addSource(GeoJsonSource(SRC_RIDERS))
    s.addLayer(
        CircleLayer("places-dot", SRC_PLACES).withProperties(
            PropertyFactory.circleRadius(10f),
            PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
            PropertyFactory.circleStrokeColor("#FFFFFF"),
            PropertyFactory.circleStrokeWidth(3f),
        )
    )
    s.addLayer(SymbolLayer("places-label", SRC_PLACES).withProperties(*labelStyle()))
    s.addLayer(
        CircleLayer("riders-dot", SRC_RIDERS).withProperties(
            PropertyFactory.circleRadius(Expression.get("radius")),
            PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
            PropertyFactory.circleOpacity(Expression.get("opacity")),
            PropertyFactory.circleStrokeOpacity(Expression.get("opacity")),
            PropertyFactory.circleStrokeColor("#FFFFFF"),
            PropertyFactory.circleStrokeWidth(3f),
        )
    )
    s.addLayer(SymbolLayer("riders-label", SRC_RIDERS).withProperties(*labelStyle()))
}

private fun labelStyle(): Array<PropertyValue<*>> = arrayOf(
    PropertyFactory.textField(Expression.get("label")),
    PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
    PropertyFactory.textSize(13f),
    PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
    PropertyFactory.textOffset(arrayOf(0f, 1.1f)),
    PropertyFactory.textColor("#111111"),
    PropertyFactory.textHaloColor("#FFFFFF"),
    PropertyFactory.textHaloWidth(2f),
    PropertyFactory.textAllowOverlap(true),
    PropertyFactory.textIgnorePlacement(true),
)

private fun List<MapPoint>.toFeatures(): FeatureCollection = FeatureCollection.fromFeatures(
    map { p ->
        Feature.fromGeometry(Point.fromLngLat(p.lng, p.lat)).apply {
            addStringProperty("label", p.label)
            addStringProperty("color", p.color)
            addNumberProperty("opacity", p.opacity)
            addNumberProperty("radius", if (p.isMe) 11.0 else 9.0)
        }
    }
)
