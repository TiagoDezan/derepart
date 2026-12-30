package app.rutea.android.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

// Companies: one person plans the routes of several drivers. Mirrors packages/shared/src/dto.ts and iOS Fleet.swift.

/** Someone or something with a name, as it comes inside a route. */
@Serializable data class NamedRef(val id: String, val name: String)

@Serializable
enum class CompanyRole(val label: String) {
    @SerialName("owner") OWNER("Dueño"),
    @SerialName("admin") ADMIN("Gestor"),
    @SerialName("dispatcher") DISPATCHER("Gestor"),
    @SerialName("driver") DRIVER("Repartidor");

    val isManager: Boolean get() = this != DRIVER
}

/** Rutea Empresas, paid by the owner of the company. */
@Serializable
data class CompanyPlan(
    val active: Boolean = false,
    /** Drivers it covers and how many there are; managers don't count. */
    val maxDrivers: Int = 0,
    val drivers: Int = 0,
    val until: String? = null,
    /** Where it was bought: "apple" or "google". */
    val store: String? = null,
) {
    val isFull: Boolean get() = active && drivers >= maxDrivers
    /** After going to a smaller plan. Nothing is lost, but no route can be planned. */
    val isOver: Boolean get() = active && drivers > maxDrivers
}

@Serializable
data class CompanyDto(
    val id: String,
    val name: String,
    val role: CompanyRole = CompanyRole.DRIVER,
    /** This person lets the company see where they are while driving one of its routes. */
    val shareLocation: Boolean = false,
    /** Only managers get it. */
    val plan: CompanyPlan? = null,
) {
    /** Without a plan, or with more drivers than it covers, the server takes no new routes. */
    val canPlan: Boolean get() = plan?.let { it.active && !it.isOver } ?: true
}

@Serializable
data class VehicleIdentity(
    val type: VehicleType = VehicleType.CAR,
    val plate: String? = null,
    val brand: String? = null,
    val model: String? = null,
    /** Parcels that fit; null when nobody has said. */
    val capacity: Int? = null,
) {
    /** "Renault Kangoo", or what kind of vehicle it is when nobody has written it. */
    val name: String get() = listOfNotNull(brand?.nilIfEmpty(), model?.nilIfEmpty()).joinToString(" ").ifEmpty { type.label }
}

@Serializable
data class CompanyMemberDto(
    val userId: String,
    val name: String,
    val email: String = "",
    val role: CompanyRole = CompanyRole.DRIVER,
    val shareLocation: Boolean = false,
    val vehicle: VehicleIdentity = VehicleIdentity(),
    val skills: List<String> = emptyList(),
)

@Serializable
data class CompanyInviteDto(val id: String, val code: String, val role: CompanyRole = CompanyRole.DRIVER, val expiresAt: String) {
    /** "K7MP 4RXA": easier to read aloud. */
    val spaced: String get() = if (code.length == 8) "${code.take(4)} ${code.takeLast(4)}" else code
}

@Serializable
data class DriverPositionDto(val driver: NamedRef, val routeId: String, val lat: Double, val lng: Double, val at: String) {
    val point: LatLng get() = LatLng(lat, lng)
    val time: Instant get() = Fmt.parse(at) ?: Instant.EPOCH
    /** Older than this, the phone has no signal or the app was closed. */
    val isLive: Boolean get() = time > Instant.now().minusSeconds(180)
}

/** One driver's share of a route being divided, stops in visiting order. */
@Serializable
data class SplitPiece(
    val driverId: String,
    val deliveryIds: List<String>,
    val distanceM: Double = 0.0,
    val durationS: Double = 0.0,
    val parcels: Int? = null,
    /** They don't all fit in this driver's vehicle. */
    val overCapacity: Boolean = false,
    val missingSkills: List<String> = emptyList(),
)

@Serializable
data class NewCompanyRoute(val name: String?, val start: RouteStart, val scheduledOn: String, val departTime: String?, val driverId: String? = null)

/** What changes on a company route; only what is set is sent. */
data class CompanyRouteChange(val driver: Driver? = null, val scheduledOn: String? = null, val departTime: String? = null) {
    /** `id` null takes the route away from its driver. */
    data class Driver(val id: String?)

    val isEmpty: Boolean get() = driver == null && scheduledOn == null && departTime == null

    fun body(): JsonObject = buildJsonObject {
        driver?.let { put("driverId", it.id) }
        scheduledOn?.let { put("scheduledOn", it) }
        departTime?.let { put("departTime", it) }
    }
}

interface FleetBackend {
    suspend fun companies(): List<CompanyDto>
    suspend fun createCompany(name: String): CompanyDto
    suspend fun joinCompany(code: String): CompanyDto
    suspend fun renameCompany(id: String, name: String): CompanyDto
    suspend fun deleteCompany(id: String)
    suspend fun members(id: String): List<CompanyMemberDto>
    suspend fun setRole(id: String, member: String, role: CompanyRole)
    suspend fun setVehicle(id: String, member: String, vehicle: VehicleIdentity)
    /** Also how one leaves a company: with the own user id. */
    suspend fun removeMember(id: String, member: String)
    suspend fun invites(id: String): List<CompanyInviteDto>
    suspend fun invite(id: String, role: CompanyRole): CompanyInviteDto
    suspend fun revokeInvite(id: String, invite: String)
    suspend fun companyRoutes(id: String, day: LocalDate): List<RouteSummaryDto>
    suspend fun createCompanyRoute(id: String, r: NewCompanyRoute): RouteDto
    suspend fun updateCompanyRoute(id: String, route: String, change: CompanyRouteChange): RouteDto
    suspend fun renameRoute(routeId: String, name: String): RouteDto
    /** Changes nothing: how the stops would be shared. */
    suspend fun previewSplit(id: String, route: String, drivers: List<String>): List<SplitPiece>
    suspend fun split(id: String, route: String, pieces: List<SplitPiece>): List<RouteSummaryDto>
    suspend fun setShareLocation(id: String, share: Boolean): CompanyDto
    suspend fun positions(id: String): List<DriverPositionDto>
    suspend fun sendPosition(routeId: String, p: LatLng)
}

class RemoteFleet(private val api: ApiClient) : FleetBackend {
    @Serializable private class Name(val name: String)
    @Serializable private class Code(val code: String)
    @Serializable private class Role(val role: CompanyRole)
    @Serializable private class Share(val shareLocation: Boolean)
    @Serializable private class Drivers(val driverIds: List<String>)
    @Serializable private class Pieces(val pieces: List<Piece>) { @Serializable class Piece(val driverId: String, val deliveryIds: List<String>) }

    private fun path(id: String, rest: String = "") = "/api/companies/$id$rest"

    override suspend fun companies(): List<CompanyDto> = api.get("/api/companies")
    override suspend fun createCompany(name: String): CompanyDto = api.post("/api/companies", Name(name))
    override suspend fun joinCompany(code: String): CompanyDto = try {
        api.post("/api/companies/join", Code(code))
    } catch (e: ApiError) {
        throw when (e.code) { "NOT_FOUND" -> ApiError("INVITE_NOT_FOUND"); "CONFLICT" -> ApiError("ALREADY_MEMBER"); "COMPANY_PLAN_REQUIRED", "COMPANY_PLAN_FULL" -> ApiError("COMPANY_NO_PLACE"); else -> e }
    }
    override suspend fun renameCompany(id: String, name: String): CompanyDto = api.patch(path(id), json.encodeToString(Name(name)))
    override suspend fun deleteCompany(id: String) = api.delete(path(id))
    override suspend fun members(id: String): List<CompanyMemberDto> = api.get(path(id, "/members"))
    override suspend fun setRole(id: String, member: String, role: CompanyRole) { api.send("PATCH", path(id, "/members/$member"), json.encodeToString(Role(role))) }
    override suspend fun setVehicle(id: String, member: String, vehicle: VehicleIdentity) {
        // Every field goes, so that clearing one reaches the server.
        val body = buildJsonObject {
            put("type", json.encodeToJsonElement(vehicle.type))
            put("plate", vehicle.plate.orEmpty())
            put("brand", vehicle.brand.orEmpty())
            put("model", vehicle.model.orEmpty())
            put("capacity", vehicle.capacity)
        }
        api.send("PUT", path(id, "/members/$member/vehicle"), body.toString())
    }
    override suspend fun removeMember(id: String, member: String) = api.delete(path(id, "/members/$member"))
    override suspend fun invites(id: String): List<CompanyInviteDto> = api.get(path(id, "/invites"))
    override suspend fun invite(id: String, role: CompanyRole): CompanyInviteDto = api.post(path(id, "/invites"), Role(role))
    override suspend fun revokeInvite(id: String, invite: String) = api.delete(path(id, "/invites/$invite"))
    override suspend fun companyRoutes(id: String, day: LocalDate): List<RouteSummaryDto> = api.get(path(id, "/routes?day=$day"))
    override suspend fun createCompanyRoute(id: String, r: NewCompanyRoute): RouteDto = api.post(path(id, "/routes"), r)
    override suspend fun updateCompanyRoute(id: String, route: String, change: CompanyRouteChange): RouteDto = api.patch(path(id, "/routes/$route"), change.body().toString())
    override suspend fun renameRoute(routeId: String, name: String): RouteDto = api.patch("/api/routes/$routeId", json.encodeToString(Name(name)))
    override suspend fun previewSplit(id: String, route: String, drivers: List<String>): List<SplitPiece> = api.post(path(id, "/routes/$route/split/preview"), Drivers(drivers))
    override suspend fun split(id: String, route: String, pieces: List<SplitPiece>): List<RouteSummaryDto> =
        api.post(path(id, "/routes/$route/split"), Pieces(pieces.map { Pieces.Piece(it.driverId, it.deliveryIds) }))
    override suspend fun setShareLocation(id: String, share: Boolean): CompanyDto = api.put(path(id, "/share-location"), Share(share))
    override suspend fun positions(id: String): List<DriverPositionDto> = api.get(path(id, "/positions"))
    override suspend fun sendPosition(routeId: String, p: LatLng) { api.send("POST", "/api/routes/$routeId/position", json.encodeToString(p)) }
}

/** Texts of days and moments. */
object Day {
    private val long = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", Fmt.es)
    private val short = DateTimeFormatter.ofPattern("d MMM", Fmt.es)

    fun parse(s: String?): LocalDate? = s?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    /** "Hoy", "Mañana" or "Jueves, 31 de diciembre". */
    fun label(d: LocalDate, today: LocalDate = LocalDate.now()): String = when (d) {
        today -> "Hoy"
        today.plusDays(1) -> "Mañana"
        today.minusDays(1) -> "Ayer"
        else -> d.format(long).replaceFirstChar { it.uppercase(Fmt.es) }
    }

    fun short(d: LocalDate): String = d.format(short)

    /** "hace 20 s" · "hace 4 min" · "a las 11:40" */
    fun ago(t: Instant, now: Instant = Instant.now()): String {
        val s = Duration.between(t, now).seconds.coerceAtLeast(0)
        return when {
            s < 60 -> "hace $s s"
            s < 3600 -> "hace ${s / 60} min"
            else -> "a las ${Fmt.time(t.toString())}"
        }
    }
}

fun stopsText(n: Int): String = if (n == 1) "1 parada" else "$n paradas"

val RouteSummaryDto.closed: Int get() = deliveriesDone + deliveriesFailed
val RouteSummaryDto.progress: Float get() = if (deliveriesTotal == 0) 0f else closed.toFloat() / deliveriesTotal
/** "14 de 22 entregas · 1 sin entregar", or when it leaves. */
val RouteSummaryDto.progressText: String
    get() = if (status == RouteStatus.DRAFT || status == RouteStatus.PLANNED) {
        listOfNotNull(stopsText(deliveriesTotal), departTime?.let { "sale a las $it" }).joinToString(" · ")
    } else {
        listOfNotNull("$deliveriesDone de $deliveriesTotal entregas", if (deliveriesFailed > 0) "$deliveriesFailed sin entregar" else null).joinToString(" · ")
    }

val RouteDto.summary: RouteSummaryDto
    get() = RouteSummaryDto(
        id, name, status, optimizationMode, deliveries.size,
        deliveries.count { it.status == DeliveryStatus.DELIVERED }, deliveries.count { it.status == DeliveryStatus.FAILED },
        plannedDistanceM, plannedDurationS, baselineDistanceM, createdAt, startedAt, completedAt, company, driver, scheduledOn, departTime,
    )
