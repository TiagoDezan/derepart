import MapKit
import SwiftUI

/// Shows what was read and corrected; the driver confirms or edits before the stop is added.
/// An address the map doesn't know never blocks the stop: the driver can fix it and search again,
/// pick a place close to it (always labelled as approximate) or point at the spot on the map.
struct ConfirmAddressView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var store: Store
    let result: RecognitionResult
    let rawText: String
    var onDone: () -> Void

    private enum Field: Hashable { case name, street, number, complement, postalCode, city }
    /// Where the coordinates come from.
    private enum Source: Equatable {
        case geocoder
        /// A place close to the address, picked by the driver.
        case nearby(String)
        /// The driver placed the pin.
        case pin
    }

    @State private var name = ""
    @State private var street = ""
    @State private var number = ""
    @State private var complement = ""
    @State private var postalCode = ""
    @State private var city = ""
    @State private var phone = ""
    @State private var priority: Priority = .normal
    @State private var notes = ""
    @State private var packageSize: PackageSize?
    @State private var window: TimeWindow
    @State private var load: StopLoad
    @State private var current: RecognitionResult?
    @State private var candidate: GeocodeCandidate?
    @State private var source = Source.geocoder
    /// The address the candidate answers to: editing any of it asks for a new search.
    @State private var located: AddressFields?
    @State private var nearby: [FoundPlace] = []
    @State private var lookingNearby = false
    @State private var searched = false
    @State private var editing = false
    @State private var searching = false
    @State private var saving = false
    @State private var pickingPoint = false
    @State private var camera: MapCameraPosition = .automatic
    @StateObject private var places = PlaceSearch()
    @FocusState private var focus: Field?

    private var typed: AddressFields {
        AddressFields(street: street.trimmingCharacters(in: .whitespaces), number: number.nilIfEmpty, postalCode: postalCode.nilIfEmpty, city: city.nilIfEmpty)
    }
    private var ready: Bool { candidate != nil && located == typed }
    private var approximate: Bool {
        switch source {
        case .geocoder: candidate?.isApproximate == true
        case .nearby: true
        case .pin: false
        }
    }

    init(result: RecognitionResult, rawText: String, window: TimeWindow = .init(), load: StopLoad = .init(), onDone: @escaping () -> Void) {
        self.result = result; self.rawText = rawText; self.onDone = onDone
        _window = State(initialValue: window); _load = State(initialValue: load)
    }

    var body: some View {
        ScrollViewReader { scroll in
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    header
                    if editing || candidate == nil { form } else if let c = candidate { summary(c) }
                    if candidate == nil && searched { notFound.id("notFound") }
                    readingNotes
                    details
                }
                .padding(20)
            }
            .scrollDismissesKeyboard(.interactively)
            .onChange(of: nearby) { _, n in
                if !n.isEmpty, candidate == nil { withAnimation { scroll.scrollTo("notFound", anchor: .center) } }
            }
        }
        // Pinned, so searching again is always in reach while the keyboard is up.
        .safeAreaInset(edge: .bottom, spacing: 0) { actions }
        .background(Theme.surface)
        .task { await fill() }
        .sheet(isPresented: $pickingPoint) {
            PointPickerView(start: pickerStart) { point in
                var c = candidate ?? GeocodeCandidate(formattedAddress: "", country: "ES", lat: 0, lng: 0, score: 1, corrections: [])
                c.lat = point.latitude; c.lng = point.longitude
                accept(c, source: .pin)
            }
        }
    }

    // MARK: - Sections

    private var header: some View {
        let title: LocalizedStringKey = if !ready || editing { "REVISA LA DIRECCIÓN" } else if source == .pin { "PUNTO MARCADO EN EL MAPA" }
            else if approximate { "UBICACIÓN APROXIMADA" } else { "DIRECCIÓN ENCONTRADA" }
        return HStack {
            Text(title)
                .font(.system(size: 13, weight: .bold)).foregroundStyle(ready && !editing && !approximate ? Theme.softInk : Theme.warnInk)
                .accessibilityIdentifier("confirm.title")
            Spacer()
            Text(result.usedAi ? "Leída con IA" : "Leída en el iPhone").font(.system(size: 12, weight: .semibold)).foregroundStyle(Theme.muted)
        }
    }

    private func summary(_ c: GeocodeCandidate) -> some View {
        let a = resolved(c)
        return VStack(alignment: .leading, spacing: 12) {
            VStack(alignment: .leading, spacing: 4) {
                Text([a.street, a.number ?? "", complement].filter { !$0.isEmpty }.joined(separator: ", "))
                    .font(.system(size: 20, weight: .heavy)).foregroundStyle(Theme.ink)
                Text([a.postalCode, a.city].compactMap { $0 }.joined(separator: " ")).font(.system(size: 15)).foregroundStyle(Theme.muted)
                if !name.isEmpty { Text(name).font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.ink).padding(.top, 2) }
                if source == .geocoder && !approximate {
                    ForEach(c.corrections, id: \.self) { corr in
                        Text("\(corr.from ?? "—") → \(corr.to ?? "—")").font(.system(size: 13)).foregroundStyle(Theme.muted)
                    }
                }
            }
            if approximate {
                VStack(alignment: .leading, spacing: 4) {
                    Label("No es la dirección exacta", systemImage: "exclamationmark.triangle.fill").font(.system(size: 15, weight: .bold))
                    Text("El mapa marca un punto cercano: \(approximatePlace(c)). Compruébalo antes de confirmar o ajusta el punto.").font(.system(size: 14))
                }
                .foregroundStyle(Theme.warnInk)
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Theme.warnBg, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            }
            Map(position: $camera, interactionModes: []) {
                Marker(approximate ? String(localized: "Aproximada") : source == .pin ? [a.street, a.number].compactMap { $0 }.joined(separator: ", ") : c.formattedAddress, systemImage: approximate ? "questionmark" : "mappin",
                       coordinate: .init(latitude: c.lat, longitude: c.lng))
                    .tint(approximate ? Color(hex: 0xB45309) : Theme.primary)
                if approximate {
                    MapCircle(center: .init(latitude: c.lat, longitude: c.lng), radius: 120).foregroundStyle(Color(hex: 0xB45309).opacity(0.18))
                }
            }
            .frame(height: 150)
            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            Button { pickingPoint = true } label: { Label("Ajustar el punto en el mapa", systemImage: "hand.draw") }
                .font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.primary)
                .accessibilityIdentifier("confirm.adjust")
        }
    }

    private var form: some View {
        VStack(spacing: 10) {
            field("Destinatario", $name, .name)
            HStack {
                field("Calle o nombre del lugar", $street, .street)
                field("Nº", $number, .number).frame(width: 80)
            }
            if focus == .street && !places.suggestions.isEmpty {
                PlaceSuggestionList(places: places) { p in choose(p) }
            }
            HStack {
                field("Piso, puerta", $complement, .complement)
                field("C. P.", $postalCode, .postalCode).frame(width: 100).keyboardType(.numberPad)
            }
            field("Localidad", $city, .city)
        }
        .onChange(of: street) { _, new in
            guard focus == .street else { return }
            places.focus(on: model.searchCenter)
            places.update(new.count < 3 ? "" : [new, city].filter { !$0.isEmpty }.joined(separator: " "))
        }
    }

    private func field(_ label: LocalizedStringKey, _ text: Binding<String>, _ id: Field) -> some View {
        TextField(label, text: text)
            .font(.system(size: 16))
            .focused($focus, equals: id)
            .submitLabel(.search)
            .onSubmit { if !ready { Task { await search() } } }
            .padding(12)
            .background(Theme.surface2, in: RoundedRectangle(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(focus == id ? Theme.primary : .clear, lineWidth: 1.5))
            .accessibilityIdentifier("confirm.\(id)")
    }

    private var notFound: some View {
        VStack(alignment: .leading, spacing: 10) {
            Label("No encontramos la dirección exacta", systemImage: "mappin.slash").font(.system(size: 15, weight: .bold))
            if lookingNearby {
                HStack(spacing: 8) { ProgressView(); Text("Buscando lugares cercanos…").font(.system(size: 14)) }
            } else if nearby.isEmpty {
                Text("Corrige los datos y vuelve a buscar, o señala el punto en el mapa.").font(.system(size: 14))
            } else {
                Text("¿Te sirve alguno de estos lugares cercanos? Son aproximados, no la dirección de la etiqueta.").font(.system(size: 14))
                ForEach(nearby) { p in
                    Button { accept(p.candidate, source: .nearby(p.title == p.city ? p.title : [p.title, p.city].compactMap { $0 }.joined(separator: ", "))) } label: {
                        HStack(spacing: 10) {
                            Image(systemName: "mappin.and.ellipse").font(.system(size: 18)).foregroundStyle(Theme.warnInk)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(p.title).font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.ink)
                                if !p.subtitle.isEmpty { Text(p.subtitle).font(.system(size: 13)).foregroundStyle(Theme.muted) }
                            }
                            .multilineTextAlignment(.leading)
                            Spacer()
                            Pill(text: String(localized: "Aproximada"), background: Theme.warnBg, foreground: Theme.warnInk)
                        }
                        .padding(12)
                        .background(Theme.surface, in: RoundedRectangle(cornerRadius: 12))
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("confirm.nearby")
                }
            }
            Button { pickingPoint = true } label: { Label("Señalar en el mapa", systemImage: "hand.point.up.left") }
                .font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.primary)
                .accessibilityIdentifier("confirm.point")
        }
        .foregroundStyle(Theme.warnInk)
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Theme.warnBg.opacity(0.6), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    @ViewBuilder private var readingNotes: some View {
        if source == .geocoder {
            ForEach((current ?? result).notes(skipNotFound: searched && candidate == nil), id: \.self) { w in
                Label(w, systemImage: "exclamationmark.triangle").font(.system(size: 13)).foregroundStyle(Theme.warnInk)
            }
        }
        if result.aiUnavailable == true {
            Label("La lectura con IA no está disponible en este momento. Revisa la dirección antes de guardarla.", systemImage: "sparkles")
                .font(.system(size: 13)).foregroundStyle(Theme.muted)
        }
        if result.aiSuggested && !store.isPro {
            Button { model.paywall = .ai } label: {
                Label("Etiqueta difícil: léela con IA (Pro)", systemImage: "sparkles").font(.system(size: 14, weight: .semibold))
            }
        }
    }

    @ViewBuilder private var details: some View {
        HStack(spacing: 8) {
            ForEach(Priority.allCases, id: \.self) { p in
                Button { priority = p } label: {
                    Text(p.label).font(.system(size: 13, weight: .semibold))
                        .padding(.horizontal, 12).padding(.vertical, 8)
                        .foregroundStyle(priority == p ? Theme.onPrimary : Theme.ink)
                        .background(priority == p ? Theme.primary : Theme.surface2, in: Capsule())
                }
            }
            Spacer()
        }
        TimeWindowFields(window: $window)
        if model.work?.company != nil { StopLoadFields(load: $load) }
        PackageSizePicker(size: $packageSize)
        StopNotesFields(phone: $phone, notes: $notes)
    }

    private var actions: some View {
        HStack(spacing: 10) {
            if !editing && candidate != nil {
                Button("Editar") { editing = true; focus = .street }
                    .buttonStyle(SecondaryButtonStyle(height: 54))
                    .frame(maxWidth: 110)
                    .accessibilityIdentifier("confirm.edit")
            }
            Button {
                Task { if ready { await save() } else { await search() } }
            } label: {
                if saving || searching { ProgressView().tint(Theme.onPrimary) } else {
                    Text(!ready ? "Buscar dirección" : approximate ? "Usar ubicación aproximada" : "Confirmar y siguiente")
                        .lineLimit(1).minimumScaleFactor(0.7).padding(.horizontal, 8)
                }
            }
            .buttonStyle(PrimaryButtonStyle(height: 54))
            .disabled(saving || searching || (ready && !TimeWindowFields.valid(window)) || (!ready && street.nilIfEmpty == nil))
            .accessibilityIdentifier("confirm.main")
        }
        .padding(.horizontal, 20).padding(.vertical, 10)
        .background(Theme.surface)
        .overlay(alignment: .top) { Rectangle().fill(Theme.line).frame(height: 1) }
    }

    // MARK: - Address

    private func fill() async {
        guard current == nil else { return }
        current = result
        let f = result.fields
        name = f.recipientName ?? ""
        street = f.street ?? ""
        number = f.number ?? ""
        complement = f.complement ?? ""
        postalCode = f.postalCode ?? ""
        city = f.city ?? ""
        phone = f.phone ?? ""
        if f.notes?.lowercased().contains("urgente") == true { priority = .urgent }
        notes = f.notes ?? ""
        if let best = result.geocode?.best {
            accept(best, source: .geocoder)
        } else {
            editing = true
            if typed.street.isEmpty && city.isEmpty { return }
            await lookNearby(server: result.geocode?.nearby)
        }
    }

    private func search() async {
        let address = typed
        guard !address.street.isEmpty else { return }
        focus = nil
        places.clear()
        searching = true
        let res = try? await model.backend.geocode(address)
        searching = false
        guard address == typed else { return }  // edited meanwhile
        var fields = result.fields
        fields.street = address.street; fields.number = address.number; fields.postalCode = address.postalCode; fields.city = address.city
        current = RecognitionResult(fields: fields, confidence: 1, usedAi: result.usedAi, aiSuggested: false, geocode: res, warnings: [])
        if let best = res?.best {
            accept(best, source: .geocoder)
        } else {
            candidate = nil
            await lookNearby(server: res?.nearby)
        }
    }

    /// The exact address didn't turn up: offers places close to it, never as if they were the address.
    private func lookNearby(server: [GeocodeCandidate]?) async {
        let address = typed
        searched = true
        lookingNearby = true
        nearby = []
        let local = await PlaceSearch.nearby(street: street, number: number, postalCode: postalCode, city: city, around: model.searchCenter)
        lookingNearby = false
        guard address == typed, candidate == nil else { return }
        if let exact = local.first(where: { $0.matches(address) }) {
            accept(exact.candidate, source: .geocoder)
            return
        }
        let remote = (server ?? []).map { FoundPlace($0) }
        nearby = Array((remote + local.filter { l in !remote.contains { $0.isSame(as: l) } }).prefix(4))
    }

    /// A suggestion picked while typing: it is the address the driver wants.
    private func choose(_ p: FoundPlace) {
        let c = p.candidate
        focus = nil
        places.clear()
        if p.isBusiness && name.isEmpty { name = p.name }
        street = c.street ?? ""
        var found = c
        if let n = c.number { number = n } else if !number.isEmpty { found.issues = ["number_missing"] }
        postalCode = c.postalCode ?? ""
        city = c.city ?? ""
        current = RecognitionResult(fields: ParsedLabel(street: street, number: number.nilIfEmpty, postalCode: c.postalCode, city: c.city, country: c.country),
                                    confidence: 1, usedAi: result.usedAi, aiSuggested: false,
                                    geocode: GeocodeResponse(status: found.isApproximate ? "needs_review" : "ok", best: found, candidates: [found], messages: []), warnings: [])
        accept(found, source: .geocoder)
    }

    private func accept(_ c: GeocodeCandidate, source: Source) {
        candidate = c
        self.source = source
        located = typed
        nearby = []
        editing = false
        focus = nil
        camera = .region(MKCoordinateRegion(center: .init(latitude: c.lat, longitude: c.lng), latitudinalMeters: 600, longitudinalMeters: 600))
    }

    private var pickerStart: CLLocationCoordinate2D {
        if let c = candidate { return .init(latitude: c.lat, longitude: c.lng) }
        if let p = nearby.first { return .init(latitude: p.lat, longitude: p.lng) }
        return model.searchCenter ?? .init(latitude: 36.62226, longitude: -4.49986)
    }

    /// The address to save. An approximate point never replaces what the label says.
    private func resolved(_ c: GeocodeCandidate) -> AddressFields {
        let t = typed
        let keepTyped = source != .geocoder || (c.issues ?? []).contains("street_mismatch")
        if keepTyped {
            return AddressFields(street: t.street.isEmpty ? (c.street ?? c.formattedAddress) : t.street, number: t.number,
                                 postalCode: t.postalCode ?? c.postalCode, city: t.city ?? c.city)
        }
        return AddressFields(street: c.street ?? t.street, number: approximate ? t.number ?? c.number : c.number ?? t.number,
                             postalCode: c.postalCode ?? t.postalCode, city: c.city ?? t.city)
    }

    private func approximatePlace(_ c: GeocodeCandidate) -> String {
        if case .nearby(let place) = source { return place }
        return c.formattedAddress
    }

    private func save() async {
        guard let c = candidate else { return }
        saving = true
        defer { saving = false }
        let a = resolved(c)
        let exact = source == .geocoder && !approximate
        let line = [[a.street, a.number].compactMap { $0 }.joined(separator: ", "), [a.postalCode, a.city].compactMap { $0 }.joined(separator: " ")]
            .filter { !$0.isEmpty }.joined(separator: ", ")
        // The warning travels with the stop, so it is there when the driver arrives.
        let door = model.work?.company != nil ? nil : model.records.place(PlaceMemory.key(street: a.street, number: a.number, postalCode: a.postalCode, city: a.city))?.point
        let warning = approximate && door == nil ? String(localized: "Ubicación aproximada: \(approximatePlace(c))") : nil
        let ofCompany = model.work?.company != nil
        let d = NewDelivery(recipientName: name.nilIfEmpty, phone: phone.nilIfEmpty, street: a.street,
                            number: a.number, complement: complement.nilIfEmpty,
                            postalCode: a.postalCode, city: a.city, province: c.province,
                            country: c.country, formattedAddress: exact ? c.formattedAddress : line, lat: c.lat, lng: c.lng,
                            notes: [warning, notes.nilIfEmpty].compactMap { $0 }.joined(separator: "\n").nilIfEmpty,
                            priority: priority, packageSize: packageSize,
                            timeWindowStart: window.start, timeWindowEnd: window.end,
                            source: result.usedAi ? "ai" : "ocr", confidence: min(1, max(0, approximate ? min(0.5, result.confidence) : result.confidence)),
                            parcels: ofCompany ? load.parcels : nil, skills: ofCompany ? load.skills : nil)
        if await model.addDelivery(d, isPro: store.isPro) {
            UINotificationFeedbackGenerator().notificationOccurred(.success)
            onDone()
        } else if model.paywall != nil {
            onDone()
        }
    }
}

extension String {
    var nilIfEmpty: String? { let t = trimmingCharacters(in: .whitespaces); return t.isEmpty ? nil : t }
}
