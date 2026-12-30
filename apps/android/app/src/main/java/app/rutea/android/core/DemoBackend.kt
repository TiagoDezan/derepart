package app.rutea.android.core

import android.content.Context
import app.rutea.android.BuildConfig
import android.location.Geocoder
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Everything on the device: no server needed. Used for "Probar sin cuenta" and store review.
 * Distances are straight lines × 1,3 at 38 km/h, so numbers are estimates (same as iOS).
 */
class DemoBackend(private val context: Context, private val fleet: DemoFleet = DemoFleet()) : Backend, FleetBackend by fleet, CompanyToolsBackend by fleet {
    private val lock = fleet.lock
    private val store = fleet.store
    private val settings = SettingsDto(OptimizationMode.BALANCED, NavApp.GOOGLE, 120, false, 90)
    private val myPlaces = mutableListOf(
        SavedPlaceDto("demo-warehouse", PlaceKind.WAREHOUSE, "Almacén", "Plaza Costa del Sol, Torremolinos", "Plaza Costa del Sol", null, "29620", "Torremolinos", null, 36.62226, -4.49986),
    )
    private val startPoint = LatLng(36.62226, -4.49986)

    init {
        sampleRoute(startPoint).let { store[it.id] = it }
        fleetRole?.let(fleet::fill)
    }

    private suspend fun <T> locked(block: () -> T): T = lock.withLock { block() }
    private fun get(id: String) = store[id] ?: throw ApiError("NOT_FOUND")

    override suspend fun me() = MeDto(UserDto("demo", "Repartidor", "demo@rutea.app", "demo"), settings)

    override suspend fun activeRoute() = locked {
        val open = store.values.filter { it.status != RouteStatus.COMPLETED && it.status != RouteStatus.CANCELLED && fleet.isMine(it) }
        open.firstOrNull { it.status == RouteStatus.IN_PROGRESS } ?: open.firstOrNull { it.scheduledOn == java.time.LocalDate.now().toString() }
            ?: open.filter { it.scheduledOn == null }.maxByOrNull { it.createdAt }
    }

    override suspend fun routes() = locked {
        store.values.filter(fleet::isMine).sortedByDescending { it.createdAt }.map { it.summary }
    }

    override suspend fun route(id: String) = locked { get(id) }

    override suspend fun createRoute(name: String?, start: LatLng, label: String) = locked {
        val r = RouteDto(
            id = UUID.randomUUID().toString(), name = name ?: "Ruta de hoy", status = RouteStatus.DRAFT,
            optimizationMode = settings.defaultMode, start = RouteStart(label, start.lat, start.lng), createdAt = Instant.now().toString(),
            vehicle = RouteVehicle(fleet.vehicle.type, fleet.vehicle.truck),
        )
        store[r.id] = r
        r
    }

    override suspend fun deleteRoute(id: String) = locked { store.remove(id); Unit }

    override suspend fun updateStart(routeId: String, start: LatLng, label: String) = locked {
        val r = get(routeId)
        r.copy(start = RouteStart(label, start.lat, start.lng), plan = r.plan?.copy(stale = true)).also { store[routeId] = it }
    }

    override suspend fun addDelivery(routeId: String, d: NewDelivery) = locked {
        val r = get(routeId)
        val list = (r.deliveries + delivery(routeId, d)).map { it.copy(sequence = null) }
        r.copy(deliveries = list, deliveriesTotal = list.size, plan = r.plan?.copy(stale = true)).also { store[routeId] = it }
    }

    override suspend fun updateDetails(routeId: String, d: DeliveryDto, phone: String?, notes: String?, size: PackageSize?, window: TimeWindow, load: StopLoad?) = locked {
        val r = get(routeId)
        r.copy(
            deliveries = r.deliveries.map {
                if (it.id != d.id) it else it.copy(
                    phone = phone, notes = notes, packageSize = size, timeWindowStart = window.start, timeWindowEnd = window.end,
                    parcels = if (load == null) it.parcels else load.parcels, skills = if (load == null) it.skills else load.skills,
                )
            },
            plan = if (d.window == window) r.plan else r.plan?.copy(stale = true),
        ).also { store[routeId] = it }
    }

    override suspend fun removeDelivery(routeId: String, deliveryId: String) = locked {
        val r = get(routeId)
        val list = r.deliveries.filter { it.id != deliveryId }
        r.copy(deliveries = list, deliveriesTotal = list.size).also { store[routeId] = it }
    }

    override suspend fun optimize(routeId: String, mode: OptimizationMode, position: LatLng?, first: String?, keepOrder: Boolean) = locked {
        var r = get(routeId)
        val open = r.deliveries.filter { it.status.isOpen && it.position != null }
        if (open.isEmpty()) throw ApiError("NO_DELIVERIES")
        val origin = position ?: LatLng(r.start.lat ?: startPoint.lat, r.start.lng ?: startPoint.lng)
        val pts = open.map { it.position!! }

        val baseline = length(origin, pts.indices.toList(), pts)
        val chosen = listOfNotNull(open.indexOfFirst { it.id == first }.takeIf { it >= 0 })
        val order = if (keepOrder) {
            chosen + (pts.indices - chosen.toSet()).sortedBy { open[it].sequence ?: Int.MAX_VALUE }
        } else {
            // The rest is planned from the stop the driver chose, when there is one. Urgent first, like the server.
            val from = chosen.firstOrNull()?.let { pts[it] } ?: origin
            val rest = (nearestNeighbour(from, pts) - chosen.toSet()).sortedBy { if (open[it].priority == Priority.URGENT) 0 else 1 }
            chosen + twoOpt(from, rest, pts)
        }
        val optimized = length(origin, order, pts)

        val doneCount = r.deliveries.count { !it.status.isOpen }
        val speed = 38_000.0 / 3600
        var clock = Instant.now()
        var prev = origin
        val updated = r.deliveries.toMutableList()
        order.forEachIndexed { rank, idx ->
            val dist = roadM(prev, pts[idx])
            val secs = dist / speed
            clock = clock.plusSeconds(secs.toLong())
            val opens = time(open[idx].timeWindowStart)
            val closes = time(open[idx].timeWindowEnd)
            if (opens != null && clock < opens && (closes == null || closes > Instant.now())) clock = opens
            val i = updated.indexOfFirst { it.id == open[idx].id }
            updated[i] = updated[i].copy(sequence = doneCount + rank + 1, legDistanceM = dist, legDurationS = secs, etaAt = clock.toString(), windowViolated = closes != null && clock > closes)
            clock = clock.plusSeconds(settings.serviceTimeS.toLong())
            prev = pts[idx]
        }
        val tot = PlanTotals(optimized, optimized / speed, optimized / speed + order.size * settings.serviceTimeS)
        val base = PlanTotals(baseline, baseline / speed, baseline / speed + order.size * settings.serviceTimeS)
        r = r.copy(
            deliveries = updated,
            plan = RoutePlanDto(null, tot, tot, RoutePlanDto.Comparison(base, tot), false),
            plannedDistanceM = optimized, plannedDurationS = tot.durationS, baselineDistanceM = baseline, optimizationMode = mode,
            status = if (r.status == RouteStatus.DRAFT) RouteStatus.PLANNED else r.status,
        )
        store[routeId] = r
        OptimizeResultDto(r, Savings(max(0.0, baseline - optimized), max(0.0, (baseline - optimized) / speed)))
    }

    override suspend fun start(routeId: String) = locked { get(routeId).copy(status = RouteStatus.IN_PROGRESS, startedAt = Instant.now().toString()).also { store[routeId] = it } }

    override suspend fun sendEvents(routeId: String, events: List<ClientEvent>) = locked {
        var r = get(routeId)
        var list = r.deliveries.toMutableList()
        for (e in events) {
            if (e.type == ClientEvent.Kind.DELIVERY_NEXT) {
                r = r.copy(deliveries = list).movedToFront(e.deliveryId ?: continue)
                list = r.deliveries.toMutableList()
                continue
            }
            val i = list.indexOfFirst { it.id == e.deliveryId }.takeIf { it >= 0 } ?: continue
            list[i] = when (e.type) {
                ClientEvent.Kind.DELIVERY_COMPLETED -> list[i].copy(status = DeliveryStatus.DELIVERED, deliveredAt = e.occurredAt)
                ClientEvent.Kind.DELIVERY_FAILED -> list[i].copy(status = DeliveryStatus.FAILED, failureReason = e.reason)
                ClientEvent.Kind.DELIVERY_SKIPPED -> list[i].copy(status = DeliveryStatus.SKIPPED)
                ClientEvent.Kind.DELIVERY_RESET -> list[i].copy(status = DeliveryStatus.PENDING)
                ClientEvent.Kind.DELIVERY_NEXT, ClientEvent.Kind.OFF_ROUTE_DETECTED -> list[i]
            }
        }
        r.copy(
            deliveries = list, deliveriesDone = list.count { it.status == DeliveryStatus.DELIVERED },
            deliveriesFailed = list.count { it.status == DeliveryStatus.FAILED },
        ).also { store[routeId] = it }
    }

    override suspend fun complete(routeId: String) = locked {
        val r = get(routeId)
        r.copy(
            status = RouteStatus.COMPLETED, completedAt = Instant.now().toString(),
            deliveries = r.deliveries.map { if (it.status.isOpen) it.copy(status = DeliveryStatus.SKIPPED) else it },
        ).also { store[routeId] = it }
    }

    override suspend fun recognize(text: String, confidence: Double?, allowAi: Boolean): RecognitionResult {
        val (fields, conf) = LabelParser.parse(text)
        val geo = fields.street?.let { runCatching { geocode(AddressFields(it, fields.number, fields.postalCode, fields.city)) }.getOrNull() }
        return RecognitionResult(fields, conf, usedAi = false, aiSuggested = conf < 0.6, geocode = geo)
    }

    @Suppress("DEPRECATION")
    private suspend fun lookup(query: String, max: Int = 5): List<PlaceSuggestion> = withContext(Dispatchers.IO) {
        val geocoder = Geocoder(context, Locale("es", "ES"))
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                suspendCoroutine { c ->
                    geocoder.getFromLocationName(query, max, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<android.location.Address>) = c.resume(addresses.toList())
                        // Without this an error would leave the search waiting forever.
                        override fun onError(errorMessage: String?) = c.resume(emptyList())
                    })
                }
            } else {
                geocoder.getFromLocationName(query, max).orEmpty()
            }
        }.getOrDefault(emptyList()).map { a ->
            val line = a.thoroughfare?.let { listOfNotNull(it, a.subThoroughfare).joinToString(", ") }
            val feature = a.featureName?.takeIf { it != a.subThoroughfare }
            PlaceSuggestion(
                name = feature ?: line ?: a.locality ?: query, detail = a.getAddressLine(0).orEmpty(), street = a.thoroughfare, number = a.subThoroughfare,
                postalCode = a.postalCode, city = a.locality, province = a.subAdminArea, country = a.countryCode ?: "ES", lat = a.latitude, lng = a.longitude,
            )
        }
    }

    /** The system geocoder answers with the town when it doesn't know the street: that is an approximation. */
    override suspend fun geocode(address: AddressFields): GeocodeResponse {
        val query = listOfNotNull(address.street, address.number, address.postalCode, address.city, "España").joinToString(" ")
        val wanted = words(address.street)
        val hits = lookup(query).filter { p -> p.street != null && (wanted.isEmpty() || words(p.street).containsAll(wanted)) }
            .map { p ->
                val issue = if (address.number == null || p.number == address.number) null else if (p.number == null) "number_missing" else "number_mismatch"
                p.candidate().copy(issues = listOfNotNull(issue))
            }
            .ifEmpty { listOfNotNull(sampleLookup(query)) }
        if (hits.isNotEmpty()) return GeocodeResponse(if (hits[0].isApproximate) "needs_review" else "ok", hits[0], hits)
        val town = listOfNotNull(address.postalCode, address.city).joinToString(" ")
        val near = if (town.isBlank()) emptyList() else (wanted.lastOrNull()?.let { lookup("$it, $town", 3) }.orEmpty() + lookup(town, 1))
        val sameTown = near.filter { p -> p.postalCode == address.postalCode || words(p.city.orEmpty()) == words(address.city.orEmpty()) }
        return GeocodeResponse("not_found", nearby = sameTown.map { it.candidate() }.distinctBy { it.formattedAddress }.take(3))
    }

    override suspend fun suggest(text: String, near: LatLng?): List<PlaceSuggestion> =
        lookup(text).ifEmpty {
            listOfNotNull(sampleLookup(text)).map {
                PlaceSuggestion("${it.street}, ${it.number}", "${it.postalCode} ${it.city}", it.street, it.number, it.postalCode, it.city, it.province, lat = it.lat, lng = it.lng)
            }
        }.distinctBy { it.name to it.detail }

    private fun words(s: String): List<String> =
        java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .split(Regex("[^a-z0-9]+")).filter { it.length >= 3 && it !in STREET_WORDS }

    /** Emulators often have no geocoder: the demo still finds the sample streets. */
    private fun sampleLookup(query: String): GeocodeCandidate? {
        val q = query.lowercase()
        val hit = SAMPLE.firstOrNull { q.contains(it.street.lowercase()) } ?: return null
        val number = Regex("""\b(\d{1,4})\b""").find(query.substringAfter(hit.street, query))?.value ?: hit.number
        return GeocodeCandidate(
            formattedAddress = "${hit.street}, $number, ${hit.cp} ${hit.city}", street = hit.street, number = number,
            postalCode = hit.cp, city = hit.city, province = "Málaga", lat = hit.lat, lng = hit.lng, score = 0.8,
        )
    }

    /** The one thing the demo can't make up: the same public OpenStreetMap router the server uses. Nothing identifies the driver. */
    override suspend fun directions(from: LatLng, to: LatLng, routeId: String?): DirectionsDto = withContext(Dispatchers.IO) {
        val router = if (locked { routeId?.let { store[it] }?.vehicle?.type } == VehicleType.BICYCLE) "https://routing.openstreetmap.de/routed-bike" else "https://router.project-osrm.org"
        val url = "$router/route/v1/driving/${from.lng},${from.lat};${to.lng},${to.lat}?overview=full&geometries=polyline&steps=true"
        val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        conn.setRequestProperty("User-Agent", "Rutea-Android/${BuildConfig.VERSION_NAME}")  // the router refuses apps that don't say who they are
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000
        val r = try { json.decodeFromString<Osrm>(conn.inputStream.bufferedReader().use { it.readText() }).routes.first() } finally { conn.disconnect() }
        DirectionsDto(r.distance, r.duration, r.geometry, r.legs.flatMap { it.steps }.map { s ->
            DirectionsDto.Step(s.maneuver.type, s.maneuver.modifier, s.name.ifEmpty { s.ref }, s.maneuver.exit, s.distance, s.maneuver.location[1], s.maneuver.location[0])
        })
    }

    @Serializable private class Osrm(val routes: List<Route>) {
        @Serializable class Route(val distance: Double, val duration: Double, val geometry: String, val legs: List<Leg>)
        @Serializable class Leg(val steps: List<Step>)
        @Serializable class Step(val name: String = "", val ref: String? = null, val distance: Double, val maneuver: Maneuver)
        @Serializable class Maneuver(val type: String, val modifier: String? = null, val exit: Int? = null, val location: List<Double>)
    }

    override suspend fun stats() = locked {
        val all = store.values.flatMap { it.deliveries }
        val done = all.count { it.status == DeliveryStatus.DELIVERED }
        val failed = all.count { it.status == DeliveryStatus.FAILED }
        val saved = store.values.sumOf { max(0.0, (it.baselineDistanceM ?: 0.0) - (it.plannedDistanceM ?: 0.0)) } / 1000
        StatsDto(
            routes = store.size, deliveriesDone = done, deliveriesFailed = failed, deliveriesSkipped = all.count { it.status == DeliveryStatus.SKIPPED },
            successRate = if (done + failed > 0) done.toDouble() / (done + failed) else null,
            distanceKm = store.values.sumOf { it.plannedDistanceM ?: 0.0 } / 1000, timeOnRouteS = 0.0,
            savedDistanceKm = saved, savedDurationS = saved / 38 * 3600, savedFuelL = saved * 0.065,
        )
    }

    /** The truck's directions only exist on the server. */
    override suspend fun config() = PublicConfigDto(if (withTruck) VehicleType.entries.map { it.name.lowercase() } else null, fleet.enabled)
    override suspend fun vehicle(): VehicleDto? = locked { fleet.vehicle }
    override suspend fun saveVehicle(v: VehicleDto) = locked { fleet.vehicle = v; v }
    override suspend fun updateVehicle(routeId: String) = locked {
        val r = get(routeId)
        val v = RouteVehicle(fleet.vehicle.type, fleet.vehicle.truck)
        r.copy(vehicle = v, plan = if ((r.vehicle ?: RouteVehicle()) == v) r.plan else r.plan?.copy(stale = true)).also { store[routeId] = it }
    }
    override suspend fun places() = locked { myPlaces.toList() }
    override suspend fun savePlace(p: SavedPlaceDto) = locked {
        val saved = if (p.id.isEmpty()) p.copy(id = UUID.randomUUID().toString()) else p
        myPlaces.removeAll { it.id == saved.id }
        myPlaces += saved
        saved
    }
    override suspend fun deletePlace(id: String) = locked { myPlaces.removeAll { it.id == id }; Unit }

    override suspend fun deleteAccount() = locked { store.clear() }
    override suspend fun syncPurchase(productId: String, purchaseToken: String) {}

    private class Sample(
        val name: String, val street: String, val number: String, val complement: String?, val cp: String, val city: String,
        val lat: Double, val lng: Double, val priority: Priority = Priority.NORMAL,
    )

    companion object {
        /** QA: --ez demoTruck true. */
        var withTruck = false
        /** QA: --ez demoNoPlan true, the company without Rutea Empresas. */
        var noPlan = false
        /** QA: --es demoFleet manager|driver|new. */
        var fleetRole: String? = null

        /** "14:30" of today. */
        fun time(hhmm: String?): Instant? =
            hhmm?.let { java.time.LocalDate.now().atTime(java.time.LocalTime.parse(it)).atZone(java.time.ZoneId.systemDefault()).toInstant() }

        private val STREET_WORDS = setOf("calle", "avenida", "avda", "paseo", "plaza", "camino", "carretera", "urbanizacion", "lugar", "del", "las", "los")
        private val SAMPLE = listOf(
            Sample("Juan García", "Calle San Miguel", "15", "2ºB", "29620", "Torremolinos", 36.6237, -4.5003),
            Sample("María López", "Avenida de Andalucía", "12", null, "29007", "Málaga", 36.7177, -4.4296),
            Sample("Pedro Fernández", "Calle Carretería", "50", null, "29008", "Málaga", 36.7230, -4.4232),
            Sample("Ana Silva", "Avenida Antonio Machado", "30", "Local 2", "29630", "Benalmádena", 36.5960, -4.5170),
            Sample("Lucía Romero", "Calle Real", "40", null, "29130", "Alhaurín de la Torre", 36.6630, -4.5610, Priority.URGENT),
            Sample("Carlos Ruiz", "Paseo Marítimo Rey de España", "1", null, "29640", "Fuengirola", 36.5420, -4.6200),
            Sample("Elena Torres", "Avenida Palma de Mallorca", "20", "1ºA", "29620", "Torremolinos", 36.6205, -4.4990),
            Sample("Javier Moreno", "Calle Cauce", "10", null, "29620", "Torremolinos", 36.6290, -4.4990),
            Sample("Sofía Navarro", "Avenida Jesús Santos Rein", "2", null, "29640", "Fuengirola", 36.5400, -4.6230, Priority.HIGH),
            Sample("Diego Castillo", "Calle Hilera", "8", null, "29007", "Málaga", 36.7125, -4.4330),
            Sample("Marta Gil", "Avenida Gamonal", "5", null, "29631", "Benalmádena", 36.5990, -4.5270),
            Sample("Pablo Ortega", "Calle Mauricio Moro Pareto", "2", null, "29006", "Málaga", 36.7140, -4.4380),
        )

        fun haversine(a: LatLng, b: LatLng): Double {
            val r = 6_371_000.0
            val dLat = Math.toRadians(b.lat - a.lat)
            val dLng = Math.toRadians(b.lng - a.lng)
            val h = sin(dLat / 2) * sin(dLat / 2) + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLng / 2) * sin(dLng / 2)
            return 2 * r * asin(min(1.0, sqrt(h)))
        }

        fun roadM(a: LatLng, b: LatLng) = haversine(a, b) * 1.3

        fun length(origin: LatLng, order: List<Int>, pts: List<LatLng>): Double {
            var prev = origin
            var total = 0.0
            for (i in order) { total += roadM(prev, pts[i]); prev = pts[i] }
            return total
        }

        fun nearestNeighbour(origin: LatLng, pts: List<LatLng>): List<Int> {
            val left = pts.indices.toMutableSet()
            val order = mutableListOf<Int>()
            var cur = origin
            while (left.isNotEmpty()) {
                val next = left.minBy { roadM(cur, pts[it]) }
                order += next; left -= next; cur = pts[next]
            }
            return order
        }

        fun twoOpt(origin: LatLng, order: List<Int>, pts: List<LatLng>): List<Int> {
            var best = order
            var improved = true
            while (improved) {
                improved = false
                for (i in 0 until max(0, best.size - 1)) {
                    for (j in i + 1 until best.size) {
                        val cand = best.toMutableList().apply { subList(i, j + 1).reverse() }
                        if (length(origin, cand, pts) + 1 < length(origin, best, pts)) { best = cand; improved = true }
                    }
                }
            }
            return best
        }

        fun delivery(routeId: String, d: NewDelivery) = DeliveryDto(
            id = UUID.randomUUID().toString(), routeId = routeId, recipientName = d.recipientName, phone = d.phone, street = d.street,
            number = d.number, complement = d.complement, postalCode = d.postalCode, city = d.city, province = d.province,
            country = d.country, formattedAddress = d.formattedAddress, lat = d.lat, lng = d.lng, notes = d.notes,
            priority = d.priority, packageSize = d.packageSize, timeWindowStart = d.timeWindowStart, timeWindowEnd = d.timeWindowEnd,
            parcels = d.parcels, skills = d.skills,
        )

        fun sampleRoute(start: LatLng): RouteDto {
            val id = "demo-route"
            val deliveries = SAMPLE.map { s ->
                delivery(
                    id, NewDelivery(
                        recipientName = s.name, street = s.street, number = s.number, complement = s.complement, postalCode = s.cp,
                        city = s.city, formattedAddress = "${s.street}, ${s.number}, ${s.cp} ${s.city}", lat = s.lat, lng = s.lng, priority = s.priority,
                    ),
                )
            }
            return RouteDto(
                id = id, name = "Costa del Sol", status = RouteStatus.DRAFT, optimizationMode = OptimizationMode.BALANCED,
                start = RouteStart("Plaza Costa del Sol, Torremolinos", start.lat, start.lng),
                deliveriesTotal = deliveries.size, createdAt = Instant.now().toString(), deliveries = deliveries,
            )
        }
    }
}
