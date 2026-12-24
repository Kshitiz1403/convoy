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
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** Free OpenStreetMap vector tiles, no API key: https://openfreemap.org */
/**
 * The same quiet map as Google's: land, water, three sizes of road, and place names, in the colours of [ink]; street
 * names once zoomed in close. Roads widen as you zoom in, so streets are still there from close by. Their data
 * (OpenMapTiles' layers), our style.
 */
private fun inkStyle(ink: Ink, alarm: Boolean, dark: Boolean): String {
    fun pick(light: String, night: String, red: String, redNight: String) = if (alarm) { if (dark) redNight else red } else { if (dark) night else light }
    val land = hex(ink.land)
    val water = pick("#F1F1F2", "#141415", "#C91D16", "#96130D")
    val lane = pick("#D8D8D8", "#303030", "#DE4A43", "#AE352F")
    val main = pick("#BDBDBD", "#484848", "#E8807B", "#C87570")
    val highway = pick("#ABABAB", "#545454", "#F0A5A1", "#DB9D99")
    val label = pick("#767676", "#8F8F8F", "#FFFFFF", "#FFFFFF")
    fun road(id: String, classes: String, color: String, width: String, from: Int) =
        """{"id":"$id","type":"line","source":"osm","source-layer":"transportation","minzoom":$from,"filter":["in","class",$classes],""" +
            """"layout":{"line-cap":"round","line-join":"round"},"paint":{"line-color":"$color","line-width":["interpolate",["linear"],["zoom"],$width]}}"""
    fun names(id: String, classes: String, size: Int, from: Int) =
        """{"id":"$id","type":"symbol","source":"osm","source-layer":"place","minzoom":$from,"filter":["in","class",$classes],""" +
            """"layout":{"text-field":["coalesce",["get","name:en"],["get","name:latin"],["get","name"]],"text-font":["Noto Sans Regular"],"text-size":$size,"text-max-width":8},""" +
            """"paint":{"text-color":"$label","text-halo-color":"$land","text-halo-width":1.5}}"""
    val streets = """{"id":"streets","type":"symbol","source":"osm","source-layer":"transportation_name","minzoom":15,""" +
        """"layout":{"symbol-placement":"line","text-field":["coalesce",["get","name:en"],["get","name:latin"],["get","name"]],"text-font":["Noto Sans Regular"],"text-size":12},""" +
        """"paint":{"text-color":"$label","text-halo-color":"$land","text-halo-width":1.5}}"""
    return """{"version":8,"glyphs":"https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf",""" +
        """"sources":{"osm":{"type":"vector","url":"https://tiles.openfreemap.org/planet"}},"layers":[""" + listOf(
            """{"id":"land","type":"background","paint":{"background-color":"$land"}}""",
            """{"id":"water","type":"fill","source":"osm","source-layer":"water","paint":{"fill-color":"$water"}}""",
            road("lanes", """"minor","service","track","tertiary"""", lane, "12,0.6,16,2.4,17,5,18,9,19,16,20,28", 12),
            road("main", """"primary","secondary"""", main, "8,0.8,12,1.6,16,4,17,8,18,14,19,24,20,40", 8),
            road("highways", """"motorway","trunk"""", highway, "5,0.8,12,2.6,16,6,17,11,18,18,19,30,20,48", 5),
            streets,
            names("suburbs", """"suburb","village","hamlet"""", 12, 12), names("towns", """"city","town"""", 14, 6),
        ).joinToString(",") + "]}"
}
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
    val alarm = LocalMapAlarm.current
    val ink = ink()
    val longPress by rememberUpdatedState(onLongPress)
    val tap by rememberUpdatedState(onTap)
    val currentPadding by rememberUpdatedState(padding)

    // Centred in the part of the map the panels leave visible, as Google Maps does with its content padding. North up:
    // whenever the app moves the map, as on Google's.
    fun centred(lat: Double, lng: Double, zoom: Double): CameraPosition {
        val px = { dp: Dp -> with(density) { dp.toPx().toDouble() } }
        return CameraPosition.Builder()
            .target(LatLng(lat, lng))
            .zoom(zoom)
            .bearing(0.0)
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
            // Turned with two fingers, as on Google's. No compass: Recentre or Everyone puts north up again.
            m.uiSettings.isRotateGesturesEnabled = true
            m.uiSettings.isCompassEnabled = false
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
                            0.0, // north up
                            0.0,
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
                show = { m.animateCamera(CameraUpdateFactory.newCameraPosition(centred(it.lat, it.lng, it.zoom - 1)), 600) },
            )
            m.addOnCameraMoveStartedListener { why -> if (why == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) handle.onTouched() }
            handle.start?.let { m.moveCamera(CameraUpdateFactory.newCameraPosition(centred(it.lat, it.lng, it.zoom - 1))) }
            map = m
        }
    }

    // Reloading the style drops our layers, so re-add them.
    LaunchedEffect(map, ink) {
        val m = map ?: return@LaunchedEffect
        style = null
        m.setStyle(Style.Builder().fromJson(inkStyle(ink, alarm, dark))) { loaded ->
            addLayers(loaded, ink)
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

/** Plainer than on Google's map, where they're drawn by [MapMark]: circles, with who it is inside or beside them. */
private fun addLayers(s: Style, ink: Ink) {
    val land = hex(ink.land)
    val black = hex(ink.ink)
    val muted = hex(ink.muted)
    fun shade(dim: String) = Expression.switchCase(Expression.toBool(Expression.get(dim)), Expression.literal(muted), Expression.literal(black))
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
            PropertyFactory.circleRadius(Expression.get("radius")),
            PropertyFactory.circleColor(
                Expression.switchCase(
                    Expression.toBool(Expression.get("dot")), Expression.literal(hex(ink.halt)),
                    Expression.toBool(Expression.get("solid")), shade("faded"), Expression.literal(land),
                )
            ),
            PropertyFactory.circleStrokeColor(Expression.switchCase(Expression.toBool(Expression.get("edged")), Expression.literal(land), Expression.literal(black))),
            PropertyFactory.circleStrokeWidth(4f),
        )
    )
    s.addLayer(
        CircleLayer("riders-dot", SRC_RIDERS).withProperties(
            PropertyFactory.circleRadius(Expression.get("radius")),
            PropertyFactory.circleColor(shade("faded")),
            PropertyFactory.circleStrokeColor(land),
            PropertyFactory.circleStrokeWidth(3f),
        )
    )
    for (source in listOf(SRC_PLACES, SRC_RIDERS)) {
        s.addLayer(
            SymbolLayer("$source-initial", source).withProperties(
                PropertyFactory.textField(Expression.get("initial")), PropertyFactory.textFont(arrayOf("Noto Sans Bold")), PropertyFactory.textSize(14f),
                PropertyFactory.textColor(if (source == SRC_RIDERS) land else black), PropertyFactory.textAllowOverlap(true), PropertyFactory.textIgnorePlacement(true),
            )
        )
        for (left in listOf(true, false)) s.addLayer(
            SymbolLayer("$source-label-$left", source).withProperties(
                PropertyFactory.textField(Expression.get("label")), PropertyFactory.textFont(arrayOf("Noto Sans Bold")), PropertyFactory.textSize(14f),
                PropertyFactory.textAnchor(if (left) Property.TEXT_ANCHOR_RIGHT else Property.TEXT_ANCHOR_LEFT),
                PropertyFactory.textJustify(if (left) Property.TEXT_JUSTIFY_RIGHT else Property.TEXT_JUSTIFY_LEFT),
                PropertyFactory.textOffset(arrayOf(if (left) -1.7f else 1.7f, 0f)), PropertyFactory.textMaxWidth(12f),
                PropertyFactory.textColor(shade("faded")), PropertyFactory.textHaloColor(land), PropertyFactory.textHaloWidth(2f),
                PropertyFactory.textAllowOverlap(true), PropertyFactory.textIgnorePlacement(true),
            ).withFilter(Expression.eq(Expression.get("left"), left))
        )
    }
}

private fun List<MapPoint>.toFeatures(): FeatureCollection = FeatureCollection.fromFeatures(
    map { p ->
        Feature.fromGeometry(Point.fromLngLat(p.lng, p.lat)).apply {
            addStringProperty("id", p.id)
            addStringProperty("label", if (p.hasLabel) (listOf(p.label) + p.notes).joinToString("\n") else "")
            addStringProperty("initial", if (p.isMe || p.dot || p.place) "" else p.label.take(1).uppercase())
            addBooleanProperty("faded", p.faded)
            addBooleanProperty("dot", p.dot)
            addBooleanProperty("solid", p.place && (p.chosen || p.solid))
            addBooleanProperty("edged", p.dot || p.solid)
            addBooleanProperty("left", p.labelLeft)
            addNumberProperty("radius", if (p.place) (if (p.chosen) 9.0 else if (p.solid) 8.0 else 5.0) else if (p.calling || p.chosen) 24.0 else if (p.dot) 6.0 else if (p.isMe) 11.0 else 16.0)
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
