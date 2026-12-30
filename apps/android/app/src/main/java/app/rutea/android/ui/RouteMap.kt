package app.rutea.android.ui

import android.annotation.SuppressLint
import android.graphics.Color as AColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.rutea.android.core.DeliveryDto
import app.rutea.android.core.DeliveryStatus
import app.rutea.android.core.Polyline
import app.rutea.android.core.Priority
import app.rutea.android.core.RouteDto
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.toColor
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * A map view that follows the life of the screen, and its map once it is ready. `texture`: drawn like any other
 * view, so that it can have round corners.
 */
@Composable
internal fun rememberMapView(texture: Boolean = false): Pair<MapView, MapLibreMap?> {
    val context = LocalContext.current
    val mapView = remember { MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(texture)) }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        mapView.onCreate(null)
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStart()
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onResume()
        mapView.getMapAsync { m -> map = m }
        onDispose {
            lifecycle.removeObserver(obs)
            mapView.onPause(); mapView.onStop(); mapView.onDestroy()
        }
    }
    return mapView to map
}

/** How the map camera behaves (same three modes as the iOS full-screen GPS map). */
enum class MapCamera { FOLLOW, OVERVIEW, NORTH }

/**
 * Route on a map: numbered stops, the planned line and the driver's position.
 * MapLibre with OpenFreeMap vector tiles (OpenStreetMap data, no API key).
 */
@SuppressLint("MissingPermission")
@Composable
fun RouteMap(
    route: RouteDto?,
    modifier: Modifier = Modifier,
    highlight: String? = null,
    camera: MapCamera = MapCamera.OVERVIEW,
    cameraTick: Int = 0,
    interactive: Boolean = true,
    showUser: Boolean = false,
    /** The way to the next stop calculated by the GPS: drawn over the plan. */
    guide: List<app.rutea.android.core.LatLng> = emptyList(),
    /** The driver moved the map by hand. */
    onMoved: (() -> Unit)? = null,
    single: org.maplibre.android.geometry.LatLng? = null,
    /** Point picker: the map moves under a fixed pin, so `single` is only where it starts. */
    onCenter: ((org.maplibre.android.geometry.LatLng) -> Unit)? = null,
) {
    val context = LocalContext.current
    val dark = R.background == RuteaColors.dark.background
    val styleUrl = if (dark) "https://tiles.openfreemap.org/styles/dark" else "https://tiles.openfreemap.org/styles/positron"
    val (mapView, map) = rememberMapView()
    var style by remember { mutableStateOf<Style?>(null) }
    val primary = R.primary.toArgb()

    LaunchedEffect(map, styleUrl) {
        val m = map ?: return@LaunchedEffect
        style = null
        m.setStyle(Style.Builder().fromUri(styleUrl)) { s ->
            s.addSource(GeoJsonSource("route-line"))
            s.addSource(GeoJsonSource("guide-line"))
            s.addSource(GeoJsonSource("stops"))
            s.addLayer(LineLayer("route-line", "route-line").withProperties(lineColor(primary), lineWidth(6f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
            s.addLayer(LineLayer("guide-line", "guide-line").withProperties(lineColor(primary), lineWidth(9f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
            s.addLayer(
                CircleLayer("stops-dot", "stops").withProperties(
                    circleColor(toColor(get("color"))), circleRadius(get("radius")), circleStrokeColor(toColor(get("stroke"))), circleStrokeWidth(get("strokeWidth")),
                ),
            )
            s.addLayer(
                SymbolLayer("stops-num", "stops").withProperties(
                    textField(get("label")), textSize(get("size")), textColor(toColor(get("textColor"))), textFont(arrayOf("Noto Sans Bold")),
                    textAllowOverlap(true), textIgnorePlacement(true),
                ),
            )
            style = s
        }
    }

    // Data: stops and line.
    LaunchedEffect(style, route, highlight, single) {
        val s = style ?: return@LaunchedEffect
        val features = mutableListOf<Feature>()
        if (single != null && onCenter == null) {
            features += dot(single.longitude, single.latitude, "", AColor.parseColor("#0B7A55"), current = false)
        }
        route?.ordered?.forEachIndexed { i, d ->
            val lat = d.lat ?: return@forEachIndexed
            val lng = d.lng ?: return@forEachIndexed
            val current = d.id == highlight
            features += dot(lng, lat, "${d.sequence ?: (i + 1)}", stopColor(d, current), current)
        }
        (s.getSource("stops") as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(features))
        val line = route?.let(::lineOf).orEmpty()
        (s.getSource("route-line") as? GeoJsonSource)?.setGeoJson(
            if (line.size >= 2) FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(line))) else FeatureCollection.fromFeatures(emptyList()),
        )
    }

    LaunchedEffect(style, guide) {
        val s = style ?: return@LaunchedEffect
        (s.getSource("guide-line") as? GeoJsonSource)?.setGeoJson(
            if (guide.size >= 2) FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(guide.map { Point.fromLngLat(it.lng, it.lat) }))) else FeatureCollection.fromFeatures(emptyList()),
        )
        // One way to follow at a time: the plan steps back while the GPS guides.
        s.getLayer("route-line")?.setProperties(lineOpacity(if (guide.size >= 2) 0.35f else 1f))
    }

    val moved by rememberUpdatedState(onMoved)
    DisposableEffect(map) {
        val m = map
        val listener = MapLibreMap.OnCameraMoveStartedListener { why -> if (why == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) moved?.invoke() }
        m?.addOnCameraMoveStartedListener(listener)
        onDispose { m?.removeOnCameraMoveStartedListener(listener) }
    }

    DisposableEffect(map, onCenter != null) {
        val m = map
        val listener = MapLibreMap.OnCameraMoveListener { m?.cameraPosition?.target?.let { onCenter?.invoke(it) } }
        if (onCenter != null) m?.addOnCameraMoveListener(listener)
        onDispose { m?.removeOnCameraMoveListener(listener) }
    }

    // Camera and the driver's position.
    LaunchedEffect(style, camera, cameraTick, showUser, interactive) {
        val m = map ?: return@LaunchedEffect
        val s = style ?: return@LaunchedEffect
        m.uiSettings.setAllGesturesEnabled(interactive)
        m.uiSettings.isCompassEnabled = false
        val lc = m.locationComponent
        val canShowUser = showUser && app.rutea.android.core.LocationService(context).granted
        if (canShowUser) {
            if (!lc.isLocationComponentActivated) lc.activateLocationComponent(LocationComponentActivationOptions.builder(context, s).build())
            lc.isLocationComponentEnabled = true
            lc.renderMode = if (camera == MapCamera.FOLLOW) RenderMode.GPS else RenderMode.COMPASS
            // The first fix can take a moment: wait for it before following, so the camera doesn't sit at world zoom.
            if (camera != MapCamera.OVERVIEW && single == null) {
                var waited = 0
                while (lc.lastKnownLocation == null && waited < 8000) { kotlinx.coroutines.delay(250); waited += 250 }
            }
        }
        when {
            single != null -> m.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(single).zoom(if (onCenter != null) 16.5 else 15.0).build()))
            camera == MapCamera.FOLLOW && canShowUser && lc.lastKnownLocation != null ->
                lc.setCameraMode(CameraMode.TRACKING_GPS, 600, 16.0, null, 45.0, null)
            camera == MapCamera.NORTH && canShowUser && lc.lastKnownLocation != null ->
                lc.setCameraMode(CameraMode.TRACKING, 600, 15.0, 0.0, 0.0, null)
            else -> {
                if (canShowUser) lc.cameraMode = CameraMode.NONE
                overview(m, route, mapView.height)
            }
        }
    }

    AndroidView({ mapView }, modifier)
}

internal fun stopColor(d: DeliveryDto, current: Boolean): Int = when {
    current -> RuteaColors.mint.toArgb()
    d.status == DeliveryStatus.DELIVERED -> AColor.parseColor("#12805C")
    d.status == DeliveryStatus.FAILED -> AColor.parseColor("#C42B1C")
    d.status == DeliveryStatus.SKIPPED -> AColor.parseColor("#9AA5A1")
    d.priority == Priority.URGENT -> AColor.parseColor("#B45309")
    else -> AColor.parseColor("#0B7A55")
}

internal fun dot(lng: Double, lat: Double, label: String, color: Int, current: Boolean): Feature =
    Feature.fromGeometry(Point.fromLngLat(lng, lat)).apply {
        addStringProperty("label", label)
        addStringProperty("color", String.format("#%06X", 0xFFFFFF and color))
        addNumberProperty("radius", if (current) 18 else 13)
        addStringProperty("stroke", if (current) "#0E1A1F" else "#FFFFFF")
        addNumberProperty("strokeWidth", if (current) 3 else 2)
        addNumberProperty("size", if (current) 15 else 12)
        addStringProperty("textColor", if (current) "#05130C" else "#FFFFFF")
    }

/** The server's road geometry when there is one; otherwise straight legs between the stops in order. */
private fun lineOf(route: RouteDto): List<Point> {
    val g = route.plan?.geometry
    if (!g.isNullOrEmpty()) return Polyline.decode(g).map { Point.fromLngLat(it.lng, it.lat) }
    if (!route.isOptimized) return emptyList()
    val pts = mutableListOf<Point>()
    val sLat = route.start.lat
    val sLng = route.start.lng
    if (sLat != null && sLng != null) pts += Point.fromLngLat(sLng, sLat)
    route.ordered.forEach { d -> if (d.lat != null && d.lng != null) pts += Point.fromLngLat(d.lng, d.lat) }
    return pts
}

private fun overview(m: MapLibreMap, route: RouteDto?, heightPx: Int) {
    // Small maps (the driving card) need a small margin, or the bounds zoom out to the whole country.
    val pad = if (heightPx > 0) (heightPx / 6).coerceIn(24, 120) else 120
    val pts = route?.deliveries?.mapNotNull { d -> if (d.lat != null && d.lng != null) LatLng(d.lat, d.lng) else null }.orEmpty()
    when {
        pts.size >= 2 -> m.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().includes(pts).build(), pad))
        pts.size == 1 -> m.moveCamera(CameraUpdateFactory.newLatLngZoom(pts[0], 14.0))
        else -> m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(36.62226, -4.49986), 10.0))
    }
}
