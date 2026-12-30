import CoreLocation
import Foundation

// Mirrors packages/shared/src/dto.ts and domain.ts. Raw values are persisted by the API: keep them stable.

enum OptimizationMode: String, Codable, CaseIterable, Identifiable {
    case fastest, economic, balanced
    var id: String { rawValue }
    var label: String {
        switch self {
        case .fastest: String(localized: "Rápida")
        case .economic: String(localized: "Económica")
        case .balanced: String(localized: "Equilibrada")
        }
    }
    var detail: String {
        switch self {
        case .fastest: String(localized: "Menos tiempo total")
        case .economic: String(localized: "Menos km y combustible")
        case .balanced: String(localized: "Evita rutas complicadas que ahorran solo un minuto")
        }
    }
}

enum RouteStatus: String, Codable {
    case draft, planned, in_progress, completed, cancelled
    var label: String {
        switch self {
        case .draft: String(localized: "Borrador")
        case .planned: String(localized: "Planificada")
        case .in_progress: String(localized: "En curso")
        case .completed: String(localized: "Terminada")
        case .cancelled: String(localized: "Cancelada")
        }
    }
}

enum DeliveryStatus: String, Codable {
    case pending, en_route, delivered, failed, skipped
    var isOpen: Bool { self == .pending || self == .en_route }
    var label: String {
        switch self {
        case .pending: String(localized: "Pendiente")
        case .en_route: String(localized: "En camino")
        case .delivered: String(localized: "Entregado")
        case .failed: String(localized: "No entregado")
        case .skipped: String(localized: "Saltado")
        }
    }
}

enum Priority: String, Codable, CaseIterable {
    case normal, high, urgent
    var label: String {
        switch self {
        case .normal: String(localized: "Normal")
        case .high: String(localized: "Alta")
        case .urgent: String(localized: "Urgente")
        }
    }
}

/// Parcel size, so the driver knows what to look for in the van.
enum PackageSize: String, Codable, CaseIterable, Identifiable {
    case letter, small, medium, large, xl
    var id: String { rawValue }
    var label: String {
        switch self {
        case .letter: String(localized: "Carta")
        case .small: String(localized: "Pequeño")
        case .medium: String(localized: "Mediano")
        case .large: String(localized: "Grande")
        case .xl: String(localized: "Extra grande")
        }
    }
    var short: String {
        switch self {
        case .letter: String(localized: "Carta")
        case .small: "S"
        case .medium: "M"
        case .large: "L"
        case .xl: "XL"
        }
    }
    var icon: String {
        switch self {
        case .letter: "envelope.fill"
        default: "shippingbox.fill"
        }
    }
}

enum FailureReason: String, Codable, CaseIterable, Identifiable {
    case absent, wrong_address, refused, closed, other
    var id: String { rawValue }
    var label: String {
        switch self {
        case .absent: String(localized: "Cliente ausente")
        case .wrong_address: String(localized: "Dirección incorrecta")
        case .refused: String(localized: "Rechazado")
        case .closed: String(localized: "Establecimiento cerrado")
        case .other: String(localized: "Otro motivo")
        }
    }
}

enum NavApp: String, Codable, CaseIterable, Identifiable {
    /// rutea: the GPS inside the app.
    case rutea, google, waze, apple, geo
    var id: String { rawValue }
    var label: String {
        switch self {
        case .rutea: "Rutea"
        case .google: "Google Maps"
        case .waze: "Waze"
        case .apple: "Apple Maps"
        case .geo: "Apple Maps"
        }
    }
}

struct LatLng: Codable, Hashable {
    var lat: Double
    var lng: Double
    var coordinate: CLLocationCoordinate2D { .init(latitude: lat, longitude: lng) }
}

struct UserDto: Codable { var id: String; var name: String; var email: String; var orgId: String }

struct SettingsDto: Codable {
    var defaultMode: OptimizationMode
    var navApp: NavApp
    var serviceTimeS: Int
    var allowAiImages: Bool
    var retentionDays: Int
}

struct MeDto: Codable {
    var user: UserDto
    var settings: SettingsDto
    var token: String?
}

struct DeliveryDto: Codable, Identifiable, Hashable {
    var id: String
    var routeId: String
    var recipientName: String?
    var phone: String?
    var street: String?
    var number: String?
    var complement: String?
    var postalCode: String?
    var city: String?
    var province: String?
    var country: String
    var formattedAddress: String
    var lat: Double?
    var lng: Double?
    var notes: String?
    var priority: Priority
    var packageSize: PackageSize? = nil
    var timeWindowStart: String?
    var timeWindowEnd: String?
    var status: DeliveryStatus
    var failureReason: FailureReason?
    var sequence: Int?
    var legDistanceM: Double?
    var legDurationS: Double?
    var etaAt: String?
    var windowViolated: Bool
    var deliveredAt: String?
    var parcels: Int? = nil
    var skills: [String]? = nil
    /// Only on company routes.
    var door: DoorDto? = nil
    var proof: SharedProofDto? = nil

    var coordinate: CLLocationCoordinate2D? {
        guard let lat, let lng else { return nil }
        return .init(latitude: lat, longitude: lng)
    }

    /// "Calle Real, 40": without name or flat, for the Lock Screen and the GPS voice.
    var streetLine: String {
        street.map { [$0, number].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: ", ") } ?? formattedAddress
    }

    /// "Calle Real, 40, 2ºB"
    var line1: String {
        guard let street else { return formattedAddress }
        return [street, number, complement].compactMap { ($0?.isEmpty == false) ? $0 : nil }.joined(separator: ", ")
    }

    /// "29130 Alhaurín de la Torre"
    var line2: String {
        [postalCode, city].compactMap { ($0?.isEmpty == false) ? $0 : nil }.joined(separator: " ")
    }
}

struct PlanTotals: Codable, Hashable { var distanceM: Double; var drivingS: Double; var durationS: Double }

struct RoutePlanDto: Codable, Hashable {
    var geometry: String?
    var totals: PlanTotals
    var remaining: PlanTotals
    var comparison: Comparison?
    var stale: Bool
    struct Comparison: Codable, Hashable { var baseline: PlanTotals; var optimized: PlanTotals }
}

struct RouteStart: Codable, Hashable { var label: String?; var lat: Double?; var lng: Double? }

struct RouteSummaryDto: Codable, Identifiable, Hashable {
    var id: String
    var name: String
    var status: RouteStatus
    var optimizationMode: OptimizationMode
    var deliveriesTotal: Int
    var deliveriesDone: Int
    var deliveriesFailed: Int
    var plannedDistanceM: Double?
    var plannedDurationS: Double?
    var baselineDistanceM: Double?
    var createdAt: String
    var startedAt: String? = nil
    var completedAt: String?
    var company: NamedRef? = nil
    var driver: NamedRef? = nil
    var scheduledOn: String? = nil
    var departTime: String? = nil
}

struct RouteDto: Codable, Identifiable, Hashable {
    var id: String
    var name: String
    var status: RouteStatus
    var optimizationMode: OptimizationMode
    var returnToStart: Bool
    var start: RouteStart
    var deliveriesTotal: Int
    var deliveriesDone: Int
    var deliveriesFailed: Int
    var plannedDistanceM: Double?
    var plannedDurationS: Double?
    var baselineDistanceM: Double?
    var baselineDurationS: Double?
    var createdAt: String
    var startedAt: String? = nil
    var completedAt: String? = nil
    var actualDistanceM: Double? = nil
    var vehicle: RouteVehicle? = nil
    var plan: RoutePlanDto?
    /// Set on the routes of a company; nil on the driver's own.
    var company: NamedRef? = nil
    /// nil in a company route nobody has yet.
    var driver: NamedRef? = nil
    /// "2026-12-30" and "08:30", for company routes.
    var scheduledOn: String? = nil
    var departTime: String? = nil
    var deliveries: [DeliveryDto]

    /// Planned order; stops without a place yet go last, in the order they were added (as the server sends them).
    var ordered: [DeliveryDto] {
        deliveries.enumerated().sorted { ($0.element.sequence ?? .max, $0.offset) < ($1.element.sequence ?? .max, $1.offset) }.map(\.element)
    }
    var current: DeliveryDto? {
        ordered.first { $0.status == .en_route } ?? ordered.first { $0.status == .pending }
    }
    var openCount: Int { deliveries.filter { $0.status.isOpen }.count }
    var isOptimized: Bool { deliveries.contains { $0.sequence != nil } }

    /// The driver goes to this stop now: it takes the first open place and the others move back one, in the
    /// same order (same rule as the server). Distances and times no longer hold until the route is measured again.
    mutating func moveToFront(_ id: String) {
        let open = ordered.filter(\.status.isOpen)
        guard let chosen = open.first(where: { $0.id == id }), chosen.id != current?.id else { return }
        var places = open.compactMap(\.sequence)
        var last = deliveries.compactMap(\.sequence).max() ?? 0
        while places.count < open.count { last += 1; places.append(last) }
        for (place, d) in zip(places, [chosen] + open.filter { $0.id != id }) {
            guard let i = deliveries.firstIndex(where: { $0.id == d.id }) else { continue }
            deliveries[i].sequence = place
            deliveries[i].status = d.id == id && status == .in_progress ? .en_route : .pending
            deliveries[i].legDistanceM = nil
            deliveries[i].legDurationS = nil
            deliveries[i].etaAt = nil
            deliveries[i].windowViolated = false
        }
        plan?.stale = true
    }
}

struct OptimizeResultDto: Codable { var route: RouteDto; var savings: Savings? }
struct Savings: Codable, Hashable { var distanceM: Double; var durationS: Double }

struct StatsDto: Codable {
    var routes: Int
    var deliveriesDone: Int
    var deliveriesFailed: Int
    var deliveriesSkipped: Int
    var successRate: Double?
    var distanceKm: Double
    var timeOnRouteS: Double
    var kmPerDelivery: Double?
    var savedDistanceKm: Double
    var savedDurationS: Double
    var savedFuelL: Double?
}

struct PublicConfigDto: Codable {
    var authProvider: String
    var aiProvider: String?
    var maxStops: Int
    var vehicles: [VehicleType]? = nil
    /// Companies can be created and joined on this server.
    var fleet: Bool? = nil
}

struct ParsedLabel: Codable, Hashable {
    var recipientName: String?
    var phone: String?
    var street: String?
    var number: String?
    var complement: String?
    var postalCode: String?
    var city: String?
    var province: String?
    var country: String
    var notes: String?
}

struct AddressCorrection: Codable, Hashable { var field: String; var from: String?; var to: String? }

struct GeocodeCandidate: Codable, Hashable {
    var formattedAddress: String
    var street: String?
    var number: String?
    var postalCode: String?
    var city: String?
    var province: String?
    var country: String
    var lat: Double
    var lng: Double
    var score: Double
    var issues: [String]? = nil
    var corrections: [AddressCorrection]

    /// The map point is not the door on the label: another number, only the street, or another place.
    var isApproximate: Bool {
        let far: Set<String> = ["number_mismatch", "number_missing", "low_precision", "street_mismatch", "city_mismatch", "province_mismatch"]
        return !far.isDisjoint(with: issues ?? [])
    }
}

struct GeocodeResponse: Codable, Hashable {
    var status: String
    var best: GeocodeCandidate?
    var candidates: [GeocodeCandidate]
    var messages: [String]
    /// When the address was not found: places close to it. Approximations, never the address itself.
    var nearby: [GeocodeCandidate]? = nil

    /// The official Spanish geocoder answers 0,0 for streets it has no position for: that is "not found".
    var withoutNullIsland: GeocodeResponse {
        func real(_ c: GeocodeCandidate) -> Bool { c.lat != 0 || c.lng != 0 }
        var r = self
        r.candidates = candidates.filter(real)
        r.nearby = nearby?.filter(real)
        if let b = best, !real(b) { r.best = nil; r.status = "not_found" }
        return r
    }
}

struct RecognitionResult: Codable, Hashable {
    var fields: ParsedLabel
    var confidence: Double
    var usedAi: Bool
    var aiSuggested: Bool
    /// AI would have helped but is not available right now.
    var aiUnavailable: Bool? = nil
    var geocode: GeocodeResponse?
    var warnings: [String]
}

/// Body of POST /api/routes/:id/deliveries.
struct NewDelivery: Codable, Hashable {
    var recipientName: String?
    var phone: String?
    var street: String
    var number: String?
    var complement: String?
    var postalCode: String?
    var city: String?
    var province: String?
    var country: String = "ES"
    var formattedAddress: String
    var lat: Double
    var lng: Double
    var notes: String?
    var priority: Priority = .normal
    var packageSize: PackageSize?
    var timeWindowStart: String?
    var timeWindowEnd: String?
    var source: String = "manual"
    var confidence: Double?
    var parcels: Int?
    var skills: [String]?
}

/// Client events, also queued offline (mirrors clientEventSchema).
struct ClientEvent: Codable, Identifiable, Hashable {
    enum Kind: String, Codable { case delivery_completed, delivery_failed, delivery_skipped, delivery_reset, off_route_detected
        /// The driver goes to this stop now, whatever the plan says.
        case delivery_next
    }
    var id: String = UUID().uuidString.lowercased()
    var type: Kind
    var deliveryId: String?
    var occurredAt: String = ISO8601DateFormatter().string(from: Date())
    var reason: FailureReason?
    var note: String?
}

extension RecognitionResult {
    /// Spanish notes for the confirmation sheet, built from the structured result (the API's own
    /// messages are in Portuguese, for the web app). Same rules as the Android app.
    func notes(skipNotFound: Bool = false) -> [String] {
        var out = warnings.filter { $0.hasPrefix(String(localized: "Sin conexión")) }
        let q = fields
        if out.isEmpty && geocode == nil && q.street != nil && !skipNotFound { out.append(String(localized: "No hemos podido localizar la dirección ahora. Puedes confirmarla en el mapa.")) }
        if confidence < 0.75 && out.isEmpty { out.append(String(localized: "Revisa esta dirección: puede que algún dato no se haya leído bien.")) }
        if let g = geocode {
            switch g.status {
            case "not_found": if !skipNotFound { out.append(String(localized: "No hemos encontrado esta dirección. Revisa el número y el código postal.")) }
            case "ambiguous": out.append(String(localized: "Hay más de una dirección posible. Revisa que sea la correcta."))
            default: break
            }
            if let c = g.best {
                for i in c.issues ?? [] {
                    switch i {
                    case "number_mismatch": out.append(String(localized: "No hemos encontrado el número \(q.number ?? ""); el punto más cercano es el nº \(c.number ?? ""). Revísalo en el mapa."))
                    case "number_missing": out.append(String(localized: "No hemos encontrado el número \(q.number ?? ""); el punto marca la calle."))
                    case "postal_code_mismatch": out.append(String(localized: "El código postal de la etiqueta (\(q.postalCode ?? "")) no coincide con el encontrado (\(c.postalCode ?? ""))."))
                    case "postal_code_invalid": out.append(String(localized: "El código postal parece incorrecto (en España tiene 5 cifras, p. ej. 29620)."))
                    case "province_mismatch": out.append(String(localized: "La dirección encontrada está en otra provincia. Revisa el código postal y la localidad."))
                    case "city_mismatch": out.append(String(localized: "La localidad «\(q.city ?? "")» no coincide con «\(c.city ?? "")»."))
                    case "street_mismatch": out.append(String(localized: "El nombre de la calle encontrada es bastante distinto del de la etiqueta."))
                    case "low_precision": out.append(String(localized: "Ubicación aproximada: confirma el punto en el mapa."))
                    default: break
                    }
                }
                if g.status == "ok" && c.corrections.contains(where: { $0.field != "number" }) {
                    out.append(String(localized: "Hemos corregido algunos datos de la dirección. Revísala antes de confirmar."))
                }
            }
        }
        var seen = Set<String>()
        return out.filter { seen.insert($0).inserted }
    }
}
