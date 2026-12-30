import Combine
import CoreLocation
import Foundation
import MapKit
import SwiftUI
import UIKit

/// App state: session, the route of the day, the offline event queue and preferences.
@MainActor
final class AppModel: ObservableObject {
    /// Shared because a notification can be answered before any screen exists.
    static let shared = AppModel()

    enum Session: Equatable { case signedOut, demo, signedIn }

    @Published var session: Session = .signedOut
    @Published var me: MeDto?
    @Published var route: RouteDto?
    @Published var lastSavings: Savings?
    @Published var busy = false
    @Published var error: String?
    @Published var paywall: PaywallReason?
    /// The driver's own vehicle, the ones the server can plan for, and the places they go to often.
    @Published private(set) var vehicle: VehicleDto?
    @Published private(set) var vehicleTypes = VehicleType.allCases.filter { $0 != .truck }
    @Published private(set) var places: [SavedPlaceDto] = []
    /// Companies this person belongs to, whether new ones can be made, and the routes still to do.
    @Published var companies: [CompanyDto] = []
    @Published private(set) var fleetEnabled = false
    @Published var openRoutes: [RouteSummaryDto] = []
    /// The company route a manager has open. While it is set, new stops go there and not to the driver's own route.
    @Published var companyDraft: RouteDto?
    /// Going up closes everything opened inside Ajustes: after joining or leaving a company.
    @Published var settingsStack = 0
    /// Chosen by hand among several: a refresh doesn't change it for the server's choice.
    var pickedRoute: String?
    var lastShared = Date.distantPast
    @Published var splashing = false
    @Published var pendingEvents: [ClientEvent] = []
    @Published var hideTabBar = false
    /// Opened from a widget or the Live Activity; the screen that handles it clears it.
    @Published var link: AppLink?
    /// "No entregado" chosen in the arrival notification: driving mode asks for the reason.
    @Published var failingStop: String?
    @AppStorage("appearance") var appearance: String = "system"
    @AppStorage("arrivalAlerts") var arrivalAlerts = true
    /// "Entregado" asks for a photo or signature first.
    @AppStorage("askProof") var askProof = false
    /// Copied from Store: a lapsed subscription must not leave the driver with a GPS that doesn't guide or a proof they can't save.
    @Published var isPro = UserDefaults.standard.bool(forKey: "wasPro")
    var asksProof: Bool { askProof && proves(route?.company) }
    /// What the people of the company can do, to ask for it in a stop.
    @Published var teamSkills: [String] = []
    var sendingProofs = false
    @AppStorage("navApp") var navAppRaw: String = NavApp.apple.rawValue

    /// Asks driving mode to open Rutea's own GPS.
    @Published var openGPS = false

    let location = LocationService()
    let guidance = Guidance()
    let records = LocalRecords()
    private var positions: AnyCancellable?
    private var recordChanges: AnyCancellable?

    var backend: Backend { session == .demo ? DemoBackend.shared : RemoteBackend() }
    var navApp: NavApp {
        let chosen = NavApp(rawValue: navAppRaw) ?? .apple
        return chosen == .rutea && !isPro ? .apple : chosen
    }

    private let outboxURL = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        .appendingPathComponent("outbox.json")
    private let routeCacheURL = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        .appendingPathComponent("route.json")

    // MARK: - Review and Pro reminders

    private(set) var nudges = (UserDefaults.standard.data(forKey: "nudges").flatMap { try? JSONDecoder().decode(Nudges.self, from: $0) }) ?? Nudges() {
        didSet { UserDefaults.standard.set(try? JSONEncoder().encode(nudges), forKey: "nudges") }
    }
    /// UI tests: both reminders are due, also in demo mode.
    #if DEBUG
    let nudgesDue = ProcessInfo.processInfo.arguments.contains("-nudgesDue")
    #else
    let nudgesDue = false
    #endif

    func appOpened() { nudges.opened(Nudges.day()) }
    func paywallShown() { nudges.offered(Nudges.day()) }

    /// Hoy is on screen with nothing else going on: true shows the plans.
    func offersPro(_ store: Store) -> Bool {
        guard session == .signedIn || nudgesDue, !store.isPro, !store.products.isEmpty || nudgesDue else { return false }
        return route?.status != .in_progress && link == nil && paywall == nil && error == nil && nudges.offersPro(Nudges.day())
    }

    /// The last stop is closed. True: a good moment to ask for a review.
    func routeFinished(_ r: RouteDto) -> Bool {
        guard session == .signedIn || nudgesDue, r.deliveries.contains(where: { $0.status == .delivered }) else { return false }
        nudges.finished(r.id)
        return nudges.asksReview(Nudges.day())
    }
    func reviewAsked() { nudges.reviewed(Nudges.day()) }

    init() {
        try? FileManager.default.createDirectory(at: outboxURL.deletingLastPathComponent(), withIntermediateDirectories: true)
        if let data = try? Data(contentsOf: outboxURL), let saved = try? JSONDecoder().decode([ClientEvent].self, from: data) {
            pendingEvents = saved
        }
        // Here and not in the screen: the voice has to go on with the phone locked.
        positions = location.$last.compactMap { $0 }.sink { [guidance] here in
            Task { @MainActor in guidance.moved(to: here) }
        }
        guidance.serverDirections = { [weak self] from, to in
            guard let self, let v = self.currentVehicle, v.needsServerDirections else { return nil }
            let backend = self.backend, id = self.route?.id
            return (v, { try await backend.directions(from: LatLng(lat: from.latitude, lng: from.longitude), to: LatLng(lat: to.latitude, lng: to.longitude), routeId: id) })
        }
        recordChanges = records.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
        let args = ProcessInfo.processInfo.arguments
        if args.contains("-demo") || UserDefaults.standard.bool(forKey: "demoMode") {
            session = .demo
        } else if SupabaseAuth.shared.isSignedIn {
            session = .signedIn
            if let data = try? Data(contentsOf: routeCacheURL) { route = try? JSONDecoder().decode(RouteDto.self, from: data) }
        }
        openRecords()
        #if DEBUG
        if args.contains("-cleanRecords") { records.eraseAll() }
        // The demo route always has the same id: one test must not leave the next one in "Libre".
        if args.contains("-demo") { ["freeRoute", "keptRoute"].forEach(UserDefaults.standard.removeObject) }
        if nudgesDue {
            nudges = Nudges()
            for day in 1..<Nudges.offerUseDays { nudges.opened(-day) }
            for route in 1..<Nudges.firstReviewRoutes { nudges.finished("\(route)") }
        }
        #endif
    }

    var colorScheme: ColorScheme? {
        switch appearance {
        case "light": .light
        case "dark": .dark
        default: nil
        }
    }

    // MARK: - Session

    func startDemo() {
        UserDefaults.standard.set(true, forKey: "demoMode")
        session = .demo
        openRecords()
        Task { await refresh() }
    }

    /// The account is remembered so proofs and address notes are there without network too.
    private func openRecords() {
        if session == .signedIn, let id = me?.user.id { UserDefaults.standard.set(id, forKey: "accountId") }
        records.use(account: session == .demo ? "demo" : session == .signedIn ? UserDefaults.standard.string(forKey: "accountId") : nil)
    }

    /// Called once Supabase has a session (sign-in, confirmed sign-up or password reset).
    func didSignIn() async {
        do {
            me = try await RemoteBackend().me()
            session = .signedIn
            openRecords()
            await refresh()
        } catch {
            await SupabaseAuth.shared.signOut()
            self.error = error.localizedDescription
        }
    }

    func signOut() {
        Task { await SupabaseAuth.shared.signOut() }
        UserDefaults.standard.set(false, forKey: "demoMode")
        try? FileManager.default.removeItem(at: routeCacheURL)
        setRoute(nil)
        me = nil
        vehicle = nil
        places = []
        savePlacesCache()
        companies = []; openRoutes = []; companyDraft = nil; pickedRoute = nil; fleetEnabled = false; teamSkills = []
        session = .signedOut
        UserDefaults.standard.removeObject(forKey: "accountId")
        openRecords()
    }

    /// Server-side Pro (AI label reading is checked there). Only signed-in accounts have a server plan.
    func syncPro(_ signedTransaction: String) async {
        guard session == .signedIn else { return }
        try? await backend.syncPurchase(signedTransaction: signedTransaction)
    }

    func deleteAccount() async {
        do {
            try await backend.deleteAccount()
            records.eraseAll()
            signOut()
        } catch {
            self.error = error.localizedDescription
        }
    }

    // MARK: - Vehicle and places

    /// The vehicle of the route, or the one the next route will have.
    var currentVehicle: VehicleType? { route.flatMap { $0.status == .completed ? nil : $0.vehicle?.type } ?? vehicle?.type }

    private func loadProfile() async {
        async let v = try? backend.vehicle()
        async let config = try? backend.config()
        async let p = try? backend.places()
        let (mine, offered, saved) = await (v, config, p)
        if let mine { vehicle = mine }
        if let offered {
            vehicleTypes = offered.vehicles ?? VehicleType.allCases.filter { $0 != .truck }
            fleetEnabled = offered.fleet == true
        }
        if let saved { places = Self.sorted(saved); savePlacesCache() } else if places.isEmpty { places = readPlacesCache() }
        await loadCompanies()
    }

    /// Saves the vehicle and plans the route of the day for it.
    func saveVehicle(_ v: VehicleDto) async -> Bool {
        do {
            vehicle = try await backend.saveVehicle(v)
            guard let r = route, r.status != .completed else { return true }
            setRoute(try await backend.updateVehicle(r.id))
            if route?.status == .in_progress, route?.plan?.stale == true { await measureAgain() }
            return true
        } catch { self.error = error.localizedDescription; return false }
    }

    func savePlace(_ p: SavedPlaceDto) async -> Bool {
        do {
            let saved = try await backend.savePlace(p)
            places = Self.sorted(places.filter { $0.id != saved.id } + [saved])
            savePlacesCache()
            return true
        } catch { self.error = error.localizedDescription; return false }
    }

    func deletePlace(_ p: SavedPlaceDto) async {
        do { try await backend.deletePlace(p.id); places.removeAll { $0.id == p.id }; savePlacesCache() } catch { self.error = error.localizedDescription }
    }

    private static func sorted(_ p: [SavedPlaceDto]) -> [SavedPlaceDto] {
        let order = PlaceKind.allCases
        return p.sorted { (order.firstIndex(of: $0.kind)!, $0.label.lowercased()) < (order.firstIndex(of: $1.kind)!, $1.label.lowercased()) }
    }

    private var placesCacheURL: URL { routeCacheURL.deletingLastPathComponent().appendingPathComponent("savedplaces.json") }
    private func readPlacesCache() -> [SavedPlaceDto] {
        guard session == .signedIn else { return [] }
        return (try? Data(contentsOf: placesCacheURL)).flatMap { try? JSONDecoder().decode([SavedPlaceDto].self, from: $0) } ?? []
    }
    private func savePlacesCache() {
        guard session == .signedIn, !places.isEmpty, let data = try? JSONEncoder().encode(places) else { try? FileManager.default.removeItem(at: placesCacheURL); return }
        try? data.write(to: placesCacheURL, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    // MARK: - Route

    func refresh() async {
        await flushOutbox()
        Task { await loadProfile() }
        Task { await sendProofs() }
        do {
            if me == nil { me = try await backend.me(); openRecords() }
            // With a company, the route of today may have been assigned after another one was opened.
            let keeps = companies.isEmpty || route?.status == .in_progress || route?.id == pickedRoute
            if keeps, let id = route?.id, let fresh = try? await backend.route(id), fresh.status != .completed {
                setRoute(fresh)
            } else {
                setRoute(try await backend.activeRoute())
            }
        } catch let e as APIError where e.code == "UNAUTHENTICATED" {
            signOut()
        } catch let e as APIError where e.code == "OFFLINE" {
            // Keep the cached route.
        } catch {
            self.error = error.localizedDescription
        }
    }

    func setRoute(_ r: RouteDto?) {
        route = r
        if let r, let data = try? JSONEncoder().encode(r) { try? data.write(to: routeCacheURL, options: .completeFileProtectionUntilFirstUserAuthentication) }
        else { try? FileManager.default.removeItem(at: routeCacheURL) }
        RoutePresence.shared.show(r)
        ArrivalMonitor.shared.update(r)
    }

    func open(_ url: URL) {
        guard session != .signedOut, let l = AppLink(url: url) else { return }
        link = l
    }

    /// Creates today's route if there is none, starting where the driver is (or at the start they chose).
    func ensureRoute(start chosen: GeocodeCandidate? = nil) async throws -> RouteDto {
        if let companyDraft { return companyDraft }
        if let route, route.status != .completed { return route }
        var start = LatLng(lat: 36.62226, lng: -4.49986)
        var label = String(localized: "Mi ubicación")
        if let chosen {
            start = LatLng(lat: chosen.lat, lng: chosen.lng); label = chosen.formattedAddress
        } else if let here = await location.current() {
            start = LatLng(lat: here.latitude, lng: here.longitude)
        }
        let r = try await backend.createRoute(name: String(localized: "Ruta del \(Fmt.day(ISO8601DateFormatter().string(from: Date())))"), start: start, label: label)
        setRoute(r)
        return r
    }

    /// Phone, notes and parcel size of a stop.
    func updateDetails(_ d: DeliveryDto, phone: String?, notes: String?, size: PackageSize?, window: TimeWindow, load: StopLoad? = nil) async -> Bool {
        guard let r = work else { return false }
        do {
            setWork(try await backend.updateDetails(r.id, d, phone: phone, notes: notes, size: size, window: window, load: load))
            if r.id == route?.id, r.status == .in_progress, d.window != window { Task { await measureAgain() } }
            return true
        }
        catch { self.error = error.localizedDescription; return false }
    }

    /// Changes where the route starts: an address, or nil for the current location.
    func setStart(_ place: GeocodeCandidate?) async {
        do {
            guard let r = work, r.status != .completed else { _ = try await ensureRoute(start: place); return }
            var start: LatLng, label: String
            if let place {
                start = LatLng(lat: place.lat, lng: place.lng); label = place.formattedAddress
            } else {
                guard let here = await location.current() else { error = APIError(code: "LOCATION_UNAVAILABLE").errorDescription; return }
                start = LatLng(lat: here.latitude, lng: here.longitude); label = String(localized: "Mi ubicación")
            }
            setWork(try await backend.updateStart(r.id, start: start, label: label))
        } catch {
            self.error = error.localizedDescription
        }
    }

    /// The stop to add for a recognised address (best geocode candidate).
    static func delivery(from r: RecognitionResult, source: String) -> NewDelivery? {
        guard let c = r.geocode?.best else { return nil }
        let f = r.fields
        return NewDelivery(recipientName: f.recipientName, phone: f.phone, street: c.street ?? f.street ?? c.formattedAddress,
                           number: c.number ?? f.number, complement: f.complement, postalCode: c.postalCode ?? f.postalCode,
                           city: c.city ?? f.city, province: c.province, country: c.country, formattedAddress: c.formattedAddress,
                           lat: c.lat, lng: c.lng, priority: f.notes?.lowercased().contains("urgente") == true ? .urgent : .normal,
                           source: source, confidence: min(1, max(0, r.confidence)))
    }

    /// True when the result can be added without the driver checking it.
    static func isConfident(_ r: RecognitionResult) -> Bool {
        guard let g = r.geocode, g.status == "ok", let best = g.best, best.score >= 0.75 else { return false }
        // The map must have found the street that was read (or say it corrected it).
        // Same postal code, or the same town, when the label has them.
        if let pc = r.fields.postalCode, let fpc = best.postalCode, pc != fpc, !best.corrections.contains(where: { $0.field == "postalCode" }) { return false }
        if r.fields.postalCode == nil, let city = r.fields.city, let fcity = best.city {
            let a = streetWords(city), b = streetWords(fcity)
            if !a.isEmpty, !b.isEmpty, a.isDisjoint(with: b) { return false }
        }
        guard let read = r.fields.street, let found = best.street, !best.corrections.contains(where: { $0.field == "street" }) else { return true }
        let a = streetWords(read), b = streetWords(found)
        return a.isEmpty || b.isEmpty || !a.isDisjoint(with: b)
    }

    private static let streetTypes: Set<String> = ["calle", "c", "cl", "avenida", "av", "avda", "paseo", "pº", "plaza", "pl", "pza", "camino", "carretera", "ctra", "urbanizacion", "urb", "de", "del", "la", "las", "los", "el"]
    private static func streetWords(_ s: String) -> Set<String> {
        let words = s.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: nil)
            .components(separatedBy: CharacterSet.alphanumerics.inverted).filter { $0.count >= 3 && !streetTypes.contains($0) }
        return Set(words)
    }

    /// Adds a stop. Returns false when the free plan is full (the paywall is shown instead).
    @discardableResult
    func addDelivery(_ d: NewDelivery, isPro: Bool) async -> Bool {
        do {
            let r = try await ensureRoute()
            if !isPro && r.company == nil && r.deliveries.count >= PlanLimits.freeStops {
                paywall = .stops
                return false
            }
            var d = d
            if r.company == nil, let p = records.place(d.placeKey)?.point { d.lat = p.lat; d.lng = p.lng }  // the door the driver saved
            setWork(try await backend.addDelivery(r.id, d))
            return true
        } catch {
            self.error = error.localizedDescription
            return false
        }
    }

    func removeDelivery(_ d: DeliveryDto) async {
        guard let r = work else { return }
        do { setWork(try await backend.removeDelivery(r.id, d.id)) } catch { self.error = error.localizedDescription }
    }

    /// The stop the driver wants to begin with, chosen before leaving. nil: the plan decides.
    var firstStop: DeliveryDto? {
        guard let r = route, r.status != .in_progress, let id = UserDefaults.standard.string(forKey: "firstStop") else { return nil }
        return r.deliveries.first { $0.id == id && $0.status.isOpen }
    }

    func chooseFirstStop(_ d: DeliveryDto?) {
        objectWillChange.send()
        UserDefaults.standard.set(d?.id, forKey: "firstStop")
    }

    /// "Libre": the driver decides the order of this route and nothing is optimised. Kept on the phone, because
    /// for the server it isn't one more way of optimising.
    var isFree: Bool {
        get { route != nil && UserDefaults.standard.string(forKey: "freeRoute") == route?.id }
        set { objectWillChange.send(); UserDefaults.standard.set(newValue ? route?.id : nil, forKey: "freeRoute") }
    }
    /// The plan only measures the driver's own order: another mode still has to optimise it.
    var planKeepsOrder: Bool { route != nil && UserDefaults.standard.string(forKey: "keptRoute") == route?.id }

    /// `keepOrder` only measures the stops in the order they are in. Returns false when there is no new plan.
    @discardableResult
    func optimize(mode: OptimizationMode, isPro: Bool, fromHere: Bool = false, keepOrder: Bool = false) async -> Bool {
        guard let r = work else { return false }
        let own = companyDraft == nil
        if isLimited(isPro) {
            if r.openCount > PlanLimits.freeStops { paywall = .stops; return false }
            if !PlanLimits.freeModes.contains(mode) { paywall = .mode; return false }
            if fromHere { paywall = .recalc; return false }
        }
        busy = true
        defer { busy = false }
        do {
            let pos = fromHere ? await location.current().map { LatLng(lat: $0.latitude, lng: $0.longitude) } : nil
            let res = try await backend.optimize(r.id, mode: mode, position: pos, first: own ? firstStop?.id : nil, keepOrder: keepOrder)
            if own {
                lastSavings = res.savings
                UserDefaults.standard.set(keepOrder ? r.id : nil, forKey: "keptRoute")
            }
            setWork(res.route)
            return true
        } catch {
            self.error = error.localizedDescription
            return false
        }
    }

    func startRoute() async {
        guard let r = route else { return }
        if r.status == .in_progress { return }
        do { setRoute(try await backend.start(r.id)); chooseFirstStop(nil) } catch { self.error = error.localizedDescription }
    }

    /// The driver goes to another stop now. It changes at once, also without network; then the distances and
    /// times are measured again from here (and with Pro, unless the route is "Libre", the rest of the stops are reordered too).
    func goNext(_ d: DeliveryDto) {
        guard d.id != route?.current?.id, let sent = mark(d, .delivery_next) else { return }
        Task {
            await sent.value
            guard let r = route, pendingEvents.isEmpty, r.current?.id == d.id else { return }
            let here = await location.current().map { LatLng(lat: $0.latitude, lng: $0.longitude) }
            guard let res = try? await backend.optimize(r.id, mode: r.optimizationMode, position: here, first: d.id, keepOrder: !isPro || isFree) else { return }
            // A stop closed in the meantime: what the server has now, not what it had then.
            let fresh = route?.current?.id == d.id ? res.route : try? await backend.route(r.id)
            if let fresh, pendingEvents.isEmpty, route?.id == fresh.id { setRoute(fresh) }
        }
    }

    /// The plan no longer holds in the middle of the route: new times from here, with the same next stop.
    /// With Pro, unless the route is "Libre", the stops after it are reordered too.
    private func measureAgain() async {
        await flushOutbox()
        guard let r = route, let next = r.current, pendingEvents.isEmpty else { return }
        let here = await location.current().map { LatLng(lat: $0.latitude, lng: $0.longitude) }
        guard let res = try? await backend.optimize(r.id, mode: r.optimizationMode, position: here, first: next.id, keepOrder: !isPro || isFree) else { return }
        if pendingEvents.isEmpty, route?.id == r.id, route?.current?.id == next.id { setRoute(res.route) }
    }

    func complete() async {
        guard let r = route else { return }
        await flushOutbox()
        do { setRoute(try await backend.complete(r.id)) } catch { self.error = error.localizedDescription }
    }

    /// Marks a stop. Applied locally at once, queued, and sent when there is network.
    @discardableResult
    func mark(_ d: DeliveryDto, _ kind: ClientEvent.Kind, reason: FailureReason? = nil) -> Task<Void, Never>? {
        guard var r = route, let i = r.deliveries.firstIndex(where: { $0.id == d.id }) else { return nil }
        switch kind {
        case .delivery_completed:
            r.deliveries[i].status = .delivered
            r.deliveries[i].deliveredAt = ISO8601DateFormatter().string(from: .now)
            records.update(d.placeKey) { $0.visits += 1 }
        case .delivery_failed: r.deliveries[i].status = .failed; r.deliveries[i].failureReason = reason
        case .delivery_skipped: r.deliveries[i].status = .skipped
        case .delivery_reset: r.deliveries[i].status = .pending
        case .delivery_next: r.moveToFront(d.id)
        case .off_route_detected: break
        }
        r.deliveriesDone = r.deliveries.filter { $0.status == .delivered }.count
        setRoute(r)
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        pendingEvents.append(ClientEvent(type: kind, deliveryId: d.id, reason: reason))
        saveOutbox()
        return Task { await flushOutbox() }
    }

    /// The driver's answer to "Has llegado". `action` is nil when they tapped the notification itself.
    func answerArrival(_ stopId: String, _ action: ArrivalMonitor.Action?) async {
        guard session != .signedOut else { return }
        if route == nil { await refresh() }
        guard let d = route?.deliveries.first(where: { $0.id == stopId }), d.status.isOpen else { link = .route; return }
        switch action {
        case .delivered:
            await mark(d, .delivery_completed)?.value  // iOS may suspend the app as soon as this returns
        case .deliveredAndNavigate:
            mark(d, .delivery_completed)
            link = .navigate
        case .failed:
            link = .route
            failingStop = stopId
        case nil:
            link = .route
        }
    }

    func flushOutbox() async {
        guard let r = route, !pendingEvents.isEmpty else { return }
        let batch = pendingEvents
        do {
            let fresh = try await backend.sendEvents(r.id, batch)
            pendingEvents.removeAll { e in batch.contains { $0.id == e.id } }
            saveOutbox()
            setRoute(fresh)
            Task { await sendProofs() }
        } catch {
            // Offline or server error: keep the queue for the next attempt.
        }
    }

    /// Back in the app: what was marked or signed without network goes out now.
    func sendPending() async {
        await flushOutbox()
        await sendProofs()
    }

    private func saveOutbox() {
        // Writable while the phone is locked: a stop can be marked from the Lock Screen.
        if let data = try? JSONEncoder().encode(pendingEvents) { try? data.write(to: outboxURL, options: .completeFileProtectionUntilFirstUserAuthentication) }
    }

    /// Where to look for places first: the driver, or the start of the route.
    var searchCenter: CLLocationCoordinate2D? {
        if let s = companyDraft?.start, let lat = s.lat, let lng = s.lng { return .init(latitude: lat, longitude: lng) }
        if let here = location.last { return here.coordinate }
        if let s = route?.start, let lat = s.lat, let lng = s.lng { return .init(latitude: lat, longitude: lng) }
        return nil
    }

    // MARK: - Customer

    /// When the driver gets to the stop, as well as it can be known now.
    func customerMoment(_ d: DeliveryDto) async -> CustomerMessage.Moment {
        guard let c = d.coordinate else { return .onTheWay }
        if let here = await location.current() {
            if here.meters(to: c) < 80 { return .here }
            if guidance.state == .guiding, guidance.stopId == d.id { return .arriving(guidance.eta) }
            if let own = guidance.serverDirections?(here, c) {
                if let time = try? await own.find().durationS { return .arriving(.now.addingTimeInterval(time)) }
                if let planned = d.etaAt.flatMap(Fmt.parse), planned > .now { return .arriving(planned) }
                return .onTheWay
            }
            let r = MKDirections.Request()
            r.source = MKMapItem(placemark: MKPlacemark(coordinate: here))
            r.destination = MKMapItem(placemark: MKPlacemark(coordinate: c))
            r.transportType = .automobile
            let directions = MKDirections(request: r)
            let limit = Task { try? await Task.sleep(for: .seconds(5)); directions.cancel() }
            defer { limit.cancel() }
            if let eta = try? await directions.calculateETA() { return .arriving(.now.addingTimeInterval(eta.expectedTravelTime)) }
        }
        if let planned = d.etaAt.flatMap(Fmt.parse), planned > .now { return .arriving(planned) }
        return .onTheWay
    }

    // MARK: - Navigation

    func navigate(to d: DeliveryDto) {
        guard let c = d.coordinate else { return }
        let bike = currentVehicle == .bicycle
        let urls: [URL?]
        switch navApp {
        case .rutea:
            openGPS = true
            return
        case .google:
            urls = [URL(string: "comgooglemaps://?daddr=\(c.latitude),\(c.longitude)&directionsmode=\(bike ? "bicycling" : "driving")"),
                    URL(string: "https://www.google.com/maps/dir/?api=1&destination=\(c.latitude),\(c.longitude)&travelmode=\(bike ? "bicycling" : "driving")")]
        case .waze:
            urls = [URL(string: "waze://?ll=\(c.latitude),\(c.longitude)&navigate=yes"),
                    URL(string: "https://waze.com/ul?ll=\(c.latitude),\(c.longitude)&navigate=yes")]
        case .apple, .geo:
            if bike {
                guidance.end()
                MKMapItem(placemark: MKPlacemark(coordinate: c)).openInMaps(launchOptions: [MKLaunchOptionsDirectionsModeKey: MKLaunchOptionsDirectionsModeCycling])
                return
            }
            urls = [URL(string: "http://maps.apple.com/?daddr=\(c.latitude),\(c.longitude)&dirflg=d")]
        }
        for case let url? in urls where UIApplication.shared.canOpenURL(url) || url.scheme?.hasPrefix("http") == true {
            guidance.end()  // two voices at once would be worse than none
            UIApplication.shared.open(url)
            return
        }
    }
}

/// One-shot and continuous location, used for "start here", recalculation and the GPS map.
final class LocationService: NSObject, ObservableObject, CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private var waiters: [CheckedContinuation<CLLocationCoordinate2D?, Never>] = []
    @Published var last: CLLocation?
    @Published private(set) var denied = false
    private var updating = false

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyBest
    }

    @MainActor
    func current() async -> CLLocationCoordinate2D? {
        if let last, last.timestamp.timeIntervalSinceNow > -30 { return last.coordinate }
        if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
        guard manager.authorizationStatus != .denied, manager.authorizationStatus != .restricted else { return nil }
        return await withCheckedContinuation { c in
            waiters.append(c)
            manager.requestLocation()
        }
    }

    /// A fix good enough to mark a door; the best one after a few seconds otherwise.
    @MainActor
    func precise() async -> CLLocation? {
        if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
        guard ![.denied, .restricted].contains(manager.authorizationStatus) else { return nil }
        let from = Date.now
        if !updating { manager.startUpdatingLocation() }
        defer { if !updating { manager.stopUpdatingLocation() } }
        var best: CLLocation?
        for _ in 0..<20 {
            try? await Task.sleep(for: .seconds(0.4))
            if let l = last, l.timestamp > from.addingTimeInterval(-5), l.horizontalAccuracy >= 0, l.horizontalAccuracy <= (best?.horizontalAccuracy ?? .infinity) { best = l }
            if let best, best.horizontalAccuracy <= 15 { break }
        }
        return best.flatMap { $0.horizontalAccuracy <= 50 ? $0 : nil }
    }

    func startUpdating() {
        updating = true
        if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
        // The GPS goes on speaking with the phone locked or another app in front.
        manager.desiredAccuracy = kCLLocationAccuracyBestForNavigation
        manager.activityType = .automotiveNavigation
        manager.pausesLocationUpdatesAutomatically = false
        manager.allowsBackgroundLocationUpdates = true
        manager.showsBackgroundLocationIndicator = true
        manager.startUpdatingLocation()
    }

    func stopUpdating() {
        updating = false
        manager.stopUpdatingLocation()
        manager.allowsBackgroundLocationUpdates = false
        manager.desiredAccuracy = kCLLocationAccuracyBest
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        denied = [.denied, .restricted].contains(manager.authorizationStatus)
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        last = locations.last
        let w = waiters
        waiters = []
        w.forEach { $0.resume(returning: locations.last?.coordinate) }
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        let w = waiters
        waiters = []
        w.forEach { $0.resume(returning: nil) }
    }
}
