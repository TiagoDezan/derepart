import Foundation

/// What the driver goes in: it decides the roads, the times and the GPS.
enum VehicleType: String, Codable, CaseIterable, Identifiable {
    case car, motorbike, van, bicycle, truck, other
    var id: String { rawValue }

    /// A type added by the server later on must not break the route.
    init(from decoder: Decoder) throws {
        self = VehicleType(rawValue: try decoder.singleValueContainer().decode(String.self)) ?? .other
    }

    var label: String {
        switch self {
        case .car: String(localized: "Coche")
        case .motorbike: String(localized: "Moto")
        case .van: String(localized: "Furgoneta")
        case .bicycle: String(localized: "Bicicleta")
        case .truck: String(localized: "Camión")
        case .other: String(localized: "Otro")
        }
    }
    var icon: String {
        switch self {
        case .car: "car.fill"
        case .motorbike: if #available(iOS 18, *) { "motorcycle.fill" } else { "scooter" }
        case .van: "suv.side.fill"
        case .bicycle: "bicycle"
        case .truck: "truck.box.fill"
        case .other: "ellipsis.circle.fill"
        }
    }
    /// Apple's directions are for cars: these get theirs from the server.
    var needsServerDirections: Bool { self == .truck || self == .bicycle }
}

/// nil: the usual size of a big truck.
struct TruckSize: Codable, Hashable {
    var heightM: Double?
    var widthM: Double?
    var lengthM: Double?
    var weightT: Double?
}

struct VehicleDto: Codable, Hashable {
    var id: String = ""
    var name: String = "Mi vehículo"
    var type: VehicleType = .car
    var fuelConsumptionL100: Double?
    var fuelPriceEurL: Double?
    var truck: TruckSize?
    var isDefault: Bool = true
    var plate: String?
    var brand: String?
    var model: String?
    /// Parcels that fit.
    var capacity: Int?

    var identity: VehicleIdentity { .init(type: type, plate: plate, brand: brand, model: model, capacity: capacity) }
}

extension VehicleDto {
    /// The capacity goes also when it is empty: the server keeps the one it has when it isn't mentioned.
    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .id)
        try c.encode(name, forKey: .name)
        try c.encode(type, forKey: .type)
        try c.encodeIfPresent(fuelConsumptionL100, forKey: .fuelConsumptionL100)
        try c.encodeIfPresent(fuelPriceEurL, forKey: .fuelPriceEurL)
        try c.encodeIfPresent(truck, forKey: .truck)
        try c.encode(isDefault, forKey: .isDefault)
        try c.encodeIfPresent(plate, forKey: .plate)
        try c.encodeIfPresent(brand, forKey: .brand)
        try c.encodeIfPresent(model, forKey: .model)
        try c.encode(capacity, forKey: .capacity)
    }
}

/// The vehicle a route was planned for.
struct RouteVehicle: Codable, Hashable {
    var type: VehicleType
    var truck: TruckSize?
}

enum PlaceKind: String, Codable, CaseIterable, Identifiable {
    case warehouse, office, customer, home, other
    var id: String { rawValue }

    init(from decoder: Decoder) throws {
        self = PlaceKind(rawValue: try decoder.singleValueContainer().decode(String.self)) ?? .other
    }

    var label: String {
        switch self {
        case .warehouse: String(localized: "Almacén")
        case .office: String(localized: "Oficina")
        case .customer: String(localized: "Cliente habitual")
        case .home: String(localized: "Casa")
        case .other: String(localized: "Otro lugar")
        }
    }
    var icon: String {
        switch self {
        case .warehouse: "shippingbox.fill"
        case .office: "building.2.fill"
        case .customer: "person.fill"
        case .home: "house.fill"
        case .other: "mappin"
        }
    }
}

/// A warehouse, an office or an address the driver goes to often.
struct SavedPlaceDto: Codable, Hashable, Identifiable {
    var id: String = ""
    var kind: PlaceKind = .other
    var label: String
    var address: String
    var street: String?
    var number: String?
    var postalCode: String?
    var city: String?
    var province: String?
    var lat: Double
    var lng: Double

    var candidate: GeocodeCandidate {
        GeocodeCandidate(formattedAddress: address, street: street ?? address, number: number, postalCode: postalCode, city: city, province: province,
                         country: "ES", lat: lat, lng: lng, score: 1, corrections: [])
    }

    /// Ready for the confirmation sheet.
    var recognition: RecognitionResult {
        let c = candidate
        let fields = ParsedLabel(recipientName: kind == .customer ? label : nil, street: c.street, number: number, postalCode: postalCode, city: city, province: province, country: "ES")
        return RecognitionResult(fields: fields, confidence: 1, usedAi: false, aiSuggested: false,
                                 geocode: GeocodeResponse(status: "ok", best: c, candidates: [c], messages: []), warnings: [])
    }
}

extension SavedPlaceDto {
    init(_ p: FoundPlace) {
        let c = p.candidate
        self.init(label: p.isBusiness ? String(p.name.prefix(60)) : "", address: c.formattedAddress, street: c.street, number: c.number, postalCode: c.postalCode,
                  city: c.city, province: c.province, lat: c.lat, lng: c.lng)
    }

    /// nil when the stop has no place on the map.
    init?(_ d: DeliveryDto) {
        guard let lat = d.lat, let lng = d.lng else { return nil }
        self.init(kind: .customer, label: String((d.recipientName ?? "").prefix(60)), address: d.formattedAddress, street: d.street, number: d.number,
                  postalCode: d.postalCode, city: d.city, province: d.province, lat: lat, lng: lng)
    }
}

/// When a stop accepts the delivery, "HH:mm". Either end can be open.
struct TimeWindow: Hashable {
    var start: String?
    var end: String?

    var label: String? {
        switch (start, end) {
        case let (s?, e?): "\(s)–\(e)"
        case let (nil, e?): String(localized: "hasta las \(e)")
        case let (s?, nil): String(localized: "desde las \(s)")
        default: nil
        }
    }
}

extension DeliveryDto {
    var window: TimeWindow { TimeWindow(start: timeWindowStart, end: timeWindowEnd) }
    /// The plan gets there after the window closes.
    var isLate: Bool { status.isOpen && windowViolated }
}

/// POST /api/directions. Each step starts with its maneuver (OSRM vocabulary) and then runs along `road`.
struct DirectionsDto: Codable {
    struct Step: Codable {
        var type: String
        var modifier: String?
        var road: String?
        var exit: Int?
        var distanceM: Double
        var lat: Double
        var lng: Double

        /// nil when there is nothing to do: the road only changes its name, or the roundabout was already explained.
        var instruction: (text: String, icon: String)? {
            let road = road?.nilIfEmpty, m = modifier ?? "", left = m.hasSuffix("left")
            func onto(_ s: String) -> String { road.map { String(localized: "\(s) por \($0)", comment: "Turn right + onto + road") } ?? s }
            let icon = switch m {
            case "left", "sharp left": "arrow.turn.up.left"
            case "right", "sharp right": "arrow.turn.up.right"
            case "slight left": "arrow.up.left"
            case "slight right": "arrow.up.right"
            case "uturn": "arrow.uturn.down"
            default: "arrow.up"
            }
            let straight = String(localized: "Sigue recto")
            switch type {
            case "depart", "new name", "notification", "use lane", "exit roundabout", "exit rotary": return nil
            case "arrive": return (String(localized: "Llegas a tu destino"), "flag.checkered")
            case "roundabout", "rotary", "roundabout turn":
                return (onto(exit.map { String(localized: "En la rotonda, toma la salida \($0)") } ?? String(localized: "Continúa en la rotonda")), "arrow.counterclockwise")
            case "on ramp": return (onto(left ? String(localized: "Entra en la vía rápida por la izquierda") : String(localized: "Entra en la vía rápida por la derecha")), icon)
            case "off ramp": return (onto(left ? String(localized: "Toma la salida de la izquierda") : String(localized: "Toma la salida de la derecha")), icon)
            case "merge": return (onto(String(localized: "Incorpórate a la vía")), icon)
            case "fork" where m != "straight": return (onto(left ? String(localized: "Mantente a la izquierda") : String(localized: "Mantente a la derecha")), icon)
            default:
                switch m {
                case "": return nil
                case "uturn": return (onto(String(localized: "Cambia de sentido")), icon)
                case "straight": return type == "continue" ? nil : (onto(straight), icon)
                case "slight left": return (onto(String(localized: "Gira ligeramente a la izquierda")), icon)
                case "slight right": return (onto(String(localized: "Gira ligeramente a la derecha")), icon)
                default: return (onto(left ? String(localized: "Gira a la izquierda") : String(localized: "Gira a la derecha")), icon)
                }
            }
        }
    }

    var distanceM: Double
    var durationS: Double
    var geometry: String
    var steps: [Step]
}
