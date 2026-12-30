package app.rutea.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.rutea.android.core.Day
import app.rutea.android.core.DriverPositionDto
import app.rutea.android.core.Fmt
import app.rutea.android.core.LatLng
import app.rutea.android.core.RouteDto
import app.rutea.android.core.RouteStatus
import app.rutea.android.core.closed
import app.rutea.android.core.nilIfEmpty
import app.rutea.android.core.progress
import app.rutea.android.core.progressText
import app.rutea.android.core.summary
import kotlinx.coroutines.delay
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.toColor
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

data class MapLine(val points: List<LatLng>, val color: Color)
data class MapDot(val point: LatLng, val color: Color, val label: String = "", val big: Boolean = false)

/** Everyone who is on the road for the company and lets it be seen. */
@Composable
fun LiveMapPage(fleet: CompanyModel, onClose: () -> Unit) {
    var following by remember { mutableStateOf<Pair<String, String>?>(null) }
    var checked by remember { mutableStateOf(false) }
    val active = fleet.routes.filter { it.status == RouteStatus.IN_PROGRESS }
    Polling(20) {
        fleet.loadPositions()
        fleet.loadRoutes()
        fleet.loadDetails(fleet.routes.filter { it.status == RouteStatus.IN_PROGRESS }.map { it.id })
        checked = true
    }
    val lines = active.mapNotNull { r -> fleet.details[r.id]?.let { MapLine(ahead(it), fleet.color(r.driver?.id)) } }
    MapPage("Mapa en vivo", onClose, map = {
        FleetMap(lines, emptyList(), it, people = fleet.positions.map { p -> p to fleet.color(p.driver.id) }, area = if (checked) lines.flatMap { l -> l.points } + fleet.positions.map { p -> p.point } else emptyList())
    }) {
        RowCard {
            Rows(active) { r ->
                val p = fleet.positions.firstOrNull { it.routeId == r.id }
                val detail = listOfNotNull(fleet.details[r.id]?.current?.line1, p?.let { Day.ago(it.time) } ?: "Sin ubicación").joinToString(" · ")
                InfoRow(r.driver?.name ?: r.name, detail, { Avatar(r.driver?.name ?: "–", fleet.color(r.driver?.id)) }, enabled = p != null, onClick = { r.driver?.let { following = it.id to r.id } }) {
                    Pill("${r.closed}/${r.deliveriesTotal}", R.soft, R.softInk)
                }
            }
        }
        Footnote("Solo aparecen quienes aceptaron compartir su ubicación y mientras hacen una ruta de la empresa.")
    }
    following?.let { (driver, route) -> FollowDriverPage(fleet, driver, route) { following = null } }
}

/** One driver: the way ahead, the next stop and when they were last seen. */
@Composable
fun FollowDriverPage(fleet: CompanyModel, id: String, routeId: String, onClose: () -> Unit) {
    var checked by remember { mutableStateOf(false) }
    // The age of the position grows by itself.
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(5_000); tick++ } }
    Polling(15) {
        fleet.loadPositions()
        fleet.loadDetails(listOf(routeId))
        checked = true
    }
    val m = fleet.member(id)
    val name = m?.name.orEmpty()
    val color = fleet.color(id)
    val position = fleet.positions.firstOrNull { it.driver.id == id }
    val route = fleet.details[routeId]
    MapPage(name, onClose, map = {
        FleetMap(route?.let { r -> listOf(MapLine(ahead(r), color)) }.orEmpty(), emptyList(), it, route = route, people = listOfNotNull(position).map { p -> p to color }, focus = position?.point, area = route?.let(::ahead).orEmpty().takeIf { checked }.orEmpty())
    }) {
        RowCard {
            InfoRow(name, listOfNotNull(m?.vehicle?.name, m?.vehicle?.plate?.nilIfEmpty()).joinToString(" · "), { Avatar(name, color) }) {
                if (position?.isLive == true) Pill("En directo", R.soft, R.softInk)
            }
            if (route != null) {
                val s = route.summary
                RowLine()
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.progressText, style = ts(13, color = R.muted))
                    ProgressLine(s.progress, color)
                }
                route.current?.let { next ->
                    RowLine()
                    InfoRow(Icons.Filled.Inventory2, "Próxima: ${next.line1}", listOfNotNull(next.sequence?.let { "Parada $it" }, next.etaAt?.let { "llega sobre las ${Fmt.time(it)}" }).joinToString(" · "))
                }
            }
            RowLine()
            key(tick) { InfoRow(Icons.Filled.Schedule, "Última posición", position?.let { Day.ago(it.time) } ?: if (checked) "Sin ubicación" else "…") }
        }
        Footnote("Se ve solo mientras hace una ruta de la empresa. $name puede dejar de compartir cuando quiera.")
    }
}

/** The map fills the screen and the cards stay below, scrolling when there are many. */
@Composable
private fun MapPage(title: String, onClose: () -> Unit, map: @Composable (Modifier) -> Unit, sheet: @Composable () -> Unit) = Page(title, onClose) {
    map(Modifier.weight(1f).fillMaxWidth())
    Column(Modifier.fillMaxWidth().background(R.background).heightIn(max = 360.dp).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { sheet() }
}

/** From the last stop done to the last one left. */
private fun ahead(r: RouteDto): List<LatLng> {
    val done = r.ordered.lastOrNull { !it.status.isOpen }?.position ?: r.start.position
    return listOfNotNull(done) + r.ordered.filter { it.status.isOpen }.mapNotNull { it.position }
}

/** Lines, dots and people in their colours. The camera is placed once and then belongs to who is looking. */
@Composable
fun FleetMap(
    lines: List<MapLine>,
    dots: List<MapDot>,
    modifier: Modifier = Modifier,
    /** Its stops are drawn with their numbers. */
    route: RouteDto? = null,
    people: List<Pair<DriverPositionDto, Color>> = emptyList(),
    interactive: Boolean = true,
    dashed: Boolean = true,
    /** Close to here, when there is one; otherwise everything in `area`. */
    focus: LatLng? = null,
    area: List<LatLng> = emptyList(),
) {
    val dark = R.background == RuteaColors.dark.background
    val (view, map) = rememberMapView(texture = true)
    var style by remember { mutableStateOf<Style?>(null) }
    var placed by remember { mutableStateOf(false) }

    LaunchedEffect(map, dark) {
        val m = map ?: return@LaunchedEffect
        style = null
        m.uiSettings.setAllGesturesEnabled(interactive)
        m.uiSettings.isCompassEnabled = false
        m.setStyle(Style.Builder().fromUri("https://tiles.openfreemap.org/styles/${if (dark) "dark" else "positron"}")) { s ->
            listOf("lines", "dots", "people").forEach { s.addSource(GeoJsonSource(it)) }
            s.addLayer(
                LineLayer("lines", "lines").withProperties(lineColor(toColor(get("color"))), lineWidth(4f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND))
                    .apply { if (dashed) setProperties(lineDasharray(arrayOf(0.3f, 2.2f))) },
            )
            s.addLayer(
                CircleLayer("dots", "dots").withProperties(circleColor(toColor(get("color"))), circleRadius(get("radius")), circleStrokeColor(toColor(get("stroke"))), circleStrokeWidth(get("strokeWidth"))),
            )
            s.addLayer(letters("dots-num", "dots"))
            s.addLayer(CircleLayer("people-halo", "people").withProperties(circleColor(toColor(get("color"))), circleRadius(31f), circleOpacity(0.2f)))
            s.addLayer(CircleLayer("people", "people").withProperties(circleColor(toColor(get("color"))), circleRadius(19f), circleStrokeColor("#FFFFFF"), circleStrokeWidth(3f), circleOpacity(get("opacity"))))
            s.addLayer(letters("people-letter", "people"))
            s.addLayer(
                SymbolLayer("people-name", "people").withProperties(
                    textField(get("name")), textSize(12f), textFont(arrayOf("Noto Sans Bold")), textAnchor(Property.TEXT_ANCHOR_TOP), textOffset(arrayOf(0f, 2f)),
                    textColor(if (dark) "#FFFFFF" else "#0E1A1F"), textHaloColor(if (dark) "#0E1A1F" else "#FFFFFF"), textHaloWidth(1.5f), textAllowOverlap(true), textIgnorePlacement(true),
                ),
            )
            style = s
        }
    }

    LaunchedEffect(style, lines, dots, route, people) {
        val s = style ?: return@LaunchedEffect
        fun set(id: String, f: List<Feature>) = (s.getSource(id) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(f))
        set("lines", lines.filter { it.points.size > 1 }.map { l ->
            Feature.fromGeometry(LineString.fromLngLats(l.points.map { Point.fromLngLat(it.lng, it.lat) })).apply { addStringProperty("color", hex(l.color)) }
        })
        set("dots", dots.map { d -> dot(d.point.lng, d.point.lat, d.label, d.color.toArgb(), current = false).apply { addNumberProperty("radius", if (d.big) 9 else 7) } } + route?.ordered.orEmpty().mapIndexedNotNull { i, d ->
            val p = d.position ?: return@mapIndexedNotNull null
            val current = d.id == route?.current?.id
            dot(p.lng, p.lat, "${d.sequence ?: (i + 1)}", stopColor(d, current), current)
        })
        set("people", people.map { (p, c) ->
            Feature.fromGeometry(Point.fromLngLat(p.lng, p.lat)).apply {
                addStringProperty("color", hex(c)); addStringProperty("name", p.driver.name)
                addStringProperty("label", p.driver.name.take(1).uppercase()); addNumberProperty("size", 17); addStringProperty("textColor", "#FFFFFF")
                addNumberProperty("opacity", if (p.isLive) 1 else 0.6)
            }
        })
    }

    LaunchedEffect(map, focus, area) {
        val m = map ?: return@LaunchedEffect
        if (placed) return@LaunchedEffect
        fun at(p: LatLng) = org.maplibre.android.geometry.LatLng(p.lat, p.lng)
        when {
            focus != null -> m.moveCamera(CameraUpdateFactory.newLatLngZoom(at(focus), 12.5))
            area.toSet().size > 1 -> m.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().includes(area.map(::at)).build(), (view.height / 7).coerceIn(48, 140)))
            area.size == 1 -> m.moveCamera(CameraUpdateFactory.newLatLngZoom(at(area[0]), 13.0))
            else -> return@LaunchedEffect
        }
        placed = true
    }
    AndroidView({ view }, modifier)
}

private fun letters(id: String, source: String) = SymbolLayer(id, source).withProperties(
    textField(get("label")), textSize(get("size")), textColor(toColor(get("textColor"))), textFont(arrayOf("Noto Sans Bold")), textAllowOverlap(true), textIgnorePlacement(true),
)

private fun hex(c: Color) = String.format("#%06X", 0xFFFFFF and c.toArgb())
