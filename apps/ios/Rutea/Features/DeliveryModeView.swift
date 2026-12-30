import MapKit
import StoreKit
import SwiftUI

/// Driving mode: one stop at a time, big buttons, map preview that opens the full-screen GPS map.
struct DeliveryModeView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.requestReview) private var requestReview
    @State private var fullMap = false
    @State private var editing: DeliveryDto?
    @State private var failing: DeliveryDto?
    @State private var proving: DeliveryDto?
    @State private var writing = false
    @State private var summary = false
    @State private var camera: MapCameraPosition = .automatic
    @State private var confirmFinish = false
    @State private var choosing = false
    @Environment(\.verticalSizeClass) private var vSize

    var body: some View {
        Group {
            if let route = model.route {
                if route.current != nil && vSize == .compact {
                    // Landscape: the GPS map with the stop in a side panel.
                    FullMapView(embedded: true)
                } else if let d = route.current {
                    content(route, d)
                } else {
                    finished(route)
                }
            }
        }
        .background(Theme.background)
        .toolbar(.hidden, for: .navigationBar)
        .onChange(of: model.openGPS, initial: true) { _, open in
            guard open else { return }
            model.openGPS = false
            if vSize != .compact { fullMap = true }  // in landscape the GPS is already on screen
        }
        .task(id: model.failingStop) {
            guard let id = model.failingStop else { return }
            fullMap = false
            try? await Task.sleep(for: .seconds(0.6))  // a dialog asked for during a transition is lost
            failing = model.route?.deliveries.first { $0.id == id }
            model.failingStop = nil
        }
        .fullScreenCover(isPresented: $fullMap) { FullMapView() }
        .sheet(item: $proving) { ProofCaptureView(delivery: $0, company: model.company(of: $0)) }
        .sheet(isPresented: $summary) { DaySummaryView(day: model.route.flatMap { Fmt.parse($0.startedAt ?? $0.createdAt) } ?? .now) }
        .sheet(isPresented: $choosing) {
            StopPickerView(title: "Ir a otra parada", footer: model.isPro && !model.isFree ? "Las demás paradas se reordenan a partir de la que elijas." : "Las demás paradas siguen en el mismo orden.",
                           hidden: model.route?.current?.id) { d in if let d { model.goNext(d) } }
        }
        .sheet(item: $editing) { d in StopDetailsView(delivery: d) }
        .confirmationDialog("¿Por qué no se ha entregado?", isPresented: Binding(get: { failing != nil }, set: { if !$0 { failing = nil } }), titleVisibility: .visible) {
            ForEach(FailureReason.allCases) { reason in
                Button(reason.label) { if let f = failing { model.mark(f, .delivery_failed, reason: reason) } }
            }
            Button("Cancelar", role: .cancel) {}
        }
        .confirmationDialog("¿Terminar la ruta? Las paradas pendientes se marcarán como saltadas.", isPresented: $confirmFinish, titleVisibility: .visible) {
            Button("Terminar ruta", role: .destructive) { Task { await model.complete(); dismiss() } }
        }
    }

    private func content(_ route: RouteDto, _ d: DeliveryDto) -> some View {
        let done = route.deliveries.filter { !$0.status.isOpen }.count
        let index = (route.ordered.firstIndex { $0.id == d.id } ?? 0) + 1
        return ScrollView {
            VStack(spacing: 14) {
                HStack(spacing: 12) {
                    Button { dismiss() } label: {
                        Image(systemName: "list.bullet").font(.system(size: 17, weight: .bold)).foregroundStyle(Theme.ink)
                            .frame(width: 44, height: 44).background(Theme.surface, in: Circle()).overlay(Circle().stroke(Theme.line))
                    }
                    .accessibilityLabel("Lista de paradas")
                    .accessibilityIdentifier("delivery.back")
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text(String(localized: "Parada \(index) de \(route.deliveries.count)")).font(.system(size: 13, weight: .semibold)).foregroundStyle(Theme.ink)
                            Spacer()
                            Text(String(localized: "\(done) hechas")).font(.system(size: 13, weight: .semibold)).foregroundStyle(Theme.muted)
                        }
                        ProgressView(value: Double(done), total: Double(max(route.deliveries.count, 1))).tint(Theme.mint)
                    }
                    Menu {
                        Button { Task { await model.optimize(mode: route.optimizationMode, isPro: store.isPro, fromHere: true) } } label: {
                            Label("Recalcular desde aquí", systemImage: "arrow.triangle.2.circlepath")
                        }
                        Button { summary = true } label: { Label("Paradas y comprobantes", systemImage: "list.bullet.rectangle") }
                        Button(role: .destructive) { confirmFinish = true } label: { Label("Terminar ruta", systemImage: "flag.checkered") }
                    } label: {
                        Image(systemName: "ellipsis").font(.system(size: 17, weight: .bold)).foregroundStyle(Theme.ink)
                            .frame(width: 44, height: 44).background(Theme.surface, in: Circle()).overlay(Circle().stroke(Theme.line))
                    }
                    .accessibilityLabel("Más opciones")
                    .accessibilityIdentifier("delivery.more")
                }

                Button { fullMap = true } label: {
                    RouteMap(route: route, highlight: d.id, position: $camera, interactive: false)
                        .frame(height: 150)
                        .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
                        .overlay(alignment: .bottomTrailing) {
                            Label(model.isPro ? "Abrir GPS" : "Abrir mapa", systemImage: "location.north.circle.fill")
                                .font(.system(size: 14, weight: .bold)).foregroundStyle(.white)
                                .padding(.horizontal, 14).padding(.vertical, 10)
                                .background(Color(hex: 0x0E1A1F), in: Capsule())
                                .padding(12)
                        }
                }
                .accessibilityLabel(model.isPro ? "Abrir GPS" : "Abrir mapa")
                .accessibilityIdentifier("delivery.map")

                Card(padding: 18) {
                    VStack(alignment: .leading, spacing: 14) {
                        HStack {
                            if d.priority != .normal || d.window.label != nil {
                                Pill(text: [d.priority != .normal ? d.priority.label : nil, d.window.label].compactMap { $0 }.joined(separator: " · "),
                                     background: Theme.warnBg, foreground: Theme.warnInk)
                            }
                            Spacer()
                            if d.etaAt != nil { Text(String(localized: "llegada ≈ \(Fmt.time(d.etaAt))")).font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.muted) }
                        }
                        VStack(alignment: .leading, spacing: 3) {
                            if let name = d.recipientName { Text(name).font(.system(size: 26, weight: .heavy)).foregroundStyle(Theme.ink) }
                            Text(d.line1).font(.system(size: 18, weight: .medium)).foregroundStyle(Theme.ink)
                            Text(d.line2).font(.system(size: 16)).foregroundStyle(Theme.muted)
                            if d.packageSize != nil || d.load.label != nil || !d.load.skills.isEmpty {
                                FlowLayout(spacing: 6) {
                                    if let size = d.packageSize { chip(size.label, size.icon) }
                                    if let n = d.load.label { chip(n, "shippingbox.fill") }
                                    ForEach(d.load.skills, id: \.self) { chip($0, "wrench.and.screwdriver.fill") }
                                }
                                .padding(.top, 4)
                            }
                            if let notes = d.notes { Label(notes, systemImage: "note.text").font(.system(size: 15)).foregroundStyle(Theme.ink).padding(.top, 4) }
                            placeMemory(d)
                            Button { editing = d } label: {
                                Label(d.notes == nil && d.phone == nil && d.packageSize == nil ? String(localized: "Añadir notas") : String(localized: "Editar notas"), systemImage: "square.and.pencil")
                                    .font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.primary)
                            }
                            .padding(.top, 4)
                        }
                        Button { model.navigate(to: d) } label: {
                            Label(d.legDistanceM.map { String(localized: "Navegar · \(Fmt.distance($0))") } ?? String(localized: "Navegar"), systemImage: "location.north.fill")
                        }
                        .buttonStyle(PrimaryButtonStyle())
                        if route.openCount > 1 {
                            Menu {
                                ForEach(RouteExport.available) { app in
                                    let stops = app.block(route)
                                    Button(String(localized: "\(app.label): próximas \(stops.count) paradas")) {
                                        if let url = app.url(stops, vehicle: model.currentVehicle) { UIApplication.shared.open(url) }
                                    }
                                }
                            } label: {
                                Label("Abrir la ruta en otro mapa", systemImage: "arrow.up.forward.app")
                                    .font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.primary)
                                    .frame(maxWidth: .infinity, minHeight: 44)
                            }
                            .accessibilityIdentifier("delivery.export")
                        }
                    }
                }

                HStack(spacing: 12) {
                    Button { if model.asksProof { proving = d } else { model.mark(d, .delivery_completed) } } label: {
                        VStack(spacing: 6) { Image(systemName: "checkmark").font(.system(size: 28, weight: .heavy)); Text("Entregado") }
                            .font(.system(size: 18, weight: .heavy))
                            .frame(maxWidth: .infinity, minHeight: 104)
                            .foregroundStyle(Theme.onSuccess)
                            .background(Theme.success, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
                    }
                    .accessibilityIdentifier("delivery.done")
                    Button { failing = d } label: {
                        VStack(spacing: 6) { Image(systemName: "xmark").font(.system(size: 28, weight: .heavy)); Text("No entregado") }
                            .font(.system(size: 18, weight: .heavy))
                            .frame(maxWidth: .infinity, minHeight: 104)
                            .foregroundStyle(Theme.danger)
                            .background(Theme.dangerSoft, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
                            .overlay(RoundedRectangle(cornerRadius: 24, style: .continuous).stroke(Theme.danger, lineWidth: 2))
                    }
                }

                if !model.asksProof {
                    Button { if model.proves(route.company) { proving = d } else { model.paywall = .proof } } label: { Label("Entregar con foto o firma", systemImage: "camera.fill") }
                        .buttonStyle(SecondaryButtonStyle())
                        .accessibilityIdentifier("delivery.proof")
                }

                HStack(spacing: 8) {
                    if let phone = d.phone, let url = URL(string: "tel:\(phone)") {
                        Link(destination: url) { Text("Llamar").frame(maxWidth: .infinity, minHeight: 44) }
                            .buttonStyle(SecondaryButtonStyle())
                        Menu {
                            Button { write(d, phone, whatsApp: true) } label: { Label("WhatsApp", systemImage: "bubble.left.fill") }
                                .disabled(CustomerMessage.international(phone, country: d.country) == nil)
                            Button { write(d, phone, whatsApp: false) } label: { Label("SMS", systemImage: "message.fill") }
                        } label: {
                            Group { if writing { ProgressView() } else { Text("Avisar") } }.frame(maxWidth: .infinity, minHeight: 44)
                        }
                        .buttonStyle(SecondaryButtonStyle())
                        .disabled(writing)
                        .accessibilityIdentifier("delivery.message")
                    }
                    Button("Saltar") { model.mark(d, .delivery_skipped) }.buttonStyle(SecondaryButtonStyle())
                }

                if route.openCount > 1 {
                    Button { choosing = true } label: { Label("Ir a otra parada", systemImage: "arrow.triangle.swap") }
                        .buttonStyle(SecondaryButtonStyle())
                        .accessibilityIdentifier("delivery.other")
                }

                if !model.pendingEvents.isEmpty {
                    Label(String(localized: "\(model.pendingEvents.count) cambios pendientes de enviar"), systemImage: "icloud.and.arrow.up")
                        .font(.system(size: 13)).foregroundStyle(Theme.muted)
                }
            }
            .padding(16)
        }
        .onAppear { camera = .automatic }
    }

    private func chip(_ text: String, _ icon: String) -> some View {
        Label(text, systemImage: icon).font(.system(size: 14, weight: .bold)).foregroundStyle(Theme.softInk)
            .padding(.horizontal, 10).padding(.vertical, 5).background(Theme.soft, in: Capsule())
    }

    /// What the driver, or the team, wrote down the last time they were at this address.
    @ViewBuilder
    private func placeMemory(_ d: DeliveryDto) -> some View {
        let door = model.door(d), visits = model.records.place(d.placeKey)?.visits ?? 0
        Group {
            if let note = door.note {
                Label(note, systemImage: "door.left.hand.closed").font(.system(size: 16, weight: .semibold)).foregroundStyle(Theme.ink)
                    .padding(.horizontal, 12).padding(.vertical, 9).frame(maxWidth: .infinity, alignment: .leading)
                    .background(Theme.soft, in: RoundedRectangle(cornerRadius: 12)).padding(.top, 6)
                    .accessibilityIdentifier("delivery.placeNote")
            }
            if let by = door.by { Text(String(localized: "Guardado por \(by)")).font(.system(size: 13)).foregroundStyle(Theme.muted).padding(.top, 2) }
            if visits > 0 {
                Text(String(localized: "Entregas anteriores aquí: \(visits)")).font(.system(size: 13)).foregroundStyle(Theme.muted).padding(.top, 2)
            }
        }
    }

    /// Opens WhatsApp or Messages with the text written; the driver checks it and sends it.
    private func write(_ d: DeliveryDto, _ phone: String, whatsApp: Bool) {
        writing = true
        Task {
            async let link = model.trackingLink(d)
            let text = CustomerMessage.text(await model.customerMoment(d), address: d.streetLine, country: d.country, link: await link)
            writing = false
            if let url = whatsApp ? CustomerMessage.whatsApp(phone, country: d.country, text: text) : CustomerMessage.sms(phone, country: d.country, text: text) {
                await UIApplication.shared.open(url)
            }
        }
    }

    private func finished(_ route: RouteDto) -> some View {
        VStack(spacing: 18) {
            Spacer()
            Image(systemName: "checkmark.seal.fill").font(.system(size: 64)).foregroundStyle(Theme.mint)
            Text("¡Ruta terminada!").font(.system(size: 28, weight: .heavy)).foregroundStyle(Theme.ink)
            Text(String(localized: "\(route.deliveries.filter { $0.status == .delivered }.count) entregadas de \(route.deliveries.count)"))
                .font(.system(size: 17)).foregroundStyle(Theme.muted)
            if let c = route.plan?.comparison, c.baseline.distanceM > c.optimized.distanceM {
                Text(String(localized: "Has ahorrado ≈ \(Fmt.distance(c.baseline.distanceM - c.optimized.distanceM)) frente al orden original."))
                    .font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.softInk).multilineTextAlignment(.center)
            }
            Spacer()
            Button { summary = true } label: { Label("Resumen del día", systemImage: "doc.text") }
                .buttonStyle(SecondaryButtonStyle())
                .accessibilityIdentifier("delivery.summary")
            Button("Cerrar la ruta") { Task { await model.complete(); dismiss() } }
                .buttonStyle(PrimaryButtonStyle())
        }
        .padding(24)
        .task(id: route.id) {
            guard model.routeFinished(route) else { return }
            try? await Task.sleep(for: .seconds(1.5))
            guard !Task.isCancelled, !summary else { return }
            model.reviewAsked()
            requestReview()
        }
    }
}
