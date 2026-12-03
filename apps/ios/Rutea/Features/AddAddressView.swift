import SwiftUI

/// Type or paste an address, find it and confirm it (same confirmation as the scanner).
struct AddAddressView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var text = ""
    @State private var result: RecognitionResult?
    @State private var searching = false
    @FocusState private var focused: Bool

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 14) {
                Text("Escribe la dirección tal y como viene en la etiqueta. Puedes pegar varias líneas.")
                    .font(.system(size: 15)).foregroundStyle(Theme.muted)
                TextEditor(text: $text)
                    .focused($focused)
                    .font(.system(size: 17))
                    .scrollContentBackground(.hidden)
                    .padding(10)
                    .frame(minHeight: 140)
                    .background(Theme.surface, in: RoundedRectangle(cornerRadius: 16))
                    .overlay(RoundedRectangle(cornerRadius: 16).stroke(Theme.line))
                Button {
                    Task { await find() }
                } label: {
                    if searching { ProgressView().tint(Theme.onPrimary) } else { Text("Buscar dirección") }
                }
                .buttonStyle(PrimaryButtonStyle())
                .disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).count < 5 || searching)
                Spacer()
            }
            .padding(20)
            .background(Theme.background)
            .navigationTitle("Añadir dirección")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } } }
            .onAppear { focused = true }
            .sheet(item: $result) { r in
                ConfirmAddressView(result: r, rawText: text) {
                    result = nil
                    dismiss()
                }
                .presentationDetents([.large])
            }
        }
    }

    private func find() async {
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
