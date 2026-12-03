import MapKit
import SwiftUI

/// Full-screen GPS map for driving mode: follows the driver (heading up), whole-route overview
/// or north up, with the next stop and the delivery buttons always at hand.
struct FullMapView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.verticalSizeClass) private var vSize
    /// Shown inside driving mode when the phone is in landscape: the close button goes back to the stop list.
    var embedded = false
    @State private var camera: MapCameraPosition = .userLocation(followsHeading: true, fallback: .automatic)
    @State private var mode: CameraMode = .follow
    @State private var failing: DeliveryDto?

    enum CameraMode: CaseIterable { case follow, overview, north
        var label: String { switch self { case .follow: String(localized: "Seguir mi posición"); case .overview: String(localized: "Ver toda la ruta"); case .north: String(localized: "Norte arriba") } }
        var icon: String { switch self { case .follow: "location.north.line.fill"; case .overview: "map"; case .north: "safari" } }
    }

    var body: some View {
        ZStack {
            if let route = model.route {
                RouteMap(route: route, highlight: route.current?.id, position: $camera)
                    .ignoresSafeArea()
                    .onMapCameraChange { _ in }
            }
            if vSize == .compact {
                landscape
            } else {
                VStack(spacing: 0) {
                    topBar
                    HStack {
                        Spacer()
                        cameraButtons.padding(.trailing, 16).padding(.top, 24)
                    }
                    Spacer()
                    if let d = model.route?.current { bottomSheet(d) }
                }
            }
        }
        .onAppear { model.location.startUpdating() }
        .onDisappear { model.location.stopUpdating() }
        .confirmationDialog("¿Por qué no se ha entregado?", isPresented: Binding(get: { failing != nil }, set: { if !$0 { failing = nil } }), titleVisibility: .visible) {
            ForEach(FailureReason.allCases) { reason in
                Button(reason.label) { if let f = failing { model.mark(f, .delivery_failed, reason: reason) } }
            }
            Button("Cancelar", role: .cancel) {}
        }
    }

    private var cameraButtons: some View {
        VStack(spacing: 10) {
            ForEach(CameraMode.allCases, id: \.self) { m in
                Button { apply(m) } label: {
                    Image(systemName: m.icon)
                        .font(.system(size: 19, weight: .semibold))
                        .foregroundStyle(mode == m ? Theme.mint : Theme.ink)
                        .frame(width: 50, height: 50)
                        .background(mode == m ? Color(hex: 0x0E1A1F) : Theme.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                        .shadow(color: .black.opacity(0.15), radius: 6, y: 2)
                }
                .accessibilityLabel(m.label)
                .accessibilityAddTraits(mode == m ? .isSelected : [])
            }
        }
    }

    private var closeButton: some View {
        Button { dismiss() } label: {
            Image(systemName: embedded ? "list.bullet" : "arrow.down.right.and.arrow.up.left").font(.system(size: 18, weight: .bold)).foregroundStyle(Theme.ink)
                .frame(width: 50, height: 50).background(Theme.surface, in: Circle()).shadow(color: .black.opacity(0.15), radius: 6, y: 2)
        }
        .accessibilityLabel(embedded ? "Lista de paradas" : "Cerrar mapa")
        .accessibilityIdentifier("map.close")
    }

    /// Landscape (dashboard mount): the stop and the actions in a side panel, the map uses the rest.
    private var landscape: some View {
        HStack(alignment: .top, spacing: 0) {
            if let d = model.route?.current {
                sidePanel(d).frame(width: 330)
            } else {
                closeButton.padding(16)
            }
            Spacer()
            cameraButtons.padding(.trailing, 12).padding(.top, 12)
        }
    }

    private func sidePanel(_ d: DeliveryDto) -> some View {
        let route = model.route
        let index = (route?.ordered.firstIndex { $0.id == d.id } ?? 0) + 1
        return VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 10) {
                closeButton
                VStack(alignment: .leading, spacing: 2) {
                    Text(String(localized: "PARADA \(index) DE \(route?.deliveries.count ?? 0)\(d.priority == .urgent ? String(localized: " · URGENTE") : "")"))
                        .font(.system(size: 12, weight: .bold)).foregroundStyle(Theme.muted)
                    Text([d.legDistanceM.map { Fmt.distance($0) }, d.etaAt.map { String(localized: "llegada \(Fmt.time($0))") }].compactMap { $0 }.joined(separator: " · "))
                        .font(.system(size: 13, weight: .bold)).foregroundStyle(Theme.softInk)
                }
            }
            VStack(alignment: .leading, spacing: 2) {
                if let name = d.recipientName { Text(name).font(.system(size: 20, weight: .heavy)).foregroundStyle(Theme.ink).lineLimit(1) }
                Text(d.line1).font(.system(size: 15, weight: .medium)).foregroundStyle(Theme.ink).lineLimit(1)
                Text(d.line2).font(.system(size: 13)).foregroundStyle(Theme.muted).lineLimit(1)
            }
            Spacer(minLength: 0)
            Button { model.navigate(to: d) } label: { Label("Navegar", systemImage: "location.north.fill") }
                .buttonStyle(PrimaryButtonStyle(height: 48))
            HStack(spacing: 8) {
                Button("Entregado") { model.mark(d, .delivery_completed) }
                    .buttonStyle(PrimaryButtonStyle(color: Theme.success, foreground: Theme.onSuccess, height: 52))
                Button("No entregado") { failing = d }
                    .font(.system(size: 16, weight: .bold))
                    .frame(maxWidth: .infinity, minHeight: 52)
                    .foregroundStyle(Theme.danger)
                    .background(Theme.dangerSoft, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(Theme.danger, lineWidth: 2))
            }
        }
        .padding(14)
        .background(Theme.surface, in: RoundedRectangle(cornerRadius: 26, style: .continuous))
        .shadow(color: .black.opacity(0.15), radius: 12, y: 4)
        .padding(.leading, 8).padding(.vertical, 8)
    }

    private var topBar: some View {
        HStack(spacing: 10) {
            closeButton
            if let d = model.route?.current {
                VStack(alignment: .leading, spacing: 2) {
                    Text([String(localized: "SIGUIENTE"), d.legDistanceM.map { Fmt.distance($0).uppercased() }, d.etaAt.map { Fmt.time($0) }].compactMap { $0 }.joined(separator: " · "))
                        .font(.system(size: 12, weight: .bold)).foregroundStyle(Theme.mint)
                    Text(d.line1).font(.system(size: 16, weight: .bold)).foregroundStyle(.white).lineLimit(1)
                }
                .padding(.horizontal, 14).padding(.vertical, 10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color(hex: 0x0E1A1F), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                .shadow(color: .black.opacity(0.2), radius: 6, y: 2)
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 6)
    }

    private func bottomSheet(_ d: DeliveryDto) -> some View {
        let route = model.route
        let index = (route?.ordered.firstIndex { $0.id == d.id } ?? 0) + 1
        return VStack(spacing: 12) {
            Capsule().fill(Theme.line).frame(width: 40, height: 5)
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(String(localized: "PARADA \(index) DE \(route?.deliveries.count ?? 0)\(d.priority == .urgent ? String(localized: " · URGENTE") : "")"))
                        .font(.system(size: 12, weight: .bold)).foregroundStyle(Theme.muted)
                    Text(d.recipientName ?? d.line1).font(.system(size: 18, weight: .heavy)).foregroundStyle(Theme.ink).lineLimit(1)
                }
                Spacer()
                Button("Navegar") { model.navigate(to: d) }
                    .font(.system(size: 15, weight: .bold))
                    .foregroundStyle(Theme.onPrimary)
                    .padding(.horizontal, 16).frame(height: 48)
                    .background(Theme.primary, in: RoundedRectangle(cornerRadius: 14))
            }
            HStack(spacing: 10) {
                Button("Entregado") { model.mark(d, .delivery_completed) }
                    .buttonStyle(PrimaryButtonStyle(color: Theme.success, foreground: Theme.onSuccess))
                Button("No entregado") { failing = d }
                    .font(.system(size: 17, weight: .bold))
                    .frame(maxWidth: .infinity, minHeight: 56)
                    .foregroundStyle(Theme.danger)
                    .background(Theme.dangerSoft, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(Theme.danger, lineWidth: 2))
            }
        }
        .padding(.horizontal, 16).padding(.top, 10).padding(.bottom, 8)
        .background(Theme.surface, in: UnevenRoundedRectangle(topLeadingRadius: 28, topTrailingRadius: 28))
        .shadow(color: .black.opacity(0.12), radius: 12, y: -4)
    }

    private func apply(_ m: CameraMode) {
        mode = m
        withAnimation {
            switch m {
            case .follow: camera = .userLocation(followsHeading: true, fallback: .automatic)
            case .north: camera = .userLocation(followsHeading: false, fallback: .automatic)
            case .overview: if let r = model.route { camera = RouteMap.overview(r) }
            }
        }
    }
}
