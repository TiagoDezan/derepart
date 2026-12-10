import Combine
import MapKit

/// Search as you type, like the Maps app: shops, public buildings and addresses, nearest first.
@MainActor
final class PlaceSearch: NSObject, ObservableObject {
    struct Suggestion: Identifiable, Hashable {
        let title: String
        let subtitle: String
        fileprivate let completion: MKLocalSearchCompletion
        var id: String { "\(title)|\(subtitle)" }
    }

    @Published private(set) var suggestions: [Suggestion] = []
    private let completer = MKLocalSearchCompleter()

    override init() {
        super.init()
        completer.delegate = self
        completer.resultTypes = [.address, .pointOfInterest]
    }

    /// Orders results around a point (the driver or the start of the route).
    func focus(on c: CLLocationCoordinate2D?) {
        guard let c else { return }
        completer.region = MKCoordinateRegion(center: c, latitudinalMeters: 60_000, longitudinalMeters: 60_000)
    }

    /// Pasted labels (several lines) are not a search: they go through the label reader.
    func update(_ text: String) {
        let q = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard q.count >= 3, !q.contains(where: \.isNewline) else { clear(); return }
        completer.queryFragment = q
    }

    func clear() {
        completer.cancel()
        completer.queryFragment = ""
        suggestions = []
    }

    func resolve(_ s: Suggestion) async -> FoundPlace? {
        let res = try? await MKLocalSearch(request: .init(completion: s.completion)).start()
        return res?.mapItems.first.map { FoundPlace($0) }
    }

    /// Places close to an address the server did not find: same district, similar street, then the town.
    static func nearby(street: String, number: String, postalCode: String, city: String, around: CLLocationCoordinate2D?) async -> [FoundPlace] {
        let town = [postalCode, city].filter { !$0.isEmpty }.joined(separator: " ")
        guard !town.isEmpty else { return [] }
        let words = AddressWords.of(street)
        var queries: [String] = []
        if !street.isEmpty { queries.append("\([street, number].filter { !$0.isEmpty }.joined(separator: " ")), \(town)") }
        if let last = words.last { queries.append("\(last), \(town)") }
        queries.append(town)

        let found = await withTaskGroup(of: (Int, [FoundPlace]).self) { group in
            for (i, q) in queries.enumerated() {
                group.addTask {
                    let req = MKLocalSearch.Request()
                    req.naturalLanguageQuery = q
                    if let around { req.region = MKCoordinateRegion(center: around, latitudinalMeters: 100_000, longitudinalMeters: 100_000) }
                    let items = (try? await MKLocalSearch(request: req).start())?.mapItems ?? []
                    return (i, items.prefix(5).map { FoundPlace($0) })
                }
            }
            var all: [(Int, [FoundPlace])] = []
            for await r in group { all.append(r) }
            return all.sorted { $0.0 < $1.0 }.flatMap(\.1)
        }
        return rank(found, street: street, postalCode: postalCode, city: city)
    }

    static func rank(_ found: [FoundPlace], street: String, postalCode: String, city: String) -> [FoundPlace] {
        let words = AddressWords.of(street)
        let town = Set(AddressWords.of(city))
        var seen = Set<String>()
        return found
            .filter { p in
                if !postalCode.isEmpty, p.postalCode == postalCode { return true }
                // The same town name exists in other provinces: the first two figures tell them apart.
                if let pc = p.postalCode, postalCode.count == 5, pc.prefix(2) != postalCode.prefix(2) { return false }
                return !town.isEmpty && !town.isDisjoint(with: AddressWords.of(p.city ?? ""))
            }
            .map { p -> (FoundPlace, Int) in
                let w = Set(AddressWords.of(p.street ?? p.name))
                // The last word is the distinctive one ("Calle Partido Comparate" → "Comparate").
                let score = words.enumerated().reduce(0) { $0 + (w.contains($1.element) ? ($1.offset == words.count - 1 ? 3 : 1) : 0) }
                return (p, score)
            }
            .filter { p, score in score > 0 || p.isTown(city) }
            .enumerated()
            .sorted { ($1.element.1, $0.offset) < ($0.element.1, $1.offset) }
            .map(\.element.0)
            .filter { seen.insert("\($0.title)|\($0.subtitle)").inserted }
            .prefix(4).map { $0 }
    }
}

extension PlaceSearch: MKLocalSearchCompleterDelegate {
    nonisolated func completerDidUpdateResults(_ completer: MKLocalSearchCompleter) {
        MainActor.assumeIsolated {
            guard !completer.queryFragment.isEmpty else { suggestions = []; return }
            // Results without subtitle are generic searches ("supermercado"), not a place.
            suggestions = completer.results.filter { !$0.subtitle.isEmpty }.prefix(5)
                .map { Suggestion(title: $0.title, subtitle: $0.subtitle, completion: $0) }
        }
    }

    nonisolated func completer(_ completer: MKLocalSearchCompleter, didFailWithError error: Error) {
        MainActor.assumeIsolated { suggestions = [] }
    }
}

/// A place or address found on the map.
struct FoundPlace: Hashable, Identifiable {
    var name: String
    var isBusiness = false
    var street: String?
    var number: String?
    var postalCode: String?
    var city: String?
    var province: String?
    var country: String
    var lat: Double
    var lng: Double

    var id: String { "\(name)|\(lat)|\(lng)" }
    var address: String? { street.map { [$0, number].compactMap { $0 }.joined(separator: ", ") } }
    var title: String { isBusiness ? name : (address ?? name) }
    var subtitle: String {
        [isBusiness ? address : nil, [postalCode, city].compactMap { $0 }.joined(separator: " ")]
            .compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: ", ")
    }

    func isTown(_ city: String) -> Bool { street == nil && AddressWords.fold(name) == AddressWords.fold(city) }

    /// Same street, door and town as the address asked for.
    func matches(_ a: AddressFields) -> Bool {
        guard let street, let number, let n = a.number, AddressWords.fold(number) == AddressWords.fold(n) else { return false }
        let wanted = Set(AddressWords.of(a.street))
        guard !wanted.isEmpty, wanted == Set(AddressWords.of(street)) else { return false }
        if let pc = a.postalCode, let mine = postalCode { return pc == mine }
        return Set(AddressWords.of(a.city ?? "")) == Set(AddressWords.of(city ?? ""))
    }

    func isSame(as o: FoundPlace) -> Bool {
        AddressWords.fold(title) == AddressWords.fold(o.title)
            || CLLocation(latitude: lat, longitude: lng).distance(from: CLLocation(latitude: o.lat, longitude: o.lng)) < 40
    }

    /// The place as an address that was found. Without a street (rural places) its name stands in.
    var candidate: GeocodeCandidate {
        let line = address ?? name
        return GeocodeCandidate(formattedAddress: [line, [postalCode, city].compactMap { $0 }.joined(separator: " ")].filter { !$0.isEmpty }.joined(separator: ", "),
                                street: street ?? name, number: number, postalCode: postalCode, city: city, province: province, country: country,
                                lat: lat, lng: lng, score: 0.95, corrections: [])
    }
}

extension FoundPlace {
    init(_ item: MKMapItem) {
        let p = item.placemark
        let name = item.name ?? p.title ?? ""
        // Town halls and other public buildings come without category: a name that isn't the street is one too.
        let named = p.thoroughfare.map { !AddressWords.fold(name).contains(AddressWords.fold($0)) } ?? false
        self.init(name: name, isBusiness: item.pointOfInterestCategory != nil || named, street: p.thoroughfare, number: p.subThoroughfare,
                  postalCode: p.postalCode, city: p.locality, province: p.subAdministrativeArea, country: p.isoCountryCode ?? "ES",
                  lat: p.coordinate.latitude, lng: p.coordinate.longitude)
    }

    /// An approximation sent by the server.
    init(_ c: GeocodeCandidate) {
        self.init(name: c.street ?? c.formattedAddress, street: c.street, number: c.number, postalCode: c.postalCode, city: c.city,
                  province: c.province, country: c.country, lat: c.lat, lng: c.lng)
    }
}

/// Words of a street or town name that tell it apart, without accents or street types.
enum AddressWords {
    private static let common: Set<String> = ["calle", "avenida", "avda", "paseo", "plaza", "pza", "camino", "carretera", "ctra", "urbanizacion", "urb", "lugar", "del", "las", "los"]

    static func fold(_ s: String) -> String { s.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: nil).trimmingCharacters(in: .whitespaces) }
    static func of(_ s: String) -> [String] {
        fold(s).components(separatedBy: CharacterSet.alphanumerics.inverted).filter { $0.count >= 3 && !common.contains($0) }
    }
}
