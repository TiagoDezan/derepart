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

/// When the app asks for a review or offers Rutea Pro by itself. Kept on the phone; days are whole calendar days.
/// The App Store shows its review dialog at most three times a year, whatever is asked here.
struct Nudges: Codable, Equatable {
    static let firstReviewRoutes = 3, reviewRoutes = 10, reviewDays = 60
    static let offerUseDays = 3, offerDays = 7

    private(set) var routes = 0
    private(set) var lastRoute: String?
    private(set) var reviewRoute: Int?
    private(set) var reviewDay: Int?
    private(set) var lastDay: Int?
    /// Days the app was used since the plans were last on screen.
    private(set) var useDays = 0
    private(set) var offerDay: Int?

    static func day(_ date: Date = .now) -> Int { Calendar.current.dateComponents([.day], from: DateComponents(calendar: .current, year: 2020, month: 1, day: 1).date!, to: date).day ?? 0 }

    mutating func opened(_ today: Int) {
        guard today != lastDay else { return }
        lastDay = today
        useDays += 1
    }

    mutating func finished(_ route: String) {
        guard route != lastRoute else { return }
        lastRoute = route
        routes += 1
    }

    /// After the 3rd finished route, then every 10 routes and never within 60 days.
    func asksReview(_ today: Int) -> Bool {
        guard let reviewRoute, let reviewDay else { return routes >= Self.firstReviewRoutes }
        return routes - reviewRoute >= Self.reviewRoutes && today - reviewDay >= Self.reviewDays
    }
    mutating func reviewed(_ today: Int) { reviewRoute = routes; reviewDay = today }

    /// The 3rd day of use, then every 7 days if the app was used on 3 of them. Not on the day of a review.
    func offersPro(_ today: Int) -> Bool {
        useDays >= Self.offerUseDays && today != reviewDay && (offerDay.map { today - $0 >= Self.offerDays } ?? true)
    }
    /// The plans were shown, for whatever reason.
    mutating func offered(_ today: Int) { offerDay = today; useDays = 0 }
}

/// StoreKit 2: one subscription group "Rutea Pro" with a monthly and a yearly product,
/// a 3-day free trial as introductory offer (Apple's minimum).
@MainActor
final class Store: ObservableObject {
    static let monthlyID = "app.rutea.ios.pro.monthly"
    static let yearlyID = "app.rutea.ios.pro.yearly"

    /// Rutea Empresas: another subscription group, bought by the owner. Same ids in apps/api/src/modules/fleet/plans.ts.
    static let companySizes = [5, 15]
    static func companyID(_ drivers: Int, yearly: Bool) -> String { "app.rutea.ios.company\(drivers).\(yearly ? "yearly" : "monthly")" }
    private static let companyIDs = companySizes.flatMap { [companyID($0, yearly: false), companyID($0, yearly: true)] }

    @Published private(set) var products: [Product] = []
    @Published private(set) var companyTrialEligible = true
    /// Starts with what the last check said, so that a subscriber never sees the free app while the App Store answers.
    @Published private(set) var isPro = UserDefaults.standard.bool(forKey: "wasPro")
    /// The App Store has said whether there is a subscription.
    @Published private(set) var checked = false
    @Published private(set) var trialEligible = true
    @Published var purchasing = false
    @Published var lastError: String?

    private var updates: Task<Void, Never>?
    /// Called with each current Rutea Pro or Rutea Empresas transaction (JWS), so the server can verify the plan.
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
    func company(_ drivers: Int, yearly: Bool) -> Product? { products.first { $0.id == Self.companyID(drivers, yearly: yearly) } }

    func load() async {
        do {
            products = try await Product.products(for: [Self.monthlyID, Self.yearlyID] + Self.companyIDs)
            if let sub = yearly?.subscription { trialEligible = await sub.isEligibleForIntroOffer }
            if let sub = company(5, yearly: true)?.subscription { companyTrialEligible = await sub.isEligibleForIntroOffer }
        } catch {
            lastError = String(localized: "No se han podido cargar los planes.")
        }
        await refreshEntitlements()
    }

    func refreshEntitlements() async {
        var pro = ProcessInfo.processInfo.arguments.contains("-forcePro")
        var signed: [String] = []
        for await result in Transaction.currentEntitlements {
            guard case .verified(let t) = result, t.productType == .autoRenewable, t.revocationDate == nil else { continue }
            let isProProduct = [Self.monthlyID, Self.yearlyID].contains(t.productID)
            guard isProProduct || Self.companyIDs.contains(t.productID) else { continue }
            if isProProduct { pro = true }
            signed.append(result.jwsRepresentation)
        }
        isPro = pro
        checked = true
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

    func restore(company: Bool = false) async {
        try? await AppStore.sync()
        await refreshEntitlements()
        if !isPro, !company { lastError = String(localized: "No hay compras que restaurar en esta cuenta.") }
    }
}
