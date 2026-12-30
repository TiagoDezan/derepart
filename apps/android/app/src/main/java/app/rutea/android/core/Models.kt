package app.rutea.android.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.UUID

// Mirrors packages/shared/src/dto.ts and domain.ts (same as the iOS Models.swift).
// Serial names are persisted by the API: keep them stable.

@Serializable
enum class OptimizationMode(val label: String, val detail: String) {
    @SerialName("fastest") FASTEST("Rápida", "Menos tiempo total"),
    @SerialName("economic") ECONOMIC("Económica", "Menos km y combustible"),
    @SerialName("balanced") BALANCED("Equilibrada", "Evita rutas complicadas que ahorran solo un minuto"),
}

@Serializable
enum class RouteStatus(val label: String) {
    @SerialName("draft") DRAFT("Borrador"),
    @SerialName("planned") PLANNED("Planificada"),
    @SerialName("in_progress") IN_PROGRESS("En curso"),
    @SerialName("completed") COMPLETED("Terminada"),
    @SerialName("cancelled") CANCELLED("Cancelada"),
}

@Serializable
enum class DeliveryStatus(val label: String) {
    @SerialName("pending") PENDING("Pendiente"),
    @SerialName("en_route") EN_ROUTE("En camino"),
    @SerialName("delivered") DELIVERED("Entregado"),
    @SerialName("failed") FAILED("No entregado"),
    @SerialName("skipped") SKIPPED("Saltado");

    val isOpen get() = this == PENDING || this == EN_ROUTE
}

@Serializable
enum class Priority(val label: String) {
    @SerialName("normal") NORMAL("Normal"),
    @SerialName("high") HIGH("Alta"),
    @SerialName("urgent") URGENT("Urgente"),
}

@Serializable
enum class PackageSize(val label: String) {
    @SerialName("letter") LETTER("Carta"),
    @SerialName("small") SMALL("Pequeño"),
    @SerialName("medium") MEDIUM("Mediano"),
    @SerialName("large") LARGE("Grande"),
    @SerialName("xl") XL("Extra grande"),
}

@Serializable
enum class FailureReason(val label: String) {
    @SerialName("absent") ABSENT("Cliente ausente"),
    @SerialName("wrong_address") WRONG_ADDRESS("Dirección incorrecta"),
    @SerialName("refused") REFUSED("Rechazado"),
    @SerialName("closed") CLOSED("Establecimiento cerrado"),
    @SerialName("other") OTHER("Otro motivo"),
}

@Serializable
enum class NavApp(val label: String) {
    @SerialName("google") GOOGLE("Google Maps"),
    @SerialName("waze") WAZE("Waze"),
    @SerialName("apple") APPLE("Apple Maps"),
    @SerialName("geo") GEO("App de mapas del móvil"),
    /** Only on this phone: the server doesn't know it. */
    @SerialName("rutea") RUTEA("Rutea"),
}

@Serializable data class LatLng(val lat: Double, val lng: Double)

@Serializable data class UserDto(val id: String, val name: String, val email: String, val orgId: String)

@Serializable
data class SettingsDto(
    val defaultMode: OptimizationMode,
    val navApp: NavApp,
    val serviceTimeS: Int,
    val allowAiImages: Boolean,
    val retentionDays: Int,
)

@Serializable data class MeDto(val user: UserDto, val settings: SettingsDto, val token: String? = null)

@Serializable
data class DeliveryDto(
    val id: String,
    val routeId: String,
    val recipientName: String? = null,
    val phone: String? = null,
    val street: String? = null,
    val number: String? = null,
    val complement: String? = null,
    val postalCode: String? = null,
    val city: String? = null,
    val province: String? = null,
    val country: String = "ES",
    val formattedAddress: String,
    val lat: Double? = null,
    val lng: Double? = null,
    val notes: String? = null,
    val priority: Priority = Priority.NORMAL,
    val packageSize: PackageSize? = null,
    val timeWindowStart: String? = null,
    val timeWindowEnd: String? = null,
    val status: DeliveryStatus = DeliveryStatus.PENDING,
    val failureReason: FailureReason? = null,
    val sequence: Int? = null,
    val legDistanceM: Double? = null,
    val legDurationS: Double? = null,
    val etaAt: String? = null,
    val windowViolated: Boolean = false,
    val deliveredAt: String? = null,
    /** Only on the routes of a company. */
    val parcels: Int? = null,
    val skills: List<String>? = null,
    val door: DoorDto? = null,
    val proof: SharedProofDto? = null,
) {
    val position: LatLng? get() = if (lat != null && lng != null) LatLng(lat, lng) else null

    /** "Calle Real, 40, 2ºB" */
    val line1: String
        get() = if (street == null) formattedAddress else listOf(street, number, complement).filter { !it.isNullOrEmpty() }.joinToString(", ")

    /** "Calle Real, 40": without the flat, for widgets, the voice and the recipient. */
    val streetLine: String
        get() = if (street == null) formattedAddress else listOf(street, number).filter { !it.isNullOrEmpty() }.joinToString(", ")

    /** "29130 Alhaurín de la Torre" */
    val line2: String get() = listOf(postalCode, city).filter { !it.isNullOrEmpty() }.joinToString(" ")
}

@Serializable data class PlanTotals(val distanceM: Double, val drivingS: Double, val durationS: Double)

@Serializable
data class RoutePlanDto(
    val geometry: String? = null,
    val totals: PlanTotals,
    val remaining: PlanTotals,
    val comparison: Comparison? = null,
    val stale: Boolean = false,
) {
    @Serializable data class Comparison(val baseline: PlanTotals, val optimized: PlanTotals)
}

@Serializable data class RouteStart(val label: String? = null, val lat: Double? = null, val lng: Double? = null) {
    val position: LatLng? get() = if (lat != null && lng != null) LatLng(lat, lng) else null
}

@Serializable
data class RouteSummaryDto(
    val id: String,
    val name: String,
    val status: RouteStatus,
    val optimizationMode: OptimizationMode,
    val deliveriesTotal: Int,
    val deliveriesDone: Int,
    val deliveriesFailed: Int,
    val plannedDistanceM: Double? = null,
    val plannedDurationS: Double? = null,
    val baselineDistanceM: Double? = null,
    val createdAt: String,
    val startedAt: String? = null,
    val completedAt: String? = null,
    val company: NamedRef? = null,
    val driver: NamedRef? = null,
    /** "2026-12-30" and "08:30": when a company route is done. */
    val scheduledOn: String? = null,
    val departTime: String? = null,
)

@Serializable
data class RouteDto(
    val id: String,
    val name: String,
    val status: RouteStatus,
    val optimizationMode: OptimizationMode,
    val returnToStart: Boolean = false,
    val start: RouteStart = RouteStart(),
    val deliveriesTotal: Int = 0,
    val deliveriesDone: Int = 0,
    val deliveriesFailed: Int = 0,
    val plannedDistanceM: Double? = null,
    val plannedDurationS: Double? = null,
    val baselineDistanceM: Double? = null,
    val baselineDurationS: Double? = null,
    val actualDistanceM: Double? = null,
    val createdAt: String,
    val startedAt: String? = null,
    val completedAt: String? = null,
    val vehicle: RouteVehicle? = null,
    val plan: RoutePlanDto? = null,
    val deliveries: List<DeliveryDto> = emptyList(),
    /** Whose route it is, when it isn't the driver's own, and who does it. */
    val company: NamedRef? = null,
    val driver: NamedRef? = null,
    val scheduledOn: String? = null,
    val departTime: String? = null,
) {
    /** Planned order; stops without a place yet go last, in the order they were added (the sort is stable). */
    val ordered: List<DeliveryDto> get() = deliveries.sortedBy { it.sequence ?: Int.MAX_VALUE }
    val current: DeliveryDto?
        get() = ordered.firstOrNull { it.status == DeliveryStatus.EN_ROUTE } ?: ordered.firstOrNull { it.status == DeliveryStatus.PENDING }
    val openCount: Int get() = deliveries.count { it.status.isOpen }
    val isOptimized: Boolean get() = deliveries.any { it.sequence != null }

    /**
     * The driver goes to this stop now: it takes the first open place and the others move back one, in the
     * same order (same rule as the server). Distances and times no longer hold until the route is measured again.
     */
    fun movedToFront(id: String): RouteDto {
        val open = ordered.filter { it.status.isOpen }
        val chosen = open.firstOrNull { it.id == id } ?: return this
        if (chosen.id == current?.id) return this
        val places = open.mapNotNull { it.sequence }.toMutableList()
        var last = deliveries.maxOfOrNull { it.sequence ?: 0 } ?: 0
        while (places.size < open.size) places += ++last
        val place = (listOf(chosen) + open.filter { it.id != id }).mapIndexed { i, d -> d.id to places[i] }.toMap()
        return copy(
            plan = plan?.copy(stale = true),
            deliveries = deliveries.map { d ->
                val sequence = place[d.id] ?: return@map d
                d.copy(
                    sequence = sequence, legDistanceM = null, legDurationS = null, etaAt = null, windowViolated = false,
                    status = if (d.id == id && status == RouteStatus.IN_PROGRESS) DeliveryStatus.EN_ROUTE else DeliveryStatus.PENDING,
                )
            },
        )
    }
}

@Serializable data class OptimizeResultDto(val route: RouteDto, val savings: Savings? = null)
@Serializable data class Savings(val distanceM: Double, val durationS: Double)

@Serializable
data class StatsDto(
    val routes: Int,
    val deliveriesDone: Int,
    val deliveriesFailed: Int,
    val deliveriesSkipped: Int,
    val successRate: Double? = null,
    val distanceKm: Double,
    val timeOnRouteS: Double,
    val kmPerDelivery: Double? = null,
    val savedDistanceKm: Double,
    val savedDurationS: Double,
    val savedFuelL: Double? = null,
)

@Serializable
data class ParsedLabel(
    val recipientName: String? = null,
    val phone: String? = null,
    val street: String? = null,
    val number: String? = null,
    val complement: String? = null,
    val postalCode: String? = null,
    val city: String? = null,
    val province: String? = null,
    val country: String = "ES",
    val notes: String? = null,
)

@Serializable data class AddressCorrection(val field: String, val from: String? = null, val to: String? = null)

@Serializable
data class GeocodeCandidate(
    val formattedAddress: String,
    val street: String? = null,
    val number: String? = null,
    val postalCode: String? = null,
    val city: String? = null,
    val province: String? = null,
    val country: String = "ES",
    val lat: Double,
    val lng: Double,
    val score: Double,
    val issues: List<String> = emptyList(),
    val corrections: List<AddressCorrection> = emptyList(),
) {
    /** The map point is not the door on the label: another number, only the street, or another place. */
    val isApproximate: Boolean
        get() = issues.any { it in setOf("number_mismatch", "number_missing", "low_precision", "street_mismatch", "city_mismatch", "province_mismatch") }
}

/** An address typed by the driver. */
@Serializable
data class AddressFields(val street: String, val number: String? = null, val postalCode: String? = null, val city: String? = null)

/** Search as you type: a shop, a public building or an address. */
@Serializable
data class PlaceSuggestion(
    val name: String,
    val detail: String = "",
    val street: String? = null,
    val number: String? = null,
    val postalCode: String? = null,
    val city: String? = null,
    val province: String? = null,
    val country: String = "ES",
    val lat: Double,
    val lng: Double,
) {
    val address: String? get() = street?.let { listOfNotNull(it, number).joinToString(", ") }
    val isBusiness: Boolean get() = street != null && name != address

    /** The place as an address that was found. Without a street (rural places) its name stands in. */
    fun candidate() = GeocodeCandidate(
        formattedAddress = listOf(address ?: name, listOfNotNull(postalCode, city).joinToString(" ")).filter { it.isNotBlank() }.joinToString(", "),
        street = street ?: name, number = number, postalCode = postalCode, city = city, province = province, country = country,
        lat = lat, lng = lng, score = 0.95,
    )
}

@Serializable
data class GeocodeResponse(
    val status: String,
    val best: GeocodeCandidate? = null,
    val candidates: List<GeocodeCandidate> = emptyList(),
    val messages: List<String> = emptyList(),
    /** When the address was not found: places close to it. Approximations, never the address itself. */
    val nearby: List<GeocodeCandidate> = emptyList(),
)

@Serializable
data class RecognitionResult(
    val fields: ParsedLabel,
    val confidence: Double,
    val usedAi: Boolean,
    val aiSuggested: Boolean,
    /** AI would have helped but is not available right now. */
    val aiUnavailable: Boolean? = null,
    val geocode: GeocodeResponse? = null,
    val warnings: List<String> = emptyList(),
)

/** Body of POST /api/routes/:id/deliveries. */
@Serializable
data class NewDelivery(
    val recipientName: String? = null,
    val phone: String? = null,
    val street: String,
    val number: String? = null,
    val complement: String? = null,
    val postalCode: String? = null,
    val city: String? = null,
    val province: String? = null,
    val country: String = "ES",
    val formattedAddress: String,
    val lat: Double,
    val lng: Double,
    val notes: String? = null,
    val priority: Priority = Priority.NORMAL,
    val packageSize: PackageSize? = null,
    val timeWindowStart: String? = null,
    val timeWindowEnd: String? = null,
    val source: String = "manual",
    val confidence: Double? = null,
    /** Only for the routes of a company. */
    val parcels: Int? = null,
    val skills: List<String>? = null,
)

/** Client events, also queued offline (mirrors clientEventSchema). */
@Serializable
data class ClientEvent(
    val id: String = UUID.randomUUID().toString(),
    val type: Kind,
    val deliveryId: String? = null,
    val occurredAt: String = Instant.now().toString(),
    val reason: FailureReason? = null,
    val note: String? = null,
) {
    @Serializable
    enum class Kind {
        @SerialName("delivery_completed") DELIVERY_COMPLETED,
        @SerialName("delivery_failed") DELIVERY_FAILED,
        @SerialName("delivery_skipped") DELIVERY_SKIPPED,
        @SerialName("delivery_reset") DELIVERY_RESET,
        /** The driver goes to this stop now, whatever the plan says. */
        @SerialName("delivery_next") DELIVERY_NEXT,
        @SerialName("off_route_detected") OFF_ROUTE_DETECTED,
    }
}

/** What each plan allows. The API enforces the same limits; the app checks first so the paywall shows in time. */
object PlanLimits {
    const val FREE_STOPS = 10
    val freeModes = setOf(OptimizationMode.BALANCED)
}

enum class PaywallReason { STOPS, MODE, AI, RECALC, HISTORY, PROOF, EXPORT, SETTINGS }

/**
 * Spanish notes for the confirmation sheet, built from the structured result (the API's own
 * messages are in Portuguese, for the web app). Same rules as AddressNotes.swift.
 */
fun RecognitionResult.notes(skipNotFound: Boolean = false): List<String> {
    val out = mutableListOf<String>()
    out += warnings.filter { it.startsWith("Sin conexión") }
    val q = fields
    val g = geocode
    if (out.isEmpty() && g == null && q.street != null && !skipNotFound) out += "No hemos podido localizar la dirección ahora. Puedes confirmarla en el mapa."
    if (confidence < 0.75 && out.isEmpty()) out += "Revisa esta dirección: puede que algún dato no se haya leído bien."
    if (g != null) {
        val c = g.best
        when (g.status) {
            "not_found" -> if (!skipNotFound) out += "No hemos encontrado esta dirección. Revisa el número y el código postal."
            "ambiguous" -> out += "Hay más de una dirección posible. Revisa que sea la correcta."
        }
        c?.issues?.forEach { i ->
            when (i) {
                "number_mismatch" -> out += "No hemos encontrado el número ${q.number}; el punto más cercano es el nº ${c.number}. Revísalo en el mapa."
                "number_missing" -> out += "No hemos encontrado el número ${q.number}; el punto marca la calle."
                "postal_code_mismatch" -> out += "El código postal de la etiqueta (${q.postalCode}) no coincide con el encontrado (${c.postalCode})."
                "postal_code_invalid" -> out += "El código postal parece incorrecto (en España tiene 5 cifras, p. ej. 29620)."
                "province_mismatch" -> out += "La dirección encontrada está en otra provincia. Revisa el código postal y la localidad."
                "city_mismatch" -> out += "La localidad «${q.city}» no coincide con «${c.city}»."
                "street_mismatch" -> out += "El nombre de la calle encontrada es bastante distinto del de la etiqueta."
                "low_precision" -> out += "Ubicación aproximada: confirma el punto en el mapa."
            }
        }
        if (g.status == "ok" && c != null && c.corrections.any { it.field != "number" }) out += "Hemos corregido algunos datos de la dirección. Revísala antes de confirmar."
    }
    return out.distinct()
}
