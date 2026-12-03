import CoreLocation
import Foundation

enum Fmt {
    static let es = Locale(identifier: "es_ES")

    /// "850 m" · "12,4 km"
    static func distance(_ meters: Double?) -> String {
        guard let meters else { return "—" }
        if meters < 1000 { return "\(Int(meters.rounded())) m" }
        let km = meters / 1000
        return km.formatted(.number.precision(.fractionLength(km < 100 ? 1 : 0)).locale(es)) + " km"
    }

    /// "16 min" · "2 h 10"
    static func duration(_ seconds: Double?) -> String {
        guard let seconds else { return "—" }
        let mins = Int((seconds / 60).rounded())
        if mins < 60 { return "\(mins) min" }
        return "\(mins / 60) h \(String(format: "%02d", mins % 60))"
    }

    static func time(_ iso: String?) -> String {
        guard let iso, let date = parse(iso) else { return "—" }
        return date.formatted(.dateTime.hour().minute().locale(es))
    }

    static func time(_ date: Date) -> String { date.formatted(.dateTime.hour().minute().locale(es)) }

    static func day(_ iso: String?) -> String {
        guard let iso, let date = parse(iso) else { return "" }
        return date.formatted(.dateTime.day().month(.wide).locale(es))
    }

    static func today() -> String {
        Date().formatted(.dateTime.weekday(.wide).day().month(.wide).locale(es)).capitalizedFirst
    }

    static func parse(_ iso: String) -> Date? {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = f.date(from: iso) { return d }
        f.formatOptions = [.withInternetDateTime]
        return f.date(from: iso)
    }
}

extension String {
    var capitalizedFirst: String { prefix(1).uppercased() + dropFirst() }
}

/// Google encoded polyline (precision 5), as returned in RoutePlanDto.geometry.
enum Polyline {
    static func decode(_ encoded: String, precision: Double = 1e5) -> [CLLocationCoordinate2D] {
        var coords: [CLLocationCoordinate2D] = []
        let bytes = Array(encoded.utf8)
        var index = 0, lat = 0, lng = 0
        func next() -> Int? {
            var result = 0, shift = 0
            while index < bytes.count {
                let b = Int(bytes[index]) - 63
                index += 1
                result |= (b & 0x1F) << shift
                shift += 5
                if b < 0x20 { return (result & 1) != 0 ? ~(result >> 1) : (result >> 1) }
            }
            return nil
        }
        while index < bytes.count {
            guard let dLat = next(), let dLng = next() else { break }
            lat += dLat
            lng += dLng
            coords.append(.init(latitude: Double(lat) / precision, longitude: Double(lng) / precision))
        }
        return coords
    }
}
