import StoreKit
import SwiftUI

struct PaywallView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    let reason: PaywallReason
    @State private var yearly = true

    private var selected: Product? { yearly ? store.yearly : store.monthly }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                HStack {
                    Spacer()
                    Button { dismiss() } label: {
                        Image(systemName: "xmark").font(.system(size: 15, weight: .bold)).foregroundStyle(Theme.ink)
                            .frame(width: 44, height: 44).background(Theme.surface2, in: Circle())
                    }
                    .accessibilityLabel("Cerrar")
                    .accessibilityIdentifier("paywall.close")
                }
                VStack(alignment: .leading, spacing: 8) {
                    if let badge { Pill(text: badge, background: Theme.soft, foreground: Theme.softInk) }
                    Text(headline).font(.system(size: 30, weight: .heavy)).foregroundStyle(Theme.ink).fixedSize(horizontal: false, vertical: true)
                }
                VStack(alignment: .leading, spacing: 12) {
                    perk(String(localized: "Paradas ilimitadas"), String(localized: "Y tantas rutas al día como necesites"))
                    perk(String(localized: "GPS de Rutea con voz"), String(localized: "Giro a giro hasta cada puerta, sin cambiar de app"))
                    perk(String(localized: "Comprobante de entrega"), String(localized: "Foto o firma del cliente, para compartir"))
                    perk(String(localized: "Resumen del día en PDF y Excel"), String(localized: "Listo para enviar a tu empresa"))
                    perk(String(localized: "Los tres perfiles de ruta"), String(localized: "Más rápida, más económica o equilibrada"))
                    perk(String(localized: "IA para etiquetas difíciles"), String(localized: "Hasta 110 lecturas al día: etiquetas arrugadas, a mano o torcidas"))
                    perk(String(localized: "Recalcular desde donde estás"), String(localized: "Paquetes nuevos a mitad de ruta"))
                    perk(String(localized: "Historial y estadísticas completos"), String(localized: "Km, tiempo y combustible ahorrados"))
                }
                VStack(spacing: 10) {
                    plan(store.yearly, fallback: "19.99", title: String(localized: "Anual"), isOn: yearly, detail: yearlyDetail) { yearly = true }
                    plan(store.monthly, fallback: "2.99", title: String(localized: "Mensual"), isOn: !yearly, detail: String(localized: "Sin permanencia")) { yearly = false }
                }
                Button {
                    guard let p = selected else { return }
                    Task { if await store.purchase(p, accountID: model.me?.user.id) { dismiss() } }
                } label: {
                    if store.purchasing { ProgressView().tint(Theme.onPrimary) } else { Text(ctaTitle) }
                }
                .buttonStyle(PrimaryButtonStyle(height: 58))
                .disabled(selected == nil || store.purchasing)

                Text(legal).font(.system(size: 12)).foregroundStyle(Theme.muted).frame(maxWidth: .infinity).multilineTextAlignment(.center)
                HStack(spacing: 18) {
                    Button("Restaurar compras") { Task { await store.restore(); if store.isPro { dismiss() } } }
                    Link("Términos", destination: URL(string: "https://www.apple.com/legal/internet-services/itunes/dev/stdeula/")!)
                    Link("Privacidad", destination: URL(string: "https://studio.noobperdido.com/policies/rutea")!)
                }
                .font(.system(size: 13)).foregroundStyle(Theme.muted).frame(maxWidth: .infinity)
            }
            .padding(20)
        }
        .background(Theme.surface)
        .task { if store.products.isEmpty { await store.load() } }
    }

    private var badge: String? {
        switch reason {
        case .stops: String(localized: "Tu ruta tiene más de \(PlanLimits.freeStops) paradas")
        case .mode: String(localized: "Perfil de ruta Pro")
        case .ai: String(localized: "Lectura con IA")
        case .recalc: String(localized: "Recalcular a mitad de ruta")
        case .history: String(localized: "Historial completo")
        case .gps: String(localized: "GPS de Rutea con voz")
        case .proof: String(localized: "Comprobante de entrega")
        case .export: String(localized: "Resumen del día en PDF y Excel")
        case .settings: nil
        }
    }

    private var headline: String {
        reason == .stops ? String(localized: "El plan gratuito llega a \(PlanLimits.freeStops). Con Rutea Pro, sin límites.") : String(localized: "Reparte más con Rutea Pro.")
    }

    private var trialDays: Int? {
        #if DEBUG
        // Store screenshots run without StoreKit products: show the 3-day trial they will have.
        if selected == nil, ProcessInfo.processInfo.arguments.contains("-shotScan") { return 3 }
        #endif
        guard store.trialEligible, let offer = selected?.subscription?.introductoryOffer, offer.paymentMode == .freeTrial else { return nil }
        let p = offer.period
        switch p.unit {
        case .day: return p.value
        case .week: return p.value * 7
        default: return nil
        }
    }

    private var ctaTitle: String { trialDays.map { String(localized: "Probar \($0) días gratis") } ?? String(localized: "Suscribirme") }

    private var yearlyDetail: String {
        guard let y = store.yearly, let m = store.monthly else { return String(localized: "\(Self.eur("1.67")) al mes · ahorra un \(44) %") }
        let perMonth = (y.price / 12).formatted(y.priceFormatStyle)
        let save = NSDecimalNumber(decimal: 1 - y.price / (m.price * 12)).doubleValue
        return String(localized: "\(perMonth) al mes · ahorra un \(Int((save * 100).rounded())) %")
    }

    private var legal: String {
        let amount = selected?.displayPrice ?? Self.eur(yearly ? "19.99" : "2.99")
        let price = yearly ? String(localized: "\(amount) al año") : String(localized: "\(amount) al mes")
        let first = trialDays.map { String(localized: "Gratis durante \($0) días; después, \(price)") } ?? price.capitalizedFirst
        return String(localized: "\(first). Se renueva automáticamente. Cancela cuando quieras en Ajustes del iPhone.")
    }

    private func perk(_ title: String, _ detail: String) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: "checkmark").font(.system(size: 12, weight: .heavy)).foregroundStyle(Theme.onMint)
                .frame(width: 24, height: 24).background(Theme.mint, in: Circle())
            VStack(alignment: .leading, spacing: 1) {
                Text(title).font(.system(size: 15, weight: .bold)).foregroundStyle(Theme.ink)
                Text(detail).font(.system(size: 13)).foregroundStyle(Theme.muted)
            }
        }
    }

    /// Price shown when StoreKit products have not loaded, in the user's number format.
    static func eur(_ amount: String) -> String {
        (Decimal(string: amount) ?? 0).formatted(.currency(code: "EUR"))
    }

    private func plan(_ product: Product?, fallback: String, title: String, isOn: Bool, detail: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Circle().strokeBorder(isOn ? Theme.primary : Theme.muted, lineWidth: isOn ? 7 : 2).frame(width: 22, height: 22)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.system(size: 16, weight: .bold)).foregroundStyle(Theme.ink)
                    Text(detail).font(.system(size: 13)).foregroundStyle(Theme.muted)
                }
                Spacer()
                Text(product?.displayPrice ?? Self.eur(fallback)).font(.system(size: 16, weight: .heavy)).foregroundStyle(Theme.ink)
            }
            .padding(14)
            .background(isOn ? Theme.soft.opacity(0.5) : Theme.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(isOn ? Theme.primary : Theme.line, lineWidth: isOn ? 2 : 1))
        }
        .accessibilityAddTraits(isOn ? .isSelected : [])
    }
}
