package app.convoy

import android.graphics.RectF
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.PropertyValue
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** Free OpenStreetMap vector tiles, no API key: https://openfreemap.org */
private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
private const val DARK_STYLE_URL = "https://tiles.openfreemap.org/styles/dark"
private const val SRC_RIDERS = "riders"
private const val SRC_PLACES = "places"
private const val SRC_TRAILS = "trails"

/** The fallback map: MapLibre rendering OpenFreeMap tiles. */
@Composable
fun LibreRideMap(
    handle: MapHandle,
    riders: List<MapPoint>,
    places: List<MapPoint>,
    trails: List<MapTrail>,
    padding: PaddingValues,
    onLongPress: (lat: Double, lng: Double) -> Unit,
    onTap: (id: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember { MapView(context).also { it.onCreate(null) } }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val initialCamera = remember { InitialCamera() }
    val dark = LocalDarkTheme.current
    val longPress by rememberUpdatedState(onLongPress)
    val tap by rememberUpdatedState(onTap)
    val currentPadding by rememberUpdatedState(padding)

    // Centred in the part of the map the panels leave visible, as Google Maps does with its content padding.
    fun centred(lat: Double, lng: Double, zoom: Double): CameraPosition {
        val px = { dp: Dp -> with(density) { dp.toPx().toDouble() } }
        return CameraPosition.Builder()
            .target(LatLng(lat, lng))
            .zoom(zoom)
            .padding(0.0, px(currentPadding.calculateTopPadding()), 0.0, px(currentPadding.calculateBottomPadding()))
            .build()
    }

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
            handle.detach(mapView)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            // Attribution is shown in the Compose UI instead, where the panels don't cover it.
            m.uiSettings.isAttributionEnabled = false
            m.uiSettings.isLogoEnabled = false
            m.addOnMapLongClickListener { p -> longPress(p.latitude, p.longitude); true }
            // Markers are drawn into the map, so find the one under the finger (with some slack for fat fingers).
            val slack = with(density) { 16.dp.toPx() }
            m.addOnMapClickListener { p ->
                val at = m.projection.toScreenLocation(p)
                val near = RectF(at.x - slack, at.y - slack, at.x + slack, at.y + slack)
                val id = m.queryRenderedFeatures(near, "riders-dot", "places-dot").firstNotNullOfOrNull { it.getStringProperty("id") }
                id?.let(tap)
                id != null
            }
            handle.attach(
                owner = mapView,
                focus = { lat, lng, zoom ->
                    m.animateCamera(CameraUpdateFactory.newCameraPosition(centred(lat, lng, zoom ?: m.cameraPosition.zoom)), 600)
                },
                fit = { points ->
                    val bounds = LatLngBounds.Builder()
                        .apply { points.forEach { include(LatLng(it.lat, it.lng)) } }
                        .build()
                    val px = { dp: Dp -> with(density) { dp.roundToPx() } }
                    val edge = px(40.dp)
                    m.animateCamera(
                        CameraUpdateFactory.newLatLngBounds(
                            bounds,
                            edge,
                            px(currentPadding.calculateTopPadding()) + edge,
                            edge,
                            px(currentPadding.calculateBottomPadding()) + edge,
                        ),
                        600,
                    )
                },
                center = {
                    m.cameraPosition.takeIf { it.zoom >= 6.0 }?.target?.let { Fix(it.latitude, it.longitude) }
                },
            )
            handle.start?.let { m.moveCamera(CameraUpdateFactory.newCameraPosition(centred(it.lat, it.lng, it.zoom - 1))) }
            map = m
        }
    }

    // Light or dark tiles to match the app; reloading the style drops our layers, so re-add them.
    LaunchedEffect(map, dark) {
        val m = map ?: return@LaunchedEffect
        style = null
        m.setStyle(Style.Builder().fromUri(if (dark) DARK_STYLE_URL else STYLE_URL)) { loaded ->
            addLayers(loaded)
            style = loaded
        }
    }

    LaunchedEffect(style, riders, places, trails) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>(SRC_TRAILS)?.setGeoJson(trails.toLines())
        s.getSourceAs<GeoJsonSource>(SRC_RIDERS)?.setGeoJson(riders.toFeatures())
        s.getSourceAs<GeoJsonSource>(SRC_PLACES)?.setGeoJson(places.toFeatures())
        if (handle.start == null) initialCamera.next(riders)?.let {
            map?.moveCamera(CameraUpdateFactory.newCameraPosition(centred(it.lat, it.lng, 14.0)))
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

private fun addLayers(s: Style) {
    // Trails first, so everything else is drawn on top of them.
    s.addSource(GeoJsonSource(SRC_TRAILS))
    s.addLayer(
        LineLayer("trails-line", SRC_TRAILS).withProperties(
            PropertyFactory.lineColor(Expression.toColor(Expression.get("color"))),
            PropertyFactory.lineOpacity(Expression.get("opacity")),
            PropertyFactory.lineWidth(Expression.get("width")),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        )
    )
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
            addStringProperty("id", p.id)
            addStringProperty("label", if (p.number != null) "${p.number}. ${p.label}" else p.label) // places are plain dots here
            addStringProperty("color", p.color)
            addNumberProperty("opacity", p.opacity)
            addNumberProperty("radius", if (p.isMe) 11.0 else 9.0)
        }
    }
)

private fun List<MapTrail>.toLines(): FeatureCollection = FeatureCollection.fromFeatures(
    flatMap { t ->
        t.segments.filter { it.size >= 2 }.map { segment ->
            Feature.fromGeometry(LineString.fromLngLats(segment.map { Point.fromLngLat(it.lng, it.lat) })).apply {
                addStringProperty("color", t.color)
                addNumberProperty("opacity", t.opacity)
                addNumberProperty("width", t.widthDp * 0.8f) // MapLibre draws the same width heavier than Google does
            }
        }
    }
)
