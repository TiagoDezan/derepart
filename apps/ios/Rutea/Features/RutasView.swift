import SwiftUI

/// Route history. Free plan shows the last 7 days; Pro shows everything.
struct RutasView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var store: Store
    @State private var routes: [RouteSummaryDto] = []
    @State private var loaded = false
    @State private var day: DayItem?

    private struct DayItem: Identifiable { var id: Date }

    private var visible: [RouteSummaryDto] {
        guard !store.isPro else { return routes }
        let limit = Date().addingTimeInterval(-7 * 86_400)
        return routes.filter { (Fmt.parse($0.createdAt) ?? .now) >= limit }
    }

    var body: some View {
        NavigationStack {
            List {
                if loaded && routes.isEmpty {
                    ContentUnavailableView("Todavía no hay rutas", systemImage: "map", description: Text("Escanea tus etiquetas para crear la primera."))
                        .listRowBackground(Color.clear)
                }
                ForEach(visible) { r in
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text(r.name).font(.system(size: 16, weight: .bold)).foregroundStyle(Theme.ink)
                            Spacer()
                            Pill(text: r.status.label, background: r.status == .completed ? Theme.soft : Theme.surface2,
                                 foreground: r.status == .completed ? Theme.softInk : Theme.ink)
                        }
                        Text(String(localized: "\(Fmt.day(r.createdAt)) · \(r.deliveriesDone)/\(r.deliveriesTotal) entregas · \(Fmt.distance(r.plannedDistanceM))"))
                            .font(.system(size: 14)).foregroundStyle(Theme.muted)
                    }
                    .padding(.vertical, 4)
                    .contentShape(Rectangle())
                    .onTapGesture { day = Fmt.parse(r.startedAt ?? r.createdAt).map { DayItem(id: $0) } }
                    .accessibilityAddTraits(.isButton)
                    .accessibilityHint("Resumen del día")
                    .swipeActions {
                        Button(role: .destructive) {
                            Task {
                                try? await model.backend.deleteRoute(r.id)
                                if model.route?.id == r.id { model.setRoute(nil) }
                                await load()
                            }
                        } label: { Label("Borrar", systemImage: "trash") }
                    }
                }
                if !store.isPro && routes.count > visible.count {
                    Button { model.paywall = .history } label: {
                        Label("Ver todo el historial con Pro", systemImage: "lock.fill").font(.system(size: 15, weight: .semibold))
                    }
                }
            }
            .aboveMenu()
            .scrollContentBackground(.hidden)
            .background(Theme.background)
            .navigationTitle("Rutas")
            .refreshable { await load() }
            .task { await load() }
            .sheet(item: $day) { DaySummaryView(day: $0.id) }
        }
    }

    private func load() async {
        routes = (try? await model.backend.routes()) ?? []
        loaded = true
    }
}

struct ResumenView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var store: Store
    @State private var stats: StatsDto?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    if let s = stats {
                        LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible())], spacing: 12) {
                            tile("\(s.deliveriesDone)", "entregas")
                            tile(s.successRate.map { "\(Int(($0 * 100).rounded())) %" } ?? "—", "con éxito")
                            tile(Fmt.distance(s.distanceKm * 1000), "recorridos")
                            tile("\(s.routes)", "rutas")
                        }
                        Card {
                            VStack(alignment: .leading, spacing: 10) {
                                Text("Ahorro por optimizar").font(.system(size: 17, weight: .heavy)).foregroundStyle(Theme.ink)
                                saving(String(localized: "Distancia"), "≈ \(Fmt.distance(s.savedDistanceKm * 1000))")
                                saving(String(localized: "Tiempo"), "≈ \(Fmt.duration(s.savedDurationS))")
                                if let fuel = s.savedFuelL { saving(String(localized: "Combustible"), "≈ \(fuel.formatted(.number.precision(.fractionLength(1)).locale(Fmt.es))) l") }
                                Text("Comparado con el orden en que añadiste las paradas, con el mismo motor de rutas.")
                                    .font(.system(size: 12)).foregroundStyle(Theme.muted)
                            }
                        }
                        .blur(radius: store.isPro ? 0 : 6)
                        .overlay {
                            if !store.isPro {
                                Button { model.paywall = .history } label: {
                                    Label("Estadísticas completas con Pro", systemImage: "lock.fill")
                                        .font(.system(size: 15, weight: .bold)).foregroundStyle(Theme.onPrimary)
                                        .padding(.horizontal, 16).padding(.vertical, 12).background(Theme.primary, in: Capsule())
                                }
                            }
                        }
                    } else {
                        ProgressView().padding(40)
                    }
                }
                .padding(16)
            }
            .aboveMenu()
            .background(Theme.background)
            .navigationTitle("Resumen")
            .refreshable { stats = try? await model.backend.stats() }
            .task { stats = try? await model.backend.stats() }
        }
    }

    private func tile(_ value: String, _ label: LocalizedStringKey) -> some View {
        Card {
            VStack(alignment: .leading, spacing: 2) {
                Text(value).font(.system(size: 26, weight: .heavy)).foregroundStyle(Theme.ink).minimumScaleFactor(0.6).lineLimit(1)
                Text(label).font(.system(size: 13)).foregroundStyle(Theme.muted)
            }
        }
    }

    private func saving(_ label: String, _ value: String) -> some View {
        HStack { Text(label).foregroundStyle(Theme.muted); Spacer(); Text(value).font(.system(size: 16, weight: .bold)).foregroundStyle(Theme.success) }
            .font(.system(size: 15))
    }
}
