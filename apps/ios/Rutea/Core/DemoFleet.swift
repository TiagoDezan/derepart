import Foundation

/// A company without a server, to show and test its screens (`-demoFleet manager|driver|new`).
struct DemoFleet {
    var enabled = false
    var company: CompanyDto?
    var members: [CompanyMemberDto] = []
    var invites: [CompanyInviteDto] = []
    var images: [String: Data] = [:]

    init() {}

    #if DEBUG
    init(role: String, store: inout [String: RouteDto]) {
        enabled = true
        guard role != "new" else { return }
        let manager = role == "manager"
        company = CompanyDto(id: "demo-company", name: "Reparto Sur", role: manager ? .owner : .driver, shareLocation: false, plan: manager && !ProcessInfo.processInfo.arguments.contains("-demoNoPlan") ? .init(active: true, maxDrivers: 5, drivers: 3, store: "apple") : manager ? .init(drivers: 3) : nil)
        func member(_ id: String, _ name: String, _ role: CompanyRole, _ shares: Bool, _ v: VehicleIdentity, _ skills: [String] = []) -> CompanyMemberDto {
            CompanyMemberDto(userId: id, name: name, email: "\(id)@rutea.app", role: role, shareLocation: shares, vehicle: v, skills: skills)
        }
        members = [
            member("demo", String(localized: "Repartidor"), manager ? .owner : .driver, false, .init()),
            member("gema", "Gema", .dispatcher, false, .init()),
            member("ana", "Ana", .driver, true, .init(type: .van, plate: "1234 BCD", brand: "Renault", model: "Kangoo", capacity: 40), ["Frío"]),
            member("luis", "Luis", .driver, false, .init(type: .motorbike, plate: "5678 FGH", brand: "Honda", model: "PCX 125", capacity: 8)),
            member("carla", "Carla", .driver, true, .init(type: .bicycle)),
        ]
        let all = store["demo-route"]!
        let today = Day.text(.now), tomorrow = Day.text(Calendar.current.date(byAdding: .day, value: 1, to: .now)!)
        func add(_ id: String, _ name: String, _ driver: NamedRef?, _ day: String, _ time: String?, stops: Range<Int>, done: Int, status: RouteStatus) {
            var r = all
            r.id = id; r.name = name; r.status = status
            r.company = NamedRef(id: "demo-company", name: "Reparto Sur"); r.driver = driver
            r.scheduledOn = day; r.departTime = time
            r.start = .init(label: "Almacén", lat: 36.62226, lng: -4.49986)
            r.deliveries = all.deliveries[stops].enumerated().map { i, d in
                var d = d
                d.id = "\(id)-\(i)"; d.routeId = id; d.sequence = i + 1
                d.status = i < done ? .delivered : i == done && status == .in_progress ? .en_route : .pending
                d.parcels = i % 3 + 1
                if i == 2 { d.door = DoorDto(note: String(localized: "Portón azul, tocar en el 2º"), by: "Ana", updatedAt: ISO8601DateFormatter().string(from: .now)) }
                d.etaAt = ISO8601DateFormatter().string(from: .now.addingTimeInterval(Double(i - done + 1) * 700))
                return d
            }
            r.deliveriesTotal = r.deliveries.count; r.deliveriesDone = done
            r.createdAt = ISO8601DateFormatter().string(from: .now.addingTimeInterval(-3600))
            store[id] = r
        }
        if manager {
            store["demo-route"] = nil
            add("fleet-ana", "Málaga centro", .init(id: "ana", name: "Ana"), today, "08:30", stops: 1..<12, done: 3, status: .in_progress)
            add("fleet-luis", "Torremolinos", .init(id: "luis", name: "Luis"), today, "08:30", stops: 0..<7, done: 2, status: .in_progress)
            add("fleet-carla", "Fuengirola", .init(id: "carla", name: "Carla"), today, "10:00", stops: 4..<9, done: 0, status: .planned)
            add("fleet-tarde", "Pedidos de la tarde", nil, today, "16:00", stops: 0..<8, done: 0, status: .draft)
        } else {
            let me = NamedRef(id: "demo", name: String(localized: "Repartidor"))
            add("fleet-hoy", "Málaga centro", me, today, "08:30", stops: 1..<12, done: 0, status: .planned)
            add("fleet-manana", "Fuengirola", me, tomorrow, "08:30", stops: 4..<9, done: 0, status: .planned)
        }
    }
    #endif
}

extension RouteDto {
    /// In the demo, the routes of this phone's driver.
    var isMine: Bool { company == nil || driver?.id == "demo" }

    var summary: RouteSummaryDto {
        RouteSummaryDto(id: id, name: name, status: status, optimizationMode: optimizationMode, deliveriesTotal: deliveries.count,
                        deliveriesDone: deliveries.filter { $0.status == .delivered }.count, deliveriesFailed: deliveries.filter { $0.status == .failed }.count,
                        plannedDistanceM: plannedDistanceM, plannedDurationS: plannedDurationS, baselineDistanceM: baselineDistanceM,
                        createdAt: createdAt, startedAt: startedAt, completedAt: completedAt, company: company, driver: driver, scheduledOn: scheduledOn, departTime: departTime)
    }
}

extension DemoBackend {
    private func own() throws -> CompanyDto {
        guard let c = fleet.company else { throw APIError(code: "NOT_FOUND") }
        return c
    }

    func companies() async throws -> [CompanyDto] { fleet.company.map { [$0] } ?? [] }

    func createCompany(name: String) async throws -> CompanyDto {
        let c = CompanyDto(id: "demo-company", name: name, role: .owner, shareLocation: false, plan: .init(active: true, maxDrivers: 5, store: "apple"))
        fleet.company = c
        fleet.members = [CompanyMemberDto(userId: "demo", name: String(localized: "Repartidor"), email: "demo@rutea.app", role: .owner, shareLocation: false, vehicle: myVehicle.identity)]
        return c
    }

    func joinCompany(code: String) async throws -> CompanyDto {
        guard code.filter(\.isLetter).count + code.filter(\.isNumber).count == 8 else { throw APIError(code: "INVITE_NOT_FOUND") }
        let c = CompanyDto(id: "demo-company", name: "Reparto Sur", role: .driver, shareLocation: false)
        fleet.company = c
        return c
    }

    func renameCompany(_ id: String, name: String) async throws -> CompanyDto { fleet.company?.name = name; return try own() }

    func deleteCompany(_ id: String) async throws {
        store = store.filter { $0.value.company == nil }
        fleet.company = nil; fleet.members = []; fleet.invites = []
    }

    func members(_ id: String) async throws -> [CompanyMemberDto] { fleet.members }

    func setRole(_ id: String, member: String, role: CompanyRole) async throws {
        if let i = fleet.members.firstIndex(where: { $0.userId == member }) { fleet.members[i].role = role }
    }

    func setVehicle(_ id: String, member: String, vehicle: VehicleIdentity) async throws {
        if let i = fleet.members.firstIndex(where: { $0.userId == member }) { fleet.members[i].vehicle = vehicle }
    }

    func removeMember(_ id: String, member: String) async throws {
        for (k, r) in store where r.company != nil && r.driver?.id == member && r.status != .completed { store[k]?.driver = nil }
        fleet.members.removeAll { $0.userId == member }
        if member == "demo" { fleet.company = nil }
    }

    func invites(_ id: String) async throws -> [CompanyInviteDto] { fleet.invites }

    func invite(_ id: String, role: CompanyRole) async throws -> CompanyInviteDto {
        let code = String((0..<8).map { _ in "ABCDEFGHJKMNPQRSTUVWXYZ23456789".randomElement()! })
        let i = CompanyInviteDto(id: UUID().uuidString, code: code, role: role, expiresAt: iso.string(from: .now.addingTimeInterval(7 * 86_400)))
        fleet.invites.append(i)
        return i
    }

    func revokeInvite(_ id: String, invite: String) async throws { fleet.invites.removeAll { $0.id == invite } }

    func companyRoutes(_ id: String, day: String) async throws -> [RouteSummaryDto] {
        store.values.filter { $0.company != nil && $0.scheduledOn == day }.sorted { $0.name < $1.name }.map(\.summary)
    }

    func createCompanyRoute(_ id: String, _ n: NewCompanyRoute) async throws -> RouteDto {
        var r = try await createRoute(name: n.name, start: LatLng(lat: n.start.lat ?? 0, lng: n.start.lng ?? 0), label: n.start.label ?? "")
        let c = try own()
        r.company = NamedRef(id: c.id, name: c.name)
        r.scheduledOn = n.scheduledOn; r.departTime = n.departTime
        r.driver = fleet.members.first { $0.userId == n.driverId }.map { NamedRef(id: $0.userId, name: $0.name) }
        store[r.id] = r
        return r
    }

    func updateCompanyRoute(_ id: String, route: String, _ change: CompanyRouteChange) async throws -> RouteDto {
        guard var r = store[route] else { throw APIError(code: "NOT_FOUND") }
        if let to = change.driverId { r.driver = fleet.members.first { $0.userId == to }.map { NamedRef(id: $0.userId, name: $0.name) } }
        if let day = change.scheduledOn { r.scheduledOn = day; r.plan?.stale = true }
        if let time = change.departTime { r.departTime = time; r.plan?.stale = true }
        store[route] = r
        return r
    }

    func renameRoute(_ routeId: String, name: String) async throws -> RouteDto {
        guard store[routeId] != nil else { throw APIError(code: "NOT_FOUND") }
        store[routeId]?.name = name
        return store[routeId]!
    }

    /// The stops in one trip, cut into parts with the same number of them.
    func previewSplit(_ id: String, route: String, drivers: [String]) async throws -> [SplitPiece] {
        guard let r = store[route] else { throw APIError(code: "NOT_FOUND") }
        let stops = r.deliveries.filter { $0.coordinate != nil }, pts = stops.map { LatLng(lat: $0.lat!, lng: $0.lng!) }
        let from = LatLng(lat: r.start.lat ?? startPoint.lat, lng: r.start.lng ?? startPoint.lng)
        let order = Self.twoOpt(from, Self.nearestNeighbour(from, pts), pts)
        return drivers.enumerated().map { i, d in
            let part = Array(order[(order.count * i / drivers.count)..<(order.count * (i + 1) / drivers.count)])
            let length = Self.length(from, part, pts)
            var piece = SplitPiece(driverId: d, deliveryIds: part.map { stops[$0].id }, distanceM: length, durationS: length / (38_000.0 / 3600) + Double(part.count * 120))
            let who = fleet.members.first { $0.userId == d }, load = part.map { stops[$0].load }
            piece.parcels = load.reduce(0) { $0 + $1.parcels }
            piece.overCapacity = who?.vehicle.capacity.map { piece.parcels! > $0 } ?? false
            piece.missingSkills = Skill.union(load.map(\.skills)).filter { !Skill.has(who?.skills ?? [], $0) }
            return piece
        }
    }

    func split(_ id: String, route: String, pieces: [SplitPiece]) async throws -> [RouteSummaryDto] {
        guard let whole = store[route] else { throw APIError(code: "NOT_FOUND") }
        store[route] = nil
        return pieces.map { p in
            var r = whole
            r.id = UUID().uuidString.lowercased()
            r.driver = fleet.members.first { $0.userId == p.driverId }.map { NamedRef(id: $0.userId, name: $0.name) }
            r.name = "\(whole.name) · \(r.driver?.name ?? "")"
            r.status = .planned
            r.deliveries = p.deliveryIds.enumerated().compactMap { i, d in
                whole.deliveries.first { $0.id == d }.map { var x = $0; x.routeId = r.id; x.sequence = i + 1; return x }
            }
            r.deliveriesTotal = r.deliveries.count
            store[r.id] = r
            return r.summary
        }
    }

    func setShareLocation(_ id: String, _ share: Bool) async throws -> CompanyDto { fleet.company?.shareLocation = share; return try own() }

    /// Halfway to the next stop.
    func positions(_ id: String) async throws -> [DriverPositionDto] {
        store.values.filter { r in r.status == .in_progress && fleet.members.contains { $0.userId == r.driver?.id && $0.shareLocation } }.compactMap { r in
            guard let next = r.current, let to = next.coordinate, let driver = r.driver else { return nil }
            let done = r.ordered.last { !$0.status.isOpen }?.coordinate ?? to
            return DriverPositionDto(driver: driver, routeId: r.id, lat: (done.latitude + to.latitude) / 2, lng: (done.longitude + to.longitude) / 2, at: iso.string(from: .now.addingTimeInterval(-20)))
        }
    }

    func sendPosition(_ routeId: String, _ p: LatLng) async throws {}
}
