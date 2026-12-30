import StoreKit
import SwiftUI

extension CompanyDto {
    /// Without a plan, or with more drivers than it covers, the server takes no new routes.
    var canPlan: Bool { plan.map { $0.active && !$0.isOver } ?? true }
}

/// What a manager has to know about the plan before going on; nothing while it covers everyone.
struct CompanyPlanNotice: View {
    let company: CompanyDto
    var inviting = false
    @State private var choosing = false

    private var text: (title: String, detail: String)? {
        guard let p = company.plan else { return nil }
        let owner = company.role == .owner
        if !p.active {
            return (owner ? String(localized: "Elige un plan para tu empresa") : String(localized: "La empresa no tiene un plan activo"),
                    owner ? String(localized: "Para invitar a repartidores y crear rutas") : String(localized: "El dueño puede elegirlo en Ajustes > Empresa"))
        }
        if p.isOver { return (String(localized: "Hay más repartidores que en el plan"), String(localized: "\(p.drivers) repartidores y el plan llega a \(p.maxDrivers). Cambia de plan o quita a alguno para crear rutas.")) }
        if p.isFull, inviting { return (String(localized: "Plan completo"), String(localized: "\(p.drivers) de \(p.maxDrivers) repartidores")) }
        return nil
    }

    var body: some View {
        if let text {
            RowCard {
                if company.role == .owner {
                    Button { choosing = true } label: { InfoRow(icon: "creditcard.fill", title: text.title, detail: text.detail) { Chevron() } }
                        .buttonStyle(.plain).accessibilityIdentifier("plan.notice")
                } else {
                    InfoRow(icon: "creditcard.fill", title: text.title, detail: text.detail) {}
                }
            }
            .sheet(isPresented: $choosing) { CompanyPlanView(companyId: company.id) }
        }
    }
}

/// The two sizes of Rutea Empresas, by month or by year. Bigger fleets write to us.
struct CompanyPlanView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    let companyId: String
    @State private var size = 5
    @State private var yearly = false
    @State private var activating = false
    @State private var problem: String?

    private var plan: CompanyPlan { model.companies.first { $0.id == companyId }?.plan ?? .init() }
    private var selected: Product? { store.company(size, yearly: yearly) }
    /// Paid on the other phone system: buying here too would be paying twice.
    private var elsewhere: Bool { plan.active && plan.store == "google" }
    private var fallback: String { size == 5 ? (yearly ? "299.99" : "29.99") : (yearly ? "699.99" : "69.99") }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    Text("Todo tu equipo, desde tu móvil.").font(.system(size: 28, weight: .heavy)).foregroundStyle(Theme.ink).fixedSize(horizontal: false, vertical: true)
                    VStack(alignment: .leading, spacing: 10) {
                        perk("Crea las rutas y repártelas en un toque")
                        perk("Mira en el mapa a quien va en ruta")
                        perk("Tus repartidores no pagan nada")
                    }
                    if plan.active {
                        Text("Ahora: \(plan.drivers) de \(plan.maxDrivers) repartidores").font(.system(size: 15, weight: .bold)).foregroundStyle(Theme.primary).accessibilityIdentifier("plan.current")
                    }
                    if elsewhere {
                        Text("Tu plan se compró en Google Play. Cámbialo o cancélalo allí, desde un móvil Android.").font(.system(size: 15)).foregroundStyle(Theme.muted)
                    } else { choices }
                    RowCard {
                        Link(destination: URL(string: "mailto:studio@noobperdido.com?subject=Rutea%20Empresas")!) {
                            InfoRow(icon: "envelope.fill", title: String(localized: "¿Más de 15 repartidores?"), detail: String(localized: "Escríbenos y te preparamos un precio")) { Chevron() }
                        }
                    }
                }
                .padding(20)
            }
            .background(Theme.surface)
            .navigationTitle("Rutea Empresas").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } } }
            .alert("Aviso", isPresented: Binding(get: { problem != nil }, set: { if !$0 { problem = nil } })) { Button("Vale", role: .cancel) {} } message: { Text(problem ?? "") }
        }
        .task {
            size = plan.active ? max(plan.maxDrivers, 5) : plan.drivers > 5 ? 15 : 5
            if store.company(5, yearly: false) == nil { await store.load() }
        }
    }

    @ViewBuilder private var choices: some View {
        Picker("Pago", selection: $yearly) { Text("Al mes").tag(false); Text("Al año · 2 meses gratis").tag(true) }
            .pickerStyle(.segmented).accessibilityIdentifier("plan.period")
        VStack(spacing: 10) { ForEach(Store.companySizes, id: \.self) { row($0) } }
        Button { Task { await buy() } } label: {
            if store.purchasing || activating { ProgressView().tint(Theme.onPrimary) } else { Text(ctaTitle) }
        }
        .buttonStyle(PrimaryButtonStyle(height: 58))
        .disabled(selected == nil || store.purchasing || activating)
        .accessibilityIdentifier("plan.buy")
        Text(legal).font(.system(size: 12)).foregroundStyle(Theme.muted).frame(maxWidth: .infinity).multilineTextAlignment(.center)
        HStack(spacing: 18) {
            Button("Restaurar compras") { Task { await store.restore(company: true); await activate(String(localized: "No hay compras que restaurar en esta cuenta.")) } }
            Link("Términos", destination: URL(string: "https://www.apple.com/legal/internet-services/itunes/dev/stdeula/")!)
            Link("Privacidad", destination: URL(string: "https://studio.noobperdido.com/policies/rutea")!)
        }
        .font(.system(size: 13)).foregroundStyle(Theme.muted).frame(maxWidth: .infinity)
    }

    private func perk(_ text: LocalizedStringKey) -> some View {
        HStack(spacing: 12) {
            Image(systemName: "checkmark").font(.system(size: 12, weight: .heavy)).foregroundStyle(Theme.onMint).frame(width: 24, height: 24).background(Theme.mint, in: Circle())
            Text(text).font(.system(size: 15, weight: .bold)).foregroundStyle(Theme.ink)
        }
    }

    private func row(_ n: Int) -> some View {
        let on = n == size, few = n < plan.drivers
        let price = store.company(n, yearly: yearly)?.displayPrice ?? PaywallView.eur(n == 5 ? (yearly ? "299.99" : "29.99") : (yearly ? "699.99" : "69.99"))
        return Button { size = n } label: {
            HStack(spacing: 12) {
                Circle().strokeBorder(on ? Theme.primary : Theme.muted, lineWidth: on ? 7 : 2).frame(width: 22, height: 22)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Hasta \(n) repartidores").font(.system(size: 16, weight: .bold)).foregroundStyle(Theme.ink)
                    if few { Text("Ahora tienes \(plan.drivers)").font(.system(size: 13)).foregroundStyle(Theme.warnInk) }
                }
                Spacer()
                Text(price).font(.system(size: 16, weight: .heavy)).foregroundStyle(Theme.ink)
            }
            .padding(14).frame(minHeight: 60)
            .background(on ? Theme.soft.opacity(0.5) : Theme.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(on ? Theme.primary : Theme.line, lineWidth: on ? 2 : 1))
        }
        .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : []).accessibilityIdentifier("plan.size\(n)")
    }

    private var trialDays: Int? {
        guard !plan.active, store.companyTrialEligible else { return nil }
        guard let product = selected else { return 14 }  // prices still loading: what the store will offer
        guard let offer = product.subscription?.introductoryOffer, offer.paymentMode == .freeTrial else { return nil }
        switch offer.period.unit {
        case .day: return offer.period.value
        case .week: return offer.period.value * 7
        default: return nil
        }
    }

    private var ctaTitle: String {
        if let d = trialDays { return String(localized: "Probar \(d) días gratis") }
        return plan.active ? String(localized: "Cambiar de plan") : String(localized: "Suscribirme")
    }

    private var legal: String {
        let amount = selected?.displayPrice ?? PaywallView.eur(fallback)
        let price = yearly ? String(localized: "\(amount) al año") : String(localized: "\(amount) al mes")
        let first = trialDays.map { String(localized: "Gratis durante \($0) días; después, \(price)") } ?? price.capitalizedFirst
        return String(localized: "\(first). Se renueva automáticamente. Cancela cuando quieras en Ajustes del iPhone.")
    }

    private func buy() async {
        // The server only takes a purchase that carries this account.
        guard let product = selected, let me = model.me?.user.id, UUID(uuidString: me) != nil else { return }
        store.lastError = nil
        if await store.purchase(product, accountID: me) {
            await activate(String(localized: "La compra está hecha, pero aún no hemos podido activarla. Espera un momento y toca Restaurar compras."))
        } else if let e = store.lastError {
            store.lastError = nil  // shown here, and not again by Ajustes
            problem = e
        }
    }

    /// The store has answered; the plan counts once the server has checked it.
    private func activate(_ failure: String) async {
        activating = true
        await model.loadCompanies()
        activating = false
        if plan.active { dismiss() } else { problem = failure }
    }
}
