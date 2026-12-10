import Foundation
import StoreKit

/// What each plan allows. The API must enforce the same limits (see docs/REVISAO-SEGURANCA-IOS.md);
/// the app checks them first so the paywall shows at the right moment.
enum PlanLimits {
    static let freeStops = 10
    static let freeModes: Set<OptimizationMode> = [.balanced]
}

enum PaywallReason: String, Identifiable {
    case stops, mode, ai, recalc, history, gps, proof, export, settings
    var id: String { rawValue }
}

/// StoreKit 2: one subscription group "Rutea Pro" with a monthly and a yearly product,
/// a 3-day free trial as introductory offer (Apple's minimum).
@MainActor
final class Store: ObservableObject {
    static let monthlyID = "app.rutea.ios.pro.monthly"
    static let yearlyID = "app.rutea.ios.pro.yearly"

    @Published private(set) var products: [Product] = []
    /// Starts with what the last check said, so that a subscriber never sees the free app while the App Store answers.
    @Published private(set) var isPro = UserDefaults.standard.bool(forKey: "wasPro")
    @Published private(set) var trialEligible = true
    @Published var purchasing = false
    @Published var lastError: String?

    private var updates: Task<Void, Never>?
    /// Called with each current Rutea Pro transaction (JWS), so the server can verify the plan.
    var onProTransaction: ((String) async -> Void)?

    init() {
        if ProcessInfo.processInfo.arguments.contains("-forcePro") { isPro = true }
        updates = Task { [weak self] in
            for await result in Transaction.updates {
                if case .verified(let t) = result { await t.finish() }
                await self?.refreshEntitlements()
            }
        }
    }

    deinit { updates?.cancel() }

    var monthly: Product? { products.first { $0.id == Self.monthlyID } }
    var yearly: Product? { products.first { $0.id == Self.yearlyID } }

    func load() async {
        do {
            products = try await Product.products(for: [Self.monthlyID, Self.yearlyID])
            if let sub = yearly?.subscription { trialEligible = await sub.isEligibleForIntroOffer }
        } catch {
            lastError = String(localized: "No se han podido cargar los planes.")
        }
        await refreshEntitlements()
    }

    func refreshEntitlements() async {
        var pro = ProcessInfo.processInfo.arguments.contains("-forcePro")
        var signed: [String] = []
        for await result in Transaction.currentEntitlements {
            if case .verified(let t) = result, t.productType == .autoRenewable, t.revocationDate == nil,
               [Self.monthlyID, Self.yearlyID].contains(t.productID) {
                pro = true
                signed.append(result.jwsRepresentation)
            }
        }
        isPro = pro
        if !ProcessInfo.processInfo.arguments.contains("-forcePro") { UserDefaults.standard.set(pro, forKey: "wasPro") }
        for jws in signed { await onProTransaction?(jws) }
    }

    /// `accountID` becomes appAccountToken so the API can match App Store notifications to the user.
    func purchase(_ product: Product, accountID: String?) async -> Bool {
        purchasing = true
        defer { purchasing = false }
        var options: Set<Product.PurchaseOption> = []
        if let accountID, let uuid = UUID(uuidString: accountID) { options.insert(.appAccountToken(uuid)) }
        do {
            switch try await product.purchase(options: options) {
            case .success(.verified(let t)):
                await t.finish()
                await refreshEntitlements()
                return true
            case .success(.unverified):
                lastError = String(localized: "No hemos podido verificar la compra.")
            case .pending, .userCancelled:
                break
            @unknown default:
                break
            }
        } catch {
            lastError = String(localized: "La compra no se ha completado.")
        }
        return false
    }

    func restore() async {
        try? await AppStore.sync()
        await refreshEntitlements()
        if !isPro { lastError = String(localized: "No hay compras que restaurar en esta cuenta.") }
    }
}
