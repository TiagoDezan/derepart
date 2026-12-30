import MapKit
import SwiftUI

/// The routes of the company on one day, how each is going, and who has them.
struct CompanyDayView: View {
    @EnvironmentObject var model: AppModel
    @StateObject private var fleet: CompanyModel
    @State private var picking = false

    init(_ fleet: @autoclosure @escaping () -> CompanyModel) { _fleet = StateObject(wrappedValue: fleet()) }

    private var calendar: Calendar { .current }
    private func offset(_ n: Int) -> Date { calendar.date(byAdding: .day, value: n, to: calendar.startOfDay(for: .now))! }
    private var given: [RouteSummaryDto] { fleet.routes.filter { $0.driver != nil || $0.status == .completed } }
    private var open: [RouteSummaryDto] { fleet.routes.filter { $0.driver == nil && $0.status != .completed } }
    private var onRoad: Int { fleet.routes.filter { $0.status == .in_progress }.count }

    var body: some View {
        CardScreen(title: fleet.company.name) {
            CompanyPlanNotice(company: fleet.company)
            dayPicker
            if calendar.isDateInToday(fleet.day), onRoad > 0 {
                RowCard {
                    NavigationLink { LiveMapView(fleet: fleet) } label: {
                        InfoRow(icon: "map.fill", title: String(localized: "Ver en el mapa"), detail: onRoad == 1 ? String(localized: "1 repartidor en ruta") : String(localized: "\(onRoad) repartidores en ruta")) { Chevron() }
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("company.map")
                }
            }
            if !given.isEmpty {
                SectionLabel("Rutas")
                RowCard {
                    ForEach(given) { r in
                        NavigationLink { CompanyRouteView(fleet: fleet, id: r.id) } label: { routeRow(r) }.buttonStyle(.plain).accessibilityIdentifier("company.route")
                        if r.id != given.last?.id { RowLine() }
                    }
                }
            }
            if !open.isEmpty {
                RowCard {
                    ForEach(open) { r in
                        NavigationLink { CompanyRouteView(fleet: fleet, id: r.id) } label: {
                            InfoRow(icon: "shippingbox.fill", title: r.name, detail: Fmt.stops(r.deliveriesTotal)) { RouteStatePill(route: r) }
                        }
                        .buttonStyle(.plain).accessibilityIdentifier("company.unassigned")
                        if r.id != open.last?.id { RowLine() }
                    }
                }
            }
            if fleet.routes.isEmpty {
                if fleet.loaded {
                    Hero(icon: "shippingbox.fill", title: String(localized: "Sin rutas este día"), text: fleet.company.canPlan ? String(localized: "Crea la primera y dásela a un repartidor.") : "")
                } else { ProgressView().padding(40) }
            }
        } bottom: {
            if fleet.company.canPlan {
                NavigationLink { CompanyRouteView(fleet: fleet, id: nil) } label: { Label("Nueva ruta", systemImage: "plus") }
                    .buttonStyle(PrimaryButtonStyle())
                    .accessibilityIdentifier("company.new")
            }
        }
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                NavigationLink { TeamView(fleet: fleet) } label: { Image(systemName: "person.2.fill") }
                    .accessibilityLabel("Equipo").accessibilityIdentifier("company.team")
            }
        }
        .onAppear { model.companyDraft = nil }
        .onChange(of: model.companies) { _, all in if let c = all.first(where: { $0.id == fleet.company.id }) { fleet.company = c } }
        .task { await fleet.loadMembers() }
        .task(id: fleet.day) { await fleet.loadRoutes() }
        .polling(every: 30) { await fleet.loadRoutes() }
        .refreshable { await fleet.loadRoutes(); await fleet.loadMembers(); await model.loadCompanies() }
        .task { await model.loadCompanies() }
        .sheet(isPresented: $picking) { DayPicker(day: $fleet.day) }
    }

    private var dayPicker: some View {
        HStack(spacing: 2) {
            ForEach([-1, 0, 1], id: \.self) { n in segment(Day.label(offset(n)), offset(n)) }
            let other = ![-1, 0, 1].contains { calendar.isDate(offset($0), inSameDayAs: fleet.day) }
            Button { picking = true } label: {
                HStack(spacing: 4) { Image(systemName: "calendar"); if other { Text(fleet.day.formatted(.dateTime.day().month(.abbreviated))) } }.modifier(Segment(on: other))
            }
            .accessibilityLabel("Elegir día")
        }
        .padding(4)
        .background(Theme.surface2, in: RoundedRectangle(cornerRadius: 14))
    }

    private func segment(_ title: String, _ day: Date) -> some View {
        let on = calendar.isDate(day, inSameDayAs: fleet.day)
        return Button { choose(day) } label: { Text(title).modifier(Segment(on: on)) }.accessibilityAddTraits(on ? .isSelected : [])
    }

    private func choose(_ day: Date) {
        guard day != fleet.day else { return }
        fleet.routes = []; fleet.loaded = false; fleet.day = day
    }

    private func routeRow(_ r: RouteSummaryDto) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 12) {
                Avatar(name: r.driver?.name ?? "–", color: fleet.color(r.driver?.id))
                VStack(alignment: .leading, spacing: 2) {
                    Text(r.driver?.name ?? r.name).font(.system(size: 15, weight: .bold)).foregroundStyle(Theme.ink)
                    if r.driver != nil { Text(r.name).font(.system(size: 13)).foregroundStyle(Theme.muted).lineLimit(1) }
                }
                Spacer(minLength: 4)
                RouteStatePill(route: r)
            }
            if r.status != .planned && r.status != .draft { ProgressLine(value: r.progress, color: fleet.color(r.driver?.id)) }
            Text(r.progressText).font(.system(size: 13)).foregroundStyle(Theme.muted)
        }
        .padding(14)
        .contentShape(Rectangle())
    }
}

struct Segment: ViewModifier {
    let on: Bool
    func body(content: Content) -> some View {
        content.font(.system(size: 14, weight: .semibold)).lineLimit(1).minimumScaleFactor(0.7).foregroundStyle(Theme.ink)
            .padding(.horizontal, 4).frame(maxWidth: .infinity, minHeight: 40)
            .background(on ? Theme.surface : .clear, in: RoundedRectangle(cornerRadius: 10))
            .shadow(color: on ? .black.opacity(0.1) : .clear, radius: 2, y: 1)
            .contentShape(Rectangle())
    }
}

struct DayPicker: View {
    @Environment(\.dismiss) private var dismiss
    @Binding var day: Date
    var from: Date?

    var body: some View {
        NavigationStack {
            DatePicker("Día", selection: Binding(get: { day }, set: { day = Calendar.current.startOfDay(for: $0); dismiss() }), in: (from ?? .distantPast)..., displayedComponents: .date)
                .datePickerStyle(.graphical).tint(Theme.primary).padding()
                .navigationTitle("Elegir día").navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
    }
}

/// A new route, or one of the company's: day, start, stops and who does it.
struct CompanyRouteView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var fleet: CompanyModel
    /// nil while the route is new.
    @State var id: String?
    @State private var name = ""
    @State private var day = Calendar.current.startOfDay(for: .now)
    @State private var time = "08:30"
    @State private var start: GeocodeCandidate?
    @State private var driver: String?
    @State private var ready = false
    @State private var saving = false
    @State private var sheet: Sheet?
    @State private var scanning = false
    @State private var editing: DeliveryDto?
    @State private var proof: DeliveryDto?
    @State private var deleting = false
    @State private var splitting: RouteDto?
    @State private var divided = false
    private let isNew: Bool

    enum Sheet: String, Identifiable { case day, time, start, address, photos, sheet, voice, driver; var id: String { rawValue } }

    init(fleet: CompanyModel, id: String?) {
        self.fleet = fleet
        _id = State(initialValue: id)
        isNew = id == nil
    }

    private var route: RouteDto? { model.companyDraft.flatMap { $0.id == id ? $0 : nil } }
    private var editable: Bool { route.map { $0.status == .draft || $0.status == .planned } ?? isNew }
    private var stops: [DeliveryDto] { route?.ordered ?? [] }
    private var startLabel: String { route?.start.label?.nilIfEmpty ?? start?.formattedAddress ?? String(localized: "Elige de dónde sale") }

    var body: some View {
        CardScreen(title: isNew ? String(localized: "Nueva ruta") : route?.name ?? "") {
            if (!isNew || divided) && route == nil { ProgressView().padding(40) } else {
                if let r = route, !editable { progress(r) }
                RowCard {
                    if editable {
                        HStack(spacing: 12) {
                            IconTile(icon: "tag.fill")
                            TextField("Nombre de la ruta", text: $name).font(.system(size: 15, weight: .bold)).submitLabel(.done).accessibilityIdentifier("croute.name")
                        }
                        .padding(.horizontal, 14).padding(.vertical, 12)
                        RowLine()
                    }
                    choice("calendar", String(localized: "Día"), Day.label(day), .day)
                    RowLine()
                    choice("clock", String(localized: "Hora de salida"), time, .time)
                    RowLine()
                    choice("mappin.and.ellipse", String(localized: "Salida"), startLabel, .start)
                }
                SectionLabel(stops.isEmpty ? "Paradas" : "Paradas · \(stops.count)")
                RowCard {
                    if editable {
                        Menu {
                            Button { add { scanning = true } } label: { Label("Escanear etiquetas", systemImage: "viewfinder") }
                            Button { add { sheet = .address } } label: { Label("Añadir dirección", systemImage: "plus") }.accessibilityIdentifier("croute.addAddress")
                            Button { add { sheet = .photos } } label: { Label("Importar fotos", systemImage: "photo.on.rectangle.angled") }
                            Button { add { sheet = .sheet } } label: { Label("Importar hoja de cálculo", systemImage: "tablecells") }.accessibilityIdentifier("croute.sheet")
                            Button { add { sheet = .voice } } label: { Label("Añadir por voz", systemImage: "mic.fill") }
                        } label: {
                            InfoRow(icon: "plus", title: String(localized: "Añadir paradas"), detail: String(localized: "Escanear, escribir, fotos, Excel o voz")) { Chevron() }
                        }
                        .accessibilityIdentifier("croute.add")
                        if !stops.isEmpty { RowLine() }
                    }
                    ForEach(stops) { d in
                        stopRow(d)
                        if d.id != stops.last?.id { RowLine() }
                    }
                }
                if editable { who }
                if !isNew, let r = route, r.status != .in_progress {
                    RowCard {
                        Button { deleting = true } label: { Text("Eliminar ruta").font(.system(size: 16, weight: .bold)).foregroundStyle(Theme.danger).frame(maxWidth: .infinity, minHeight: 50) }
                    }
                }
            }
        } bottom: {
            if editable, !divided {
                Button { Task { await save() } } label: { if saving || model.busy { ProgressView().tint(Theme.onPrimary) } else { Text("Guardar ruta") } }
                    .buttonStyle(PrimaryButtonStyle())
                    .disabled(saving || model.busy || (isNew && stops.isEmpty))
                    .opacity(isNew && stops.isEmpty ? 0.5 : 1)
                    .accessibilityIdentifier("croute.save")
            }
        }
        .navigationBarBackButtonHidden(saving)
        .task { await load() }
        .onAppear {
            // Divided: this route no longer exists. It closes once the other screen is out of the way.
            if divided { Task { try? await Task.sleep(for: .milliseconds(600)); dismiss() } } else if let id, model.companyDraft?.id != id { Task { await reload() } }
        }
        .sheet(item: $sheet) { s in
            switch s {
            case .day: DayPicker(day: $day, from: Calendar.current.startOfDay(for: .now))
            case .time: TimePicker(time: $time)
            case .start: StartPickerView(onPick: route == nil ? { start = $0 } : nil)
            case .address: AddAddressView()
            case .photos: ImportPhotosView(onOptimized: {})
            case .sheet: ImportSheetView(company: fleet.company.id)
            case .voice: VoiceAddView(onOptimized: {})
            case .driver: DriverPicker(fleet: fleet, selected: driver) { driver = $0 }
            }
        }
        .fullScreenCover(isPresented: $scanning) { ScanView() }
        .sheet(item: $editing) { StopDetailsView(delivery: $0) }
        .sheet(item: $proof) { d in if let p = DeliveryProof(d) { ProofView(proof: p, routeId: d.routeId) } }
        .navigationDestination(item: $splitting) { r in SplitRouteView(fleet: fleet, route: r, done: { divided = true; splitting = nil }) }
        .alert("¿Eliminar esta ruta?", isPresented: $deleting) {
            Button("Eliminar", role: .destructive) { Task { await delete() } }
            Button("Cancelar", role: .cancel) {}
        } message: { Text("Se borran también sus paradas. No se pueden recuperar.") }
    }

    // MARK: parts

    @ViewBuilder private func progress(_ r: RouteDto) -> some View {
        let s = r.summary
        RowCard {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 12) {
                    Avatar(name: r.driver?.name ?? "–", color: fleet.color(r.driver?.id))
                    VStack(alignment: .leading, spacing: 2) {
                        Text(r.driver?.name ?? String(localized: "Sin asignar")).font(.system(size: 15, weight: .bold)).foregroundStyle(Theme.ink)
                        Text(s.progressText).font(.system(size: 13)).foregroundStyle(Theme.muted)
                    }
                    Spacer(minLength: 4)
                    RouteStatePill(route: s)
                }
                ProgressLine(value: s.progress, color: fleet.color(r.driver?.id))
            }
            .padding(14)
        }
    }

    private func choice(_ icon: String, _ title: String, _ value: String, _ opens: Sheet) -> some View {
        Button { sheet = opens } label: {
            InfoRow(icon: icon, title: title, detail: value) { if editable { Text("Cambiar").font(.system(size: 14, weight: .bold)).foregroundStyle(Theme.primary) } }
        }
        .buttonStyle(.plain)
        .disabled(!editable)
        .accessibilityIdentifier("croute.\(opens.rawValue)")
    }

    private func stopRow(_ d: DeliveryDto) -> some View {
        HStack(spacing: 12) {
            StopDot(number: d.sequence ?? (stops.firstIndex { $0.id == d.id } ?? 0) + 1, status: d.status, priority: d.priority)
            VStack(alignment: .leading, spacing: 2) {
                Text(d.line1).font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.ink).lineLimit(1)
                Text([d.recipientName, d.city, d.load.label, editable ? nil : d.status == .failed ? d.failureReason?.label ?? d.status.label : d.status.label].compactMap { $0 }.joined(separator: " · ")).font(.system(size: 13)).foregroundStyle(Theme.muted).lineLimit(1)
            }
            Spacer(minLength: 0)
            if d.proof != nil {
                Button { proof = d } label: { Image(systemName: "checkmark.seal").font(.system(size: 20)).foregroundStyle(Theme.primary).frame(width: 44, height: 32) }
                    .accessibilityLabel("Ver comprobante").accessibilityIdentifier("croute.proof")
            }
            if editable {
                Menu {
                    Button { editing = d } label: { Label("Editar detalles", systemImage: "pencil") }
                    Button(role: .destructive) { Task { await model.removeDelivery(d) } } label: { Label("Quitar parada", systemImage: "trash") }
                } label: { Image(systemName: "ellipsis").foregroundStyle(Theme.muted).frame(width: 44, height: 44) }
                    .accessibilityLabel("Opciones de la parada")
            }
        }
        .padding(.leading, 14).padding(.trailing, editable ? 4 : 14).padding(.vertical, editable ? 4 : 10)
    }

    @ViewBuilder private var who: some View {
        SectionLabel("¿Quién la hace?")
        RowCard {
            Button { sheet = .driver } label: {
                if let m = fleet.members.first(where: { $0.userId == driver }) {
                    InfoRow(title: m.name, detail: m.vehicle.name) { Avatar(name: m.name, color: fleet.color(m.userId)) } trail: { Text("Cambiar").font(.system(size: 14, weight: .bold)).foregroundStyle(Theme.primary) }
                } else {
                    InfoRow(icon: "person.fill", title: String(localized: "Un repartidor"), detail: String(localized: "Elige a quién se la das")) { Chevron() }
                }
            }
            .accessibilityIdentifier("croute.driver")
            if let m = fleet.members.first(where: { $0.userId == driver }) { ForEach(LoadProblem(m, stops: stops).messages, id: \.self) { WarningLine($0) } }
            RowLine()
            Button { Task { await openSplit() } } label: {
                InfoRow(icon: "arrow.triangle.branch", title: String(localized: "Dividir entre varios"), detail: String(localized: "Rutea reparte las paradas por zonas")) { Chevron() }
            }
            .disabled(stops.count < 2 || saving)
            .opacity(stops.count < 2 ? 0.5 : 1)
            .accessibilityIdentifier("croute.split")
            RowLine()
            Button { driver = nil } label: {
                InfoRow(icon: "clock", title: String(localized: "Decidir después"), detail: String(localized: "Queda sin asignar")) {
                    if driver == nil { Image(systemName: "checkmark").fontWeight(.semibold).foregroundStyle(Theme.primary) }
                }
            }
            .accessibilityAddTraits(driver == nil ? .isSelected : [])
        }
        .buttonStyle(.plain)
    }

    // MARK: actions

    private func load() async {
        guard !ready else { return }
        ready = true
        if fleet.members.isEmpty { await fleet.loadMembers() }
        guard isNew else { return await reload() }
        model.companyDraft = nil
        day = max(fleet.day, Calendar.current.startOfDay(for: .now))
        if let p = model.places.first(where: { $0.kind == .warehouse }) {
            var c = p.candidate
            c.formattedAddress = "\(p.label), \(p.address)"
            start = c
        }
    }

    private func reload() async {
        guard let id else { return }
        do {
            let r = try await model.backend.route(id)
            model.companyDraft = r
            name = r.name; driver = r.driver?.id
            day = Day.date(r.scheduledOn) ?? day
            time = r.departTime ?? time
        } catch { model.error = error.localizedDescription; dismiss() }
    }

    /// The stops go to the server one by one, so the route has to exist before the first.
    private func add(_ then: @escaping () -> Void) {
        Task {
            if route != nil { return then() }
            guard let start else { sheet = .start; return }
            saving = true
            defer { saving = false }
            do {
                let r = try await model.backend.createCompanyRoute(fleet.company.id, NewCompanyRoute(name: name.nilIfEmpty ?? defaultName, start: .init(label: start.formattedAddress, lat: start.lat, lng: start.lng), scheduledOn: Day.text(day), departTime: time, driverId: nil))
                id = r.id
                model.companyDraft = r
                then()
            } catch { model.error = error.localizedDescription }
        }
    }

    private var defaultName: String { String(localized: "Ruta del \(day.formatted(.dateTime.day().month(.abbreviated)))") }

    /// Only what is different goes to the server.
    private func apply(driver chosen: String?) async throws {
        guard var r = route else { return }
        if let n = name.nilIfEmpty, n != r.name { r = try await model.backend.renameRoute(r.id, name: String(n.prefix(80))) }
        var change = CompanyRouteChange()
        if chosen != r.driver?.id { change.driverId = .some(chosen) }
        if Day.text(day) != r.scheduledOn { change.scheduledOn = Day.text(day) }
        if time != r.departTime { change.departTime = time }
        if change.driverId != nil || change.scheduledOn != nil || change.departTime != nil { r = try await model.backend.updateCompanyRoute(fleet.company.id, route: r.id, change) }
        model.companyDraft = r
    }

    private func save() async {
        saving = true
        defer { saving = false }
        do {
            try await apply(driver: driver)
            if let r = route, !r.deliveries.isEmpty, r.plan?.stale != false, !(await model.optimize(mode: r.optimizationMode, isPro: store.isPro)) { return }
            await fleet.loadRoutes()
            dismiss()
        } catch { model.error = error.localizedDescription }
    }

    private func openSplit() async {
        saving = true
        defer { saving = false }
        do { try await apply(driver: nil); driver = nil; splitting = route } catch { model.error = error.localizedDescription }
    }

    private func delete() async {
        guard let id else { return }
        if await fleet.perform({ try await model.backend.deleteRoute(id) }) { model.companyDraft = nil; await fleet.loadRoutes(); dismiss() }
    }
}

struct TimePicker: View {
    @Environment(\.dismiss) private var dismiss
    @Binding var time: String

    var body: some View {
        NavigationStack {
            DatePicker("Hora de salida", selection: Binding(get: { DemoBackend.time(time) ?? .now }, set: {
                let c = Calendar.current.dateComponents([.hour, .minute], from: $0)
                time = String(format: "%02d:%02d", c.hour ?? 0, c.minute ?? 0)
            }), displayedComponents: .hourAndMinute)
            .datePickerStyle(.wheel).labelsHidden()
            .navigationTitle("Hora de salida").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Listo") { dismiss() } } }
        }
        .presentationDetents([.height(320)])
    }
}

/// Anyone of the company can drive, also who manages it.
struct DriverPicker: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var fleet: CompanyModel
    let selected: String?
    let onPick: (String) -> Void

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    let all = fleet.drivers + fleet.members.filter { $0.role != .driver }
                    RowCard {
                        ForEach(all) { m in
                            Button { onPick(m.userId); dismiss() } label: {
                                InfoRow(title: m.userId == fleet.myId ? String(localized: "Tú") : m.name, detail: m.vehicle.name) { Avatar(name: m.name, color: fleet.color(m.userId)) } trail: {
                                    if m.userId == selected { Image(systemName: "checkmark").fontWeight(.semibold).foregroundStyle(Theme.primary) }
                                }
                            }
                            .buttonStyle(.plain)
                            .accessibilityIdentifier("driver.\(m.name)")
                            if m.id != all.last?.id { RowLine() }
                        }
                    }
                    if fleet.drivers.isEmpty { Footnote("Todavía no hay repartidores. Invítalos desde Equipo.") }
                }
                .padding(16)
            }
            .background(Theme.background)
            .navigationTitle("¿Quién la hace?").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
    }
}

/// Choose the drivers, see who would get what, and only then share the stops.
struct SplitRouteView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var fleet: CompanyModel
    let route: RouteDto
    var done: () -> Void
    @State private var chosen: [String] = []
    @State private var pieces: [SplitPiece] = []
    @State private var working = false
    @State private var saving = false

    private var people: [CompanyMemberDto] { fleet.drivers + fleet.members.filter { $0.role != .driver } }
    private func name(_ id: String) -> String { fleet.members.first { $0.userId == id }?.name ?? "" }

    var body: some View {
        CardScreen(title: String(localized: "Dividir \(route.deliveries.count) paradas")) {
            SectionLabel("Repartidores")
            RowCard {
                ForEach(people) { m in
                    let on = chosen.contains(m.userId)
                    Button { if on { chosen.removeAll { $0 == m.userId } } else { chosen.append(m.userId) } } label: {
                        InfoRow(title: m.userId == fleet.myId ? String(localized: "Tú") : m.name, detail: m.vehicle.type.label) { Avatar(name: m.name, color: fleet.color(m.userId)) } trail: {
                            Image(systemName: on ? "checkmark.circle.fill" : "circle").font(.system(size: 24)).foregroundStyle(on ? Theme.primary : Theme.muted)
                        }
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(on ? .isSelected : [])
                    .accessibilityIdentifier("split.\(m.name)")
                    if m.id != people.last?.id { RowLine() }
                }
            }
            .disabled(saving)
            Footnote("Cada uno recibe una zona, con jornadas de duración parecida.")
            if chosen.count > 1 {
                SectionLabel("Así queda")
                RowCard {
                    PiecesMap(route: route, pieces: pieces, color: { fleet.color($0) }).frame(height: 220).allowsHitTesting(false)
                        .overlay { if working { ProgressView().padding(12).background(.regularMaterial, in: Circle()) } }
                    ForEach(pieces, id: \.driverId) { p in
                        RowLine()
                        InfoRow(title: Fmt.stops(p.deliveryIds.count), detail: [Fmt.duration(p.durationS), Fmt.distance(p.distanceM), p.parcels.map(Fmt.parcels)].compactMap { $0 }.joined(separator: " · ")) { Avatar(name: name(p.driverId), color: fleet.color(p.driverId)) } trail: {
                            Text(name(p.driverId)).font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.muted)
                        }
                        ForEach(LoadProblem(name: name(p.driverId), parcels: p.parcels ?? 0, capacity: p.overCapacity == true ? fleet.members.first { $0.userId == p.driverId }?.vehicle.capacity : nil, missing: p.missingSkills ?? []).messages, id: \.self) { WarningLine($0) }
                    }
                }
                .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
            }
        } bottom: {
            Button { Task { await share() } } label: { if saving { ProgressView().tint(Theme.onPrimary) } else { Label("Repartir rutas", systemImage: "arrow.triangle.branch") } }
                .buttonStyle(PrimaryButtonStyle())
                .disabled(pieces.isEmpty || working || saving)
                .opacity(pieces.isEmpty ? 0.5 : 1)
                .accessibilityIdentifier("split.main")
        }
        .navigationBarBackButtonHidden(saving)
        .task(id: chosen) { await preview() }
    }

    private func preview() async {
        guard chosen.count > 1 else { pieces = []; return }
        working = true
        // One more driver may be tapped right after.
        try? await Task.sleep(for: .milliseconds(500))
        guard !Task.isCancelled else { return }
        do {
            let p = try await model.backend.previewSplit(fleet.company.id, route: route.id, drivers: chosen)
            guard !Task.isCancelled else { return }
            pieces = p
        } catch {
            guard !Task.isCancelled else { return }
            pieces = []
            fleet.report(error)
        }
        working = false
    }

    private func share() async {
        saving = true
        defer { saving = false }
        guard await fleet.perform({ _ = try await model.backend.split(fleet.company.id, route: route.id, pieces: pieces) }) else { return }
        await fleet.loadRoutes()
        done()
        model.companyDraft = nil
    }
}

struct PiecesMap: View {
    let route: RouteDto
    let pieces: [SplitPiece]
    let color: (String) -> Color

    var body: some View {
        Map(initialPosition: RouteMap.overview(route)) {
            ForEach(pieces, id: \.driverId) { p in
                let pts = ([route.start.coordinate] + p.deliveryIds.map { id in route.deliveries.first { $0.id == id }?.coordinate }).compactMap { $0 }
                MapPolyline(coordinates: pts).stroke(color(p.driverId), style: StrokeStyle(lineWidth: 4, lineCap: .round, lineJoin: .round))
                ForEach(Array(pts.dropFirst().enumerated()), id: \.offset) { _, c in
                    Annotation("", coordinate: c) { Circle().fill(color(p.driverId)).frame(width: 14, height: 14).overlay(Circle().stroke(.white, lineWidth: 2)) }
                }
            }
            if let s = route.start.coordinate { Annotation("", coordinate: s) { Circle().fill(Color(hex: 0x0E1A1F)).frame(width: 18, height: 18).overlay(Circle().stroke(.white, lineWidth: 3)) } }
        }
        .mapStyle(.standard(pointsOfInterest: .excludingAll))
    }
}

extension RouteStart {
    var coordinate: CLLocationCoordinate2D? { if let lat, let lng { .init(latitude: lat, longitude: lng) } else { nil } }
}
