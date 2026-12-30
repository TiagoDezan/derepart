import AVFoundation
import Combine
import CoreLocation
import MapKit
import os
import SwiftUI

/// Rutea's own GPS: turn-by-turn guidance to one stop, with Apple's directions (traffic included).
@MainActor
final class Guidance: ObservableObject {
    enum State: Equatable { case idle, loading, guiding, arrived, failed }

    @Published private(set) var state: State = .idle
    @Published private(set) var path: GuidancePath?
    /// The next maneuver and how far it is.
    @Published private(set) var maneuver: GuidancePath.Maneuver?
    @Published private(set) var distanceToManeuver: Double = 0
    @Published private(set) var remainingDistance: Double = 0
    @Published private(set) var remainingTime: Double = 0
    @Published var muted = UserDefaults.standard.bool(forKey: "gpsMuted") {
        didSet { UserDefaults.standard.set(muted, forKey: "gpsMuted"); if muted { voice.stop() } }
    }

    /// True while the GPS screen guides: the arrival notification isn't needed on top of it.
    private(set) static var isGuiding = false

    private let voice = GuidanceVoice()
    /// Directions for vehicles Apple doesn't guide (truck, bicycle). nil: this one goes by Apple's.
    var serverDirections: ((CLLocationCoordinate2D, CLLocationCoordinate2D) -> (vehicle: VehicleType, find: () async throws -> DirectionsDto)?)?
    private var destination: DeliveryDto?
    private var progress: Double = 0
    private var offRouteCount = 0
    /// How far the driver was from the road when the route was calculated (a car park, a farm); nil once on it.
    private var startOffset: Double?
    private var lastRequest = Date.distantPast
    private var request: Task<Void, Never>?
    private var spoken: Set<String> = []

    var stopId: String? { destination?.id }
    var eta: Date { .now.addingTimeInterval(remainingTime) }

    /// Guides to `stop`; the same stop again changes nothing.
    func guide(to stop: DeliveryDto?, from here: CLLocation?) {
        guard let stop, stop.coordinate != nil else { return end() }
        if stop.id == destination?.id, state != .failed { return }
        destination = stop
        Self.isGuiding = true
        request?.cancel()
        request = nil
        voice.stop()
        reset()
        state = .loading
        if let here { calculate(from: here) }
    }

    func end() {
        request?.cancel()
        voice.stop()
        destination = nil
        reset()
        state = .idle
        Self.isGuiding = false
    }

    func retry(from here: CLLocation?) {
        state = .loading
        if let here { calculate(from: here) }
    }

    private func reset() {
        path = nil; maneuver = nil; progress = 0; offRouteCount = 0; startOffset = nil; spoken = []
        remainingDistance = 0; remainingTime = 0; distanceToManeuver = 0
    }

    private func calculate(from here: CLLocation) {
        guard let to = destination?.coordinate else { return }
        request?.cancel()
        lastRequest = .now
        #if DEBUG
        Logger(subsystem: "app.rutea.ios", category: "gps").notice("say: [calculate]")
        #endif
        let r = MKDirections.Request()
        r.source = MKMapItem(placemark: MKPlacemark(coordinate: here.coordinate))
        r.destination = MKMapItem(placemark: MKPlacemark(coordinate: to))
        request = Task {
            let own = serverDirections?(here.coordinate, to)
            var found = (try? await own?.find()).flatMap { GuidancePath($0) }
            // Never a car's route for a truck: it could send it under a low bridge.
            if found == nil, own?.vehicle != .truck {
                r.transportType = own?.vehicle == .bicycle ? .cycling : .automobile
                found = (try? await MKDirections(request: r).calculate().routes.first).flatMap { GuidancePath($0) }
            }
            guard !Task.isCancelled else { return }
            guard let p = found else {
                // Keep the old path if there is one: without network it is still the best guide.
                if path == nil { state = .failed }
                return
            }
            reset()
            path = p
            startOffset = p.locate(here.coordinate, from: 0).offset
            state = .guiding
            moved(to: here)
        }
    }

    func moved(to here: CLLocation) {
        guard let d = destination, here.horizontalAccuracy >= 0, here.horizontalAccuracy <= 100 else { return }
        if state == .loading, request == nil || Date.now.timeIntervalSince(lastRequest) > 15 { return calculate(from: here) }
        guard state == .guiding, let path else { return }

        let spot = path.locate(here.coordinate, from: progress)
        if spot.offset < 45 { startOffset = nil }
        if spot.offset > max(45, here.horizontalAccuracy * 1.5, startOffset.map { $0 + 30 } ?? 0) {
            offRouteCount += 1
            if offRouteCount >= 3, Date.now.timeIntervalSince(lastRequest) > 10 { offRouteCount = 0; calculate(from: here) }
            return
        }
        offRouteCount = 0
        progress = max(progress - 30, spot.progress)
        remainingDistance = max(0, path.length - progress)
        remainingTime = path.length > 0 ? path.time * remainingDistance / path.length : 0

        let direct = d.coordinate.map { here.distance(from: CLLocation(latitude: $0.latitude, longitude: $0.longitude)) } ?? .infinity
        if remainingDistance < 30 || direct < 25 {
            state = .arrived
            say("arrived", String(localized: "Has llegado a \(d.streetLine)"))
            return
        }
        maneuver = path.maneuvers.first { $0.at > progress + 3 }
        guard let m = maneuver else { return }
        distanceToManeuver = m.at - progress
        announce(m, speed: max(0, here.speed))
    }

    /// Far, near and now; the faster, the earlier. Each is said once.
    private func announce(_ m: GuidancePath.Maneuver, speed: Double) {
        let now = max(25, speed * 3), near = max(130, speed * 13), far = max(500, speed * 40)
        let left = distanceToManeuver
        if left <= now { say("\(m.id).now", m.text, marks: ["\(m.id).near", "\(m.id).far"]) }
        else if left <= near, left > now * 1.4 { say("\(m.id).near", String(localized: "En \(Self.spoken(left)), \(m.text.lowercasedFirst)"), marks: ["\(m.id).far"]) }
        else if left <= far, left > near * 2 { say("\(m.id).far", String(localized: "En \(Self.spoken(left)), \(m.text.lowercasedFirst)")) }
    }

    private func say(_ key: String, _ text: String, marks: [String] = []) {
        guard spoken.insert(key).inserted else { return }
        spoken.formUnion(marks)
        if !muted { voice.say(text) }
    }

    /// "300 metros": rounded the way a person would say it, in words the voice reads well.
    static func spoken(_ meters: Double) -> String {
        let m = Measurement(value: meters < 1000 ? max(10, (meters / (meters < 100 ? 10 : 50)).rounded() * (meters < 100 ? 10 : 50)) : (meters / 100).rounded() / 10,
                            unit: meters < 1000 ? UnitLength.meters : .kilometers)
        let text = m.formatted(.measurement(width: .wide, usage: .asProvided, numberFormatStyle: .number.precision(.fractionLength(0...1))))
        // "In 300 Metern": German needs the dative after "in".
        return Bundle.main.preferredLocalizations.first == "de" && text.hasSuffix("eter") ? text + "n" : text
    }
}

/// The geometry of a calculated route: where each maneuver is and how far along the driver is.
struct GuidancePath {
    struct Maneuver: Identifiable, Equatable {
        let id: Int
        /// Meters from the start of the route.
        let at: Double
        let text: String
        let icon: String
    }

    let points: [CLLocationCoordinate2D]
    /// Meters from the start at each point.
    private let along: [Double]
    private(set) var maneuvers: [Maneuver]
    let time: Double
    var length: Double { along.last ?? 0 }

    init?(_ r: MKRoute) {
        // In Apple's steps the instruction is for the END of the step's line.
        self.init(steps: r.steps.map { ($0.polyline.coordinates, $0.instructions) }, time: r.expectedTravelTime)
    }

    init?(steps: [(line: [CLLocationCoordinate2D], text: String)], time: Double) {
        var points: [CLLocationCoordinate2D] = [], along: [Double] = [], maneuvers: [Maneuver] = []
        let steps = steps.filter { $0.line.count > 1 }
        for (i, s) in steps.enumerated() {
            for c in s.line {
                guard let last = points.last else { points.append(c); along.append(0); continue }
                let d = last.meters(to: c)
                if d > 0.1 { points.append(c); along.append((along.last ?? 0) + d) }
            }
            guard !s.text.isEmpty else { continue }
            let next = i + 1 < steps.count ? steps[i + 1].line : nil
            maneuvers.append(Maneuver(id: i, at: along.last ?? 0, text: s.text, icon: Self.icon(s.text, s.line, next)))
        }
        guard points.count > 1 else { return nil }
        self.points = points; self.along = along; self.maneuvers = maneuvers; self.time = time
    }

    init?(_ d: DirectionsDto) {
        var points: [CLLocationCoordinate2D] = [], along: [Double] = []
        for c in Polyline.decode(d.geometry) {
            let step = points.last.map { $0.meters(to: c) }
            if let step, step <= 0.1 { continue }
            points.append(c); along.append((along.last ?? 0) + (step ?? 0))
        }
        guard points.count > 1 else { return nil }
        self.points = points; self.along = along; self.maneuvers = []; self.time = d.durationS
        var at = 0.0, found: [Maneuver] = []
        for (i, s) in d.steps.enumerated() {
            // Looked up on the line and not summed: the sums drift a few meters in long routes.
            if i > 0 { at = i == d.steps.count - 1 ? length : locate(.init(latitude: s.lat, longitude: s.lng), from: at).progress }
            if let (text, icon) = s.instruction { found.append(Maneuver(id: i, at: at, text: text, icon: icon)) }
        }
        maneuvers = found
    }

    /// The closest place on the route, looking first around where the driver was, so that a road
    /// used twice doesn't make the guidance jump ahead.
    func locate(_ c: CLLocationCoordinate2D, from progress: Double) -> (progress: Double, offset: Double) {
        let near = closest(c) { $0 >= progress - 100 && $0 <= progress + 1500 }
        if let near, near.offset < 45 { return near }
        return closest(c) { $0 >= progress - 100 } ?? near ?? (progress, .infinity)
    }

    private func closest(_ c: CLLocationCoordinate2D, where valid: (Double) -> Bool) -> (progress: Double, offset: Double)? {
        let kx = 111_320 * cos(c.latitude * .pi / 180), ky = 110_540.0
        var best: (progress: Double, offset: Double)?
        for i in 1..<points.count where valid(along[i]) || valid(along[i - 1]) {
            let ax = (points[i - 1].longitude - c.longitude) * kx, ay = (points[i - 1].latitude - c.latitude) * ky
            let dx = (points[i].longitude - points[i - 1].longitude) * kx, dy = (points[i].latitude - points[i - 1].latitude) * ky
            let len2 = dx * dx + dy * dy
            let t = len2 > 0 ? min(1, max(0, -(ax * dx + ay * dy) / len2)) : 0
            let offset = hypot(ax + t * dx, ay + t * dy)
            if offset < best?.offset ?? .infinity { best = (along[i - 1] + t * (along[i] - along[i - 1]), offset) }
        }
        return best
    }

    private static func icon(_ text: String, _ line: [CLLocationCoordinate2D], _ next: [CLLocationCoordinate2D]?) -> String {
        guard let next, next.count > 1 else { return "flag.checkered" }
        let t = text.lowercased()
        // Roundabout in es, pt, en, fr, it and de: the angle at its entrance says nothing.
        if ["rotonda", "glorieta", "rotatória", "rotunda", "roundabout", "rond-point", "rotatoria", "kreisverkehr"].contains(where: t.contains) {
            return "arrow.counterclockwise"
        }
        // Measured some meters before and after: corners are drawn as short curves.
        let turnPoint = next[0]
        let before = line.last { $0.meters(to: turnPoint) > 25 } ?? line[0]
        let after = next.first { $0.meters(to: turnPoint) > 25 } ?? next[next.count - 1]
        var turn = turnPoint.bearing(to: after) - before.bearing(to: turnPoint)
        if turn > 180 { turn -= 360 } else if turn < -180 { turn += 360 }
        switch turn {
        case ..<(-150), 150...: return "arrow.uturn.down"
        case ..<(-45): return "arrow.turn.up.left"
        case ..<(-12): return "arrow.up.left"
        case 45...: return "arrow.turn.up.right"
        case 12...: return "arrow.up.right"
        default: return "arrow.up"
        }
    }
}

/// Spoken directions over the driver's music.
@MainActor
final class GuidanceVoice: NSObject, AVSpeechSynthesizerDelegate {
    private let synth = AVSpeechSynthesizer()
    private let voice = AVSpeechSynthesisVoice(language: ["es": "es-ES", "pt-BR": "pt-BR", "en": "en-GB", "fr": "fr-FR", "it": "it-IT", "de": "de-DE"][Bundle.main.preferredLocalizations.first ?? "es"])

    override init() { super.init(); synth.delegate = self }

    func say(_ text: String) {
        #if DEBUG
        Logger(subsystem: "app.rutea.ios", category: "gps").notice("say: \(text, privacy: .public)")
        #endif
        let audio = AVAudioSession.sharedInstance()
        try? audio.setCategory(.playback, mode: .voicePrompt, options: [.duckOthers, .interruptSpokenAudioAndMixWithOthers])
        try? audio.setActive(true)
        // The newest instruction is the one that counts.
        if synth.isSpeaking { synth.stopSpeaking(at: .word) }
        let u = AVSpeechUtterance(string: text)
        u.voice = voice
        synth.speak(u)
    }

    func stop() { synth.stopSpeaking(at: .immediate) }

    nonisolated func speechSynthesizer(_ s: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) { release() }
    nonisolated func speechSynthesizer(_ s: AVSpeechSynthesizer, didCancel utterance: AVSpeechUtterance) { release() }

    /// Gives the volume back to the music.
    private nonisolated func release() {
        Task { @MainActor in
            guard !self.synth.isSpeaking else { return }
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
    }
}

extension MKPolyline {
    var coordinates: [CLLocationCoordinate2D] {
        var c = [CLLocationCoordinate2D](repeating: .init(), count: pointCount)
        getCoordinates(&c, range: NSRange(location: 0, length: pointCount))
        return c
    }
}

extension CLLocationCoordinate2D {
    func meters(to o: CLLocationCoordinate2D) -> Double {
        CLLocation(latitude: latitude, longitude: longitude).distance(from: CLLocation(latitude: o.latitude, longitude: o.longitude))
    }

    /// Degrees clockwise from north.
    func bearing(to o: CLLocationCoordinate2D) -> Double {
        let r = Double.pi / 180, dl = (o.longitude - longitude) * r
        let y = sin(dl) * cos(o.latitude * r)
        let x = cos(latitude * r) * sin(o.latitude * r) - sin(latitude * r) * cos(o.latitude * r) * cos(dl)
        return atan2(y, x) / r
    }

    /// The point `meters` away in direction `degrees`.
    func moved(_ meters: Double, _ degrees: Double) -> CLLocationCoordinate2D {
        let a = degrees * .pi / 180
        return .init(latitude: latitude + meters * cos(a) / 110_540, longitude: longitude + meters * sin(a) / (111_320 * cos(latitude * .pi / 180)))
    }
}

extension String {
    var lowercasedFirst: String { prefix(1).lowercased() + dropFirst() }
}
