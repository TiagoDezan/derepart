import CoreLocation
import UIKit

/// Sends the next stops, in Rutea's order, to another maps app. Only open stops are sent,
/// so opening it again after finishing a block sends the next one.
/// Waze is missing on purpose: its links take a single destination ("Navegar" covers it).
enum RouteExport: CaseIterable, Identifiable {
    case google, apple

    var id: Self { self }
    var label: String { self == .google ? "Google Maps" : "Apple Maps" }

    @MainActor static var available: [RouteExport] {
        // Apple Maps links take several stops since iOS 18.4.
        if #available(iOS 18.4, *) { return allCases }
        return [.google]
    }

    /// Stops per link. Google documents 9 waypoints + destination in its app and 3 + destination in a phone's browser.
    /// Apple documents no maximum: same size, to keep blocks manageable.
    @MainActor var blockSize: Int {
        self == .google && !UIApplication.shared.canOpenURL(URL(string: "comgooglemaps://")!) ? 4 : 10
    }

    @MainActor func block(_ r: RouteDto) -> [CLLocationCoordinate2D] {
        let open = r.ordered.filter { $0.status.isOpen }
        let current = r.current
        return ([current].compactMap { $0 } + open.filter { $0.id != current?.id }).compactMap(\.coordinate).prefix(blockSize).map { $0 }
    }

    /// Without origin, both apps start where the driver is.
    func url(_ stops: [CLLocationCoordinate2D], vehicle: VehicleType? = nil) -> URL? {
        let bike = vehicle == .bicycle
        let points = stops.map { "\($0.latitude),\($0.longitude)" }
        guard let last = points.last else { return nil }
        let middle = points.dropLast()
        var c: URLComponents
        switch self {
        case .google:
            c = URLComponents(string: "https://www.google.com/maps/dir/")!
            c.queryItems = [.init(name: "api", value: "1"), .init(name: "travelmode", value: bike ? "bicycling" : "driving"), .init(name: "destination", value: last)]
            if !middle.isEmpty { c.queryItems?.append(.init(name: "waypoints", value: middle.joined(separator: "|"))) }
        case .apple:
            c = URLComponents(string: "https://maps.apple.com/directions")!
            c.queryItems = [.init(name: "destination", value: last), .init(name: "mode", value: bike ? "cycling" : "driving")]
                + middle.map { .init(name: "waypoint", value: $0) }
        }
        return c.url
    }
}
