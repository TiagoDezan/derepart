import Foundation
import UIKit

// What a company has besides its routes. Mirrors packages/shared/src/dto.ts.

/// What the company knows about a door, written by any of its people.
struct DoorDto: Codable, Hashable {
    var note: String?
    var lat: Double?
    var lng: Double?
    var by: String?
    var updatedAt: String

    var point: LatLng? { lat.flatMap { a in lng.map { LatLng(lat: a, lng: $0) } } }
}

/// The proof the company received of a stop.
struct SharedProofDto: Codable, Hashable {
    var at: String
    var addedAt: String?
    var receivedBy: String?
    var hasPhoto: Bool
    var hasSignature: Bool
}

enum ProofImage: String { case photo, signature }

/// Parcels of a stop and what its driver has to be able to do.
struct StopLoad: Hashable {
    var parcels = 1
    var skills: [String] = []

    var label: String? { parcels > 1 ? Fmt.parcels(parcels) : nil }
}

extension DeliveryDto {
    var load: StopLoad { StopLoad(parcels: parcels ?? 1, skills: skills ?? []) }
}

/// "Frío" and "FRIO" are the same one.
enum Skill {
    static func key(_ s: String) -> String { s.trimmingCharacters(in: .whitespaces).folding(options: [.diacriticInsensitive, .caseInsensitive], locale: nil) }
    static func has(_ list: [String], _ s: String) -> Bool { list.contains { key($0) == key(s) } }
    static func union(_ lists: [[String]]) -> [String] {
        lists.joined().reduce(into: [String]()) { all, s in if !has(all, s) { all.append(s) } }.sorted { $0.localizedCaseInsensitiveCompare($1) == .orderedAscending }
    }
}

/// Why a route is not for this driver; empty when it is.
struct LoadProblem {
    let messages: [String]

    init(_ who: CompanyMemberDto, stops: [DeliveryDto]) {
        let parcels = stops.reduce(0) { $0 + $1.load.parcels }
        let room = who.vehicle.capacity
        self.init(name: who.name, parcels: parcels, capacity: room.flatMap { parcels > $0 ? $0 : nil },
                  missing: Skill.union(stops.map(\.load.skills)).filter { !Skill.has(who.skills ?? [], $0) })
    }

    /// `capacity`: only when the parcels don't fit.
    init(name: String, parcels: Int, capacity: Int?, missing: [String]) {
        messages = [
            capacity.map { String(localized: "Son \(Fmt.parcels(parcels)) y en el vehículo de \(name) caben \($0).") },
            missing.isEmpty ? nil : String(localized: "\(name) no tiene: \(missing.joined(separator: ", ")).")
        ].compactMap { $0 }
    }
}

struct DriverReportDto: Codable, Hashable, Identifiable {
    /// nil: people who are no longer there, or routes nobody took.
    var driver: NamedRef?
    var routes: Int
    var delivered: Int
    var failed: Int
    var skipped: Int
    var distanceM: Double
    var timeS: Double
    var id: String { driver?.id ?? "" }
}

/// One line of a spreadsheet, still to be found on the map.
struct ImportRowDto: Codable, Hashable {
    var line: Int
    var recipientName: String?
    var phone: String?
    var street: String?
    var number: String?
    var complement: String?
    var postalCode: String?
    var city: String?
    var notes: String?
    var timeWindowStart: String?
    var timeWindowEnd: String?
    var parcels: Int
    var skills: [String]

    var address: AddressFields { .init(street: street ?? "", number: number, postalCode: postalCode, city: city) }
    var window: TimeWindow { .init(start: timeWindowStart, end: timeWindowEnd) }
    var load: StopLoad { .init(parcels: parcels, skills: skills) }
    var text: String { [recipientName, [street, number].compactMap { $0 }.joined(separator: " ").nilIfEmpty, city].compactMap { $0 }.joined(separator: " · ") }

    func recognition(_ found: GeocodeResponse?) -> RecognitionResult {
        RecognitionResult(fields: ParsedLabel(recipientName: recipientName, phone: phone, street: street, number: number, complement: complement, postalCode: postalCode, city: city, country: "ES", notes: notes),
                          confidence: 1, usedAi: false, aiSuggested: false, geocode: found, warnings: [])
    }
}

/// What the phone sends of a proof. Images in base64: the photo as JPEG, the signature as PNG.
struct ProofUpload: Encodable {
    var at: String
    var addedAt: String?
    var receivedBy: String?
    var photo: String?
    var signature: String?
}

protocol CompanyToolsBackend {
    func setSkills(_ id: String, member: String, skills: [String]) async throws
    func readSheet(_ id: String, file: Data) async throws -> [ImportRowDto]
    func report(_ id: String, from: String, to: String) async throws -> [DriverReportDto]
    /// Without note or point, the door is forgotten.
    func setDoor(_ routeId: String, _ deliveryId: String, note: String?, point: LatLng?) async throws -> RouteDto
    func sendProof(_ routeId: String, _ deliveryId: String, _ p: ProofUpload) async throws
    func proofImage(_ routeId: String, _ deliveryId: String, _ kind: ProofImage) async throws -> Data
    /// Page where the recipient follows the delivery.
    func trackingLink(_ routeId: String, _ deliveryId: String) async throws -> String
}

extension RemoteBackend: CompanyToolsBackend {
    private struct Skills: Encodable { var skills: [String] }
    private struct File: Encodable { var file: Data }
    private struct Rows: Decodable { var rows: [ImportRowDto] }
    private struct Door: Encodable { var note: String?; var point: LatLng? }
    private struct Link: Decodable { var url: String }
    private struct Nothing: Encodable {}

    private func stop(_ route: String, _ delivery: String, _ rest: String) -> String { "/api/routes/\(route)/deliveries/\(delivery)/\(rest)" }

    func setSkills(_ id: String, member: String, skills: [String]) async throws {
        let _: APIClient.Empty = try await api.put("/api/companies/\(id)/members/\(member)/skills", Skills(skills: skills))
    }
    func readSheet(_ id: String, file: Data) async throws -> [ImportRowDto] { (try await api.post("/api/companies/\(id)/import", File(file: file)) as Rows).rows }
    func report(_ id: String, from: String, to: String) async throws -> [DriverReportDto] { try await api.get("/api/companies/\(id)/report", query: ["from": from, "to": to]) }
    func setDoor(_ routeId: String, _ deliveryId: String, note: String?, point: LatLng?) async throws -> RouteDto {
        try await api.put(stop(routeId, deliveryId, "door"), Door(note: note, point: point))
    }
    func sendProof(_ routeId: String, _ deliveryId: String, _ p: ProofUpload) async throws { let _: APIClient.Empty = try await api.put(stop(routeId, deliveryId, "proof"), p) }
    func proofImage(_ routeId: String, _ deliveryId: String, _ kind: ProofImage) async throws -> Data { try await api.data(stop(routeId, deliveryId, "proof/\(kind.rawValue)")) }
    func trackingLink(_ routeId: String, _ deliveryId: String) async throws -> String { (try await api.post(stop(routeId, deliveryId, "track"), Nothing()) as Link).url }
}

extension Fmt {
    static func parcels(_ n: Int) -> String { n == 1 ? String(localized: "1 bulto") : String(localized: "\(n) bultos") }
}

// MARK: - App state

extension AppModel {
    /// The company of a stop on screen; nil when it is on the driver's own route.
    func company(of d: DeliveryDto) -> NamedRef? { [companyDraft, route].compactMap { $0 }.first { $0.id == d.routeId }?.company }

    /// The stop as it is now: a sheet keeps the one it was opened with.
    func fresh(_ d: DeliveryDto) -> DeliveryDto { [companyDraft, route].compactMap { $0 }.flatMap(\.deliveries).first { $0.id == d.id } ?? d }

    /// The company pays: its drivers need no Pro to prove a delivery.
    func proves(_ company: NamedRef?) -> Bool { isPro || company != nil }

    /// What is known of the door: from the team on a company route, from this phone on the driver's own.
    func door(_ d: DeliveryDto) -> (note: String?, point: LatLng?, by: String?) {
        if company(of: d) != nil { let s = fresh(d).door; return (s?.note, s?.point, s?.by) }
        let p = records.place(d.placeKey)
        return (p?.note, p?.point, nil)
    }

    func saveDoor(_ d: DeliveryDto, note: String?, point: LatLng?) async -> Bool {
        guard company(of: d) != nil else {
            records.update(d.placeKey) { $0.note = note; $0.lat = point?.lat; $0.lng = point?.lng }
            return true
        }
        do {
            let saved = try await backend.setDoor(d.routeId, d.id, note: note, point: point)
            // Only the doors: this phone may have marks the server hasn't received yet.
            let doors = Dictionary(uniqueKeysWithValues: saved.deliveries.map { ($0.id, $0.door) })
            func with(_ r: RouteDto) -> RouteDto {
                var r = r
                for i in r.deliveries.indices { if let known = doors[r.deliveries[i].id] { r.deliveries[i].door = known } }
                return r
            }
            if let r = companyDraft, r.id == saved.id { companyDraft = with(r) }
            if let r = route, r.id == saved.id { setRoute(with(r)) }
            return true
        } catch { self.error = (error as? APIError) == .offline ? String(localized: "Sin conexión. Inténtalo cuando vuelva la red.") : error.localizedDescription; return false }
    }

    /// Proofs of company routes go to the company when there is network, one by one.
    func sendProofs() async {
        guard !sendingProofs, session != .signedOut else { return }
        sendingProofs = true
        defer { sendingProofs = false }
        let account = me?.user.id
        while let p = records.proofs.values.filter({ $0.sendTo != nil }).min(by: { $0.at < $1.at }), let route = p.sendTo {
            do { try await backend.sendProof(route, p.id, records.upload(p)) } catch {
                // The route is gone, or it is no longer this driver's. Anything else is tried again later.
                guard let e = error as? APIError, ["NOT_FOUND", "FORBIDDEN", "ROUTE_NOT_EDITABLE", "VALIDATION"].contains(e.code) else { return }
            }
            guard me?.user.id == account else { return }
            records.sent(proof: p.id)
        }
    }

    /// The link for the recipient of a company stop. Without network, the message goes without it.
    func trackingLink(_ d: DeliveryDto) async -> String? {
        guard company(of: d) != nil else { return nil }
        return try? await backend.trackingLink(d.routeId, d.id)
    }
}

// MARK: - Without a server

extension DemoBackend: CompanyToolsBackend {
    func setSkills(_ id: String, member: String, skills: [String]) async throws {
        if let i = fleet.members.firstIndex(where: { $0.userId == member }) { fleet.members[i].skills = skills }
    }

    /// Reading spreadsheets is the server's work: the demo always finds the same three lines.
    func readSheet(_ id: String, file: Data) async throws -> [ImportRowDto] {
        [ImportRowDto(line: 2, recipientName: "Carmen Ruiz", street: "Calle Larios", number: "5", postalCode: "29015", city: "Málaga", parcels: 2, skills: []),
         ImportRowDto(line: 3, recipientName: "Bar La Plaza", street: "Avenida de Andalucía", number: "12", postalCode: "29002", city: "Málaga", timeWindowStart: "09:00", timeWindowEnd: "12:00", parcels: 6, skills: ["Frío"]),
         ImportRowDto(line: 4, recipientName: "Javier Soto", street: "Calle Inventada del Todo", number: "900", city: "Málaga", parcels: 1, skills: [])]
    }

    func report(_ id: String, from: String, to: String) async throws -> [DriverReportDto] {
        let mine = store.values.filter { r in r.company != nil && r.status != .draft && r.status != .planned && (from...to).contains(r.scheduledOn ?? "") }
        return Dictionary(grouping: mine) { $0.driver }.map { who, routes in
            let s = routes.map(\.summary), stops = routes.flatMap(\.deliveries)
            return DriverReportDto(driver: who, routes: routes.count, delivered: s.reduce(0) { $0 + $1.deliveriesDone }, failed: s.reduce(0) { $0 + $1.deliveriesFailed },
                                   skipped: stops.filter { $0.status == .skipped }.count, distanceM: routes.reduce(0) { $0 + ($1.plannedDistanceM ?? 21_000) }, timeS: Double(stops.count) * 700)
        }.sorted { ($0.driver?.name ?? "~") < ($1.driver?.name ?? "~") }
    }

    func setDoor(_ routeId: String, _ deliveryId: String, note: String?, point: LatLng?) async throws -> RouteDto {
        guard var r = store[routeId], let i = r.deliveries.firstIndex(where: { $0.id == deliveryId }) else { throw APIError(code: "NOT_FOUND") }
        r.deliveries[i].door = note == nil && point == nil ? nil : DoorDto(note: note, lat: point?.lat, lng: point?.lng, by: fleet.members.first { $0.userId == "demo" }?.name, updatedAt: ISO8601DateFormatter().string(from: .now))
        store[routeId] = r
        return r
    }

    func sendProof(_ routeId: String, _ deliveryId: String, _ p: ProofUpload) async throws {
        guard let i = store[routeId]?.deliveries.firstIndex(where: { $0.id == deliveryId }) else { throw APIError(code: "NOT_FOUND") }
        store[routeId]?.deliveries[i].proof = SharedProofDto(at: p.at, addedAt: p.addedAt, receivedBy: p.receivedBy, hasPhoto: p.photo != nil, hasSignature: p.signature != nil)
        fleet.images["\(deliveryId).photo"] = p.photo.flatMap { Data(base64Encoded: $0) }
        fleet.images["\(deliveryId).signature"] = p.signature.flatMap { Data(base64Encoded: $0) }
    }

    func proofImage(_ routeId: String, _ deliveryId: String, _ kind: ProofImage) async throws -> Data {
        guard let d = fleet.images["\(deliveryId).\(kind.rawValue)"] else { throw APIError(code: "NOT_FOUND") }
        return d
    }

    func trackingLink(_ routeId: String, _ deliveryId: String) async throws -> String { "https://rutea-api.noobperdido.com/e/demo" }
}
