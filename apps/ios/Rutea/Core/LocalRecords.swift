import Foundation
import UIKit

/// Proof that a parcel was handed over. Photo and signature are files next to the index.
struct DeliveryProof: Codable, Identifiable, Hashable {
    var id: String  // the delivery
    /// When it was handed over.
    var at: Date
    /// Set when the proof was added after the delivery: the sheet says so.
    var addedAt: Date?
    var address: String
    var recipient: String?
    var receivedBy: String?
    var hasPhoto = false
    var hasSignature = false
    /// The company that gets a copy.
    var company: String?
    /// Its route, while the copy hasn't arrived.
    var sendTo: String?
}

/// What the driver learned about an address, for the next time.
struct PlaceMemory: Codable, Hashable {
    var note: String?
    var lat: Double?
    var lng: Double?
    var visits = 0

    var point: LatLng? { lat.flatMap { a in lng.map { LatLng(lat: a, lng: $0) } } }

    /// The building: the flat is left out because the door and its code are the same.
    static func key(street: String?, number: String?, postalCode: String?, city: String?) -> String? {
        guard let street, !street.isEmpty else { return nil }
        let words = AddressWords.of(street)
        let town = [postalCode, city].compactMap { $0 }.first { !$0.isEmpty } ?? ""
        return [words.isEmpty ? AddressWords.fold(street) : words.joined(separator: " "), AddressWords.fold(number ?? ""), AddressWords.fold(town)].joined(separator: "|")
    }
}

extension DeliveryDto { var placeKey: String? { PlaceMemory.key(street: street, number: number, postalCode: postalCode, city: city) } }
extension NewDelivery { var placeKey: String? { PlaceMemory.key(street: street, number: number, postalCode: postalCode, city: city) } }

/// Proofs and address notes. They stay on this phone, in a folder for each account.
@MainActor
final class LocalRecords: ObservableObject {
    /// Same period the server keeps names and phones.
    static let proofDays = 90

    @Published private(set) var proofs: [String: DeliveryProof] = [:]
    @Published private(set) var places: [String: PlaceMemory] = [:]
    private var folder: URL?

    private static var root: URL {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("records")
    }

    /// nil when signed out: nothing is shown, nothing is lost.
    func use(account: String?) {
        guard let account else { folder = nil; proofs = [:]; places = [:]; return }
        let f = Self.root.appendingPathComponent(account.filter { $0.isLetter || $0.isNumber || $0 == "-" })
        guard f != folder else { return }
        folder = f
        try? FileManager.default.createDirectory(at: f, withIntermediateDirectories: true)
        proofs = read("proofs.json") ?? [:]
        places = read("places.json") ?? [:]
        let limit = Date.now.addingTimeInterval(-Double(Self.proofDays) * 86_400)
        for p in proofs.values where p.at < limit { remove(proof: p.id) }
    }

    func eraseAll() {
        guard let folder else { return }
        try? FileManager.default.removeItem(at: folder)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        proofs = [:]
        places = [:]
    }

    // MARK: - Proofs

    /// False when the phone could not write it (no space left): the driver must know.
    func save(_ proof: DeliveryProof, photo: UIImage?, signature: UIImage?) -> Bool {
        var p = proof
        if let photo {
            guard let data = photo.resized(maxSide: 1600).jpegData(compressionQuality: 0.7), write(data, "\(p.id)-photo.jpg") else { return false }
            p.hasPhoto = true
        }
        if let signature {
            guard let data = signature.pngData(), write(data, "\(p.id)-signature.png") else { return false }
            p.hasSignature = true
        }
        proofs[p.id] = p
        return write("proofs.json", proofs)
    }

    func photo(_ p: DeliveryProof) -> UIImage? { p.hasPhoto ? image("\(p.id)-photo.jpg") : nil }
    func signature(_ p: DeliveryProof) -> UIImage? { p.hasSignature ? image("\(p.id)-signature.png") : nil }

    func remove(proof id: String) {
        guard let folder, proofs.removeValue(forKey: id) != nil else { return }
        for name in ["\(id)-photo.jpg", "\(id)-signature.png"] { try? FileManager.default.removeItem(at: folder.appendingPathComponent(name)) }
        _ = write("proofs.json", proofs)
    }

    /// Smaller than the one kept here: it travels over the phone's network.
    func upload(_ p: DeliveryProof) -> ProofUpload {
        let f = ISO8601DateFormatter()
        return ProofUpload(at: f.string(from: p.at), addedAt: p.addedAt.map(f.string), receivedBy: p.receivedBy.map { String($0.prefix(120)) },
                           photo: photo(p)?.resized(maxSide: 1024).jpegData(compressionQuality: 0.6)?.base64EncodedString(),
                           signature: signature(p)?.resized(maxSide: 1024).pngData()?.base64EncodedString())
    }

    func sent(proof id: String) {
        guard proofs[id] != nil else { return }
        proofs[id]?.sendTo = nil
        _ = write("proofs.json", proofs)
    }

    // MARK: - Addresses

    func place(_ key: String?) -> PlaceMemory? { key.flatMap { places[$0] } }

    func update(_ key: String?, _ change: (inout PlaceMemory) -> Void) {
        guard let key, folder != nil else { return }
        var p = places[key] ?? PlaceMemory()
        change(&p)
        places[key] = p
        _ = write("places.json", places)
    }

    // MARK: - Files

    private func image(_ name: String) -> UIImage? { folder.flatMap { UIImage(contentsOfFile: $0.appendingPathComponent(name).path) } }

    private func read<T: Decodable>(_ name: String) -> T? {
        folder.flatMap { try? Data(contentsOf: $0.appendingPathComponent(name)) }.flatMap { try? JSONDecoder().decode(T.self, from: $0) }
    }

    private func write<T: Encodable>(_ name: String, _ value: T) -> Bool {
        (try? JSONEncoder().encode(value)).map { write($0, name) } ?? false
    }

    /// Readable with the phone locked: a stop can be marked from the arrival notification.
    private func write(_ data: Data, _ name: String) -> Bool {
        guard let folder else { return false }
        return (try? data.write(to: folder.appendingPathComponent(name), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])) != nil
    }
}

extension UIImage {
    func resized(maxSide: CGFloat) -> UIImage {
        let scale = min(1, maxSide / max(size.width, size.height))
        let target = CGSize(width: size.width * scale, height: size.height * scale)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: target, format: format).image { _ in draw(in: CGRect(origin: .zero, size: target)) }
    }
}
