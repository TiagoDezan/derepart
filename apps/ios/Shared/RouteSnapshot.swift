import ActivityKit
import Foundation

/// What the widgets and the Live Activity show. The Lock Screen is public, so it holds the
/// addresses the driver needs and nothing else: no recipient names, phones or notes.
struct RouteSnapshot: Codable, Hashable {
    enum Phase: String, Codable { case planning, driving, finished }

    struct Stop: Codable, Hashable {
        /// "Calle Real, 40" — without the flat.
        var street: String
        var town: String
        var eta: Date?
        /// "14:00", when it has to be delivered before a time.
        var deadline: String?
        var urgent = false
    }

    var phase: Phase
    var total: Int
    var done: Int
    var next: Stop?
    var upcoming: [Stop] = []
    /// Estimated arrival at the last stop.
    var end: Date?

    var remaining: Int { max(0, total - done) }
    var progress: Double { total > 0 ? min(1, Double(done) / Double(total)) : 0 }

    // MARK: - Shared with the extension

    static let appGroup = "group.app.rutea.ios"
    private static let key = "route.snapshot"

    static func load() -> RouteSnapshot? {
        UserDefaults(suiteName: appGroup)?.data(forKey: key).flatMap { try? JSONDecoder().decode(RouteSnapshot.self, from: $0) }
    }

    static func save(_ s: RouteSnapshot?) {
        let d = UserDefaults(suiteName: appGroup)
        if let s, let data = try? JSONEncoder().encode(s) { d?.set(data, forKey: key) } else { d?.removeObject(forKey: key) }
    }
}

struct RouteActivityAttributes: ActivityAttributes {
    typealias ContentState = RouteSnapshot
    var routeId: String
}

/// Links from the widgets and the Live Activity into the app.
enum AppLink: String {
    case route, navigate, scan

    var url: URL { URL(string: "rutea://\(rawValue)")! }

    init?(url: URL) {
        guard url.scheme == "rutea", let host = url.host() else { return nil }
        self.init(rawValue: host)
    }
}
