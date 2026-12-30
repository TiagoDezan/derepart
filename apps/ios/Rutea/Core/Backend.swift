import CoreLocation
import Foundation

/// What the app needs from the server. `RemoteBackend` talks to apps/api;
/// `DemoBackend` keeps everything on the device (demo mode, App Review, previews).
protocol Backend: FleetBackend, CompanyToolsBackend {
    func me() async throws -> MeDto
    func activeRoute() async throws -> RouteDto?
    func routes() async throws -> [RouteSummaryDto]
    func route(_ id: String) async throws -> RouteDto
    func createRoute(name: String?, start: LatLng, label: String) async throws -> RouteDto
    func deleteRoute(_ id: String) async throws
    func updateStart(_ routeId: String, start: LatLng, label: String) async throws -> RouteDto
    /// `load`: only for the stops of a company.
    func updateDetails(_ routeId: String, _ d: DeliveryDto, phone: String?, notes: String?, size: PackageSize?, window: TimeWindow, load: StopLoad?) async throws -> RouteDto
    func addDelivery(_ routeId: String, _ d: NewDelivery) async throws -> RouteDto
    func removeDelivery(_ routeId: String, _ deliveryId: String) async throws -> RouteDto
    /// `first`: the stop the driver wants to begin with. `keepOrder`: only measure the order as it is.
    func optimize(_ routeId: String, mode: OptimizationMode, position: LatLng?, first: String?, keepOrder: Bool) async throws -> OptimizeResultDto
    func start(_ routeId: String) async throws -> RouteDto
    func sendEvents(_ routeId: String, _ events: [ClientEvent]) async throws -> RouteDto
    func complete(_ routeId: String) async throws -> RouteDto
    func recognize(text: String, confidence: Double?, allowAi: Bool) async throws -> RecognitionResult
    func geocode(query: String) async throws -> GeocodeResponse
    /// Field by field: the server cross-checks number, postal code and town.
    func geocode(_ address: AddressFields) async throws -> GeocodeResponse
    func config() async throws -> PublicConfigDto
    /// The driver's own vehicle; nil when there is none yet.
    func vehicle() async throws -> VehicleDto?
    func saveVehicle(_ v: VehicleDto) async throws -> VehicleDto
    /// Plans the route for the driver's current vehicle from now on.
    func updateVehicle(_ routeId: String) async throws -> RouteDto
    func places() async throws -> [SavedPlaceDto]
    /// A new place when it has no id.
    func savePlace(_ p: SavedPlaceDto) async throws -> SavedPlaceDto
    func deletePlace(_ id: String) async throws
    func directions(from: LatLng, to: LatLng, routeId: String?) async throws -> DirectionsDto
    func stats() async throws -> StatsDto
    func updateSettings(_ s: SettingsDto) async throws
    func deleteAccount() async throws
    /// Sends a verified Rutea Pro transaction (JWS) so the server knows the plan.
    func syncPurchase(signedTransaction: String) async throws
}

/// An address typed by the driver.
struct AddressFields: Encodable, Hashable {
    var street: String
    var number: String?
    var postalCode: String?
    var city: String?
}

struct RemoteBackend: Backend {
    let api = APIClient.shared

    private struct ActiveWrapper: Decodable { var route: RouteDto? }
    private struct EventsResult: Decodable { var route: RouteDto }
    private struct CreateRoute: Encodable {
        var name: String?
        var start: Start
        var optimizationMode = "balanced"
        struct Start: Encodable { var lat: Double; var lng: Double; var label: String }
    }
    private struct Optimize: Encodable { var position: LatLng?; var optimizationMode: OptimizationMode; var firstDeliveryId: String?; var keepOrder: Bool }
    private struct Events: Encodable { var events: [ClientEvent] }
    private struct Complete: Encodable { var skipRemaining = true }
    private struct Recognize: Encodable { var text: String; var ocrConfidence: Double?; var allowAi: Bool }
    private struct Geocode: Encodable { var query: String }
    private struct Nothing: Encodable {}

    func me() async throws -> MeDto { try await api.get("/api/me") }
    func activeRoute() async throws -> RouteDto? { (try await api.get("/api/routes/active") as ActiveWrapper).route }
    func routes() async throws -> [RouteSummaryDto] { try await api.get("/api/routes") }
    func route(_ id: String) async throws -> RouteDto { try await api.get("/api/routes/\(id)") }
    func createRoute(name: String?, start: LatLng, label: String) async throws -> RouteDto {
        try await api.post("/api/routes", CreateRoute(name: name, start: .init(lat: start.lat, lng: start.lng, label: label)))
    }
    func deleteRoute(_ id: String) async throws { try await api.delete("/api/routes/\(id)") }
    private struct UpdateStart: Encodable { var start: CreateRoute.Start }
    /// Always sends the three fields, so clearing one (null / "") reaches the server.
    /// Priority and country go along because older servers reset them when they are missing.
    private struct UpdateDetails: Encodable {
        var phone: String?, notes: String?, packageSize: PackageSize?, priority: Priority, country: String, window: TimeWindow, load: StopLoad?
        enum CodingKeys: String, CodingKey { case phone, notes, packageSize, priority, country, timeWindowStart, timeWindowEnd, parcels, skills }
        func encode(to encoder: Encoder) throws {
            var c = encoder.container(keyedBy: CodingKeys.self)
            try c.encode(phone ?? "", forKey: .phone)
            try c.encode(notes ?? "", forKey: .notes)
            try c.encode(packageSize, forKey: .packageSize)
            try c.encode(priority, forKey: .priority)
            try c.encode(country, forKey: .country)
            try c.encode(window.start, forKey: .timeWindowStart)
            try c.encode(window.end, forKey: .timeWindowEnd)
            if let load { try c.encode(load.parcels, forKey: .parcels); try c.encode(load.skills, forKey: .skills) }
        }
    }
    func updateDetails(_ routeId: String, _ d: DeliveryDto, phone: String?, notes: String?, size: PackageSize?, window: TimeWindow, load: StopLoad?) async throws -> RouteDto {
        try await api.patch("/api/routes/\(routeId)/deliveries/\(d.id)", UpdateDetails(phone: phone, notes: notes, packageSize: size, priority: d.priority, country: d.country, window: window, load: load))
    }
    func updateStart(_ routeId: String, start: LatLng, label: String) async throws -> RouteDto {
        try await api.patch("/api/routes/\(routeId)", UpdateStart(start: .init(lat: start.lat, lng: start.lng, label: label)))
    }
    func addDelivery(_ routeId: String, _ d: NewDelivery) async throws -> RouteDto { try await api.post("/api/routes/\(routeId)/deliveries", d) }
    func removeDelivery(_ routeId: String, _ deliveryId: String) async throws -> RouteDto {
        try await api.deleteReturning("/api/routes/\(routeId)/deliveries/\(deliveryId)")
    }
    func optimize(_ routeId: String, mode: OptimizationMode, position: LatLng?, first: String?, keepOrder: Bool) async throws -> OptimizeResultDto {
        try await api.post("/api/routes/\(routeId)/optimize", Optimize(position: position, optimizationMode: mode, firstDeliveryId: first, keepOrder: keepOrder))
    }
    func start(_ routeId: String) async throws -> RouteDto { try await api.post("/api/routes/\(routeId)/start", Nothing()) }
    func sendEvents(_ routeId: String, _ events: [ClientEvent]) async throws -> RouteDto {
        (try await api.post("/api/routes/\(routeId)/events", Events(events: events)) as EventsResult).route
    }
    func complete(_ routeId: String) async throws -> RouteDto { try await api.post("/api/routes/\(routeId)/complete", Complete()) }
    func recognize(text: String, confidence: Double?, allowAi: Bool) async throws -> RecognitionResult {
        var r: RecognitionResult = try await api.post("/api/recognition/text", Recognize(text: text, ocrConfidence: confidence, allowAi: allowAi))
        r.geocode = r.geocode?.withoutNullIsland
        return r
    }
    func geocode(query: String) async throws -> GeocodeResponse {
        (try await api.post("/api/geocode", Geocode(query: query)) as GeocodeResponse).withoutNullIsland
    }
    func geocode(_ address: AddressFields) async throws -> GeocodeResponse {
        (try await api.post("/api/geocode", address) as GeocodeResponse).withoutNullIsland
    }
    func config() async throws -> PublicConfigDto { try await api.get("/api/config") }
    func vehicle() async throws -> VehicleDto? {
        let all: [VehicleDto] = try await api.get("/api/vehicles")
        return all.first(where: \.isDefault) ?? all.first
    }
    func saveVehicle(_ v: VehicleDto) async throws -> VehicleDto {
        v.id.isEmpty ? try await api.post("/api/vehicles", v) : try await api.put("/api/vehicles/\(v.id)", v)
    }
    /// null means "my own vehicle", so it has to be sent.
    private struct UpdateVehicle: Encodable {
        enum CodingKeys: String, CodingKey { case vehicleId }
        func encode(to encoder: Encoder) throws {
            var c = encoder.container(keyedBy: CodingKeys.self)
            try c.encodeNil(forKey: .vehicleId)
        }
    }
    func updateVehicle(_ routeId: String) async throws -> RouteDto { try await api.patch("/api/routes/\(routeId)", UpdateVehicle()) }
    func places() async throws -> [SavedPlaceDto] { try await api.get("/api/places") }
    func savePlace(_ p: SavedPlaceDto) async throws -> SavedPlaceDto {
        p.id.isEmpty ? try await api.post("/api/places", p) : try await api.put("/api/places/\(p.id)", p)
    }
    func deletePlace(_ id: String) async throws { try await api.delete("/api/places/\(id)") }
    private struct Directions: Encodable { var from: LatLng; var to: LatLng; var routeId: String? }
    func directions(from: LatLng, to: LatLng, routeId: String?) async throws -> DirectionsDto {
        try await api.post("/api/directions", Directions(from: from, to: to, routeId: routeId))
    }
    func stats() async throws -> StatsDto { try await api.get("/api/stats") }
    func updateSettings(_ s: SettingsDto) async throws { let _: APIClient.Empty = try await api.put("/api/me/settings", s) }
    func deleteAccount() async throws { try await api.delete("/api/me") }

    private struct PurchaseBody: Encodable { var signedTransaction: String }
    private struct PurchaseResult: Decodable { var pro: Bool }
    func syncPurchase(signedTransaction: String) async throws {
        let _: PurchaseResult = try await api.post("/api/billing/appstore", PurchaseBody(signedTransaction: signedTransaction))
    }
}
