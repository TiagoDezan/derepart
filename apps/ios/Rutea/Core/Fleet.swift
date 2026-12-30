import CoreLocation
import Foundation

// Companies: one person plans the routes of several drivers. Mirrors packages/shared/src/dto.ts.

/// Someone or something with a name, as it comes inside a route.
struct NamedRef: Codable, Hashable, Identifiable { var id: String; var name: String }

enum CompanyRole: String, Codable {
    case owner, admin, dispatcher, driver
    var isManager: Bool { self != .driver }
    var label: String {
        switch self {
        case .owner: String(localized: "Dueño")
        case .admin, .dispatcher: String(localized: "Gestor")
        case .driver: String(localized: "Repartidor")
        }
    }
}

/// Rutea Empresas, paid by the owner of the company.
struct CompanyPlan: Codable, Hashable {
    var active = false
    /// Drivers it covers and how many there are; managers don't count.
    var maxDrivers = 0
    var drivers = 0
    var until: String?
    /// Where it was bought: "apple" or "google".
    var store: String?

    var isFull: Bool { active && drivers >= maxDrivers }
    /// After going to a smaller plan. Nothing is lost, but no route can be planned.
    var isOver: Bool { active && drivers > maxDrivers }
}

struct CompanyDto: Codable, Identifiable, Hashable {
    var id: String
    var name: String
    var role: CompanyRole
    /// This person lets the company see where they are while driving one of its routes.
    var shareLocation: Bool
    /// Only managers get it.
    var plan: CompanyPlan?
}

struct VehicleIdentity: Codable, Hashable {
    var type: VehicleType = .car
    var plate: String?
    var brand: String?
    var model: String?
    /// Parcels that fit; nil when nobody has said.
    var capacity: Int?

    /// "Renault Kangoo", or what kind of vehicle it is when nobody has written it.
    var name: String { [brand, model].compactMap { $0?.nilIfEmpty }.joined(separator: " ").nilIfEmpty ?? type.label }
}

struct CompanyMemberDto: Codable, Identifiable, Hashable {
    var userId: String
    var name: String
    var email: String
    var role: CompanyRole
    var shareLocation: Bool
    var vehicle: VehicleIdentity
    var skills: [String]?
    var id: String { userId }
}

struct CompanyInviteDto: Codable, Identifiable, Hashable {
    var id: String
    var code: String
    var role: CompanyRole
    var expiresAt: String
    /// "K7MP 4RXA": easier to read aloud.
    var spaced: String { code.count == 8 ? "\(code.prefix(4)) \(code.suffix(4))" : code }
}

struct DriverPositionDto: Codable, Hashable {
    var driver: NamedRef
    var routeId: String
    var lat: Double
    var lng: Double
    var at: String
    var coordinate: CLLocationCoordinate2D { .init(latitude: lat, longitude: lng) }
    var date: Date { Fmt.parse(at) ?? .distantPast }
    /// Older than this, the phone has no signal or the app was closed.
    var isLive: Bool { date.timeIntervalSinceNow > -180 }
}

/// One driver's share of a route being divided, stops in visiting order.
struct SplitPiece: Codable, Hashable {
    var driverId: String
    var deliveryIds: [String]
    var distanceM: Double
    var durationS: Double
    var parcels: Int?
    /// They don't all fit in this driver's vehicle.
    var overCapacity: Bool?
    var missingSkills: [String]?
}

struct NewCompanyRoute: Encodable {
    var name: String?
    var start: RouteStart
    var scheduledOn: String
    var departTime: String?
    var driverId: String?
}

/// What changes on a company route; only the fields that are set are sent.
struct CompanyRouteChange: Encodable {
    /// `.some(nil)` takes the route away from its driver.
    var driverId: String??
    var scheduledOn: String?
    var departTime: String?
    enum CodingKeys: String, CodingKey { case driverId, scheduledOn, departTime }
    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        if let driverId { try c.encode(driverId, forKey: .driverId) }
        try c.encodeIfPresent(scheduledOn, forKey: .scheduledOn)
        try c.encodeIfPresent(departTime, forKey: .departTime)
    }
}

protocol FleetBackend {
    func companies() async throws -> [CompanyDto]
    func createCompany(name: String) async throws -> CompanyDto
    func joinCompany(code: String) async throws -> CompanyDto
    func renameCompany(_ id: String, name: String) async throws -> CompanyDto
    func deleteCompany(_ id: String) async throws
    func members(_ id: String) async throws -> [CompanyMemberDto]
    func setRole(_ id: String, member: String, role: CompanyRole) async throws
    func setVehicle(_ id: String, member: String, vehicle: VehicleIdentity) async throws
    /// Also how one leaves a company: with the own user id.
    func removeMember(_ id: String, member: String) async throws
    func invites(_ id: String) async throws -> [CompanyInviteDto]
    func invite(_ id: String, role: CompanyRole) async throws -> CompanyInviteDto
    func revokeInvite(_ id: String, invite: String) async throws
    func companyRoutes(_ id: String, day: String) async throws -> [RouteSummaryDto]
    func createCompanyRoute(_ id: String, _ r: NewCompanyRoute) async throws -> RouteDto
    func updateCompanyRoute(_ id: String, route: String, _ change: CompanyRouteChange) async throws -> RouteDto
    func renameRoute(_ routeId: String, name: String) async throws -> RouteDto
    /// Changes nothing: how the stops would be shared.
    func previewSplit(_ id: String, route: String, drivers: [String]) async throws -> [SplitPiece]
    func split(_ id: String, route: String, pieces: [SplitPiece]) async throws -> [RouteSummaryDto]
    func setShareLocation(_ id: String, _ share: Bool) async throws -> CompanyDto
    func positions(_ id: String) async throws -> [DriverPositionDto]
    func sendPosition(_ routeId: String, _ p: LatLng) async throws
}

extension RemoteBackend: FleetBackend {
    private struct Name: Encodable { var name: String }
    private struct Code: Encodable { var code: String }
    private struct Role: Encodable { var role: CompanyRole }
    private struct Share: Encodable { var shareLocation: Bool }
    private struct Drivers: Encodable { var driverIds: [String] }
    private struct Pieces: Encodable {
        struct Piece: Encodable { var driverId: String; var deliveryIds: [String] }
        var pieces: [Piece]
    }
    /// Every field goes, so that clearing one reaches the server.
    private struct VehicleBody: Encodable {
        var v: VehicleIdentity
        enum CodingKeys: String, CodingKey { case type, plate, brand, model, capacity }
        func encode(to encoder: Encoder) throws {
            var c = encoder.container(keyedBy: CodingKeys.self)
            try c.encode(v.type, forKey: .type)
            try c.encode(v.plate ?? "", forKey: .plate)
            try c.encode(v.brand ?? "", forKey: .brand)
            try c.encode(v.model ?? "", forKey: .model)
            try c.encode(v.capacity, forKey: .capacity)
        }
    }

    private func path(_ id: String, _ rest: String = "") -> String { "/api/companies/\(id)\(rest)" }

    func companies() async throws -> [CompanyDto] { try await api.get("/api/companies") }
    func createCompany(name: String) async throws -> CompanyDto { try await api.post("/api/companies", Name(name: name)) }
    func joinCompany(code: String) async throws -> CompanyDto {
        do { return try await api.post("/api/companies/join", Code(code: code)) } catch let e as APIError {
            switch e.code {
            case "NOT_FOUND": throw APIError(code: "INVITE_NOT_FOUND")
            case "CONFLICT": throw APIError(code: "ALREADY_MEMBER")
            case "COMPANY_PLAN_REQUIRED", "COMPANY_PLAN_FULL": throw APIError(code: "COMPANY_NO_PLACE")
            default: throw e
            }
        }
    }
    func renameCompany(_ id: String, name: String) async throws -> CompanyDto { try await api.patch(path(id), Name(name: name)) }
    func deleteCompany(_ id: String) async throws { try await api.delete(path(id)) }
    func members(_ id: String) async throws -> [CompanyMemberDto] { try await api.get(path(id, "/members")) }
    func setRole(_ id: String, member: String, role: CompanyRole) async throws {
        let _: APIClient.Empty = try await api.patch(path(id, "/members/\(member)"), Role(role: role))
    }
    func setVehicle(_ id: String, member: String, vehicle v: VehicleIdentity) async throws {
        let _: APIClient.Empty = try await api.put(path(id, "/members/\(member)/vehicle"), VehicleBody(v: v))
    }
    func removeMember(_ id: String, member: String) async throws { try await api.delete(path(id, "/members/\(member)")) }
    func invites(_ id: String) async throws -> [CompanyInviteDto] { try await api.get(path(id, "/invites")) }
    func invite(_ id: String, role: CompanyRole) async throws -> CompanyInviteDto { try await api.post(path(id, "/invites"), Role(role: role)) }
    func revokeInvite(_ id: String, invite: String) async throws { try await api.delete(path(id, "/invites/\(invite)")) }
    func companyRoutes(_ id: String, day: String) async throws -> [RouteSummaryDto] { try await api.get(path(id, "/routes"), query: ["day": day]) }
    func createCompanyRoute(_ id: String, _ r: NewCompanyRoute) async throws -> RouteDto { try await api.post(path(id, "/routes"), r) }
    func updateCompanyRoute(_ id: String, route: String, _ change: CompanyRouteChange) async throws -> RouteDto { try await api.patch(path(id, "/routes/\(route)"), change) }
    func renameRoute(_ routeId: String, name: String) async throws -> RouteDto { try await api.patch("/api/routes/\(routeId)", Name(name: name)) }
    func previewSplit(_ id: String, route: String, drivers: [String]) async throws -> [SplitPiece] {
        try await api.post(path(id, "/routes/\(route)/split/preview"), Drivers(driverIds: drivers))
    }
    func split(_ id: String, route: String, pieces: [SplitPiece]) async throws -> [RouteSummaryDto] {
        try await api.post(path(id, "/routes/\(route)/split"), Pieces(pieces: pieces.map { .init(driverId: $0.driverId, deliveryIds: $0.deliveryIds) }))
    }
    func setShareLocation(_ id: String, _ share: Bool) async throws -> CompanyDto { try await api.put(path(id, "/share-location"), Share(shareLocation: share)) }
    func positions(_ id: String) async throws -> [DriverPositionDto] { try await api.get(path(id, "/positions")) }
    func sendPosition(_ routeId: String, _ p: LatLng) async throws { let _: APIClient.Empty = try await api.post("/api/routes/\(routeId)/position", p) }
}

/// Days travel as "2026-12-30", whatever calendar the phone uses.
enum Day {
    private static let f: DateFormatter = {
        let f = DateFormatter()
        f.calendar = Calendar(identifier: .gregorian)
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd"
        return f
    }()
    static func text(_ d: Date) -> String { f.string(from: d) }
    static func date(_ s: String?) -> Date? { s.flatMap(f.date(from:)) }

    /// "Hoy", "Mañana" or "jueves, 31 de diciembre".
    static func label(_ d: Date) -> String {
        let c = Calendar.current
        if c.isDateInToday(d) { return String(localized: "Hoy") }
        if c.isDateInTomorrow(d) { return String(localized: "Mañana") }
        if c.isDateInYesterday(d) { return String(localized: "Ayer") }
        return d.formatted(.dateTime.weekday(.wide).day().month(.wide)).capitalizedFirst
    }
}

extension Fmt {
    static func stops(_ n: Int) -> String { n == 1 ? String(localized: "1 parada") : String(localized: "\(n) paradas") }

    /// "hace 20 s" · "hace 4 min" · "a las 11:40"
    static func ago(_ d: Date) -> String {
        let s = max(0, Int(-d.timeIntervalSinceNow))
        if s < 60 { return String(localized: "hace \(s) s") }
        if s < 3600 { return String(localized: "hace \(s / 60) min") }
        return String(localized: "a las \(time(d))")
    }
}

// MARK: - App state

extension AppModel {
    /// The route on which stops are being added or changed: the driver's, or the one a manager is preparing.
    var work: RouteDto? { companyDraft ?? route }

    func setWork(_ r: RouteDto) {
        if companyDraft != nil { companyDraft = r } else { setRoute(r) }
    }

    /// The free plan is for the driver's own routes, not for the ones of a company.
    func isLimited(_ isPro: Bool) -> Bool { !isPro && work?.company == nil }

    /// Routes of a company this driver still has to do, apart from the one on screen.
    var assignedRoutes: [RouteSummaryDto] {
        openRoutes.filter { $0.company != nil && $0.id != route?.id }.sorted { ($0.scheduledOn ?? "", $0.departTime ?? "") < ($1.scheduledOn ?? "", $1.departTime ?? "") }
    }
    var ownOpenRoute: RouteSummaryDto? { openRoutes.first { $0.company == nil && $0.id != route?.id } }

    func loadCompanies() async {
        guard let mine = try? await backend.companies() else { return }
        companies = mine
        ArrivalMonitor.shared.update(route)
        guard !mine.isEmpty || route?.company != nil else { openRoutes = []; return }
        if let all = try? await backend.routes() { openRoutes = all.filter { [.draft, .planned, .in_progress].contains($0.status) } }
    }

    /// The driver goes to another of their routes; the one on screen waits.
    func switchRoute(to id: String) async {
        guard route?.status != .in_progress else { error = String(localized: "Termina antes la ruta que tienes en curso."); return }
        do {
            await flushOutbox()
            setRoute(try await backend.route(id))
            pickedRoute = id
            await loadCompanies()
        } catch { self.error = error.localizedDescription }
    }

    /// A route only the driver sees, next to the ones of the company.
    func newOwnRoute() async {
        guard route?.status != .in_progress else { error = String(localized: "Termina antes la ruta que tienes en curso."); return }
        let before = route
        await flushOutbox()
        setRoute(nil)
        do { pickedRoute = try await ensureRoute().id; await loadCompanies() } catch { setRoute(before); self.error = error.localizedDescription }
    }

    // MARK: where the driver is

    /// Company of the route in progress, when the driver agreed to be seen.
    var isSharing: Bool {
        guard let r = route, r.status == .in_progress, let id = r.company?.id else { return false }
        return companies.contains { $0.id == id && $0.shareLocation }
    }

    func setShareLocation(_ company: CompanyDto, _ share: Bool) async -> Bool {
        do {
            let fresh = try await backend.setShareLocation(company.id, share)
            if let i = companies.firstIndex(where: { $0.id == fresh.id }) { companies[i] = fresh }
            if share { _ = await location.current() }  // asks for the permission now, not in the street
            ArrivalMonitor.shared.update(route)
            return true
        } catch { self.error = error.localizedDescription; return false }
    }

    /// Called with every position while a route is being driven. Only the last one matters: a lost one isn't sent again.
    func moved(to here: CLLocation) {
        guard isSharing, let id = route?.id, here.horizontalAccuracy >= 0, here.horizontalAccuracy <= 200, lastShared.timeIntervalSinceNow < -15 else { return }
        lastShared = .now
        let p = LatLng(lat: here.coordinate.latitude, lng: here.coordinate.longitude), backend = backend
        Task { try? await backend.sendPosition(id, p) }
    }
}
