import SwiftUI

/// Where the route starts: the driver's location by default, or an address they choose.
struct StartPointCard: View {
    @EnvironmentObject var model: AppModel
    @State private var picking = false

    private var label: String {
        guard let r = model.work, r.status != .completed, let l = r.start.label, !l.isEmpty else { return String(localized: "Mi ubicación") }
        return l
    }

    var body: some View {
        Button { picking = true } label: { ChoiceRow(icon: "location.fill", title: "Salida", value: label) }
        .buttonStyle(.plain)
        .accessibilityIdentifier("start.change")
        .sheet(isPresented: $picking) { StartPickerView().environmentObject(model) }
    }
}

/// "Salida: Mi ubicación — Cambiar".
struct ChoiceRow: View {
    let icon: String
    let title: LocalizedStringKey
    let value: String

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: icon).font(.system(size: 16, weight: .bold)).foregroundStyle(Theme.softInk)
                .frame(width: 40, height: 40).background(Theme.soft, in: RoundedRectangle(cornerRadius: 12))
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.system(size: 12, weight: .bold)).foregroundStyle(Theme.muted)
                Text(value).font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.ink).lineLimit(1)
            }
            Spacer()
            Text("Cambiar").font(.system(size: 14, weight: .bold)).foregroundStyle(Theme.primary)
        }
        .padding(12)
        .background(Theme.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(Theme.line))
    }
}

/// Which stop the route begins with: the one the plan suggests, or any other the driver prefers.
struct FirstStopCard: View {
    @EnvironmentObject var model: AppModel
    var onPick: (DeliveryDto?) -> Void
    @State private var picking = false

    var body: some View {
        Button { picking = true } label: {
            ChoiceRow(icon: "flag.fill", title: "Primera parada", value: model.firstStop?.line1 ?? (model.isFree ? model.route?.current?.line1 : nil) ?? String(localized: "La más eficiente"))
        }
        .buttonStyle(.plain)
        .disabled(model.busy)
        .accessibilityIdentifier("first.change")
        .sheet(isPresented: $picking) {
            StopPickerView(title: "Primera parada", footer: model.isFree ? "Las demás paradas siguen en el mismo orden." : "Las demás paradas se reordenan a partir de la que elijas.", automatic: !model.isFree, onPick: onPick)
        }
    }
}

/// Any open stop of the route, in its current order.
struct StopPickerView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let title: LocalizedStringKey
    let footer: LocalizedStringKey
    /// Offers "let the app decide" (nil).
    var automatic = false
    /// The stop they are already going to.
    var hidden: String?
    var onPick: (DeliveryDto?) -> Void

    var body: some View {
        NavigationStack {
            List {
                if automatic {
                    Button { dismiss(); onPick(nil) } label: {
                        HStack {
                            Label("La más eficiente", systemImage: "sparkles").foregroundStyle(Theme.primary)
                            Spacer()
                            if model.firstStop == nil { Image(systemName: "checkmark").foregroundStyle(Theme.primary) }
                        }
                    }
                    .accessibilityIdentifier("stop.automatic")
                }
                Section {
                    ForEach(Array((model.route?.ordered ?? []).enumerated()), id: \.element.id) { idx, d in
                        if d.status.isOpen, d.id != hidden {
                            Button { dismiss(); onPick(d) } label: { row(d, idx + 1) }
                                .accessibilityIdentifier("stop.pick.\(idx + 1)")
                        }
                    }
                } footer: { Text(footer) }
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
    }

    private func row(_ d: DeliveryDto, _ number: Int) -> some View {
        let away = model.location.last.flatMap { here in d.coordinate.map { here.coordinate.meters(to: $0) } }
        return HStack(spacing: 12) {
            StopDot(number: d.sequence ?? number, status: d.status, priority: d.priority)
            VStack(alignment: .leading, spacing: 2) {
                Text(d.line1).font(.system(size: 16, weight: .semibold)).foregroundStyle(Theme.ink).lineLimit(1)
                Text([d.recipientName, d.city, d.priority != .normal ? d.priority.label : nil, away.map { String(localized: "a \(Fmt.distance($0))") }].compactMap { $0 }.joined(separator: " · "))
                    .font(.system(size: 13)).foregroundStyle(Theme.muted).lineLimit(1)
            }
            Spacer(minLength: 0)
            if hidden == nil, d.id == (model.firstStop?.id ?? (model.isFree ? model.route?.current?.id : nil)) { Image(systemName: "checkmark").foregroundStyle(Theme.primary) }
        }
        .frame(minHeight: 44)
        .contentShape(Rectangle())
    }
}

/// Pick the start: current location or a searched address.
struct StartPickerView: View {
    @EnvironmentObject var model: AppModel
    /// Where a route that doesn't exist yet will start; without it, the start of the route on screen changes.
    var onPick: ((GeocodeCandidate) -> Void)?
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var results: [GeocodeCandidate] = []
    @State private var searching = false
    @State private var notFound = false
    @StateObject private var places = PlaceSearch()
    @FocusState private var focused: Bool

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Button {
                        Task { await use(nil) }
                    } label: {
                        Label("Usar mi ubicación actual", systemImage: "location.fill").foregroundStyle(Theme.primary)
                    }
                }
                if !model.places.isEmpty {
                    Section("Mis lugares") {
                        ForEach(model.places) { p in
                            Button {
                                Task {
                                    var c = p.candidate
                                    c.formattedAddress = "\(p.label), \(p.address)"
                                    await use(c)
                                }
                            } label: { SavedPlaceRow(place: p) }
                                .accessibilityIdentifier("start.place")
                        }
                    }
                }
                Section {
                    HStack {
                        TextField("Dirección, tienda o lugar", text: $query)
                            .focused($focused)
                            .submitLabel(.search)
                            .onSubmit { Task { await search() } }
                        if searching { ProgressView() }
                    }
                    .onChange(of: query) { _, q in
                        places.focus(on: model.searchCenter)
                        places.update(q)
                        results = []; notFound = false
                    }
                    ForEach(places.suggestions) { s in
                        Button {
                            Task {
                                searching = true
                                let found = await places.resolve(s)
                                searching = false
                                guard var c = found?.candidate else { return }
                                if let found, found.isBusiness { c.formattedAddress = "\(found.name), \(c.formattedAddress)" }
                                await use(c)
                            }
                        } label: { PlaceRow(title: s.title, subtitle: s.subtitle) }
                    }
                    ForEach(results, id: \.self) { c in
                        Button {
                            Task { await use(c) }
                        } label: {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(c.formattedAddress).foregroundStyle(Theme.ink)
                                if let city = c.city { Text(city).font(.system(size: 13)).foregroundStyle(Theme.muted) }
                            }
                        }
                    }
                    if notFound {
                        Text("No hemos encontrado esa dirección.").font(.system(size: 14)).foregroundStyle(Theme.muted)
                    }
                } header: {
                    Text("Otra dirección de salida")
                }
            }
            .navigationTitle("Punto de salida")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
    }

    private func use(_ c: GeocodeCandidate?) async {
        if let onPick {
            if let c { onPick(c) } else if let here = await model.location.current() {
                onPick(GeocodeCandidate(formattedAddress: String(localized: "Mi ubicación"), country: "ES", lat: here.latitude, lng: here.longitude, score: 1, corrections: []))
            } else { model.error = APIError(code: "LOCATION_UNAVAILABLE").errorDescription; return }
        } else { await model.setStart(c) }
        dismiss()
    }

    private func search() async {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard q.count >= 3 else { return }
        places.clear()
        searching = true
        defer { searching = false }
        let res = try? await model.backend.geocode(query: q)
        results = res?.candidates ?? []
        notFound = results.isEmpty
    }
}
