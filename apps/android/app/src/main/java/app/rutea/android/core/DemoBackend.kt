package app.rutea.android.core

import android.content.Context
import android.location.Geocoder
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
class DemoBackend(private val context: Context) : Backend {
    private val lock = Mutex()
    private val store = mutableMapOf<String, RouteDto>()
    private val settings = SettingsDto(OptimizationMode.BALANCED, NavApp.GOOGLE, 120, false, 90)
    private val startPoint = LatLng(36.62226, -4.49986)

    init {
        sampleRoute(startPoint).let { store[it.id] = it }
    }

    private suspend fun <T> locked(block: () -> T): T = lock.withLock { block() }
    private fun get(id: String) = store[id] ?: throw ApiError("NOT_FOUND")

    override suspend fun me() = MeDto(UserDto("demo", "Repartidor", "demo@rutea.app", "demo"), settings)

    override suspend fun activeRoute() = locked {
        store.values.filter { it.status != RouteStatus.COMPLETED && it.status != RouteStatus.CANCELLED }.maxByOrNull { it.createdAt }
    }

    override suspend fun routes() = locked {
        store.values.sortedByDescending { it.createdAt }.map { r ->
            RouteSummaryDto(
                r.id, r.name, r.status, r.optimizationMode, r.deliveries.size,
                r.deliveries.count { it.status == DeliveryStatus.DELIVERED }, r.deliveries.count { it.status == DeliveryStatus.FAILED },
                r.plannedDistanceM, r.plannedDurationS, r.baselineDistanceM, r.createdAt,
            )
        }
    }

    override suspend fun route(id: String) = locked { get(id) }

    override suspend fun createRoute(name: String?, start: LatLng, label: String) = locked {
        val r = RouteDto(
            id = UUID.randomUUID().toString(), name = name ?: "Ruta de hoy", status = RouteStatus.DRAFT,
            optimizationMode = settings.defaultMode, start = RouteStart(label, start.lat, start.lng), createdAt = Instant.now().toString(),
        )
        store[r.id] = r
        r
    }

    override suspend fun deleteRoute(id: String) = locked { store.remove(id); Unit }

    override suspend fun addDelivery(routeId: String, d: NewDelivery) = locked {
        val r = get(routeId)
        val list = (r.deliveries + delivery(routeId, d)).map { it.copy(sequence = null) }
        r.copy(deliveries = list, deliveriesTotal = list.size, plan = r.plan?.copy(stale = true)).also { store[routeId] = it }
    }

    override suspend fun removeDelivery(routeId: String, deliveryId: String) = locked {
        val r = get(routeId)
        val list = r.deliveries.filter { it.id != deliveryId }
        r.copy(deliveries = list, deliveriesTotal = list.size).also { store[routeId] = it }
    }

    override suspend fun optimize(routeId: String, mode: OptimizationMode, position: LatLng?) = locked {
        var r = get(routeId)
        val open = r.deliveries.filter { it.status.isOpen && it.position != null }
        if (open.isEmpty()) throw ApiError("NO_DELIVERIES")
        val origin = position ?: LatLng(r.start.lat ?: startPoint.lat, r.start.lng ?: startPoint.lng)
        val pts = open.map { it.position!! }

        val baseline = length(origin, pts.indices.toList(), pts)
        var order = nearestNeighbour(origin, pts)
        // Urgent first, like the server solver's priority handling.
        order = order.sortedBy { if (open[it].priority == Priority.URGENT) 0 else 1 }
        order = twoOpt(origin, order, pts)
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
            val i = updated.indexOfFirst { it.id == open[idx].id }
            updated[i] = updated[i].copy(sequence = doneCount + rank + 1, legDistanceM = dist, legDurationS = secs, etaAt = clock.toString())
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

    override suspend fun start(routeId: String) = locked { get(routeId).copy(status = RouteStatus.IN_PROGRESS).also { store[routeId] = it } }

    override suspend fun sendEvents(routeId: String, events: List<ClientEvent>) = locked {
        val r = get(routeId)
        val list = r.deliveries.toMutableList()
        for (e in events) {
            val i = list.indexOfFirst { it.id == e.deliveryId }.takeIf { it >= 0 } ?: continue
            list[i] = when (e.type) {
                ClientEvent.Kind.DELIVERY_COMPLETED -> list[i].copy(status = DeliveryStatus.DELIVERED, deliveredAt = e.occurredAt)
                ClientEvent.Kind.DELIVERY_FAILED -> list[i].copy(status = DeliveryStatus.FAILED, failureReason = e.reason)
                ClientEvent.Kind.DELIVERY_SKIPPED -> list[i].copy(status = DeliveryStatus.SKIPPED)
                ClientEvent.Kind.DELIVERY_RESET -> list[i].copy(status = DeliveryStatus.PENDING)
                ClientEvent.Kind.OFF_ROUTE_DETECTED -> list[i]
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
            status = RouteStatus.COMPLETED,
            deliveries = r.deliveries.map { if (it.status.isOpen) it.copy(status = DeliveryStatus.SKIPPED) else it },
        ).also { store[routeId] = it }
    }

    override suspend fun recognize(text: String, confidence: Double?, allowAi: Boolean): RecognitionResult {
        val (fields, conf) = LabelParser.parse(text)
        val query = listOfNotNull(fields.street, fields.number, fields.postalCode, fields.city, "España").joinToString(" ")
        val geo = runCatching { geocode(query) }.getOrNull()
        return RecognitionResult(fields, conf, usedAi = false, aiSuggested = conf < 0.6, geocode = geo)
    }

    @Suppress("DEPRECATION")
    override suspend fun geocode(query: String): GeocodeResponse = withContext(Dispatchers.IO) {
        val geocoder = Geocoder(context, Locale("es", "ES"))
        val found = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                suspendCoroutine { c -> geocoder.getFromLocationName(query, 3) { c.resume(it) } }
            } else {
                geocoder.getFromLocationName(query, 3).orEmpty()
            }
        }.getOrDefault(emptyList())
        val cands = found.map { a ->
            val street = a.thoroughfare
            val formatted = listOfNotNull(
                street?.let { listOfNotNull(it, a.subThoroughfare).joinToString(", ") },
                listOfNotNull(a.postalCode, a.locality).joinToString(" ").ifBlank { null },
            ).joinToString(", ")
            GeocodeCandidate(
                formattedAddress = formatted.ifBlank { query }, street = street, number = a.subThoroughfare, postalCode = a.postalCode,
                city = a.locality, province = a.subAdminArea, country = a.countryCode ?: "ES", lat = a.latitude, lng = a.longitude,
                score = if (a.subThoroughfare != null) 0.9 else 0.6,
            )
        }.ifEmpty { listOfNotNull(sampleLookup(query)) }
        GeocodeResponse(if (cands.isEmpty()) "not_found" else "ok", cands.firstOrNull(), cands)
    }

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

    override suspend fun deleteAccount() = locked { store.clear() }
    override suspend fun syncPurchase(productId: String, purchaseToken: String) {}

    private class Sample(
        val name: String, val street: String, val number: String, val complement: String?, val cp: String, val city: String,
        val lat: Double, val lng: Double, val priority: Priority = Priority.NORMAL,
    )

    companion object {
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
            priority = d.priority, timeWindowStart = d.timeWindowStart, timeWindowEnd = d.timeWindowEnd,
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
