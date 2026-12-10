import ActivityKit
import Foundation
import os
import WidgetKit

/// Keeps the home-screen widgets and the Live Activity in step with the route.
/// Only the app changes a route, so local updates are enough: no push needed.
@MainActor
final class RoutePresence {
    static let shared = RoutePresence()

    private var last: RouteSnapshot?
    private var started = false
    private let log = Logger(subsystem: "app.rutea.ios", category: "liveActivity")
    /// Updates run one after another: two quick deliveries must not arrive in the wrong order.
    private var queue: Task<Void, Never>?
    private var watched: Set<String> = []

    /// The route whose Live Activity the driver swiped away: it stays away.
    private var dismissedRoute: String? {
        get { UserDefaults.standard.string(forKey: "activity.dismissedRoute") }
        set { UserDefaults.standard.set(newValue, forKey: "activity.dismissedRoute") }
    }

    func show(_ route: RouteDto?) {
        let snapshot = route.flatMap(RouteSnapshot.init)
        if !started || snapshot != last {
            started = true
            last = snapshot
            RouteSnapshot.save(snapshot)
            WidgetCenter.shared.reloadAllTimelines()
        }
        let id = route?.id
        let previous = queue
        queue = Task { [weak self] in
            await previous?.value
            await self?.updateActivity(id, snapshot)
        }
    }

    private func updateActivity(_ routeId: String?, _ s: RouteSnapshot?) async {
        let running = Activity<RouteActivityAttributes>.activities.filter { $0.activityState == .active || $0.activityState == .stale }
        for a in running where a.attributes.routeId != routeId || s == nil || s?.phase == .planning {
            await a.end(nil, dismissalPolicy: .immediate)
        }
        guard let routeId, let s, s.phase != .planning else { return }
        let mine = running.first { $0.attributes.routeId == routeId }

        if s.phase == .finished {
            await mine?.end(ActivityContent(state: s, staleDate: nil), dismissalPolicy: .after(Date().addingTimeInterval(10 * 60)))
            return
        }
        if let mine {
            watch(mine)
            if mine.content.state != s { await mine.update(ActivityContent(state: s, staleDate: nil)) }
        } else if dismissedRoute != routeId, ActivityAuthorizationInfo().areActivitiesEnabled {
            do {
                watch(try Activity.request(attributes: RouteActivityAttributes(routeId: routeId), content: ActivityContent(state: s, staleDate: nil)))
            } catch {
                // In the background it can't start: the next change in the foreground does it.
                log.error("Live Activity not started: \(error.localizedDescription, privacy: .public)")
            }
        }
    }

    /// Notices when the driver swipes the activity away. One the system ended (8 hours) may start again.
    private func watch(_ a: Activity<RouteActivityAttributes>) {
        guard watched.insert(a.id).inserted else { return }
        Task { [weak self] in
            var ended = false
            for await state in a.activityStateUpdates {
                if state == .ended { ended = true }
                if state == .dismissed, !ended { self?.dismissedRoute = a.attributes.routeId }
            }
        }
    }
}

extension RouteSnapshot {
    /// nil when there is nothing to show (no route, or an empty one).
    init?(_ r: RouteDto) {
        guard !r.deliveries.isEmpty, r.status != .cancelled else { return nil }
        let open = r.ordered.filter { $0.status.isOpen }
        // The stop on the way goes first even if the order says otherwise, as in driving mode.
        let current = r.current
        let stops = ([current].compactMap { $0 } + open.filter { $0.id != current?.id }).map(Stop.init)
        let phase: Phase = r.status == .completed || open.isEmpty ? .finished : r.status == .in_progress ? .driving : .planning
        self.init(phase: phase, total: r.deliveries.count, done: r.deliveries.count - open.count, next: stops.first,
                  upcoming: Array(stops.dropFirst().prefix(3)), end: open.compactMap { $0.etaAt.flatMap(Fmt.parse) }.max())
    }
}

extension RouteSnapshot.Stop {
    init(_ d: DeliveryDto) {
        let street = d.street.map { [$0, d.number].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: ", ") } ?? d.formattedAddress
        self.init(street: street, town: d.city ?? "", eta: d.etaAt.flatMap(Fmt.parse), deadline: d.timeWindowEnd, urgent: d.priority == .urgent)
    }
}
