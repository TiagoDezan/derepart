import CoreLocation
import Foundation

/// Everything on the device: no server needed. Used for "Probar sin cuenta" and App Review.
/// Distances are straight lines × 1,3 at 38 km/h, so numbers are estimates.
actor DemoBackend: Backend {
    static let shared = DemoBackend()

    var store: [String: RouteDto] = [:]
    var fleet = DemoFleet()
    var myVehicle = VehicleDto(id: "demo")
    private var myPlaces: [SavedPlaceDto] = [
        SavedPlaceDto(id: "demo-warehouse", kind: .warehouse, label: String(localized: "Almacén"), address: "Plaza Costa del Sol, Torremolinos",
                      street: "Plaza Costa del Sol", postalCode: "29620", city: "Torremolinos", lat: 36.62226, lng: -4.49986),
    ]
    private var settings = SettingsDto(defaultMode: .balanced, navApp: .apple, serviceTimeS: 120, allowAiImages: false, retentionDays: 90)
    let startPoint = LatLng(lat: 36.62226, lng: -4.49986)
    let iso = ISO8601DateFormatter()

    init() {
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("-emptyDemo") { return }  // screenshots of an empty day
        #endif
        let route = Self.sampleRoute(start: LatLng(lat: 36.62226, lng: -4.49986))
        store[route.id] = route
        #if DEBUG
        // `-demoFleet manager|driver|new`: the company screens, also without a server.
        if let role = UserDefaults.standard.string(forKey: "demoFleet") { fleet = DemoFleet(role: role, store: &store) }
        #endif
    }

    func me() async throws -> MeDto {
        MeDto(user: UserDto(id: "demo", name: String(localized: "Repartidor"), email: String(localized: "demo@rutea.app"), orgId: "demo"), settings: settings, token: nil)
    }

    func activeRoute() async throws -> RouteDto? {
        let open = store.values.filter { $0.status != .completed && $0.status != .cancelled && $0.isMine }
        return open.first { $0.status == .in_progress } ?? open.first { $0.scheduledOn == Day.text(.now) }
            ?? open.filter { $0.scheduledOn == nil }.max { $0.createdAt < $1.createdAt }
    }

    func routes() async throws -> [RouteSummaryDto] {
        store.values.filter(\.isMine).sorted { $0.createdAt > $1.createdAt }.map(\.summary)
    }

    func route(_ id: String) async throws -> RouteDto {
        guard let r = store[id] else { throw APIError(code: "NOT_FOUND") }
        return r
    }

    func createRoute(name: String?, start: LatLng, label: String) async throws -> RouteDto {
        let r = RouteDto(id: UUID().uuidString.lowercased(), name: name ?? String(localized: "Ruta de hoy"), status: .draft, optimizationMode: settings.defaultMode,
                         returnToStart: false, start: .init(label: label, lat: start.lat, lng: start.lng),
                         deliveriesTotal: 0, deliveriesDone: 0, deliveriesFailed: 0, createdAt: iso.string(from: Date()),
                         vehicle: .init(type: myVehicle.type, truck: myVehicle.truck), deliveries: [])
        store[r.id] = r
        return r
    }

    func deleteRoute(_ id: String) async throws { store[id] = nil }

    func updateDetails(_ routeId: String, _ d: DeliveryDto, phone: String?, notes: String?, size: PackageSize?, window: TimeWindow, load: StopLoad?) async throws -> RouteDto {
        guard var r = store[routeId], let i = r.deliveries.firstIndex(where: { $0.id == d.id }) else { throw APIError(code: "NOT_FOUND") }
        r.deliveries[i].phone = phone; r.deliveries[i].notes = notes; r.deliveries[i].packageSize = size
        if r.deliveries[i].window != window { r.plan?.stale = true }
        r.deliveries[i].timeWindowStart = window.start; r.deliveries[i].timeWindowEnd = window.end
        if let load { r.deliveries[i].parcels = load.parcels; r.deliveries[i].skills = load.skills }
        store[routeId] = r
        return r
    }

    func updateStart(_ routeId: String, start: LatLng, label: String) async throws -> RouteDto {
        guard var r = store[routeId] else { throw APIError(code: "NOT_FOUND") }
        r.start = .init(label: label, lat: start.lat, lng: start.lng)
        r.plan?.stale = true
        store[routeId] = r
        return r
    }

    func addDelivery(_ routeId: String, _ d: NewDelivery) async throws -> RouteDto {
        guard var r = store[routeId] else { throw APIError(code: "NOT_FOUND") }
        r.deliveries.append(Self.delivery(routeId: routeId, d))
        r.deliveries = r.deliveries.map { var x = $0; x.sequence = nil; return x }
        r.plan?.stale = true
        r.deliveriesTotal = r.deliveries.count
        store[routeId] = r
        return r
    }

    func removeDelivery(_ routeId: String, _ deliveryId: String) async throws -> RouteDto {
        guard var r = store[routeId] else { throw APIError(code: "NOT_FOUND") }
        r.deliveries.removeAll { $0.id == deliveryId }
        r.deliveriesTotal = r.deliveries.count
        store[routeId] = r
        return r
    }

    func optimize(_ routeId: String, mode: OptimizationMode, position: LatLng?, first: String?, keepOrder: Bool) async throws -> OptimizeResultDto {
        guard var r = store[routeId] else { throw APIError(code: "NOT_FOUND") }
        let open = r.deliveries.filter { $0.status.isOpen && $0.coordinate != nil }
        guard !open.isEmpty else { throw APIError(code: "NO_DELIVERIES") }
        let origin = position ?? LatLng(lat: r.start.lat ?? startPoint.lat, lng: r.start.lng ?? startPoint.lng)
        let pts = open.map { LatLng(lat: $0.lat!, lng: $0.lng!) }

        let baseline = Self.length(origin, Array(pts.indices), pts)
        let chosen = open.firstIndex { $0.id == first }
        var order: [Int]
        if keepOrder {
            order = pts.indices.sorted { (open[$0].sequence ?? .max, $0) < (open[$1].sequence ?? .max, $1) }
            if let chosen { order.removeAll { $0 == chosen }; order.insert(chosen, at: 0) }
        } else {
            // The rest is planned from the stop the driver chose, when there is one.
            let from = chosen.map { pts[$0] } ?? origin
            order = Self.nearestNeighbour(from, pts).filter { $0 != chosen }
            // Urgent first, like the server solver's priority handling.
            order.sort { (open[$0].priority == .urgent ? 0 : 1) < (open[$1].priority == .urgent ? 0 : 1) }
            order = (chosen.map { [$0] } ?? []) + Self.twoOpt(from, order, pts)
        }
        let optimized = Self.length(origin, order, pts)

        let doneCount = r.deliveries.filter { !$0.status.isOpen }.count
        var clock = Date()
        var prev = origin
        for (rank, idx) in order.enumerated() {
            let dist = Self.roadM(prev, pts[idx])
            let secs = dist / (38_000.0 / 3600)
            clock = clock.addingTimeInterval(secs)
            if let from = Self.time(open[idx].timeWindowStart), clock < from, Self.time(open[idx].timeWindowEnd).map({ $0 > Date() }) ?? true { clock = from }
            if let i = r.deliveries.firstIndex(where: { $0.id == open[idx].id }) {
                r.deliveries[i].sequence = doneCount + rank + 1
                r.deliveries[i].legDistanceM = dist
                r.deliveries[i].legDurationS = secs
                r.deliveries[i].etaAt = iso.string(from: clock)
                r.deliveries[i].windowViolated = Self.time(open[idx].timeWindowEnd).map { clock > $0 } ?? false
            }
            clock = clock.addingTimeInterval(Double(settings.serviceTimeS))
            prev = pts[idx]
        }
        let speed = 38_000.0 / 3600
        let tot = PlanTotals(distanceM: optimized, drivingS: optimized / speed, durationS: optimized / speed + Double(order.count * settings.serviceTimeS))
        let base = PlanTotals(distanceM: baseline, drivingS: baseline / speed, durationS: baseline / speed + Double(order.count * settings.serviceTimeS))
        r.plan = RoutePlanDto(geometry: nil, totals: tot, remaining: tot, comparison: .init(baseline: base, optimized: tot), stale: false)
        r.plannedDistanceM = optimized
        r.plannedDurationS = tot.durationS
        r.baselineDistanceM = baseline
        r.optimizationMode = mode
        if r.status == .draft { r.status = .planned }
        store[routeId] = r
        return OptimizeResultDto(route: r, savings: Savings(distanceM: max(0, baseline - optimized), durationS: max(0, (baseline - optimized) / speed)))
    }

    func start(_ routeId: String) async throws -> RouteDto {
        guard var r = store[routeId] else { throw APIError(code: "NOT_FOUND") }
        r.status = .in_progress
        r.startedAt = iso.string(from: Date())
        store[routeId] = r
        return r
    }

    func sendEvents(_ routeId: String, _ events: [ClientEvent]) async throws -> RouteDto {
        guard var r = store[routeId] else { throw APIError(code: "NOT_FOUND") }
        for e in events {
            guard let i = r.deliveries.firstIndex(where: { $0.id == e.deliveryId }) else { continue }
            switch e.type {
            case .delivery_completed: r.deliveries[i].status = .delivered; r.deliveries[i].deliveredAt = e.occurredAt
            case .delivery_failed: r.deliveries[i].status = .failed; r.deliveries[i].failureReason = e.reason
            case .delivery_skipped: r.deliveries[i].status = .skipped
            case .delivery_reset: r.deliveries[i].status = .pending
            case .delivery_next: r.moveToFront(r.deliveries[i].id)
            case .off_route_detected: break
            }
        }
        r.deliveriesDone = r.deliveries.filter { $0.status == .delivered }.count
        r.deliveriesFailed = r.deliveries.filter { $0.status == .failed }.count
        store[routeId] = r
        return r
    }

    func complete(_ routeId: String) async throws -> RouteDto {
        guard var r = store[routeId] else { throw APIError(code: "NOT_FOUND") }
        for i in r.deliveries.indices where r.deliveries[i].status.isOpen { r.deliveries[i].status = .skipped }
        r.status = .completed
        r.completedAt = iso.string(from: Date())
        store[routeId] = r
        return r
    }

    func recognize(text: String, confidence: Double?, allowAi: Bool) async throws -> RecognitionResult {
        let (fields, conf) = LabelParser.parse(text)
        let query = [fields.street, fields.number, fields.postalCode, fields.city, "España"].compactMap { $0 }.joined(separator: " ")
        let geo = fields.street == nil ? try? await geocode(query: query)
            : try? await geocode(AddressFields(street: fields.street ?? "", number: fields.number, postalCode: fields.postalCode, city: fields.city))
        return RecognitionResult(fields: fields, confidence: conf, usedAi: false, aiSuggested: conf < 0.6, geocode: geo, warnings: [])
    }

    func geocode(query: String) async throws -> GeocodeResponse {
        let marks = (try? await CLGeocoder().geocodeAddressString(query, in: nil, preferredLocale: Locale(identifier: "es_ES"))) ?? []
        let cands = marks.compactMap { m -> GeocodeCandidate? in
            guard let loc = m.location else { return nil }
            let street = m.thoroughfare
            let formatted = [street.map { s in [s, m.subThoroughfare].compactMap { $0 }.joined(separator: ", ") }, [m.postalCode, m.locality].compactMap { $0 }.joined(separator: " ")]
                .compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: ", ")
            return GeocodeCandidate(formattedAddress: formatted.isEmpty ? query : formatted, street: street, number: m.subThoroughfare,
                                    postalCode: m.postalCode, city: m.locality, province: m.subAdministrativeArea, country: m.isoCountryCode ?? "ES",
                                    lat: loc.coordinate.latitude, lng: loc.coordinate.longitude, score: m.subThoroughfare != nil ? 0.9 : 0.6, corrections: [])
        }
        return GeocodeResponse(status: cands.isEmpty ? "not_found" : "ok", best: cands.first, candidates: cands, messages: [])
    }

    /// Apple's geocoder answers with the town when it doesn't know the street: that is not the address.
    func geocode(_ a: AddressFields) async throws -> GeocodeResponse {
        let res = try await geocode(query: [a.street, a.number, a.postalCode, a.city, "España"].compactMap { $0 }.joined(separator: " "))
        let wanted = Set(AddressWords.of(a.street))
        let hits = res.candidates.filter { c in
            guard let s = c.street else { return false }
            return wanted.isEmpty || wanted.isSubset(of: AddressWords.of(s))
        }.map { c -> GeocodeCandidate in
            guard let n = a.number, c.number != n else { return c }
            var c = c
            c.issues = [c.number == nil ? "number_missing" : "number_mismatch"]
            return c
        }
        return GeocodeResponse(status: hits.first.map { $0.isApproximate ? "needs_review" : "ok" } ?? "not_found", best: hits.first, candidates: hits, messages: [])
    }

    func stats() async throws -> StatsDto {
        let all = store.values.flatMap(\.deliveries)
        let done = all.filter { $0.status == .delivered }.count
        let failed = all.filter { $0.status == .failed }.count
        let saved = store.values.reduce(0.0) { $0 + max(0, ($1.baselineDistanceM ?? 0) - ($1.plannedDistanceM ?? 0)) } / 1000
        return StatsDto(routes: store.count, deliveriesDone: done, deliveriesFailed: failed, deliveriesSkipped: all.filter { $0.status == .skipped }.count,
                        successRate: done + failed > 0 ? Double(done) / Double(done + failed) : nil,
                        distanceKm: store.values.reduce(0.0) { $0 + ($1.plannedDistanceM ?? 0) } / 1000, timeOnRouteS: 0,
                        kmPerDelivery: nil, savedDistanceKm: saved, savedDurationS: saved / 38 * 3600, savedFuelL: saved * 0.065)
    }

    func config() async throws -> PublicConfigDto {
        var types = VehicleType.allCases.filter { $0 != .truck }  // its directions only exist on the server
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("-demoTruck") { types = VehicleType.allCases }
        #endif
        return PublicConfigDto(authProvider: "demo", aiProvider: nil, maxStops: 150, vehicles: types, fleet: fleet.enabled)
    }
    func vehicle() async throws -> VehicleDto? { myVehicle }
    func saveVehicle(_ v: VehicleDto) async throws -> VehicleDto { myVehicle = v; return v }
    func updateVehicle(_ routeId: String) async throws -> RouteDto {
        guard var r = store[routeId] else { throw APIError(code: "NOT_FOUND") }
        let v = RouteVehicle(type: myVehicle.type, truck: myVehicle.truck)
        if r.vehicle ?? .init(type: .car) != v { r.plan?.stale = true }
        r.vehicle = v
        store[routeId] = r
        return r
    }
    func places() async throws -> [SavedPlaceDto] { myPlaces }
    func savePlace(_ p: SavedPlaceDto) async throws -> SavedPlaceDto {
        var p = p
        if p.id.isEmpty { p.id = UUID().uuidString.lowercased() }
        myPlaces.removeAll { $0.id == p.id }
        myPlaces.append(p)
        return p
    }
    func deletePlace(_ id: String) async throws { myPlaces.removeAll { $0.id == id } }
    func directions(from: LatLng, to: LatLng, routeId: String?) async throws -> DirectionsDto {
        #if DEBUG
        // Stands in for the server in the GPS tests, with the public OpenStreetMap router.
        if ProcessInfo.processInfo.arguments.contains("-demoTruck") {
            struct Osrm: Decodable {
                struct Route: Decodable { var distance: Double; var duration: Double; var geometry: String; var legs: [Leg] }
                struct Leg: Decodable { var steps: [Step] }
                struct Step: Decodable { var name: String; var distance: Double; var maneuver: Maneuver }
                struct Maneuver: Decodable { var type: String; var modifier: String?; var exit: Int?; var location: [Double] }
                var routes: [Route]
            }
            let url = URL(string: "https://router.project-osrm.org/route/v1/driving/\(from.lng),\(from.lat);\(to.lng),\(to.lat)?overview=full&geometries=polyline&steps=true")!
            let r = try JSONDecoder().decode(Osrm.self, from: try await URLSession.shared.data(from: url).0).routes[0]
            return DirectionsDto(distanceM: r.distance, durationS: r.duration, geometry: r.geometry, steps: r.legs.flatMap(\.steps).map {
                .init(type: $0.maneuver.type, modifier: $0.maneuver.modifier, road: $0.name, exit: $0.maneuver.exit, distanceM: $0.distance, lat: $0.maneuver.location[1], lng: $0.maneuver.location[0])
            })
        }
        #endif
        throw APIError(code: "OFFLINE")
    }

    func updateSettings(_ s: SettingsDto) async throws { settings = s }
    func deleteAccount() async throws { store = [:] }
    func syncPurchase(signedTransaction: String) async throws {}

    // MARK: - helpers

    /// "14:30" of today.
    static func time(_ hhmm: String?) -> Date? {
        let p = (hhmm ?? "").split(separator: ":").compactMap { Int($0) }
        return p.count == 2 ? Calendar.current.date(bySettingHour: p[0], minute: p[1], second: 0, of: .now) : nil
    }

    static func haversine(_ a: LatLng, _ b: LatLng) -> Double {
        let r = 6_371_000.0, dLat = (b.lat - a.lat) * .pi / 180, dLng = (b.lng - a.lng) * .pi / 180
        let h = sin(dLat / 2) * sin(dLat / 2) + cos(a.lat * .pi / 180) * cos(b.lat * .pi / 180) * sin(dLng / 2) * sin(dLng / 2)
        return 2 * r * asin(min(1, sqrt(h)))
    }
    static func roadM(_ a: LatLng, _ b: LatLng) -> Double { haversine(a, b) * 1.3 }

    static func length(_ origin: LatLng, _ order: [Int], _ pts: [LatLng]) -> Double {
        var prev = origin, total = 0.0
        for i in order { total += roadM(prev, pts[i]); prev = pts[i] }
        return total
    }

    static func nearestNeighbour(_ origin: LatLng, _ pts: [LatLng]) -> [Int] {
        var left = Set(pts.indices), order: [Int] = [], cur = origin
        while let next = left.min(by: { roadM(cur, pts[$0]) < roadM(cur, pts[$1]) }) {
            order.append(next); left.remove(next); cur = pts[next]
        }
        return order
    }

    static func twoOpt(_ origin: LatLng, _ order: [Int], _ pts: [LatLng]) -> [Int] {
        var best = order, improved = true
        while improved {
            improved = false
            for i in 0..<max(0, best.count - 1) {
                for j in (i + 1)..<best.count {
                    var cand = best
                    cand[i...j].reverse()
                    if length(origin, cand, pts) + 1 < length(origin, best, pts) { best = cand; improved = true }
                }
            }
        }
        return best
    }

    static func delivery(routeId: String, _ d: NewDelivery) -> DeliveryDto {
        DeliveryDto(id: UUID().uuidString.lowercased(), routeId: routeId, recipientName: d.recipientName, phone: d.phone, street: d.street,
                    number: d.number, complement: d.complement, postalCode: d.postalCode, city: d.city, province: d.province,
                    country: d.country, formattedAddress: d.formattedAddress, lat: d.lat, lng: d.lng, notes: d.notes,
                    priority: d.priority, packageSize: d.packageSize, timeWindowStart: d.timeWindowStart, timeWindowEnd: d.timeWindowEnd, status: .pending,
                    failureReason: nil, sequence: nil, legDistanceM: nil, legDurationS: nil, etaAt: nil, windowViolated: false, deliveredAt: nil,
                    parcels: d.parcels, skills: d.skills)
    }

    static func sampleRoute(start: LatLng) -> RouteDto {
        let id = "demo-route"
        let rows: [(String, String, String, String?, String, String, Double, Double, Priority)] = [
            ("Juan García", "Calle San Miguel", "15", "2ºB", "29620", "Torremolinos", 36.6237, -4.5003, .normal),
            ("María López", "Avenida de Andalucía", "12", nil, "29007", "Málaga", 36.7177, -4.4296, .normal),
            ("Pedro Fernández", "Calle Carretería", "50", nil, "29008", "Málaga", 36.7230, -4.4232, .normal),
            ("Ana Silva", "Avenida Antonio Machado", "30", "Local 2", "29630", "Benalmádena", 36.5960, -4.5170, .normal),
            ("Lucía Romero", "Calle Real", "40", nil, "29130", "Alhaurín de la Torre", 36.6630, -4.5610, .urgent),
            ("Carlos Ruiz", "Paseo Marítimo Rey de España", "1", nil, "29640", "Fuengirola", 36.5420, -4.6200, .normal),
            ("Elena Torres", "Avenida Palma de Mallorca", "20", "1ºA", "29620", "Torremolinos", 36.6205, -4.4990, .normal),
            ("Javier Moreno", "Calle Cauce", "10", nil, "29620", "Torremolinos", 36.6290, -4.4990, .normal),
            ("Sofía Navarro", "Avenida Jesús Santos Rein", "2", nil, "29640", "Fuengirola", 36.5400, -4.6230, .high),
            ("Diego Castillo", "Calle Hilera", "8", nil, "29007", "Málaga", 36.7125, -4.4330, .normal),
            ("Marta Gil", "Avenida Gamonal", "5", nil, "29631", "Benalmádena", 36.5990, -4.5270, .normal),
            ("Pablo Ortega", "Calle Mauricio Moro Pareto", "2", nil, "29006", "Málaga", 36.7140, -4.4380, .normal),
        ]
        var count = rows.count
        #if DEBUG
        let wanted = UserDefaults.standard.integer(forKey: "demoStops")  // a route that fits in the free plan, for tests
        if wanted > 0 { count = wanted }
        #endif
        let deliveries = rows.prefix(count).map { r in
            delivery(routeId: id, NewDelivery(recipientName: r.0, street: r.1, number: r.2, complement: r.3, postalCode: r.4, city: r.5,
                                              formattedAddress: "\(r.1), \(r.2), \(r.4) \(r.5)", lat: r.6, lng: r.7, priority: r.8))
        }
        return RouteDto(id: id, name: "Costa del Sol", status: .draft, optimizationMode: .balanced, returnToStart: false,
                        start: .init(label: "Plaza Costa del Sol, Torremolinos", lat: start.lat, lng: start.lng),
                        deliveriesTotal: deliveries.count, deliveriesDone: 0, deliveriesFailed: 0,
                        createdAt: ISO8601DateFormatter().string(from: Date()), deliveries: deliveries)
    }
}
