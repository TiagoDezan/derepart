import CoreLocation
import SwiftUI

/// Warehouses, offices and frequent addresses: a tap away when choosing the start or adding a stop.
struct SavedPlacesView: View {
    @EnvironmentObject var model: AppModel
    @State private var editing: SavedPlaceDto?

    var body: some View {
        List {
            ForEach(model.places) { p in
                Button { editing = p } label: { SavedPlaceRow(place: p) }
                    .accessibilityIdentifier("places.item")
            }
            .onDelete { rows in
                let gone = rows.map { model.places[$0] }
                Task { for p in gone { await model.deletePlace(p) } }
            }
            Button { editing = SavedPlaceDto(kind: .warehouse, label: "", address: "", lat: 0, lng: 0) } label: {
                Label("Añadir lugar", systemImage: "plus").fontWeight(.semibold)
            }
            .foregroundStyle(Theme.primary)
            .accessibilityIdentifier("places.add")
        }
        .overlay {
            if model.places.isEmpty {
                Text("Guarda tu almacén, tu oficina y las direcciones a las que vas a menudo.")
                    .font(.system(size: 15)).foregroundStyle(Theme.muted).multilineTextAlignment(.center).padding(40)
                    .allowsHitTesting(false)
            }
        }
        .aboveMenu()
        .scrollContentBackground(.hidden)
        .background(Theme.background)
        .navigationTitle("Mis lugares")
        .navigationBarTitleDisplayMode(.inline)
        .sheet(item: $editing) { SavedPlaceEditor(place: $0) }
    }
}

struct SavedPlaceRow: View {
    let place: SavedPlaceDto

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: place.kind.icon).font(.system(size: 15, weight: .bold)).foregroundStyle(Theme.softInk)
                .frame(width: 36, height: 36).background(Theme.soft, in: RoundedRectangle(cornerRadius: 10))
            VStack(alignment: .leading, spacing: 2) {
                Text(place.label).font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.ink)
                Text(place.address).font(.system(size: 13)).foregroundStyle(Theme.muted)
            }
            .lineLimit(1)
            Spacer(minLength: 0)
        }
        .contentShape(Rectangle())
    }
}

/// The saved places in a row of buttons, above a search field.
struct SavedPlaceChips: View {
    @EnvironmentObject var model: AppModel
    var onPick: (SavedPlaceDto) -> Void

    var body: some View {
        if !model.places.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(model.places) { p in
                        Button { onPick(p) } label: {
                            Label(p.label, systemImage: p.kind.icon).font(.system(size: 14, weight: .semibold)).lineLimit(1)
                                .foregroundStyle(Theme.softInk)
                                .padding(.horizontal, 14).frame(minHeight: 44)
                                .background(Theme.soft, in: Capsule())
                        }
                        .accessibilityIdentifier("places.chip")
                    }
                }
            }
        }
    }
}

struct SavedPlaceEditor: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State var place: SavedPlaceDto
    @State private var query = ""
    @State private var results: [GeocodeCandidate] = []
    @State private var searching = false
    @State private var notFound = false
    @State private var saving = false
    @State private var pickingPoint = false
    @StateObject private var search = PlaceSearch()

    private var hasAddress: Bool { !place.address.isEmpty }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker("Tipo", selection: $place.kind) {
                        ForEach(PlaceKind.allCases) { Label($0.label, systemImage: $0.icon).tag($0) }
                    }
                    TextField("Nombre", text: $place.label).accessibilityIdentifier("place.label")
                }
                Section("Dirección") {
                    if hasAddress {
                        Text(place.address)
                        Button { pickingPoint = true } label: { Label("Ajustar el punto en el mapa", systemImage: "hand.draw") }
                        Button("Cambiar dirección") { query = place.address; place.address = "" }
                    } else {
                        HStack {
                            TextField("Dirección, tienda o lugar", text: $query)
                                .submitLabel(.search)
                                .onSubmit { Task { await find() } }
                                .accessibilityIdentifier("place.query")
                            if searching { ProgressView() }
                        }
                        .onChange(of: query) { _, q in
                            search.focus(on: model.searchCenter)
                            search.update(q)
                            results = []; notFound = false
                        }
                        ForEach(search.suggestions) { s in
                            Button {
                                Task {
                                    searching = true
                                    let found = await search.resolve(s)
                                    searching = false
                                    if let found { use(SavedPlaceDto(found)) }
                                }
                            } label: { PlaceRow(title: s.title, subtitle: s.subtitle) }
                                .accessibilityIdentifier("place.suggestion")
                        }
                        ForEach(results, id: \.self) { c in
                            Button { use(SavedPlaceDto(FoundPlace(c))) } label: { PlaceRow(title: c.formattedAddress, subtitle: "") }
                        }
                        if notFound { Text("No hemos encontrado esa dirección.").font(.system(size: 14)).foregroundStyle(Theme.muted) }
                    }
                }
                if !place.id.isEmpty {
                    Section { Button("Eliminar lugar", role: .destructive) { Task { await model.deletePlace(place); dismiss() } } }
                }
            }
            .navigationTitle(place.id.isEmpty ? "Añadir lugar" : "Editar lugar")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Guardar") {
                        Task {
                            saving = true
                            place.label = String(place.label.trimmingCharacters(in: .whitespaces).prefix(60))
                            if await model.savePlace(place) { dismiss() }
                            saving = false
                        }
                    }
                    .disabled(saving || !hasAddress || place.label.nilIfEmpty == nil)
                    .accessibilityIdentifier("place.save")
                }
            }
            .sheet(isPresented: $pickingPoint) {
                PointPickerView(start: .init(latitude: place.lat, longitude: place.lng)) { place.lat = $0.latitude; place.lng = $0.longitude }
            }
        }
    }

    /// Takes the address and keeps the id, the kind and a name already written.
    private func use(_ p: SavedPlaceDto) {
        var new = p
        new.id = place.id
        new.kind = place.kind
        if let label = place.label.nilIfEmpty { new.label = label } else if new.label.isEmpty, place.kind != .other { new.label = place.kind.label }
        place = new
        search.clear()
        results = []
    }

    private func find() async {
        guard let q = query.nilIfEmpty, q.count >= 3 else { return }
        search.clear()
        searching = true
        defer { searching = false }
        results = (try? await model.backend.geocode(query: q))?.candidates ?? []
        notFound = results.isEmpty
    }
}
