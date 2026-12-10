import PhotosUI
import SwiftUI
import Vision
import VisionKit

/// Label scanner. The camera stays open: point, tap the shutter, confirm, next.
/// Text is read on the iPhone with Vision; only the text goes to the server.
struct ScanView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    @State private var recognized: [String] = []
    @State private var captureTrigger = 0
    @State private var reading = false
    @State private var result: RecognitionResult?
    @State private var rawText = ""
    @State private var photo: PhotosPickerItem?
    @State private var torch = false
    @State private var readOK = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// `-shotScan <path>` (DEBUG only): show a still label photo instead of the camera, for store screenshots.
    static let shotImage: UIImage? = {
        #if DEBUG
        let a = ProcessInfo.processInfo.arguments
        if let i = a.firstIndex(of: "-shotScan"), i + 1 < a.count { return UIImage(contentsOfFile: a[i + 1]) }
        #endif
        return nil
    }()

    static let sampleLabel = "DESTINATARIO\nLucía Romero\nC/ Real 40, 2ºB\n29130 Alhaurín de la Torre (Málaga)\nTel 612 345 678"

    private var scannerAvailable: Bool { DataScannerViewController.isSupported && DataScannerViewController.isAvailable }
    private var added: Int { model.route?.deliveries.count ?? 0 }

    var body: some View {
        ZStack {
            Color(hex: 0x0A0F12).ignoresSafeArea()
            if let shot = Self.shotImage {
                // DEBUG (App Store screenshots): a label photo stands in for the camera.
                Color.clear.overlay { Image(uiImage: shot).resizable().scaledToFill() }.clipped().ignoresSafeArea()
            } else if scannerAvailable {
                LiveTextScanner(lines: $recognized, torch: torch)
                    .ignoresSafeArea()
            } else {
                VStack(spacing: 14) {
                    Image(systemName: "camera.viewfinder").font(.system(size: 54)).foregroundStyle(Theme.mint)
                    Text(String(localized: "La cámara no está disponible aquí.\nElige una foto de la etiqueta."))
                        .multilineTextAlignment(.center).font(.system(size: 16)).foregroundStyle(.white.opacity(0.8))
                    #if DEBUG
                    Button("Usar etiqueta de ejemplo") {
                        Task { await read(Self.sampleLabel, confidence: 90) }
                    }
                    .foregroundStyle(Theme.mint)
                    #endif
                }
                .padding(32)
            }

            RoundedRectangle(cornerRadius: 24, style: .continuous)
                .stroke(Theme.mint, lineWidth: 3)
                .frame(width: 310, height: 220)
                .allowsHitTesting(false)
                .opacity(scannerAvailable || reading || readOK || Self.shotImage != nil ? 1 : 0)

            // Reading: a scan beam sweeps the frame, then a check confirms before the address sheet.
            ReadingSweep(active: reading, reduceMotion: reduceMotion)
                .opacity(reading ? 1 : 0)
                .allowsHitTesting(false)
            if readOK {
                Image(systemName: "checkmark.circle.fill")
                    .font(.system(size: 64, weight: .bold))
                    .foregroundStyle(Theme.mint)
                    .background(Circle().fill(.black.opacity(0.35)).padding(4))
                    .transition(.scale(scale: 0.4).combined(with: .opacity))
                    .allowsHitTesting(false)
            }
            if reading {
                Label(store.isPro ? "Leyendo con IA…" : "Leyendo etiqueta…", systemImage: store.isPro ? "sparkles" : "text.viewfinder")
                    .font(.system(size: 14, weight: .semibold)).foregroundStyle(.white)
                    .symbolEffect(.pulse, isActive: !reduceMotion)
                    .padding(.horizontal, 14).padding(.vertical, 9)
                    .background(.black.opacity(0.6), in: Capsule())
                    .offset(y: 145)
                    .transition(.opacity)
                    .allowsHitTesting(false)
            }

            VStack {
                HStack {
                    circleButton("xmark", String(localized: "Cerrar")) { dismiss() }
                    Spacer()
                    Text(added == 0 ? String(localized: "Apunta a la etiqueta") : String(localized: "\(added) paradas en la ruta"))
                        .font(.system(size: 14, weight: .semibold)).foregroundStyle(.white)
                        .padding(.horizontal, 14).padding(.vertical, 10)
                        .background(.black.opacity(0.55), in: Capsule())
                    Spacer()
                    if scannerAvailable {
                        circleButton(torch ? "bolt.fill" : "bolt.slash", String(localized: "Linterna")) { torch.toggle() }
                    } else {
                        Color.clear.frame(width: 44, height: 44)
                    }
                }
                .padding(.horizontal, 20)
                Spacer()
                HStack(alignment: .center) {
                    PhotosPicker(selection: $photo, matching: .images) {
                        Image(systemName: "photo.on.rectangle").font(.system(size: 20, weight: .semibold)).foregroundStyle(.white)
                            .frame(width: 52, height: 52).background(.black.opacity(0.5), in: Circle())
                    }
                    .accessibilityLabel("Elegir foto")
                    Spacer()
                    Button {
                        let text = Self.shotImage != nil ? Self.sampleLabel : recognized.joined(separator: "\n")
                        Task { await read(text, confidence: 85) }
                    } label: {
                        ZStack {
                            Circle().fill(.white).frame(width: 78, height: 78)
                            Circle().stroke(Theme.mint, lineWidth: 4).frame(width: 90, height: 90)
                            if reading { ShutterSpinner(reduceMotion: reduceMotion) }
                        }
                    }
                    .disabled(Self.shotImage == nil && (!scannerAvailable || recognized.isEmpty) || reading)
                    .accessibilityLabel("Leer etiqueta")
                    .accessibilityIdentifier("scan.shutter")
                    Spacer()
                    Button { dismiss() } label: {
                        Text("Listo").font(.system(size: 16, weight: .bold)).foregroundStyle(Theme.onMint).lineLimit(1).minimumScaleFactor(0.7).padding(.horizontal, 8)
                            .frame(width: 72, height: 52).background(Theme.mint, in: Capsule())
                    }
                }
                .padding(.horizontal, 28)
                .padding(.bottom, 24)
            }
        }
        .animation(.snappy, value: reading)
        .animation(.spring(response: 0.3, dampingFraction: 0.6), value: readOK)
        .onChange(of: model.paywall) { _, reason in
            // The paywall is presented by the root view: close the camera first.
            if reason != nil { dismiss() }
        }
        .onChange(of: photo) { _, item in
            guard let item else { return }
            Task {
                if let data = try? await item.loadTransferable(type: Data.self), let img = UIImage(data: data) {
                    let (text, conf) = await OCR.read(img)
                    await read(text, confidence: conf)
                }
                photo = nil
            }
        }
        .sheet(item: $result) { r in
            ConfirmAddressView(result: r, rawText: rawText) { result = nil }
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        }
    }

    private func circleButton(_ icon: String, _ label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon).font(.system(size: 18, weight: .bold)).foregroundStyle(.white)
                .frame(width: 44, height: 44).background(.black.opacity(0.5), in: Circle())
        }
        .accessibilityLabel(label)
    }

    private func read(_ text: String, confidence: Double) async {
        guard text.trimmingCharacters(in: .whitespacesAndNewlines).count >= 5 else {
            model.error = APIError(code: "OCR_FAILED").errorDescription
            return
        }
        reading = true
        rawText = text
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        // Keep the beam up for at least one sweep, so a fast answer doesn't just flicker.
        async let minimum: Void? = try? Task.sleep(for: .milliseconds(reduceMotion ? 0 : 900))
        let r: RecognitionResult
        do {
            r = try await model.backend.recognize(text: text, confidence: confidence, allowAi: store.isPro)
        } catch {
            // Offline: parse on the device and let the driver confirm.
            let (fields, conf) = LabelParser.parse(text)
            r = RecognitionResult(fields: fields, confidence: conf, usedAi: false, aiSuggested: false, geocode: nil, warnings: [String(localized: "Sin conexión: revisa la dirección.")])
        }
        _ = await minimum
        reading = false
        readOK = true
        UINotificationFeedbackGenerator().notificationOccurred(.success)
        try? await Task.sleep(for: .milliseconds(reduceMotion ? 150 : 450))
        readOK = false
        result = r
    }
}

extension RecognitionResult: Identifiable { var id: String { "\(fields.street ?? "")|\(fields.number ?? "")|\(confidence)" } }

/// Live text from the camera via VisionKit.
struct LiveTextScanner: UIViewControllerRepresentable {
    @Binding var lines: [String]
    var torch: Bool

    func makeUIViewController(context: Context) -> DataScannerViewController {
        let vc = DataScannerViewController(recognizedDataTypes: [.text(languages: ["es-ES"])], qualityLevel: .accurate,
                                           recognizesMultipleItems: true, isHighFrameRateTrackingEnabled: false,
                                           isPinchToZoomEnabled: true, isGuidanceEnabled: false, isHighlightingEnabled: true)
        vc.delegate = context.coordinator
        try? vc.startScanning()
        return vc
    }

    func updateUIViewController(_ vc: DataScannerViewController, context: Context) {
        guard let device = AVCaptureDevice.default(for: .video), device.hasTorch else { return }
        try? device.lockForConfiguration()
        device.torchMode = torch ? .on : .off
        device.unlockForConfiguration()
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    final class Coordinator: NSObject, DataScannerViewControllerDelegate {
        let parent: LiveTextScanner
        init(_ parent: LiveTextScanner) { self.parent = parent }

        func dataScanner(_ dataScanner: DataScannerViewController, didUpdate updatedItems: [RecognizedItem], allItems: [RecognizedItem]) { update(allItems) }
        func dataScanner(_ dataScanner: DataScannerViewController, didAdd addedItems: [RecognizedItem], allItems: [RecognizedItem]) { update(allItems) }
        func dataScanner(_ dataScanner: DataScannerViewController, didRemove removedItems: [RecognizedItem], allItems: [RecognizedItem]) { update(allItems) }

        private func update(_ items: [RecognizedItem]) {
            // Top to bottom, so the label reads in order.
            let sorted = items.sorted { a, b in
                guard case .text(let ta) = a, case .text(let tb) = b else { return false }
                return ta.bounds.topLeft.y < tb.bounds.topLeft.y
            }
            parent.lines = sorted.compactMap { if case .text(let t) = $0 { return t.transcript } else { return nil } }
        }
    }
}

/// Still-image OCR (photos, simulator).
enum OCR {
    static func read(_ image: UIImage) async -> (String, Double) {
        guard let cg = image.cgImage else { return ("", 0) }
        return await withCheckedContinuation { cont in
            let request = VNRecognizeTextRequest { req, _ in
                let obs = (req.results as? [VNRecognizedTextObservation]) ?? []
                let top = obs.compactMap { $0.topCandidates(1).first }
                let text = top.map(\.string).joined(separator: "\n")
                let conf = top.isEmpty ? 0 : top.map { Double($0.confidence) }.reduce(0, +) / Double(top.count) * 100
                cont.resume(returning: (text, conf))
            }
            request.recognitionLevel = .accurate
            request.recognitionLanguages = ["es-ES"]
            request.usesLanguageCorrection = true
            DispatchQueue.global(qos: .userInitiated).async {
                try? VNImageRequestHandler(cgImage: cg).perform([request])
            }
        }
    }
}

/// Scan beam that sweeps up and down the label frame while it is being read.
private struct ReadingSweep: View {
    var active: Bool
    var reduceMotion: Bool
    private let size = CGSize(width: 310, height: 220)

    var body: some View {
        TimelineView(.animation(paused: !active || reduceMotion)) { ctx in
            let t = ctx.date.timeIntervalSinceReferenceDate
            let phase = reduceMotion ? 0.5 : (sin(t * 2 * .pi / 1.4) + 1) / 2
            let y = (phase - 0.5) * (size.height - 24)
            ZStack {
                Theme.mint.opacity(0.10)
                LinearGradient(colors: [Theme.mint.opacity(0), Theme.mint.opacity(0.35), Theme.mint.opacity(0)], startPoint: .top, endPoint: .bottom)
                    .frame(height: 80)
                    .offset(y: y)
                Capsule().fill(Theme.mint).frame(height: 3).padding(.horizontal, 14)
                    .shadow(color: Theme.mint, radius: 8)
                    .offset(y: y)
            }
            .frame(width: size.width, height: size.height)
            .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
        }
    }
}

/// Spinning mint arc on the shutter while reading.
private struct ShutterSpinner: View {
    var reduceMotion: Bool

    var body: some View {
        TimelineView(.animation(paused: reduceMotion)) { ctx in
            let angle = ctx.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 0.9) / 0.9 * 360
            ZStack {
                Image(systemName: "text.viewfinder").font(.system(size: 26, weight: .semibold)).foregroundStyle(Theme.primary)
                Circle().trim(from: 0, to: 0.28)
                    .stroke(Theme.primary, style: StrokeStyle(lineWidth: 4, lineCap: .round))
                    .frame(width: 66, height: 66)
                    .rotationEffect(.degrees(reduceMotion ? 0 : angle))
            }
        }
    }
}
