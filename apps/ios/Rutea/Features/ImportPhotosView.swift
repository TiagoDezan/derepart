import PhotosUI
import SwiftUI

/// Pick several label photos from the library: each is read on the iPhone, clear addresses are
/// added as stops at once, the rest wait for a quick check. Then the route is optimised.
struct ImportPhotosView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    var onOptimized: () -> Void

    @State private var picked: [PhotosPickerItem] = []
    @State private var items: [ImportItem] = []
    @State private var running = false
    @State private var reviewing: ImportItem?

    private var added: Int { items.filter { if case .added = $0.state { return true } else { return false } }.count }
    private var pendingReview: Int { items.filter { if case .review = $0.state { return true } else { return false } }.count }
    private var hitLimit: Bool { items.contains { if case .limit = $0.state { return true } else { return false } } }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text("Elige las fotos de las etiquetas. Leemos cada dirección y montamos la ruta desde tu punto de salida.")
                        .font(.system(size: 15)).foregroundStyle(Theme.muted)
                    StartPointCard()
                    PhotosPicker(selection: $picked, maxSelectionCount: 60, matching: .images) {
                        Label(items.isEmpty ? "Elegir fotos" : "Añadir más fotos", systemImage: "photo.on.rectangle.angled")
                            .font(.system(size: 17, weight: .bold))
                            .frame(maxWidth: .infinity, minHeight: 54)
                            .foregroundStyle(Theme.onPrimary)
                            .background(Theme.primary, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                    }
                    .disabled(running)
                    .accessibilityIdentifier("import.pick")

                    if !items.isEmpty {
                        HStack {
                            Text(running ? String(localized: "Leyendo \(items.filter(\.done).count) de \(items.count)…") : String(localized: "Paradas añadidas: \(added)"))
                                .font(.system(size: 15, weight: .bold)).foregroundStyle(Theme.ink)
                            Spacer()
                            if running { ProgressView() }
                        }
                        VStack(spacing: 0) {
                            ForEach(items) { item in
                                row(item)
                                if item.id != items.last?.id { Divider().padding(.leading, 70) }
                            }
                        }
                        .background(Theme.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(Theme.line))
                    }
                    if hitLimit {
                        Button { dismiss(); model.paywall = .stops } label: {
                            Label(String(localized: "Plan gratuito: hasta \(PlanLimits.freeStops) paradas. Pásate a Pro para añadir el resto."), systemImage: "sparkles")
                                .font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.warnInk)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(14).background(Theme.warnBg, in: RoundedRectangle(cornerRadius: 14))
                        }
                    }
                }
                .padding(20)
            }
            .background(Theme.background)
            .safeAreaInset(edge: .bottom) {
                if added > 0 && !running {
                    Button {
                        Task {
                            await model.optimize(mode: model.work?.optimizationMode ?? .balanced, isPro: store.isPro)
                            if model.paywall == nil { dismiss(); onOptimized() } else { dismiss() }
                        }
                    } label: {
                        if model.busy { ProgressView().tint(Theme.onPrimary) }
                        else { Text(pendingReview > 0 ? String(localized: "Optimizar ruta (\(pendingReview) por revisar)") : String(localized: "Optimizar ruta")) }
                    }
                    .buttonStyle(PrimaryButtonStyle())
                    .accessibilityIdentifier("import.optimize")
                    .padding(.horizontal, 20).padding(.vertical, 8)
                    .background(Theme.background)
                }
            }
            .navigationTitle("Importar fotos")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } } }
            #if DEBUG
            .task {
                // `-importDir <folder>`: reads the images in a folder as if picked (simulator, screenshots).
                let a = ProcessInfo.processInfo.arguments
                if let i = a.firstIndex(of: "-importDir"), i + 1 < a.count, items.isEmpty,
                   let files = try? FileManager.default.contentsOfDirectory(atPath: a[i + 1]) {
                    let paths = files.filter { $0.hasSuffix(".jpg") || $0.hasSuffix(".png") }.sorted().map { a[i + 1] + "/" + $0 }
                    await process(paths.map { path in { UIImage(contentsOfFile: path) } })
                }
            }
            #endif
            .onChange(of: picked) { _, new in
                guard !new.isEmpty else { return }
                let batch = new
                picked = []
                Task { await process(batch) }
            }
            .sheet(item: $reviewing) { item in
                if case .review(let r, let text) = item.state {
                    ConfirmAddressView(result: r, rawText: text) {
                        reviewing = nil
                        if let i = items.firstIndex(where: { $0.id == item.id }),
                           (model.work?.deliveries.count ?? 0) > stopsAtReview {
                            items[i].state = .added(model.work?.deliveries.last?.formattedAddress ?? "")
                        }
                    }
                    .presentationDetents([.large])
                }
            }
        }
    }

    // Stops in the route before a review: if it grew, the reviewed stop was saved.
    @State private var stopsAtReview = 0

    @ViewBuilder private func row(_ item: ImportItem) -> some View {
        HStack(spacing: 12) {
            Image(uiImage: item.thumb ?? UIImage()).resizable().scaledToFill()
                .frame(width: 46, height: 46).background(Theme.surface2)
                .clipShape(RoundedRectangle(cornerRadius: 10))
            VStack(alignment: .leading, spacing: 2) {
                switch item.state {
                case .waiting: Text("En cola").foregroundStyle(Theme.muted)
                case .reading: Text("Leyendo…").foregroundStyle(Theme.muted)
                case .added(let a): Text(a).foregroundStyle(Theme.ink).lineLimit(2)
                case .duplicate(let a): Text(a).foregroundStyle(Theme.ink).lineLimit(1); Text("Ya estaba en la ruta").font(.system(size: 13)).foregroundStyle(Theme.muted)
                case .review(let r, _):
                    Text(r.geocode?.best?.formattedAddress ?? [r.fields.street, r.fields.number, r.fields.city].compactMap { $0 }.joined(separator: " "))
                        .foregroundStyle(Theme.ink).lineLimit(1)
                    Text("Toca para revisar").font(.system(size: 13, weight: .semibold)).foregroundStyle(Theme.warnInk)
                case .failed: Text("No hemos podido leer esta foto").foregroundStyle(Theme.muted)
                case .limit: Text("Límite del plan gratuito").foregroundStyle(Theme.muted)
                }
            }
            .font(.system(size: 15, weight: .semibold))
            Spacer()
            stateIcon(item.state)
        }
        .padding(12)
        .contentShape(Rectangle())
        .onTapGesture {
            if case .review = item.state, !running {
                stopsAtReview = model.work?.deliveries.count ?? 0
                reviewing = item
            }
        }
    }

    @ViewBuilder private func stateIcon(_ s: ImportItem.State) -> some View {
        switch s {
        case .waiting, .reading: ProgressView().opacity(s.isReading ? 1 : 0.3)
        case .added: Image(systemName: "checkmark.circle.fill").foregroundStyle(Theme.success)
        case .duplicate: Image(systemName: "equal.circle.fill").foregroundStyle(Theme.muted)
        case .review: Image(systemName: "exclamationmark.circle.fill").foregroundStyle(Theme.warnInk)
        case .failed: Image(systemName: "xmark.circle.fill").foregroundStyle(Theme.danger)
        case .limit: Image(systemName: "lock.fill").foregroundStyle(Theme.muted)
        }
    }

    private func process(_ batch: [PhotosPickerItem]) async {
        await process(batch.map { pick in { () async -> UIImage? in
            guard let data = try? await pick.loadTransferable(type: Data.self) else { return nil }
            return UIImage(data: data)
        } })
    }

    private func process(_ batch: [() async -> UIImage?]) async {
        running = true
        defer { running = false }
        let start = items.count
        items += batch.map { _ in ImportItem() }
        for (k, load) in batch.enumerated() {
            let i = start + k
            items[i].state = .reading
            guard let img = await load() else {
                items[i].state = .failed; continue
            }
            items[i].thumb = img.preparingThumbnail(of: CGSize(width: 120, height: 120))
            let (text, conf) = await OCR.read(img)
            guard text.trimmingCharacters(in: .whitespacesAndNewlines).count >= 5 else { items[i].state = .failed; continue }
            let r: RecognitionResult
            do {
                r = try await model.backend.recognize(text: text, confidence: conf, allowAi: store.isPro)
            } catch {
                let (fields, c) = LabelParser.parse(text)
                r = RecognitionResult(fields: fields, confidence: c, usedAi: false, aiSuggested: false, geocode: nil, warnings: [String(localized: "Sin conexión: revisa la dirección.")])
            }
            guard AppModel.isConfident(r), let d = AppModel.delivery(from: r, source: r.usedAi ? "ai" : "ocr") else {
                items[i].state = .review(r, text); continue
            }
            if model.work?.deliveries.contains(where: { $0.formattedAddress == d.formattedAddress && $0.status.isOpen }) == true {
                items[i].state = .duplicate(d.formattedAddress); continue
            }
            if model.isLimited(store.isPro) && (model.work?.deliveries.count ?? 0) >= PlanLimits.freeStops {
                for j in i..<items.count { items[j].state = .limit }
                return
            }
            if await model.addDelivery(d, isPro: store.isPro) {
                items[i].state = .added(d.formattedAddress)
            } else {
                items[i].state = .review(r, text)
            }
        }
        UINotificationFeedbackGenerator().notificationOccurred(.success)
    }
}

struct ImportItem: Identifiable, Equatable {
    enum State: Equatable {
        case waiting, reading, added(String), duplicate(String), review(RecognitionResult, String), failed, limit
        var isReading: Bool { self == .reading }
    }
    let id = UUID()
    var thumb: UIImage?
    var state: State = .waiting
    var done: Bool { state != .waiting && state != .reading }
    static func == (a: ImportItem, b: ImportItem) -> Bool { a.id == b.id && a.state == b.state }
}
