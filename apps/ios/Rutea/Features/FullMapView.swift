import MapKit
import SwiftUI

/// Full-screen GPS map for driving mode: follows the driver (heading up), whole-route overview
/// or north up, with the next stop and the delivery buttons always at hand.
struct FullMapView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var guide: Guidance
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var phase
    @Environment(\.verticalSizeClass) private var vSize
    /// Shown inside driving mode when the phone is in landscape: the close button goes back to the stop list.
    var embedded = false
    @State private var camera: MapCameraPosition = .userLocation(followsHeading: true, fallback: .automatic)
    /// nil once the driver moves the map by hand.
    @State private var mode: CameraMode? = .follow
    @State private var failing: DeliveryDto?
    @State private var proving: DeliveryDto?
    @State private var paywall: PaywallReason?
    @State private var locationDenied = false
    @State private var here: CLLocationCoordinate2D?

    enum CameraMode: CaseIterable { case follow, overview, north
        var label: String { switch self { case .follow: String(localized: "Seguir mi posición"); case .overview: String(localized: "Ver toda la ruta"); case .north: String(localized: "Norte arriba") } }
        var icon: String { switch self { case .follow: "location.north.line.fill"; case .overview: "map"; case .north: "safari" } }
    }

    var body: some View {
        ZStack {
            if let route = model.route {
                RouteMap(route: route, highlight: route.current?.id, position: $camera, guide: guide.path?.points ?? [], driver: mode == .follow && guide.state == .guiding ? here : nil)
                    .ignoresSafeArea()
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
        .onAppear {
            model.location.startUpdating()
            UIApplication.shared.isIdleTimerDisabled = true
            guideToCurrent()
        }
        .onDisappear {
            model.location.stopUpdating()
            UIApplication.shared.isIdleTimerDisabled = false
            guide.end()
        }
        .onChange(of: model.route?.current?.id) { guideToCurrent() }
        .onChange(of: model.isPro) { guideToCurrent() }
        .onChange(of: phase) { _, p in if p == .active { guideToCurrent() } }  // back from another maps app
        .onReceive(model.location.$denied) { locationDenied = $0 }
        .onReceive(model.location.$last) { here in if mode == .follow, let here { follow(here) } }
        .onChange(of: camera.positionedByUser) { _, byUser in if byUser { mode = nil } }
        .sheet(item: $paywall) { PaywallView(reason: $0) }
        .sheet(item: $proving) { ProofCaptureView(delivery: $0, company: model.company(of: $0)) }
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
            if model.isPro { Button { guide.muted.toggle() } label: {
                Image(systemName: guide.muted ? "speaker.slash.fill" : "speaker.wave.2.fill")
                    .font(.system(size: 19, weight: .semibold))
                    .foregroundStyle(guide.muted ? Theme.muted : Theme.ink)
                    .frame(width: 50, height: 50)
                    .background(Theme.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                    .shadow(color: .black.opacity(0.15), radius: 6, y: 2)
            }
            .accessibilityLabel(guide.muted ? "Activar la voz" : "Silenciar la voz") }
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
            if let d = model.route?.current { banner(d).padding(.leading, 10).padding(.top, 12) }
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
                    Text(progressLine(d))
                        .font(.system(size: 13, weight: .bold)).foregroundStyle(Theme.softInk)
                }
            }
            VStack(alignment: .leading, spacing: 2) {
                if let name = d.recipientName { Text(name).font(.system(size: 20, weight: .heavy)).foregroundStyle(Theme.ink).lineLimit(1) }
                Text(d.line1).font(.system(size: 15, weight: .medium)).foregroundStyle(Theme.ink).lineLimit(1)
                Text(d.line2).font(.system(size: 13)).foregroundStyle(Theme.muted).lineLimit(1)
            }
            Spacer(minLength: 0)
            if model.navApp != .rutea {
                Button { model.navigate(to: d) } label: { Label(model.navApp.label, systemImage: "arrow.up.forward.app") }
                    .buttonStyle(PrimaryButtonStyle(height: 48))
            }
            HStack(spacing: 8) {
                Button("Entregado") { if model.asksProof { proving = d } else { model.mark(d, .delivery_completed) } }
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
        HStack(alignment: .top, spacing: 10) {
            closeButton
            if let d = model.route?.current {
                banner(d)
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
                    Text(progressLine(d)).font(.system(size: 14, weight: .bold)).foregroundStyle(Theme.softInk).lineLimit(1)
                        .accessibilityIdentifier("gps.progress")
                }
                Spacer()
                if model.navApp != .rutea {
                    Button { model.navigate(to: d) } label: { Label(model.navApp.label, systemImage: "arrow.up.forward.app") }
                        .font(.system(size: 14, weight: .bold))
                        .foregroundStyle(Theme.onPrimary)
                        .padding(.horizontal, 14).frame(height: 48)
                        .background(Theme.primary, in: RoundedRectangle(cornerRadius: 14))
                }
            }
            HStack(spacing: 10) {
                Button("Entregado") { if model.asksProof { proving = d } else { model.mark(d, .delivery_completed) } }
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

    // MARK: - Guidance

    /// The next maneuver, big enough to read at a glance.
    private func banner(_ d: DeliveryDto) -> some View {
        HStack(spacing: 12) {
            switch guide.state {
            case _ where !model.isPro:
                title("SIGUIENTE", d.line1)
                Spacer(minLength: 0)
                Button { paywall = .gps } label: { Label("GPS con voz", systemImage: "sparkles") }
                    .font(.system(size: 14, weight: .bold)).foregroundStyle(Theme.mint).fixedSize()
                    .frame(minHeight: 44)
                    .accessibilityIdentifier("gps.pro")
            case .guiding:
                if let m = guide.maneuver {
                    Image(systemName: m.icon).font(.system(size: 30, weight: .heavy)).foregroundStyle(Theme.mint).frame(width: 40)
                    VStack(alignment: .leading, spacing: 1) {
                        Text(Fmt.roughDistance(guide.distanceToManeuver)).font(.system(size: 22, weight: .heavy)).foregroundStyle(Theme.mint)
                            .monospacedDigit().accessibilityIdentifier("gps.distance")
                        Text(m.text).font(.system(size: 15, weight: .semibold)).foregroundStyle(.white).lineLimit(3).minimumScaleFactor(0.85)
                            .accessibilityIdentifier("gps.instruction")
                    }
                } else { title("SIGUIENTE", d.line1) }
            case .arrived:
                Image(systemName: "flag.checkered").font(.system(size: 26, weight: .heavy)).foregroundStyle(Theme.mint).frame(width: 40)
                title("HAS LLEGADO", d.line1)
            case .failed:
                title("SIN INDICACIONES", d.line1)
                Spacer(minLength: 0)
                Button("Reintentar") { guide.retry(from: model.location.last) }.font(.system(size: 14, weight: .bold)).foregroundStyle(Theme.mint)
            case .loading where locationDenied, .idle where locationDenied:
                title("SIN UBICACIÓN", d.line1)
                Spacer(minLength: 0)
                if let url = URL(string: UIApplication.openSettingsURLString) {
                    Link("Permitir", destination: url).font(.system(size: 14, weight: .bold)).foregroundStyle(Theme.mint)
                }
            case .loading, .idle:
                ProgressView().tint(Theme.mint).frame(width: 40)
                title("CALCULANDO RUTA", d.line1)
            }
        }
        .padding(.horizontal, 14).padding(.vertical, 10)
        .frame(maxWidth: .infinity, minHeight: 50, alignment: .leading)
        .background(Color(hex: 0x0E1A1F), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .shadow(color: .black.opacity(0.2), radius: 6, y: 2)
    }

    private func title(_ small: LocalizedStringKey, _ big: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(small).font(.system(size: 12, weight: .bold)).foregroundStyle(Theme.mint)
            Text(big).font(.system(size: 16, weight: .bold)).foregroundStyle(.white).lineLimit(2).minimumScaleFactor(0.85)
        }
    }

    /// "12 min · 4,5 km · llegada 18:05": live while guiding, from the plan otherwise.
    private func progressLine(_ d: DeliveryDto) -> String {
        if guide.state == .guiding {
            return [Fmt.duration(max(60, guide.remainingTime)), Fmt.roughDistance(guide.remainingDistance), String(localized: "llegada \(Fmt.time(guide.eta))")].joined(separator: " · ")
        }
        return [d.legDistanceM.map { Fmt.distance($0) }, d.etaAt.map { String(localized: "llegada \(Fmt.time($0))") }].compactMap { $0 }.joined(separator: " · ")
    }

    private func guideToCurrent() {
        guard model.isPro else { return guide.end() }
        let here = model.location.last.flatMap { $0.timestamp.timeIntervalSinceNow > -15 ? $0 : nil }
        guide.guide(to: model.route?.current, from: here)
    }

    /// Behind the driver, looking ahead: farther and higher up the faster they go.
    private func follow(_ here: CLLocation) {
        let moving = here.course >= 0 && here.speed > 1
        let heading = moving ? here.course : (camera.camera?.heading ?? 0)
        let distance = min(1800, max(450, here.speed * 45))
        withAnimation(.linear(duration: 0.9)) {
            self.here = here.coordinate
            camera = .camera(MapCamera(centerCoordinate: here.coordinate.moved(distance * 0.12, heading), distance: distance, heading: heading, pitch: 30))
        }
    }

    private func apply(_ m: CameraMode) {
        mode = m
        withAnimation {
            switch m {
            case .follow:
                if let here = model.location.last { follow(here) } else { camera = .userLocation(followsHeading: true, fallback: .automatic) }
            case .north: camera = .userLocation(followsHeading: false, fallback: .automatic)
            case .overview: if let r = model.route { camera = RouteMap.overview(r) }
            }
        }
    }
}
