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
                }
                VStack(alignment: .leading, spacing: 8) {
                    if let badge { Pill(text: badge, background: Theme.soft, foreground: Theme.softInk) }
                    Text(headline).font(.system(size: 30, weight: .heavy)).foregroundStyle(Theme.ink).fixedSize(horizontal: false, vertical: true)
                }
                VStack(alignment: .leading, spacing: 12) {
                    perk("Paradas ilimitadas", "Y tantas rutas al día como necesites")
                    perk("Los tres perfiles de ruta", "Más rápida, más económica o equilibrada")
                    perk("IA para etiquetas difíciles", "Hasta 110 lecturas al día: etiquetas arrugadas, a mano o torcidas")
                    perk("Recalcular desde donde estás", "Paquetes nuevos a mitad de ruta")
                    perk("Historial y estadísticas completos", "Km, tiempo y combustible ahorrados")
                }
                VStack(spacing: 10) {
                    plan(store.yearly, title: "Anual", isOn: yearly, detail: yearlyDetail) { yearly = true }
                    plan(store.monthly, title: "Mensual", isOn: !yearly, detail: "Sin permanencia") { yearly = false }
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
                    Link("Privacidad", destination: URL(string: "https://studio.noobperdido.com/rutea/privacidad")!)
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
        case .stops: "Tu ruta tiene más de \(PlanLimits.freeStops) paradas"
        case .mode: "Perfil de ruta Pro"
        case .ai: "Lectura con IA"
        case .recalc: "Recalcular a mitad de ruta"
        case .history: "Historial completo"
        case .settings: nil
        }
    }

    private var headline: String {
        reason == .stops ? "El plan gratuito llega a \(PlanLimits.freeStops). Con Rutea Pro, sin límites." : "Reparte más con Rutea Pro."
    }

    private var trialDays: Int? {
        guard store.trialEligible, let offer = selected?.subscription?.introductoryOffer, offer.paymentMode == .freeTrial else { return nil }
        let p = offer.period
        switch p.unit {
        case .day: return p.value
        case .week: return p.value * 7
        default: return nil
        }
    }

    private var ctaTitle: String { trialDays.map { "Probar \($0) días gratis" } ?? "Suscribirme" }

    private var yearlyDetail: String {
        guard let y = store.yearly, let m = store.monthly else { return "1,67 € al mes · ahorra un 44 %" }
        let perMonth = (y.price / 12).formatted(y.priceFormatStyle)
        let save = NSDecimalNumber(decimal: 1 - y.price / (m.price * 12)).doubleValue
        return "\(perMonth) al mes · ahorra un \(Int((save * 100).rounded())) %"
    }

    private var legal: String {
        let price = (selected?.displayPrice ?? (yearly ? "19,99 €" : "2,99 €")) + (yearly ? " al año" : " al mes")
        let start = trialDays.map { "Gratis durante \($0) días; después, " } ?? ""
        let first = start.isEmpty ? price.capitalizedFirst : start + price
        return "\(first). Se renueva automáticamente. Cancela cuando quieras en Ajustes del iPhone."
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

    private func plan(_ product: Product?, title: String, isOn: Bool, detail: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Circle().strokeBorder(isOn ? Theme.primary : Theme.muted, lineWidth: isOn ? 7 : 2).frame(width: 22, height: 22)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.system(size: 16, weight: .bold)).foregroundStyle(Theme.ink)
                    Text(detail).font(.system(size: 13)).foregroundStyle(Theme.muted)
                }
                Spacer()
                Text(product?.displayPrice ?? (title == "Anual" ? "19,99 €" : "2,99 €")).font(.system(size: 16, weight: .heavy)).foregroundStyle(Theme.ink)
            }
            .padding(14)
            .background(isOn ? Theme.soft.opacity(0.5) : Theme.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(isOn ? Theme.primary : Theme.line, lineWidth: isOn ? 2 : 1))
        }
        .accessibilityAddTraits(isOn ? .isSelected : [])
    }
}
