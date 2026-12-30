import SwiftUI
import UniformTypeIdentifiers

// MARK: - Parcels and skills

/// Chips that can be on or off, in as many lines as they need.
struct SkillChips: View {
    let all: [String]
    @Binding var chosen: [String]

    var body: some View {
        FlowLayout(spacing: 8) {
            ForEach(all, id: \.self) { s in
                let on = Skill.has(chosen, s)
                Button { if on { chosen.removeAll { Skill.key($0) == Skill.key(s) } } else { chosen.append(s) } } label: {
                    HStack(spacing: 5) { if on { Image(systemName: "checkmark").font(.system(size: 12, weight: .bold)) }; Text(s) }
                        .font(.system(size: 14, weight: .semibold))
                        .padding(.horizontal, 14).frame(minHeight: 40)
                        .foregroundStyle(on ? Theme.onPrimary : Theme.ink)
                        .background(on ? Theme.primary : Theme.surface2, in: Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(on ? .isSelected : [])
                .accessibilityIdentifier("skill.\(s)")
            }
        }
    }
}

struct FlowLayout: Layout {
    var spacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let r = place(subviews, width: proposal.width ?? .infinity)
        return CGSize(width: proposal.width ?? r.width, height: r.height)
    }
    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (v, p) in zip(subviews, place(subviews, width: bounds.width).points) { v.place(at: CGPoint(x: bounds.minX + p.x, y: bounds.minY + p.y), proposal: .init(width: min(bounds.width, v.sizeThatFits(.unspecified).width), height: nil)) }
    }
    private func place(_ views: Subviews, width: CGFloat) -> (points: [CGPoint], width: CGFloat, height: CGFloat) {
        var points: [CGPoint] = [], x: CGFloat = 0, y: CGFloat = 0, line: CGFloat = 0, widest: CGFloat = 0
        for v in views {
            let s = v.sizeThatFits(.unspecified)
            if x > 0, x + s.width > width { x = 0; y += line + spacing; line = 0 }
            points.append(CGPoint(x: x, y: y))
            x += s.width + spacing; line = max(line, s.height); widest = max(widest, x - spacing)
        }
        return (points, widest, y + line)
    }
}

/// How many parcels, and what the driver must be able to do. Only on the routes of a company.
struct StopLoadFields: View {
    @EnvironmentObject var model: AppModel
    @Binding var load: StopLoad

    private var known: [String] { Skill.union([model.teamSkills, load.skills]) }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Stepper(value: $load.parcels, in: 1...999) {
                Text(Fmt.parcels(load.parcels)).font(.system(size: 16, weight: .semibold)).foregroundStyle(Theme.ink)
            }
            .accessibilityIdentifier("stop.parcels")
            if !known.isEmpty {
                Text("El repartidor necesita").font(.system(size: 13, weight: .bold)).foregroundStyle(Theme.muted)
                SkillChips(all: known, chosen: $load.skills)
            }
        }
    }
}

/// What one person of the company can do. The list is the one the team uses: there is nothing else to set up.
struct MemberSkillsView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var fleet: CompanyModel
    let member: CompanyMemberDto
    @State private var chosen: [String] = []
    @State private var added: [String] = []
    @State private var new = ""
    @State private var saving = false

    private var all: [String] { Skill.union([model.teamSkills, added, member.skills ?? []]) }

    var body: some View {
        CardScreen(title: String(localized: "Competencias")) {
            if !all.isEmpty {
                RowCard { SkillChips(all: all, chosen: $chosen).padding(14).frame(maxWidth: .infinity, alignment: .leading) }
            }
            RowCard {
                HStack {
                    TextField("Añadir otra: frío, grúa…", text: Binding(get: { new }, set: { new = String($0.prefix(30)) }))
                        .submitLabel(.done).onSubmit(add).frame(minHeight: 44).accessibilityIdentifier("skills.new")
                    Button("Añadir", action: add).font(.system(size: 15, weight: .bold)).foregroundStyle(Theme.primary).disabled(new.nilIfEmpty == nil).frame(minHeight: 44)
                }
                .padding(.horizontal, 14).padding(.vertical, 4)
            }
            Footnote("Lo que \(member.name) sabe o puede hacer. En cada parada eliges lo que hace falta, y Rutea se la da a quien puede.")
        } bottom: {
            Button { Task { await save() } } label: { if saving { ProgressView().tint(Theme.onPrimary) } else { Text("Guardar") } }
                .buttonStyle(PrimaryButtonStyle()).disabled(saving).accessibilityIdentifier("skills.save")
        }
        .onAppear { chosen = member.skills ?? [] }
    }

    private func add() {
        guard let s = new.nilIfEmpty, chosen.count < 10 else { return }
        if !Skill.has(all, s) { added.append(s) }
        if !Skill.has(chosen, s) { chosen.append(all.first { Skill.key($0) == Skill.key(s) } ?? s) }
        new = ""
    }

    private func save() async {
        add()
        saving = true
        defer { saving = false }
        if await fleet.perform({ try await model.backend.setSkills(fleet.company.id, member: member.userId, skills: Array(chosen.prefix(10))) }) { await fleet.loadMembers(); dismiss() }
    }
}

struct WarningLine: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View {
        Label(text, systemImage: "exclamationmark.triangle.fill").font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.warnInk)
            .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 14).padding(.vertical, 10)
            .accessibilityIdentifier("load.warning")
    }
}

// MARK: - Spreadsheet

/// The stops of an Excel or CSV file. Clear addresses are added at once, the rest wait for a check.
struct ImportSheetView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    let company: String

    @State private var picking = false
    @State private var reading = false
    @State private var running = false
    @State private var items: [Item] = []
    @State private var reviewing: Item?
    @State private var stopsBefore = 0
    @State private var work: Task<Void, Never>?

    struct Item: Identifiable {
        enum State { case waiting, reading, added(String), duplicate(String), review(RecognitionResult) }
        var row: ImportRowDto
        var state = State.waiting
        var id: Int { row.line }
        var isWaiting: Bool { if case .waiting = state { true } else { false } }
        var isAdded: Bool { if case .added = state { true } else { false } }
        var isReview: Bool { if case .review = state { true } else { false } }
    }

    private static let types: [UTType] = [.commaSeparatedText, .tabSeparatedText, .plainText] + [UTType(filenameExtension: "xlsx")].compactMap { $0 }
    private var added: Int { items.filter(\.isAdded).count }
    private var waiting: Int { items.filter(\.isWaiting).count }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text("Elige un archivo de Excel (.xlsx) o CSV con una entrega en cada fila. La primera fila son los títulos: Dirección es obligatorio.")
                        .font(.system(size: 15)).foregroundStyle(Theme.muted)
                    Text("También entiende: Nombre, Teléfono, Código postal, Ciudad, Notas, Desde, Hasta, Bultos y Competencias.")
                        .font(.system(size: 15)).foregroundStyle(Theme.muted)
                    if items.isEmpty {
                        Button { picking = true } label: { if reading { ProgressView().tint(Theme.onPrimary) } else { Label("Elegir archivo", systemImage: "tablecells") } }
                            .buttonStyle(PrimaryButtonStyle()).disabled(reading).accessibilityIdentifier("sheet.pick")
                    } else {
                        HStack {
                            Text(running ? String(localized: "Buscando \(items.count - waiting) de \(items.count)…") : String(localized: "Paradas añadidas: \(added)"))
                                .font(.system(size: 15, weight: .bold)).foregroundStyle(Theme.ink).accessibilityIdentifier("sheet.status")
                            Spacer()
                            if running { ProgressView() }
                        }
                        if !running, waiting > 0 {
                            Button { run() } label: { Label("Continuar", systemImage: "arrow.clockwise") }.buttonStyle(SecondaryButtonStyle()).accessibilityIdentifier("sheet.continue")
                        }
                        RowCard {
                            ForEach(items) { item in
                                row(item)
                                if item.id != items.last?.id { RowLine() }
                            }
                        }
                    }
                }
                .padding(20)
            }
            .background(Theme.background)
            .navigationTitle("Importar hoja de cálculo").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } } }
            .fileImporter(isPresented: $picking, allowedContentTypes: Self.types) { r in if case .success(let url) = r { Task { await read(url) } } }
            #if DEBUG
            .task {
                // `-importSheet <file>`: as if it had been picked.
                if let path = UserDefaults.standard.string(forKey: "importSheet"), items.isEmpty { await read(URL(fileURLWithPath: path)) }
            }
            #endif
            .sheet(item: $reviewing) { item in
                if case .review(let r) = item.state {
                    ConfirmAddressView(result: r, rawText: item.row.text, window: item.row.window, load: item.row.load) {
                        reviewing = nil
                        if let i = items.firstIndex(where: { $0.id == item.id }), let stops = model.work?.deliveries, stops.count > stopsBefore {
                            items[i].state = .added(stops.last?.formattedAddress ?? "")
                        }
                    }
                }
            }
        }
        .interactiveDismissDisabled(running)
        .onDisappear { work?.cancel() }
    }

    private func row(_ item: Item) -> some View {
        Button {
            guard item.isReview, !running else { return }
            stopsBefore = model.work?.deliveries.count ?? 0
            reviewing = item
        } label: {
            HStack(spacing: 12) {
                Text("\(item.row.line)").font(.system(size: 13, weight: .bold)).monospacedDigit().foregroundStyle(Theme.muted).frame(width: 30)
                VStack(alignment: .leading, spacing: 2) {
                    switch item.state {
                    case .waiting, .reading: Text(item.row.text).foregroundStyle(Theme.muted).lineLimit(2)
                    case .added(let a): Text(a).foregroundStyle(Theme.ink).lineLimit(2)
                    case .duplicate(let a): Text(a).foregroundStyle(Theme.ink).lineLimit(1); Text("Ya estaba en la ruta").font(.system(size: 13)).foregroundStyle(Theme.muted)
                    case .review: Text(item.row.text).foregroundStyle(Theme.ink).lineLimit(2); Text("Toca para revisar").font(.system(size: 13, weight: .semibold)).foregroundStyle(Theme.warnInk)
                    }
                }
                .font(.system(size: 15, weight: .semibold)).multilineTextAlignment(.leading)
                Spacer(minLength: 0)
                switch item.state {
                case .waiting: Image(systemName: "clock").foregroundStyle(Theme.muted)
                case .reading: ProgressView()
                case .added: Image(systemName: "checkmark.circle.fill").foregroundStyle(Theme.success)
                case .duplicate: Image(systemName: "equal.circle.fill").foregroundStyle(Theme.muted)
                case .review: Image(systemName: "exclamationmark.circle.fill").foregroundStyle(Theme.warnInk)
                }
            }
            .padding(12).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("sheet.row.\(item.row.line)")
    }

    private func read(_ url: URL) async {
        reading = true
        defer { reading = false }
        let mine = url.startAccessingSecurityScopedResource()
        defer { if mine { url.stopAccessingSecurityScopedResource() } }
        do {
            guard let data = try? await Task.detached(operation: { try Data(contentsOf: url) }).value, !data.isEmpty else { throw APIError(code: "IMPORT_UNREADABLE") }
            guard data.count <= 2_000_000 else { throw APIError(code: "IMPORT_TOO_LONG") }
            items = try await model.backend.readSheet(company, file: data).map { Item(row: $0) }
            run()
        } catch { model.error = (error as? APIError) == .offline ? String(localized: "Sin conexión. Inténtalo cuando vuelva la red.") : error.localizedDescription }
    }

    private func run() {
        guard !running else { return }
        running = true
        work = Task { await process(); running = false }
    }

    /// Stops at the first problem that isn't of the address itself; "Continuar" goes on from there.
    private func process() async {
        for i in items.indices where items[i].isWaiting {
            guard !Task.isCancelled else { return }
            items[i].state = .reading
            let row = items[i].row
            var found: GeocodeResponse?
            if row.street != nil {
                do { found = try await geocode(row.address) } catch {
                    items[i].state = .waiting
                    if !Task.isCancelled { model.error = (error as? APIError) == .offline ? String(localized: "Sin conexión. Inténtalo cuando vuelva la red.") : error.localizedDescription }
                    return
                }
            }
            let r = row.recognition(found)
            guard AppModel.isConfident(r), found?.best?.isApproximate == false, var d = AppModel.delivery(from: r, source: "manual") else { items[i].state = .review(r); continue }
            d.notes = row.notes
            d.timeWindowStart = row.timeWindowStart; d.timeWindowEnd = row.timeWindowEnd
            d.parcels = row.parcels; d.skills = row.skills
            // Two people in the same building are two stops.
            if model.work?.deliveries.contains(where: { $0.formattedAddress == d.formattedAddress && $0.recipientName == d.recipientName && $0.complement == d.complement && $0.status.isOpen }) == true {
                items[i].state = .duplicate(d.formattedAddress); continue
            }
            guard await model.addDelivery(d, isPro: store.isPro) else { items[i].state = .waiting; return }
            items[i].state = .added(d.formattedAddress)
        }
        UINotificationFeedbackGenerator().notificationOccurred(.success)
    }

    /// The server looks up a limited number a minute: a long list waits its turn.
    private func geocode(_ a: AddressFields) async throws -> GeocodeResponse {
        for _ in 0..<6 {
            do { return try await model.backend.geocode(a) } catch let e as APIError where e.code == "RATE_LIMITED" { try await Task.sleep(for: .seconds(12)) }
        }
        throw APIError(code: "RATE_LIMITED")
    }
}

// MARK: - Report

/// What each driver delivered in a week or a month.
struct TeamReportView: View {
    @EnvironmentObject var model: AppModel
    @ObservedObject var fleet: CompanyModel
    @State private var span = Calendar.Component.weekOfYear
    @State private var date = Date.now
    @State private var rows: [DriverReportDto]?

    private var period: DateInterval { Calendar.current.dateInterval(of: span, for: date) ?? DateInterval(start: date, duration: 0) }
    private var last: Date { Calendar.current.date(byAdding: .day, value: -1, to: period.end) ?? period.end }
    private var title: String {
        span == .month ? date.formatted(.dateTime.month(.wide).year()).capitalizedFirst : "\(period.start.formatted(.dateTime.day().month(.abbreviated))) – \(last.formatted(.dateTime.day().month(.abbreviated)))"
    }

    var body: some View {
        CardScreen(title: String(localized: "Informe del equipo")) {
            Picker("Periodo", selection: $span) { Text("Semana").tag(Calendar.Component.weekOfYear); Text("Mes").tag(Calendar.Component.month) }
                .pickerStyle(.segmented).accessibilityIdentifier("report.span")
            HStack {
                step("chevron.left", -1, "Anterior")
                Text(title).font(.system(size: 17, weight: .bold)).foregroundStyle(Theme.ink).frame(maxWidth: .infinity).accessibilityIdentifier("report.title")
                step("chevron.right", 1, "Siguiente").disabled(period.end > .now).opacity(period.end > .now ? 0.3 : 1)
            }
            if let rows {
                if rows.isEmpty { Hero(icon: "chart.bar.fill", title: String(localized: "Sin entregas"), text: String(localized: "En este periodo nadie salió con una ruta de la empresa.")) } else {
                    if rows.count > 1 { card(String(localized: "Todo el equipo"), nil, total(rows)) }
                    ForEach(rows) { r in card(r.driver.map { $0.id == fleet.myId ? String(localized: "Tú") : $0.name } ?? String(localized: "Ya no están en la empresa"), r.driver, r) }
                    Footnote("Cuenta las rutas que ya salieron, por el día en que estaban previstas.")
                }
            } else { ProgressView().padding(40) }
        }
        .task(id: "\(span)\(Day.text(period.start))") { await load() }
    }

    private func step(_ icon: String, _ n: Int, _ label: LocalizedStringKey) -> some View {
        Button { date = Calendar.current.date(byAdding: span, value: n, to: date) ?? date } label: { Image(systemName: icon).font(.system(size: 16, weight: .bold)).foregroundStyle(Theme.primary).frame(width: 48, height: 44) }
            .accessibilityLabel(label).accessibilityIdentifier(n < 0 ? "report.back" : "report.next")
    }

    private func total(_ all: [DriverReportDto]) -> DriverReportDto {
        all.reduce(into: DriverReportDto(routes: 0, delivered: 0, failed: 0, skipped: 0, distanceM: 0, timeS: 0)) { t, r in
            t.routes += r.routes; t.delivered += r.delivered; t.failed += r.failed; t.skipped += r.skipped; t.distanceM += r.distanceM; t.timeS += r.timeS
        }
    }

    private func card(_ name: String, _ who: NamedRef?, _ r: DriverReportDto) -> some View {
        let tried = r.delivered + r.failed
        return RowCard {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 12) {
                    if let who { Avatar(name: who.name, color: fleet.color(who.id)) }
                    Text(name).font(.system(size: 17, weight: .bold)).foregroundStyle(Theme.ink)
                    Spacer()
                    if tried > 0 { Text((Double(r.delivered) / Double(tried)).formatted(.percent.precision(.fractionLength(0)))).font(.system(size: 17, weight: .heavy)).foregroundStyle(Theme.softInk).accessibilityLabel("Porcentaje entregado") }
                }
                HStack(alignment: .top) {
                    number("\(r.delivered)", "Entregadas", Theme.success)
                    number("\(r.failed)", "No entregadas", r.failed > 0 ? Theme.danger : Theme.ink)
                    number("\(r.skipped)", "Saltadas", Theme.ink)
                }
                Text([r.routes == 1 ? String(localized: "1 ruta") : String(localized: "\(r.routes) rutas"), r.distanceM > 0 ? Fmt.distance(r.distanceM) : nil, r.timeS > 0 ? Fmt.duration(r.timeS) : nil].compactMap { $0 }.joined(separator: " · "))
                    .font(.system(size: 13)).foregroundStyle(Theme.muted)
            }
            .padding(14)
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("report.\(who?.name ?? "all")")
    }

    private func number(_ value: String, _ label: LocalizedStringKey, _ color: Color) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(value).font(.system(size: 22, weight: .heavy)).monospacedDigit().foregroundStyle(color)
            Text(label).font(.system(size: 12)).foregroundStyle(Theme.muted).lineLimit(1).minimumScaleFactor(0.7)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func load() async {
        rows = nil
        do {
            let found = try await model.backend.report(fleet.company.id, from: Day.text(period.start), to: Day.text(last))
            if !Task.isCancelled { rows = found }
        } catch { if !Task.isCancelled { rows = []; fleet.report(error) } }
    }
}
