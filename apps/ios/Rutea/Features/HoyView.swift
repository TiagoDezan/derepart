import SwiftUI

enum HoyRoute: Hashable { case plan, drive }

struct HoyView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var store: Store
    var openScanner: () -> Void
    @State private var path: [HoyRoute] = []
    @State private var addingAddress = false
    @State private var importingPhotos = false
    @State private var dictating = false
    @State private var stats: StatsDto?

    var body: some View {
        NavigationStack(path: $path) {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    header
                    routeCard
                    CompanyHoySection()
                    VStack(spacing: 0) {
                        row(icon: "plus", title: String(localized: "Añadir dirección"), detail: String(localized: "Escribir o buscar una dirección")) { addingAddress = true }
                            .accessibilityIdentifier("hoy.add")
                        Divider().overlay(Theme.line)
                        row(icon: "photo.on.rectangle.angled", title: String(localized: "Importar fotos"), detail: String(localized: "Lee varias etiquetas de tu galería")) { importingPhotos = true }
                            .accessibilityIdentifier("hoy.import")
                        Divider().overlay(Theme.line)
                        row(icon: "mic.fill", title: String(localized: "Añadir por voz"), detail: String(localized: "Dicta las direcciones una tras otra")) { dictating = true }
                            .accessibilityIdentifier("hoy.voice")
                        Divider().overlay(Theme.line)
                        row(icon: "chart.line.uptrend.xyaxis", title: String(localized: "Ahorro acumulado"),
                            detail: stats.flatMap { $0.savedDistanceKm > 0 ? String(localized: "≈ \(Fmt.distance($0.savedDistanceKm * 1000)) menos · \($0.deliveriesDone) entregas") : nil } ?? String(localized: "Se calcula al optimizar tu primera ruta"))
                    }
                    .background(Theme.surface, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).stroke(Theme.line))
                    if !store.isPro { proBanner }
                }
                .padding(.horizontal, 20)
                .padding(.top, 8)
            }
            .aboveMenu()
            .background(Theme.background)
            .refreshable { await model.refresh(); await model.loadCompanies(); stats = try? await model.backend.stats() }
            .navigationDestination(for: HoyRoute.self) { dest in
                switch dest {
                case .plan: RoutePlanView(onStart: { path = [.drive] }, openScanner: openScanner)
                case .drive: DeliveryModeView()
                }
            }
            .toolbar(.hidden, for: .navigationBar)
            .sheet(isPresented: $addingAddress) { AddAddressView() }
            .sheet(isPresented: $importingPhotos) { ImportPhotosView(onOptimized: { path = [.plan] }) }
            .sheet(isPresented: $dictating) { VoiceAddView(onOptimized: { path = [.plan] }) }
            .task { stats = try? await model.backend.stats() }
        }
        .onChange(of: model.link, initial: true) { _, _ in follow() }
        .onChange(of: model.route?.id) { _, _ in follow() }
        // The menu and the rotation follow the navigation path: plan and driving hide the menu,
        // only driving mode can turn to landscape.
        .onChange(of: path) { _, p in
            model.hideTabBar = !p.isEmpty
            Orientation.allow(p.last == .drive ? .allButUpsideDown : .portrait)
        }
    }

    /// A link from a widget waits here until the route is loaded (cold start).
    private func follow() {
        guard let link = model.link, link != .scan, let r = model.route else { return }
        model.link = nil
        model.companyDraft = nil
        addingAddress = false; importingPhotos = false; dictating = false
        guard !r.deliveries.isEmpty else { path = []; return }
        path = [r.status == .in_progress ? .drive : .plan]
        if link == .navigate, r.status == .in_progress, let next = r.current { model.navigate(to: next) }
    }

    private var header: some View {
        HStack(alignment: .center) {
            VStack(alignment: .leading, spacing: 2) {
                Text(Fmt.today()).font(.system(size: 14, weight: .medium)).foregroundStyle(Theme.muted)
                Text("Hoy").font(.system(size: 34, weight: .heavy)).foregroundStyle(Theme.ink)
            }
            Spacer()
            if store.isPro {
                Pill(text: "PRO", background: Theme.soft, foreground: Theme.softInk)
            } else if model.session == .demo {
                Pill(text: "DEMO")
            }
        }
        .padding(.top, 12)
    }

    @ViewBuilder private var routeCard: some View {
        let r = model.route
        VStack(alignment: .leading, spacing: 16) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 4) {
                    Text("RUTA DE HOY").font(.system(size: 13, weight: .bold)).opacity(0.85)
                    Text(r?.name ?? String(localized: "Sin ruta todavía")).font(.system(size: 22, weight: .bold)).lineLimit(1)
                    if let c = r?.company { Label(c.name, systemImage: "building.2.fill").font(.system(size: 14, weight: .semibold)).accessibilityIdentifier("hoy.company") }
                }
                Spacer()
                if let r { Text(r.status.label).font(.system(size: 13, weight: .semibold)).padding(.horizontal, 10).padding(.vertical, 6).background(.white.opacity(0.2), in: Capsule()) }
            }
            HStack(alignment: .top) {
                stat(r.map { "\($0.deliveries.count)" } ?? "0", "paradas")
                stat(r?.plan.map { "≈ \(Fmt.distance($0.totals.distanceM))" } ?? "—", "estimado")
                stat(r?.plan.map { "≈ \(Fmt.duration($0.totals.durationS))" } ?? "—", "en ruta")
            }
            Button { mainAction() } label: {
                Label(mainTitle, systemImage: mainIcon)
                    .font(.system(size: 17, weight: .bold))
                    .frame(maxWidth: .infinity, minHeight: 52)
                    .foregroundStyle(Theme.primary)
                    .background(Theme.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            }
            .accessibilityIdentifier("hoy.main")
        }
        .padding(20)
        .foregroundStyle(Theme.onPrimary)
        .background(Theme.primary, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
    }

    private var mainTitle: String {
        guard let r = model.route, !r.deliveries.isEmpty else { return String(localized: "Escanear etiquetas") }
        if r.status == .in_progress { return String(localized: "Seguir repartiendo") }
        return String(localized: "Optimizar y empezar")
    }

    private var mainIcon: String {
        guard let r = model.route, !r.deliveries.isEmpty else { return "viewfinder" }
        return r.status == .in_progress ? "play.fill" : "location.north.fill"
    }

    private func mainAction() {
        guard let r = model.route, !r.deliveries.isEmpty else { return openScanner() }
        path = [r.status == .in_progress ? .drive : .plan]
    }

    private func stat(_ value: String, _ label: LocalizedStringKey) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(value).font(.system(size: 22, weight: .heavy)).minimumScaleFactor(0.7).lineLimit(1)
            Text(label).font(.system(size: 13)).opacity(0.85)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func row(icon: String, title: String, detail: String, action: (() -> Void)? = nil) -> some View {
        Button { action?() } label: {
            HStack(spacing: 14) {
                Image(systemName: icon)
                    .font(.system(size: 17, weight: .bold))
                    .foregroundStyle(Theme.softInk)
                    .frame(width: 40, height: 40)
                    .background(Theme.soft, in: RoundedRectangle(cornerRadius: 12))
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.system(size: 15, weight: .bold)).foregroundStyle(Theme.ink)
                    Text(detail).font(.system(size: 13)).foregroundStyle(Theme.muted).multilineTextAlignment(.leading)
                }
                Spacer()
                if action != nil { Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.muted) }
            }
            .padding(14)
        }
        .disabled(action == nil)
    }

    private var proBanner: some View {
        Button { model.paywall = .settings } label: {
            HStack(spacing: 12) {
                Image(systemName: "sparkles").font(.system(size: 18, weight: .bold)).foregroundStyle(Theme.onMint)
                    .frame(width: 40, height: 40).background(Theme.mint, in: RoundedRectangle(cornerRadius: 12))
                VStack(alignment: .leading, spacing: 2) {
                    Text(String(localized: "Plan gratuito: hasta \(PlanLimits.freeStops) paradas")).font(.system(size: 15, weight: .bold)).foregroundStyle(Theme.ink)
                    Text("Con Rutea Pro, paradas ilimitadas").font(.system(size: 13)).foregroundStyle(Theme.muted)
                }
                Spacer()
                Image(systemName: "chevron.right").foregroundStyle(Theme.muted)
            }
            .padding(14)
            .background(Theme.surface, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).stroke(Theme.line))
        }
        .accessibilityIdentifier("hoy.pro")
    }
}
