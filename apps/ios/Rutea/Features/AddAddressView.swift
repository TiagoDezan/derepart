import SwiftUI

/// Type or paste an address, or the name of a shop or place, and confirm it (same confirmation as the scanner).
struct AddAddressView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var text = ""
    @State private var result: RecognitionResult?
    @State private var searching = false
    @StateObject private var places = PlaceSearch()
    @FocusState private var focused: Bool

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 14) {
                Text("Escribe la dirección o el nombre de una tienda, restaurante o lugar. También puedes pegar la etiqueta entera.")
                    .font(.system(size: 15)).foregroundStyle(Theme.muted)
                    .fixedSize(horizontal: false, vertical: true)
                SavedPlaceChips { result = $0.recognition }
                TextEditor(text: $text)
                    .focused($focused)
                    .font(.system(size: 17))
                    .scrollContentBackground(.hidden)
                    .padding(10)
                    .frame(height: 110)
                    .accessibilityIdentifier("add.text")
                    .background(Theme.surface, in: RoundedRectangle(cornerRadius: 16))
                    .overlay(RoundedRectangle(cornerRadius: 16).stroke(Theme.line))
                if !places.suggestions.isEmpty {
                    ScrollView { PlaceSuggestionList(places: places) { open($0) } }
                        .frame(maxHeight: 330).fixedSize(horizontal: false, vertical: true)
                }
                Button {
                    Task { await find() }
                } label: {
                    if searching { ProgressView().tint(Theme.onPrimary) } else { Text("Buscar dirección") }
                }
                .buttonStyle(PrimaryButtonStyle())
                .accessibilityIdentifier("add.find")
                .disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).count < 5 || searching)
                Spacer()
            }
            .padding(20)
            .background(Theme.background)
            .navigationTitle("Añadir dirección")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } } }
            .onAppear { focused = true }
            .onChange(of: text) { _, t in
                places.focus(on: model.searchCenter)
                places.update(t)
            }
            .sheet(item: $result) { r in
                ConfirmAddressView(result: r, rawText: text) {
                    result = nil
                    dismiss()
                }
                .presentationDetents([.large])
            }
        }
    }

    /// A suggestion already has its place on the map: straight to the confirmation.
    private func open(_ p: FoundPlace) {
        places.clear()
        let c = p.candidate
        let fields = ParsedLabel(recipientName: p.isBusiness ? p.name : nil, street: c.street, number: c.number, postalCode: c.postalCode,
                                 city: c.city, province: c.province, country: c.country)
        result = RecognitionResult(fields: fields, confidence: 1, usedAi: false, aiSuggested: false,
                                   geocode: GeocodeResponse(status: "ok", best: c, candidates: [c], messages: []), warnings: [])
    }

    private func find() async {
        places.clear()
        searching = true
        defer { searching = false }
        do {
            result = try await model.backend.recognize(text: text, confidence: 100, allowAi: false)
        } catch {
            let (fields, conf) = LabelParser.parse(text)
            result = RecognitionResult(fields: fields, confidence: conf, usedAi: false, aiSuggested: false, geocode: nil, warnings: [])
        }
    }
}
