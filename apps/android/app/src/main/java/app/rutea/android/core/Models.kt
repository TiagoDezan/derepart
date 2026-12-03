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
) {
    val position: LatLng? get() = if (lat != null && lng != null) LatLng(lat, lng) else null

    /** "Calle Real, 40, 2ºB" */
    val line1: String
        get() = if (street == null) formattedAddress else listOf(street, number, complement).filter { !it.isNullOrEmpty() }.joinToString(", ")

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

@Serializable data class RouteStart(val label: String? = null, val lat: Double? = null, val lng: Double? = null)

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
    val completedAt: String? = null,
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
    val createdAt: String,
    val plan: RoutePlanDto? = null,
    val deliveries: List<DeliveryDto> = emptyList(),
) {
    val ordered: List<DeliveryDto> get() = deliveries.sortedWith(compareBy({ it.sequence ?: Int.MAX_VALUE }, { it.id }))
    val current: DeliveryDto?
        get() = ordered.firstOrNull { it.status == DeliveryStatus.EN_ROUTE } ?: ordered.firstOrNull { it.status == DeliveryStatus.PENDING }
    val openCount: Int get() = deliveries.count { it.status.isOpen }
    val isOptimized: Boolean get() = deliveries.any { it.sequence != null }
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
    val corrections: List<AddressCorrection> = emptyList(),
)

@Serializable
data class GeocodeResponse(
    val status: String,
    val best: GeocodeCandidate? = null,
    val candidates: List<GeocodeCandidate> = emptyList(),
    val messages: List<String> = emptyList(),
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
    val timeWindowStart: String? = null,
    val timeWindowEnd: String? = null,
    val source: String = "manual",
    val confidence: Double? = null,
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
        @SerialName("off_route_detected") OFF_ROUTE_DETECTED,
    }
}

/** What each plan allows. The API enforces the same limits; the app checks first so the paywall shows in time. */
object PlanLimits {
    const val FREE_STOPS = 10
    val freeModes = setOf(OptimizationMode.BALANCED)
}

enum class PaywallReason { STOPS, MODE, AI, RECALC, HISTORY, SETTINGS }
