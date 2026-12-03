import MapKit
import SwiftUI

/// Shows what was read and corrected; the driver confirms or edits before the stop is added.
struct ConfirmAddressView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var store: Store
    let result: RecognitionResult
    let rawText: String
    var onDone: () -> Void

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
    @State private var hasDeadline = false
    @State private var deadline = Calendar.current.date(bySettingHour: 14, minute: 0, second: 0, of: Date()) ?? Date()
    @State private var candidate: GeocodeCandidate?
    @State private var editing = false
    @State private var saving = false
    @State private var camera: MapCameraPosition = .automatic

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                HStack {
                    Text(candidate != nil ? "DIRECCIÓN ENCONTRADA" : "REVISA LA DIRECCIÓN")
                        .font(.system(size: 13, weight: .bold)).foregroundStyle(candidate != nil ? Theme.softInk : Theme.warnInk)
                    Spacer()
                    Text(result.usedAi ? "Leída con IA" : "Leída en el iPhone").font(.system(size: 12, weight: .semibold)).foregroundStyle(Theme.muted)
                }

                if editing || candidate == nil {
                    form
                } else if let c = candidate {
                    VStack(alignment: .leading, spacing: 4) {
                        Text([c.street ?? street, c.number ?? number].filter { !$0.isEmpty }.joined(separator: ", ") + (complement.isEmpty ? "" : ", \(complement)"))
                            .font(.system(size: 20, weight: .heavy)).foregroundStyle(Theme.ink)
                        Text([c.postalCode, c.city].compactMap { $0 }.joined(separator: " ")).font(.system(size: 15)).foregroundStyle(Theme.muted)
                        if !name.isEmpty { Text(name).font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.ink).padding(.top, 2) }
                        ForEach(c.corrections, id: \.self) { corr in
                            Text("\(corr.from ?? "—") → \(corr.to ?? "—")").font(.system(size: 13)).foregroundStyle(Theme.muted)
                        }
                    }
                    Map(position: $camera, interactionModes: []) {
                        Marker(c.formattedAddress, coordinate: .init(latitude: c.lat, longitude: c.lng)).tint(Theme.primary)
                    }
                    .frame(height: 130)
                    .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                }

                ForEach(result.notes, id: \.self) { w in
                    Label(w, systemImage: "exclamationmark.triangle").font(.system(size: 13)).foregroundStyle(Theme.warnInk)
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
                Toggle(isOn: $hasDeadline) { Text("Entregar antes de una hora").font(.system(size: 15)) }
                if hasDeadline {
                    DatePicker("Hasta las", selection: $deadline, displayedComponents: .hourAndMinute)
                }
                PackageSizePicker(size: $packageSize)
                StopNotesFields(phone: $phone, notes: $notes)

                HStack(spacing: 10) {
                    Button(editing ? "Buscar" : "Editar") {
                        if editing { Task { await search() } } else { editing = true }
                    }
                    .buttonStyle(SecondaryButtonStyle(height: 54))
                    .frame(maxWidth: 120)
                    Button { Task { await save() } } label: {
                        if saving { ProgressView().tint(Theme.onPrimary) } else { Text("Confirmar y siguiente") }
                    }
                    .buttonStyle(PrimaryButtonStyle(height: 54))
                    .disabled(candidate == nil || saving)
                }
            }
            .padding(20)
        }
        .background(Theme.surface)
        .onAppear(perform: fill)
    }

    private var form: some View {
        VStack(spacing: 10) {
            field(String(localized: "Destinatario"), $name)
            HStack { field(String(localized: "Calle"), $street); field(String(localized: "Nº"), $number).frame(width: 80) }
            HStack { field(String(localized: "Piso, puerta"), $complement); field(String(localized: "C. P."), $postalCode).frame(width: 100).keyboardType(.numberPad) }
            field(String(localized: "Localidad"), $city)
        }
    }

    private func field(_ label: String, _ text: Binding<String>) -> some View {
        TextField(label, text: text)
            .font(.system(size: 16))
            .padding(12)
            .background(Theme.surface2, in: RoundedRectangle(cornerRadius: 12))
    }

    private func fill() {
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
        candidate = result.geocode?.best
        editing = candidate == nil
        if let c = candidate {
            camera = .region(MKCoordinateRegion(center: .init(latitude: c.lat, longitude: c.lng), latitudinalMeters: 600, longitudinalMeters: 600))
        }
    }

    private func search() async {
        let q = [street, number, postalCode, city].filter { !$0.isEmpty }.joined(separator: " ")
        guard !q.isEmpty else { return }
        if let res = try? await model.backend.geocode(query: q), let best = res.best {
            candidate = best
            camera = .region(MKCoordinateRegion(center: .init(latitude: best.lat, longitude: best.lng), latitudinalMeters: 600, longitudinalMeters: 600))
            editing = false
        } else {
            model.error = APIError(code: "ADDRESS_NOT_FOUND").errorDescription
        }
    }

    private func save() async {
        guard let c = candidate else { return }
        saving = true
        defer { saving = false }
        let f = DateFormatter()
        f.dateFormat = "HH:mm"
        let d = NewDelivery(recipientName: name.nilIfEmpty, phone: phone.nilIfEmpty, street: c.street ?? street,
                            number: c.number ?? number.nilIfEmpty, complement: complement.nilIfEmpty,
                            postalCode: c.postalCode ?? postalCode.nilIfEmpty, city: c.city ?? city.nilIfEmpty, province: c.province,
                            country: c.country, formattedAddress: c.formattedAddress, lat: c.lat, lng: c.lng, notes: notes.nilIfEmpty,
                            priority: priority, packageSize: packageSize,
                            timeWindowEnd: hasDeadline ? f.string(from: deadline) : nil,
                            source: result.usedAi ? "ai" : "ocr", confidence: min(1, max(0, result.confidence)))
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
