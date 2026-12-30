package app.rutea.android.core

import android.util.Base64
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * A company without a server, to show and test its screens (QA: --es demoFleet manager|driver|new).
 * It also keeps the routes of the demo, because the ones of the company live next to the driver's own.
 */
class DemoFleet : FleetBackend, CompanyToolsBackend {
    val lock = Mutex()
    val store = mutableMapOf<String, RouteDto>()
    var vehicle = VehicleDto("demo")
    var enabled = false
        private set
    private var company: CompanyDto? = null
    private var members = listOf<CompanyMemberDto>()
    private var invites = listOf<CompanyInviteDto>()
    private val images = mutableMapOf<String, ByteArray>()
    private val warehouse = LatLng(36.62226, -4.49986)

    private suspend fun <T> locked(block: () -> T): T = lock.withLock { block() }
    private fun own() = company ?: throw ApiError("NOT_FOUND")
    private fun get(id: String) = store[id] ?: throw ApiError("NOT_FOUND")
    private fun ref(id: String?) = members.firstOrNull { it.userId == id }?.let { NamedRef(it.userId, it.name) }

    /** In the demo, the routes of this phone's driver. */
    fun isMine(r: RouteDto) = r.company == null || r.driver?.id == "demo"

    fun fill(role: String) {
        enabled = true
        if (role == "new") return
        val manager = role == "manager"
        company = CompanyDto("demo-company", "Reparto Sur", if (manager) CompanyRole.OWNER else CompanyRole.DRIVER, plan = if (!manager) null else if (DemoBackend.noPlan) CompanyPlan(drivers = 3) else CompanyPlan(true, 5, 3, store = "google"))
        fun member(id: String, name: String, r: CompanyRole, shares: Boolean, v: VehicleIdentity = VehicleIdentity(), skills: List<String> = emptyList()) =
            CompanyMemberDto(id, name, "$id@rutea.app", r, shares, v, skills)
        members = listOf(
            member("demo", "Repartidor", own().role, false),
            member("gema", "Gema", CompanyRole.DISPATCHER, false),
            member("ana", "Ana", CompanyRole.DRIVER, true, VehicleIdentity(VehicleType.VAN, "1234 BCD", "Renault", "Kangoo", 40), listOf("Frío")),
            member("luis", "Luis", CompanyRole.DRIVER, false, VehicleIdentity(VehicleType.MOTORBIKE, "5678 FGH", "Honda", "PCX 125", 8)),
            member("carla", "Carla", CompanyRole.DRIVER, true, VehicleIdentity(VehicleType.BICYCLE)),
        )
        val all = get("demo-route")
        fun add(id: String, name: String, driver: String?, day: LocalDate, time: String, stops: IntRange, done: Int, status: RouteStatus) {
            val list = all.deliveries.slice(stops).mapIndexed { i, d ->
                d.copy(
                    id = "$id-$i", routeId = id, sequence = i + 1, etaAt = Instant.now().plusSeconds((i - done + 1) * 700L).toString(),
                    status = if (i < done) DeliveryStatus.DELIVERED else if (i == done && status == RouteStatus.IN_PROGRESS) DeliveryStatus.EN_ROUTE else DeliveryStatus.PENDING,
                    parcels = i % 3 + 1, door = if (i == 2) DoorDto("Portón azul, tocar en el 2º", by = "Ana", updatedAt = Instant.now().toString()) else null,
                )
            }
            store[id] = all.copy(
                id = id, name = name, status = status, company = NamedRef(own().id, own().name), driver = ref(driver), scheduledOn = day.toString(), departTime = time,
                start = RouteStart("Almacén", warehouse.lat, warehouse.lng), deliveries = list, deliveriesTotal = list.size, deliveriesDone = done,
                createdAt = Instant.now().minusSeconds(3600).toString(),
            )
        }
        val today = LocalDate.now()
        if (manager) {
            store.remove("demo-route")
            add("fleet-ana", "Málaga centro", "ana", today, "08:30", 1..11, 3, RouteStatus.IN_PROGRESS)
            add("fleet-luis", "Torremolinos", "luis", today, "08:30", 0..6, 2, RouteStatus.IN_PROGRESS)
            add("fleet-carla", "Fuengirola", "carla", today, "10:00", 4..8, 0, RouteStatus.PLANNED)
            add("fleet-tarde", "Pedidos de la tarde", null, today, "16:00", 0..7, 0, RouteStatus.DRAFT)
        } else {
            add("fleet-hoy", "Málaga centro", "demo", today, "08:30", 1..11, 0, RouteStatus.PLANNED)
            add("fleet-manana", "Fuengirola", "demo", today.plusDays(1), "08:30", 4..8, 0, RouteStatus.PLANNED)
        }
    }

    override suspend fun companies() = locked { listOfNotNull(company) }

    override suspend fun createCompany(name: String) = locked {
        members = listOf(CompanyMemberDto("demo", "Repartidor", "demo@rutea.app", CompanyRole.OWNER, false, vehicle.identity))
        CompanyDto("demo-company", name, CompanyRole.OWNER, plan = CompanyPlan(true, 5, store = "google")).also { company = it }
    }

    override suspend fun joinCompany(code: String) = locked {
        if (code.length != 8) throw ApiError("INVITE_NOT_FOUND")
        CompanyDto("demo-company", "Reparto Sur", CompanyRole.DRIVER).also { company = it }
    }

    override suspend fun renameCompany(id: String, name: String) = locked { own().copy(name = name).also { company = it } }

    override suspend fun deleteCompany(id: String) = locked {
        store.values.removeAll { it.company != null }
        company = null; members = emptyList(); invites = emptyList()
    }

    override suspend fun members(id: String) = locked { members }

    private fun change(id: String, f: (CompanyMemberDto) -> CompanyMemberDto) { members = members.map { if (it.userId == id) f(it) else it } }
    override suspend fun setRole(id: String, member: String, role: CompanyRole) = locked { change(member) { it.copy(role = role) } }
    override suspend fun setVehicle(id: String, member: String, vehicle: VehicleIdentity) = locked { change(member) { it.copy(vehicle = vehicle) } }

    override suspend fun removeMember(id: String, member: String) = locked {
        store.replaceAll { _, r -> if (r.company != null && r.driver?.id == member && r.status != RouteStatus.COMPLETED) r.copy(driver = null) else r }
        members = members.filter { it.userId != member }
        if (member == "demo") company = null
    }

    override suspend fun invites(id: String) = locked { invites }
    override suspend fun invite(id: String, role: CompanyRole) = locked {
        val code = (1..8).map { "ABCDEFGHJKMNPQRSTUVWXYZ23456789".random() }.joinToString("")
        CompanyInviteDto(UUID.randomUUID().toString(), code, role, Instant.now().plusSeconds(7 * 86_400).toString()).also { invites = invites + it }
    }
    override suspend fun revokeInvite(id: String, invite: String) = locked { invites = invites.filter { it.id != invite } }

    override suspend fun companyRoutes(id: String, day: LocalDate) = locked {
        store.values.filter { it.company != null && it.scheduledOn == day.toString() }.sortedBy { it.name }.map { it.summary }
    }

    override suspend fun createCompanyRoute(id: String, r: NewCompanyRoute) = locked {
        RouteDto(
            id = UUID.randomUUID().toString(), name = r.name ?: "Ruta", status = RouteStatus.DRAFT, optimizationMode = OptimizationMode.BALANCED, start = r.start,
            createdAt = Instant.now().toString(), company = NamedRef(own().id, own().name), driver = ref(r.driverId), scheduledOn = r.scheduledOn, departTime = r.departTime,
        ).also { store[it.id] = it }
    }

    override suspend fun updateCompanyRoute(id: String, route: String, change: CompanyRouteChange) = locked {
        val r = get(route)
        val moved = change.scheduledOn != null || change.departTime != null
        r.copy(
            driver = if (change.driver == null) r.driver else ref(change.driver.id), scheduledOn = change.scheduledOn ?: r.scheduledOn,
            departTime = change.departTime ?: r.departTime, plan = if (moved) r.plan?.copy(stale = true) else r.plan,
        ).also { store[route] = it }
    }

    override suspend fun renameRoute(routeId: String, name: String) = locked { get(routeId).copy(name = name).also { store[routeId] = it } }

    /** The stops in one trip, cut into parts with the same number of them. */
    override suspend fun previewSplit(id: String, route: String, drivers: List<String>) = locked {
        val r = get(route)
        val stops = r.deliveries.filter { it.position != null }
        val pts = stops.map { it.position!! }
        val from = r.start.position ?: warehouse
        val order = DemoBackend.twoOpt(from, DemoBackend.nearestNeighbour(from, pts), pts)
        drivers.mapIndexed { i, d ->
            val part = order.subList(order.size * i / drivers.size, order.size * (i + 1) / drivers.size)
            val length = DemoBackend.length(from, part, pts)
            val who = members.firstOrNull { it.userId == d }
            val parcels = part.sumOf { stops[it].load.parcels }
            SplitPiece(
                d, part.map { stops[it].id }, length, length / (38_000.0 / 3600) + part.size * 120, parcels, who?.vehicle?.capacity?.let { parcels > it } == true,
                Skill.union(part.map { stops[it].load.skills }).filterNot { Skill.has(who?.skills.orEmpty(), it) },
            )
        }
    }

    override suspend fun split(id: String, route: String, pieces: List<SplitPiece>) = locked {
        val whole = get(route)
        store.remove(route)
        pieces.map { p ->
            val new = UUID.randomUUID().toString()
            val list = p.deliveryIds.mapNotNull { d -> whole.deliveries.firstOrNull { it.id == d } }.mapIndexed { i, d -> d.copy(routeId = new, sequence = i + 1) }
            val driver = ref(p.driverId)
            whole.copy(id = new, name = "${whole.name} · ${driver?.name.orEmpty()}", driver = driver, status = RouteStatus.PLANNED, deliveries = list, deliveriesTotal = list.size)
                .also { store[new] = it }.summary
        }
    }

    override suspend fun setShareLocation(id: String, share: Boolean) = locked { own().copy(shareLocation = share).also { company = it } }

    /** Halfway to the next stop. */
    override suspend fun positions(id: String) = locked {
        store.values.filter { r -> r.status == RouteStatus.IN_PROGRESS && members.any { it.userId == r.driver?.id && it.shareLocation } }.mapNotNull { r ->
            val to = r.current?.position ?: return@mapNotNull null
            val from = r.ordered.lastOrNull { !it.status.isOpen }?.position ?: to
            DriverPositionDto(r.driver!!, r.id, (from.lat + to.lat) / 2, (from.lng + to.lng) / 2, Instant.now().minusSeconds(20).toString())
        }
    }

    override suspend fun sendPosition(routeId: String, p: LatLng) {}

    override suspend fun setSkills(id: String, member: String, skills: List<String>) = locked { change(member) { it.copy(skills = skills) } }

    /** Reading spreadsheets is the server's work: the demo always finds the same three lines. */
    override suspend fun readSheet(id: String, file: ByteArray) = listOf(
        ImportRowDto(2, "Carmen Ruiz", street = "Calle Larios", number = "5", postalCode = "29015", city = "Málaga", parcels = 2),
        ImportRowDto(3, "Bar La Plaza", street = "Avenida de Andalucía", number = "12", postalCode = "29002", city = "Málaga", timeWindowStart = "09:00", timeWindowEnd = "12:00", parcels = 6, skills = listOf("Frío")),
        ImportRowDto(4, "Javier Soto", street = "Calle Inventada del Todo", number = "900", city = "Málaga"),
    )

    override suspend fun report(id: String, from: LocalDate, to: LocalDate) = locked {
        store.values.filter { r -> r.company != null && r.status != RouteStatus.DRAFT && r.status != RouteStatus.PLANNED && Day.parse(r.scheduledOn)?.let { it in from..to } == true }
            .groupBy { it.driver }.map { (who, routes) ->
                val stops = routes.flatMap { it.deliveries }
                DriverReportDto(
                    who, routes.size, routes.sumOf { it.summary.deliveriesDone }, routes.sumOf { it.summary.deliveriesFailed }, stops.count { it.status == DeliveryStatus.SKIPPED },
                    routes.sumOf { it.plannedDistanceM ?: 21_000.0 }, stops.size * 700.0,
                )
            }.sortedBy { it.driver?.name ?: "~" }
    }

    private fun changeStop(route: String, stop: String, f: (DeliveryDto) -> DeliveryDto): RouteDto {
        val r = get(route)
        if (r.deliveries.none { it.id == stop }) throw ApiError("NOT_FOUND")
        return r.copy(deliveries = r.deliveries.map { if (it.id == stop) f(it) else it }).also { store[route] = it }
    }

    override suspend fun setDoor(routeId: String, deliveryId: String, note: String?, point: LatLng?) = locked {
        val door = if (note == null && point == null) null else DoorDto(note, point?.lat, point?.lng, ref("demo")?.name, Instant.now().toString())
        changeStop(routeId, deliveryId) { it.copy(door = door) }
    }

    override suspend fun sendProof(routeId: String, deliveryId: String, p: ProofUpload) = locked {
        changeStop(routeId, deliveryId) { it.copy(proof = SharedProofDto(p.at, p.addedAt, p.receivedBy, p.photo != null, p.signature != null)) }
        p.photo?.let { images["$deliveryId.PHOTO"] = Base64.decode(it, Base64.DEFAULT) }
        p.signature?.let { images["$deliveryId.SIGNATURE"] = Base64.decode(it, Base64.DEFAULT) }
        Unit
    }

    override suspend fun proofImage(routeId: String, deliveryId: String, kind: ProofImage) = locked { images["$deliveryId.$kind"] ?: throw ApiError("NOT_FOUND") }
    override suspend fun trackingLink(routeId: String, deliveryId: String) = "https://rutea-api.noobperdido.com/e/demo"
}
