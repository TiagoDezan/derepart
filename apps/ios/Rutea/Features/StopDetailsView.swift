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
    @State private var saving = false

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
                    StopNotesFields(phone: $phone, notes: $notes)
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
                            if await model.updateDetails(delivery, phone: phone.nilIfEmpty, notes: notes.nilIfEmpty, size: size) { dismiss() }
                            saving = false
                        }
                    }
                    .disabled(saving)
                }
            }
            .onAppear {
                phone = delivery.phone ?? ""
                notes = delivery.notes ?? ""
                size = delivery.packageSize
            }
        }
        .presentationDetents([.medium, .large])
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
