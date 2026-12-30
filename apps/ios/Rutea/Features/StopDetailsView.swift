import CoreLocation
import SwiftUI

/// Chips to pick the parcel size; tapping the selected one clears it.
struct PackageSizePicker: View {
    @Binding var size: PackageSize?

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Tamaño del paquete").font(.system(size: 13, weight: .bold)).foregroundStyle(Theme.muted)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(PackageSize.allCases) { s in
                        Button { size = size == s ? nil : s } label: {
                            Label(s.label, systemImage: s.icon).font(.system(size: 13, weight: .semibold))
                                .padding(.horizontal, 12).padding(.vertical, 8)
                                .foregroundStyle(size == s ? Theme.onPrimary : Theme.ink)
                                .background(size == s ? Theme.primary : Theme.surface2, in: Capsule())
                        }
                        .accessibilityAddTraits(size == s ? .isSelected : [])
                    }
                }
            }
        }
    }
}

/// Phone, notes and size of a stop that is already in the route.
struct StopDetailsView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let delivery: DeliveryDto
    @State private var phone = ""
    @State private var notes = ""
    @State private var size: PackageSize?
    @State private var window = TimeWindow()
    @State private var keeping: SavedPlaceDto?
    @State private var saving = false
    @State private var placeNote = ""
    @State private var proof = false
    @State private var paywall: PaywallReason?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    VStack(alignment: .leading, spacing: 2) {
                        if let name = delivery.recipientName { Text(name).font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.muted) }
                        Text(delivery.line1).font(.system(size: 20, weight: .heavy)).foregroundStyle(Theme.ink)
                        Text(delivery.line2).font(.system(size: 15)).foregroundStyle(Theme.muted)
                    }
                    PackageSizePicker(size: $size)
                    TimeWindowFields(window: $window)
                    StopNotesFields(phone: $phone, notes: $notes)
                    PlaceMemoryFields(delivery: delivery, note: $placeNote)
                    if let p = SavedPlaceDto(delivery), !model.places.contains(where: { $0.address == p.address }) {
                        Button { keeping = p } label: { Label("Guardar en Mis lugares", systemImage: "bookmark") }
                            .buttonStyle(SecondaryButtonStyle())
                            .accessibilityIdentifier("stop.keep")
                    }
                    if delivery.status == .delivered || model.records.proofs[delivery.id] != nil { proofButton }
                }
                .padding(20)
            }
            .background(Theme.surface)
            .navigationTitle("Detalles de la parada")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Guardar") {
                        Task {
                            saving = true
                            if placeNote.nilIfEmpty != model.records.place(delivery.placeKey)?.note {
                                model.records.update(delivery.placeKey) { $0.note = placeNote.nilIfEmpty }
                            }
                            if await model.updateDetails(delivery, phone: phone.nilIfEmpty, notes: notes.nilIfEmpty, size: size, window: window) { dismiss() }
                            saving = false
                        }
                    }
                    .disabled(saving || !TimeWindowFields.valid(window))
                }
            }
            .onAppear {
                phone = delivery.phone ?? ""
                notes = delivery.notes ?? ""
                size = delivery.packageSize
                window = delivery.window
                placeNote = model.records.place(delivery.placeKey)?.note ?? ""
            }
            .sheet(item: $keeping) { SavedPlaceEditor(place: $0) }
            .sheet(item: $paywall) { PaywallView(reason: $0) }
            .sheet(isPresented: $proof) {
                if let p = model.records.proofs[delivery.id] { ProofView(proof: p) } else { ProofCaptureView(delivery: delivery) }
            }
        }
        .presentationDetents([.large])
    }

    private var proofButton: some View {
        Button { if model.isPro || model.records.proofs[delivery.id] != nil { proof = true } else { paywall = .proof } } label: {
            Label(model.records.proofs[delivery.id] == nil ? "Añadir comprobante" : "Ver comprobante", systemImage: "checkmark.seal")
        }
        .buttonStyle(SecondaryButtonStyle())
        .accessibilityIdentifier("stop.proof")
    }
}

/// Recipient phone and free notes ("dejar en conserjería", "perro", código del portal…).
struct StopNotesFields: View {
    @Binding var phone: String
    @Binding var notes: String

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            TextField("Teléfono del destinatario", text: $phone)
                .keyboardType(.phonePad).textContentType(.telephoneNumber)
                .padding(12).background(Theme.surface2, in: RoundedRectangle(cornerRadius: 12))
            TextField("Notas: portal, conserjería, horario…", text: $notes, axis: .vertical)
                .lineLimit(2...5)
                .padding(12).background(Theme.surface2, in: RoundedRectangle(cornerRadius: 12))
        }
    }
}

/// Kept for the address, not for this parcel: it comes back with the next delivery there.
struct PlaceMemoryFields: View {
    @EnvironmentObject var model: AppModel
    let delivery: DeliveryDto
    @Binding var note: String
    @State private var searching = false
    @State private var far: CLLocation?
    @State private var problem: LocalizedStringKey?

    private var point: LatLng? { model.records.place(delivery.placeKey)?.point }

    var body: some View {
        if delivery.placeKey != nil {
            VStack(alignment: .leading, spacing: 10) {
                Text("Para la próxima vez en esta dirección").font(.system(size: 13, weight: .bold)).foregroundStyle(Theme.muted)
                TextField("Código del portal, timbre, por dónde entrar…", text: $note, axis: .vertical)
                    .lineLimit(1...4)
                    .padding(12).background(Theme.surface2, in: RoundedRectangle(cornerRadius: 12))
                    .accessibilityIdentifier("place.note")
                if point != nil {
                    HStack {
                        Label("Punto exacto guardado", systemImage: "mappin.circle.fill").font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.softInk)
                        Spacer()
                        Button("Quitar") { model.records.update(delivery.placeKey) { $0.lat = nil; $0.lng = nil } }.frame(minHeight: 44)
                    }
                } else {
                    Button { locate() } label: {
                        HStack { if searching { ProgressView() } else { Image(systemName: "mappin.and.ellipse") }; Text("Estoy en la puerta: guardar el punto exacto") }
                            .font(.system(size: 15, weight: .semibold)).frame(minHeight: 44)
                    }
                    .disabled(searching)
                    .accessibilityIdentifier("place.point")
                }
                if let problem { Text(problem).font(.system(size: 13)).foregroundStyle(Theme.warnInk) }
                Text("Se guarda solo en este iPhone.").font(.system(size: 13)).foregroundStyle(Theme.muted)
            }
            .confirmationDialog(far.map { String(localized: "Estás a \(Fmt.distance(distance($0))) de la dirección. ¿Guardar este punto?") } ?? "",
                                isPresented: Binding(get: { far != nil }, set: { if !$0 { far = nil } }), titleVisibility: .visible) {
                Button("Guardar este punto") { if let far { save(far) } }
                Button("Cancelar", role: .cancel) {}
            }
        }
    }

    private func distance(_ l: CLLocation) -> Double { delivery.coordinate.map { l.coordinate.meters(to: $0) } ?? 0 }

    private func locate() {
        Task {
            searching = true
            problem = nil
            let here = await model.location.precise()
            searching = false
            guard let here else { problem = "No encontramos tu posición con precisión. Sal a un lugar abierto e inténtalo otra vez."; return }
            if distance(here) > 300 { far = here } else { save(here) }
        }
    }

    private func save(_ l: CLLocation) {
        model.records.update(delivery.placeKey) { $0.lat = l.coordinate.latitude; $0.lng = l.coordinate.longitude }
        UINotificationFeedbackGenerator().notificationOccurred(.success)
    }
}
