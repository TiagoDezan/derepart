import CoreLocation
import Foundation

// Mirrors packages/shared/src/dto.ts and domain.ts. Raw values are persisted by the API: keep them stable.

enum OptimizationMode: String, Codable, CaseIterable, Identifiable {
    case fastest, economic, balanced
    var id: String { rawValue }
    var label: String {
        switch self {
        case .fastest: "Rápida"
        case .economic: "Económica"
        case .balanced: "Equilibrada"
        }
    }
    var detail: String {
        switch self {
        case .fastest: "Menos tiempo total"
        case .economic: "Menos km y combustible"
        case .balanced: "Evita rutas complicadas que ahorran solo un minuto"
        }
    }
}

enum RouteStatus: String, Codable {
    case draft, planned, in_progress, completed, cancelled
    var label: String {
        switch self {
        case .draft: "Borrador"
        case .planned: "Planificada"
        case .in_progress: "En curso"
        case .completed: "Terminada"
        case .cancelled: "Cancelada"
        }
    }
}

enum DeliveryStatus: String, Codable {
    case pending, en_route, delivered, failed, skipped
    var isOpen: Bool { self == .pending || self == .en_route }
    var label: String {
        switch self {
        case .pending: "Pendiente"
        case .en_route: "En camino"
        case .delivered: "Entregado"
        case .failed: "No entregado"
        case .skipped: "Saltado"
        }
    }
}

enum Priority: String, Codable, CaseIterable {
    case normal, high, urgent
    var label: String {
        switch self {
        case .normal: "Normal"
        case .high: "Alta"
        case .urgent: "Urgente"
        }
    }
}

enum FailureReason: String, Codable, CaseIterable, Identifiable {
    case absent, wrong_address, refused, closed, other
    var id: String { rawValue }
    var label: String {
        switch self {
        case .absent: "Cliente ausente"
        case .wrong_address: "Dirección incorrecta"
        case .refused: "Rechazado"
        case .closed: "Establecimiento cerrado"
        case .other: "Otro motivo"
        }
    }
}

enum NavApp: String, Codable, CaseIterable, Identifiable {
    case google, waze, apple, geo
    var id: String { rawValue }
    var label: String {
        switch self {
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

    var coordinate: CLLocationCoordinate2D? {
        guard let lat, let lng else { return nil }
        return .init(latitude: lat, longitude: lng)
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
    var completedAt: String?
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
    var plan: RoutePlanDto?
    var deliveries: [DeliveryDto]

    var ordered: [DeliveryDto] { deliveries.sorted { ($0.sequence ?? .max, $0.id) < ($1.sequence ?? .max, $1.id) } }
    var current: DeliveryDto? {
        ordered.first { $0.status == .en_route } ?? ordered.first { $0.status == .pending }
    }
    var openCount: Int { deliveries.filter { $0.status.isOpen }.count }
    var isOptimized: Bool { deliveries.contains { $0.sequence != nil } }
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

struct PublicConfigDto: Codable { var authProvider: String; var aiProvider: String?; var maxStops: Int }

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
    var corrections: [AddressCorrection]
}

struct GeocodeResponse: Codable, Hashable {
    var status: String
    var best: GeocodeCandidate?
    var candidates: [GeocodeCandidate]
    var messages: [String]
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
    var timeWindowStart: String?
    var timeWindowEnd: String?
    var source: String = "manual"
    var confidence: Double?
}

/// Client events, also queued offline (mirrors clientEventSchema).
struct ClientEvent: Codable, Identifiable, Hashable {
    enum Kind: String, Codable { case delivery_completed, delivery_failed, delivery_skipped, delivery_reset, off_route_detected }
    var id: String = UUID().uuidString.lowercased()
    var type: Kind
    var deliveryId: String?
    var occurredAt: String = ISO8601DateFormatter().string(from: Date())
    var reason: FailureReason?
    var note: String?
}
