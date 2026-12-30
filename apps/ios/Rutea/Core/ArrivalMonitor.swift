import CoreLocation
import UIKit
import UserNotifications

/// While a route is being driven, notices when the driver reaches the next stop and asks how it went,
/// also with Waze or Maps in front. Positions are only compared here; they leave the phone only on a company
/// route and when the driver agreed to share them (see AppModel.moved).
@MainActor
final class ArrivalMonitor: NSObject {
    static let shared = ArrivalMonitor()
    static let category = "arrival"

    enum Action: String { case delivered, deliveredAndNavigate, failed }

    private let manager = CLLocationManager()
    private let center = UNUserNotificationCenter.current()
    private var route: RouteDto?
    private var running = false
    /// Stops already announced: one notification per stop.
    private var announced: Set<String> = []
    /// Where and when the driver last moved, to stop the GPS if a route is left open.
    private var lastMove: CLLocation?

    static var enabled: Bool { UserDefaults.standard.object(forKey: "arrivalAlerts") as? Bool ?? true }

    /// The driver said no to location or notifications: only the iPhone's Settings can change it.
    func isBlocked() async -> Bool {
        let denied: Set<CLAuthorizationStatus> = [.denied, .restricted]
        return denied.contains(manager.authorizationStatus) ? true : await center.notificationSettings().authorizationStatus == .denied
    }

    /// At app launch, so that a tap on the notification is received even if the app was closed.
    func setUp() {
        center.delegate = self
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
        manager.activityType = .automotiveNavigation
        manager.pausesLocationUpdatesAutomatically = false
        manager.showsBackgroundLocationIndicator = true
        center.setNotificationCategories([UNNotificationCategory(identifier: Self.category, actions: [
            UNNotificationAction(identifier: Action.deliveredAndNavigate.rawValue, title: String(localized: "Entregado y navegar a la siguiente"), options: .foreground),
            UNNotificationAction(identifier: Action.delivered.rawValue, title: String(localized: "Entregado")),
            UNNotificationAction(identifier: Action.failed.rawValue, title: String(localized: "No entregado"), options: .foreground),
        ], intentIdentifiers: [])])
    }

    /// Call on every change of the route and when the app comes to the front.
    func update(_ r: RouteDto?) {
        if r?.id != route?.id { announced = []; center.removeAllDeliveredNotifications() }
        route = r
        let closed = (r?.deliveries ?? []).filter { !$0.status.isOpen }.map(\.id)
        center.removeDeliveredNotifications(withIdentifiers: closed)
        announced.subtract(closed)  // a stop put back to pending can be announced again

        guard Self.enabled || AppModel.shared.isSharing, r?.status == .in_progress, r?.current != nil else { return stop() }
        // iOS only lets it start from the foreground; once running it goes on in the background.
        guard !running, UIApplication.shared.applicationState != .background else { return }
        start()
    }

    private func start() {
        running = true
        lastMove = nil
        Task {
            if Self.enabled { _ = try? await center.requestAuthorization(options: [.alert, .sound]) }
            guard running else { return }
            if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
            manager.allowsBackgroundLocationUpdates = true
            manager.startUpdatingLocation()
        }
    }

    private func stop() {
        guard running else { return }
        running = false
        manager.stopUpdatingLocation()
        manager.allowsBackgroundLocationUpdates = false
    }

    private func moved(to here: CLLocation) {
        guard running else { return }
        AppModel.shared.moved(to: here)
        if let last = lastMove, here.distance(from: last) < 200 {
            // Two hours in the same place: the route was left open. It starts again when the app is opened.
            if here.timestamp.timeIntervalSince(last.timestamp) > 2 * 3600 { return stop() }
        } else {
            lastMove = here
        }
        guard Self.enabled, let d = route?.current, !announced.contains(d.id), let c = d.coordinate,
              Arrival.reached(here, stop: CLLocation(latitude: c.latitude, longitude: c.longitude)) else { return }
        announced.insert(d.id)
        announce(d)
    }

    private func announce(_ d: DeliveryDto) {
        let n = UNMutableNotificationContent()
        n.title = String(localized: "Has llegado")
        // The Lock Screen is public: the address, never the name.
        n.body = [d.line1, d.city].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")
        n.sound = .default
        n.categoryIdentifier = Self.category
        n.userInfo = ["stop": d.id]
        center.add(UNNotificationRequest(identifier: d.id, content: n, trigger: nil))
    }
}

enum Arrival {
    /// Close enough and slow enough: driving past on the avenue is not arriving.
    static func reached(_ here: CLLocation, stop: CLLocation) -> Bool {
        guard here.horizontalAccuracy >= 0, here.horizontalAccuracy <= 65, here.timestamp.timeIntervalSinceNow > -30 else { return false }
        return here.distance(from: stop) <= 60 && here.speed < 4
    }
}

extension ArrivalMonitor: CLLocationManagerDelegate {
    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let here = locations.last else { return }
        Task { @MainActor in self.moved(to: here) }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {}
}

extension ArrivalMonitor: UNUserNotificationCenterDelegate {
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification,
                                            withCompletionHandler done: @escaping (UNNotificationPresentationOptions) -> Void) {
        // The GPS screen already says it, with the same buttons.
        Task { @MainActor in done(Guidance.isGuiding ? [] : [.banner, .list, .sound]) }
    }

    /// The completion handler has to run on the main thread (the async version of this method crashes there).
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                                            withCompletionHandler done: @escaping () -> Void) {
        let stop = response.notification.request.content.userInfo["stop"] as? String
        let action = Action(rawValue: response.actionIdentifier)
        Task { @MainActor in
            if let stop { await AppModel.shared.answerArrival(stop, action) }
            done()
        }
    }
}
