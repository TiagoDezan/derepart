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
    @State private var load = StopLoad()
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
                    if company != nil { StopLoadFields(load: $load) }
                    PackageSizePicker(size: $size)
                    TimeWindowFields(window: $window)
                    StopNotesFields(phone: $phone, notes: $notes)
                    PlaceMemoryFields(delivery: delivery, note: $placeNote)
                    if let p = SavedPlaceDto(delivery), !model.places.contains(where: { $0.address == p.address }) {
                        Button { keeping = p } label: { Label("Guardar en Mis lugares", systemImage: "bookmark") }
                            .buttonStyle(SecondaryButtonStyle())
                            .accessibilityIdentifier("stop.keep")
                    }
                    if delivery.status == .delivered || model.records.proofs[delivery.id] != nil || shared != nil { proofButton }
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
                            defer { saving = false }
                            let door = model.door(delivery)
                            if placeNote.nilIfEmpty != door.note, !(await model.saveDoor(delivery, note: placeNote.nilIfEmpty, point: door.point)) { return }
                            if await model.updateDetails(delivery, phone: phone.nilIfEmpty, notes: notes.nilIfEmpty, size: size, window: window, load: company == nil ? nil : load) { dismiss() }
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
                load = delivery.load
                placeNote = model.door(delivery).note ?? ""
            }
            .sheet(item: $keeping) { SavedPlaceEditor(place: $0) }
            .sheet(item: $paywall) { PaywallView(reason: $0) }
            .sheet(isPresented: $proof) {
                if let p = model.records.proofs[delivery.id] { ProofView(proof: p) } else if let shared { ProofView(proof: shared, routeId: delivery.routeId) } else { ProofCaptureView(delivery: delivery, company: company) }
            }
        }
        .presentationDetents([.large])
    }

    private var company: NamedRef? { model.company(of: delivery) }
    private var shared: DeliveryProof? { DeliveryProof(model.fresh(delivery)) }

    private var proofButton: some View {
        Button { if model.proves(company) || model.records.proofs[delivery.id] != nil { proof = true } else { paywall = .proof } } label: {
            Label(model.records.proofs[delivery.id] == nil && shared == nil ? "Añadir comprobante" : "Ver comprobante", systemImage: "checkmark.seal")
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

    private var door: (note: String?, point: LatLng?, by: String?) { model.door(delivery) }
    private var ofCompany: Bool { model.company(of: delivery) != nil }

    var body: some View {
        if delivery.placeKey != nil {
            VStack(alignment: .leading, spacing: 10) {
                Text("Para la próxima vez en esta dirección").font(.system(size: 13, weight: .bold)).foregroundStyle(Theme.muted)
                TextField("Código del portal, timbre, por dónde entrar…", text: $note, axis: .vertical)
                    .lineLimit(1...4)
                    .padding(12).background(Theme.surface2, in: RoundedRectangle(cornerRadius: 12))
                    .accessibilityIdentifier("place.note")
                if door.point != nil {
                    HStack {
                        Label("Punto exacto guardado", systemImage: "mappin.circle.fill").font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.softInk)
                        Spacer()
                        Button("Quitar") { Task { _ = await model.saveDoor(delivery, note: door.note, point: nil) } }.frame(minHeight: 44)
                    }
                } else if model.companyDraft == nil {  // who plans the route isn't at the door
                    Button { locate() } label: {
                        HStack { if searching { ProgressView() } else { Image(systemName: "mappin.and.ellipse") }; Text("Estoy en la puerta: guardar el punto exacto") }
                            .font(.system(size: 15, weight: .semibold)).frame(minHeight: 44)
                    }
                    .disabled(searching)
                    .accessibilityIdentifier("place.point")
                }
                if let problem { Text(problem).font(.system(size: 13)).foregroundStyle(Theme.warnInk) }
                Text(ofCompany ? door.by.map { String(localized: "Lo ve todo el equipo. Guardado por \($0).") } ?? String(localized: "Lo ve todo el equipo cuando va a esta dirección.") : String(localized: "Se guarda solo en este iPhone.")).font(.system(size: 13)).foregroundStyle(Theme.muted)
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
        let known = door.note, typed = note.nilIfEmpty
        Task {
            if await model.saveDoor(delivery, note: ofCompany ? typed : known, point: LatLng(lat: l.coordinate.latitude, lng: l.coordinate.longitude)) { UINotificationFeedbackGenerator().notificationOccurred(.success) }
        }
    }
}
