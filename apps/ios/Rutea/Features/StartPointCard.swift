import SwiftUI

/// Where the route starts: the driver's location by default, or an address they choose.
struct StartPointCard: View {
    @EnvironmentObject var model: AppModel
    @State private var picking = false

    private var label: String {
        guard let r = model.route, r.status != .completed, let l = r.start.label, !l.isEmpty else { return String(localized: "Mi ubicación") }
        return l
    }

    var body: some View {
        Button { picking = true } label: {
            HStack(spacing: 12) {
                Image(systemName: "location.fill").font(.system(size: 16, weight: .bold)).foregroundStyle(Theme.softInk)
                    .frame(width: 40, height: 40).background(Theme.soft, in: RoundedRectangle(cornerRadius: 12))
                VStack(alignment: .leading, spacing: 2) {
                    Text("Salida").font(.system(size: 12, weight: .bold)).foregroundStyle(Theme.muted)
                    Text(label).font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.ink).lineLimit(1)
                }
                Spacer()
                Text("Cambiar").font(.system(size: 14, weight: .bold)).foregroundStyle(Theme.primary)
            }
            .padding(12)
            .background(Theme.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(Theme.line))
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("start.change")
        .sheet(isPresented: $picking) { StartPickerView().environmentObject(model) }
    }
}

/// Pick the start: current location or a searched address.
struct StartPickerView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var results: [GeocodeCandidate] = []
    @State private var searching = false
    @State private var notFound = false
    @FocusState private var focused: Bool

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Button {
                        Task { await model.setStart(nil); dismiss() }
                    } label: {
                        Label("Usar mi ubicación actual", systemImage: "location.fill").foregroundStyle(Theme.primary)
                    }
                }
                Section {
                    HStack {
                        TextField("Calle, número y ciudad", text: $query)
                            .focused($focused)
                            .submitLabel(.search)
                            .onSubmit { Task { await search() } }
                        if searching { ProgressView() }
                    }
                    ForEach(results, id: \.self) { c in
                        Button {
                            Task { await model.setStart(c); dismiss() }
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

    private func search() async {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard q.count >= 3 else { return }
        searching = true
        defer { searching = false }
        let res = try? await model.backend.geocode(query: q)
        results = res?.candidates ?? []
        notFound = results.isEmpty
    }
}
