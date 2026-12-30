import MapKit
import SwiftUI

/// Plan screen: map, route profile, totals vs. original order, list of stops and "Empezar".
struct RoutePlanView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    var onStart: () -> Void
    var openScanner: () -> Void
    @State private var mode: OptimizationMode = .balanced
    @State private var camera: MapCameraPosition = .automatic
    @State private var editing: DeliveryDto?

    var body: some View {
        if let route = model.route {
            ScrollView {
                VStack(spacing: 0) {
                    RouteMap(route: route, position: $camera)
                        .frame(height: 300)
                        .overlay(alignment: .topLeading) {
                            Button { dismiss() } label: {
                                Image(systemName: "chevron.left").font(.system(size: 17, weight: .bold)).foregroundStyle(Theme.ink)
                                    .frame(width: 44, height: 44).background(Theme.surface, in: Circle()).shadow(radius: 4)
                            }
                            .accessibilityLabel("Volver")
                            .padding(.leading, 16).padding(.top, 58)
                        }

                    VStack(spacing: 14) {
                        modePicker
                        VStack(spacing: 8) {
                            StartPointCard()
                            VehicleCard()
                            if route.openCount > 1 { FirstStopCard { d in begin(with: d) } }
                        }
                        totals(route)
                        lateNotice(route)
                        stopList(route)
                    }
                    .padding(16)
                    .background(Theme.background, in: UnevenRoundedRectangle(topLeadingRadius: 28, topTrailingRadius: 28))
                    .offset(y: -28)
                    .padding(.bottom, 70)
                }
            }
            .background(Theme.background)
            .ignoresSafeArea(edges: .top)
            .toolbar(.hidden, for: .navigationBar)
            .safeAreaInset(edge: .bottom) { bottomBar(route) }
            .sheet(item: $editing) { d in StopDetailsView(delivery: d) }
            .onAppear {
                mode = route.optimizationMode
                camera = RouteMap.overview(route)
            }
        }
    }

    private var modePicker: some View {
        HStack(spacing: 2) {
            ForEach(OptimizationMode.allCases.reversed()) { m in
                let locked = model.isLimited(store.isPro) && !PlanLimits.freeModes.contains(m)
                modeButton(m.label, selected: !model.isFree && mode == m, locked: locked) {
                    if locked { model.paywall = .mode } else { mode = m; model.isFree = false }
                }
            }
            modeButton(String(localized: "Libre"), selected: model.isFree, locked: false) {
                guard !model.isFree else { return }
                model.isFree = true
                if let r = model.route, needsPlan(r) { Task { await measure() } }
            }
            .accessibilityIdentifier("plan.free")
        }
        .padding(4)
        .background(Theme.surface2, in: RoundedRectangle(cornerRadius: 14))
        .disabled(model.busy)
    }

    private func modeButton(_ label: String, selected: Bool, locked: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 3) {
                Text(label).lineLimit(1).minimumScaleFactor(0.7)
                if locked { Image(systemName: "lock.fill").font(.system(size: 9)) }
            }
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(Theme.ink)
            .padding(.horizontal, 4)
            .frame(maxWidth: .infinity, minHeight: 40)
            .background(selected ? Theme.surface : .clear, in: RoundedRectangle(cornerRadius: 10))
            .shadow(color: selected ? .black.opacity(0.1) : .clear, radius: 2, y: 1)
        }
        .accessibilityLabel(locked ? String(localized: "\(label), Pro") : label)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    /// Without a plan, or with one that no longer holds.
    private func needsPlan(_ r: RouteDto) -> Bool {
        !r.isOptimized || r.plan?.stale != false || (model.firstStop.map { $0.id != r.current?.id } ?? false)
    }

    /// Distances and times of the driver's own order.
    @discardableResult
    private func measure() async -> Bool {
        let done = await model.optimize(mode: model.route?.optimizationMode ?? .balanced, isPro: store.isPro, keepOrder: true)
        if let route = model.route { withAnimation { camera = RouteMap.overview(route) } }
        return done
    }

    @ViewBuilder private func totals(_ r: RouteDto) -> some View {
        Card(padding: 14) {
            if let plan = r.plan, !plan.stale {
                HStack(alignment: .top) {
                    metric(Fmt.distance(plan.totals.distanceM), "distancia")
                    metric(Fmt.duration(plan.totals.durationS), "en ruta")
                    if let c = plan.comparison, c.baseline.distanceM > c.optimized.distanceM {
                        metric("−\(Fmt.distance(c.baseline.distanceM - c.optimized.distanceM))", "ahorrados", color: Theme.success)
                    }
                }
            } else {
                HStack {
                    Image(systemName: "sparkles").foregroundStyle(Theme.softInk)
                    Text(model.isFree ? String(localized: "Tú decides el orden: elige la primera parada y sal cuando quieras.") : r.isOptimized ? String(localized: "Hay cambios: vuelve a optimizar.") : String(localized: "Pulsa «Optimizar» para ordenar las \(r.deliveries.count) paradas."))
                        .font(.system(size: 15, weight: .medium)).foregroundStyle(Theme.ink)
                }
            }
        }
    }

    @ViewBuilder private func lateNotice(_ r: RouteDto) -> some View {
        let late = r.plan?.stale == false ? r.deliveries.filter(\.isLate).count : 0
        if late > 0 {
            Label(late == 1 ? String(localized: "1 parada queda fuera de su franja horaria. Sal antes o cambia el orden.") : String(localized: "\(late) paradas quedan fuera de su franja horaria. Sal antes o cambia el orden."),
                  systemImage: "clock.badge.exclamationmark")
                .font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.warnInk)
                .padding(12).frame(maxWidth: .infinity, alignment: .leading)
                .background(Theme.warnBg, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                .accessibilityIdentifier("plan.late")
        }
    }

    private func metric(_ value: String, _ label: LocalizedStringKey, color: Color = Theme.ink) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(value).font(.system(size: 20, weight: .heavy)).foregroundStyle(color).minimumScaleFactor(0.7).lineLimit(1)
            Text(label).font(.system(size: 12)).foregroundStyle(Theme.muted)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func stopList(_ r: RouteDto) -> some View {
        VStack(spacing: 0) {
            ForEach(Array(r.ordered.enumerated()), id: \.element.id) { idx, d in
                HStack(spacing: 12) {
                    StopDot(number: d.sequence ?? idx + 1, status: d.status, priority: d.priority)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(d.line1).font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.ink).lineLimit(1)
                        Text([d.city, d.priority != .normal ? d.priority.label : nil, d.packageSize?.short, d.window.label, d.etaAt.map { Fmt.time($0) }].compactMap { $0 }.joined(separator: " · "))
                            .font(.system(size: 13)).foregroundStyle(Theme.muted)
                        if d.isLate, r.plan?.stale == false {
                            Label("Llegas fuera de la franja", systemImage: "clock.badge.exclamationmark").font(.system(size: 13, weight: .semibold)).foregroundStyle(Theme.warnInk)
                        }
                    }
                    Spacer()
                    if !d.status.isOpen { Text(d.status.label).font(.system(size: 12, weight: .semibold)).foregroundStyle(Theme.muted) }
                }
                .padding(.horizontal, 14).padding(.vertical, 12)
                .contentShape(Rectangle())
                .onTapGesture { editing = d }
                .contextMenu {
                    if d.status.isOpen { Button { begin(with: d) } label: { Label("Empezar por esta parada", systemImage: "flag.fill") } }
                    Button { editing = d } label: { Label("Notas, horario y tamaño", systemImage: "square.and.pencil") }
                    Button(role: .destructive) { Task { await model.removeDelivery(d) } } label: { Label("Quitar parada", systemImage: "trash") }
                }
                if idx < r.deliveries.count - 1 { Divider().overlay(Theme.line).padding(.leading, 52) }
            }
            Button(action: openScanner) {
                Label("Añadir paradas", systemImage: "plus").font(.system(size: 15, weight: .semibold)).frame(maxWidth: .infinity, minHeight: 48)
            }
            .foregroundStyle(Theme.primary)
        }
        .background(Theme.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(Theme.line))
    }

    /// nil: back to the order the app suggests.
    private func begin(with d: DeliveryDto?) {
        guard d?.id != model.firstStop?.id else { return }
        model.chooseFirstStop(d)
        Task {
            if model.isFree { await measure(); return }
            await model.optimize(mode: mode, isPro: store.isPro)
            if let route = model.route { withAnimation { camera = RouteMap.overview(route) } }
        }
    }

    private func bottomBar(_ r: RouteDto) -> some View {
        let needsOptimize = !model.isFree && (needsPlan(r) || r.optimizationMode != mode || model.planKeepsOrder)
        return Button {
            Task {
                if needsOptimize {
                    await model.optimize(mode: mode, isPro: store.isPro)
                    if let route = model.route { withAnimation { camera = RouteMap.overview(route) } }
                } else {
                    if needsPlan(r) { guard await measure() else { return } }
                    await model.startRoute()
                    if model.route?.status == .in_progress { onStart() }
                }
            }
        } label: {
            if model.busy { ProgressView().tint(Theme.onPrimary) } else { Text(needsOptimize ? "Optimizar ruta" : "Empezar ruta") }
        }
        .buttonStyle(PrimaryButtonStyle())
        .disabled(model.busy)
        .accessibilityIdentifier("plan.main")
        .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 4)
        .background { Theme.background.ignoresSafeArea() }
    }
}
