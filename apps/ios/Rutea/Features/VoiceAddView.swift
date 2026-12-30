import AVFoundation
import Speech
import SwiftUI

/// Say the addresses one by one: each pause ends an address, it is found on the map and added
/// as a stop. Doubtful ones wait for a quick check. Then the route is optimised.
struct VoiceAddView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    var onOptimized: () -> Void

    @StateObject private var speech = SpeechListener()
    @State private var entries: [VoiceEntry] = []
    @State private var reviewing: VoiceEntry?
    @State private var stopsAtReview = 0
    @State private var working = false

    private var added: Int { entries.filter { $0.state == .added }.count }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text("Di una dirección y haz una pausa. Por ejemplo: «Calle Larios 5, Málaga». Seguimos escuchando para la siguiente.")
                        .font(.system(size: 15)).foregroundStyle(Theme.muted)
                    StartPointCard()

                    VStack(spacing: 14) {
                        Button { toggle() } label: {
                            Image(systemName: speech.listening ? "stop.fill" : "mic.fill")
                                .font(.system(size: 34, weight: .bold))
                                .foregroundStyle(speech.listening ? Color.white : Theme.onMint)
                                .frame(width: 96, height: 96)
                                .background(speech.listening ? Theme.danger : Theme.mint, in: Circle())
                                .overlay(Circle().stroke(Theme.mint.opacity(0.35), lineWidth: speech.listening ? 10 : 0).scaleEffect(1 + CGFloat(speech.level) * 0.35))
                                .animation(.easeOut(duration: 0.12), value: speech.level)
                        }
                        .accessibilityLabel(speech.listening ? "Dejar de escuchar" : "Empezar a escuchar")
                        .accessibilityIdentifier("voice.mic")
                        Text(speech.transcript.isEmpty ? (speech.listening ? String(localized: "Escuchando…") : String(localized: "Toca para hablar")) : speech.transcript)
                            .font(.system(size: 18, weight: .semibold)).foregroundStyle(speech.transcript.isEmpty ? Theme.muted : Theme.ink)
                            .multilineTextAlignment(.center).frame(maxWidth: .infinity).frame(minHeight: 50)
                        if working { ProgressView() }
                    }
                    .padding(.vertical, 18)
                    .frame(maxWidth: .infinity)
                    .background(Theme.surface, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).stroke(Theme.line))

                    if let msg = speech.problem {
                        Label(msg, systemImage: "exclamationmark.triangle").font(.system(size: 14)).foregroundStyle(Theme.warnInk)
                    }

                    if !entries.isEmpty {
                        VStack(spacing: 0) {
                            ForEach(entries.reversed()) { e in
                                row(e)
                                if e.id != entries.first?.id { Divider().padding(.leading, 48) }
                            }
                        }
                        .background(Theme.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(Theme.line))
                    }
                }
                .padding(20)
            }
            .background(Theme.background)
            .safeAreaInset(edge: .bottom) {
                if added > 0 {
                    Button {
                        speech.stop()
                        Task {
                            await model.optimize(mode: model.work?.optimizationMode ?? .balanced, isPro: store.isPro)
                            dismiss()
                            if model.paywall == nil { onOptimized() }
                        }
                    } label: {
                        if model.busy { ProgressView().tint(Theme.onPrimary) } else { Text(String(localized: "Optimizar ruta · \(added)")) }
                    }
                    .buttonStyle(PrimaryButtonStyle())
                    .padding(.horizontal, 20).padding(.vertical, 8)
                    .background(Theme.background)
                }
            }
            .navigationTitle("Añadir por voz")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { speech.stop(); dismiss() } } }
            .onAppear {
                speech.onPhrase = { text in Task { await handle(text) } }
                #if DEBUG
                // `-voiceSamples "addr1|addr2"`: feeds phrases as if spoken (simulator, screenshots).
                let a = ProcessInfo.processInfo.arguments
                if let i = a.firstIndex(of: "-voiceSamples"), i + 1 < a.count {
                    Task { for p in a[i + 1].split(separator: "|") { await handle(String(p)) } }
                }
                #endif
            }
            .onDisappear { speech.stop() }
            .sheet(item: $reviewing, onDismiss: { if speech.wasListening { speech.start() } }) { e in
                if let r = e.result {
                    ConfirmAddressView(result: r, rawText: e.text) {
                        reviewing = nil
                        if (model.work?.deliveries.count ?? 0) > stopsAtReview, let i = entries.firstIndex(where: { $0.id == e.id }) {
                            entries[i].state = .added
                            entries[i].note = nil
                            entries[i].address = model.work?.deliveries.last?.formattedAddress
                        }
                    }
                    .presentationDetents([.large])
                }
            }
        }
    }

    private func row(_ e: VoiceEntry) -> some View {
        HStack(spacing: 12) {
            Image(systemName: e.icon).font(.system(size: 20)).foregroundStyle(e.color).frame(width: 24)
            VStack(alignment: .leading, spacing: 2) {
                Text(e.address ?? e.text).font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.ink).lineLimit(2)
                if let note = e.note { Text(note).font(.system(size: 13, weight: .semibold)).foregroundStyle(e.state == .review ? Theme.warnInk : Theme.muted) }
            }
            Spacer()
            if e.state == .added, let d = model.work?.deliveries.last(where: { $0.formattedAddress == e.address }) {
                Button { Task { await model.removeDelivery(d); if let i = entries.firstIndex(where: { $0.id == e.id }) { entries.remove(at: i) } } } label: {
                    Image(systemName: "arrow.uturn.backward").foregroundStyle(Theme.muted)
                }
                .accessibilityLabel("Deshacer")
            }
        }
        .padding(12)
        .contentShape(Rectangle())
        .onTapGesture {
            guard e.state == .review else { return }
            stopsAtReview = model.work?.deliveries.count ?? 0
            speech.pause()
            reviewing = e
        }
    }

    private func toggle() {
        if speech.listening { speech.stop() } else { speech.start() }
    }

    private func handle(_ text: String) async {
        let id = UUID()
        entries.append(VoiceEntry(id: id, text: text, state: .working))
        working = true
        defer { working = false }
        // "Calle Victoria 10, Málaga": what follows the last comma is the town, used to check the match.
        let tail = text.split(separator: ",").last.map { $0.trimmingCharacters(in: .whitespaces) } ?? ""
        let spokenCity = text.contains(",") && !tail.contains(where: \.isNumber) && tail.count > 2 ? tail : nil
        func withCity(_ r: RecognitionResult) -> RecognitionResult {
            var r = r
            if r.fields.city == nil { r.fields.city = spokenCity }
            if let c = spokenCity, r.fields.complement?.localizedCaseInsensitiveContains(c) == true { r.fields.complement = nil }
            return r
        }
        var r = (try? await model.backend.recognize(text: text, confidence: 90, allowAi: false)).map(withCity)
        if r.map(AppModel.isConfident) != true, let g = try? await model.backend.geocode(query: text), g.best != nil {
            // Spoken addresses are one line: the plain geocoder often does better than the label parser.
            let (fields, _) = LabelParser.parse(text)
            r = withCity(RecognitionResult(fields: fields, confidence: 90, usedAi: false, aiSuggested: false, geocode: g, warnings: []))
        }
        guard let i = entries.firstIndex(where: { $0.id == id }) else { return }
        guard let r, r.geocode?.best != nil else {
            entries[i].state = .failed; entries[i].note = String(localized: "No hemos encontrado esta dirección"); return
        }
        entries[i].result = r
        guard AppModel.isConfident(r), let d = AppModel.delivery(from: r, source: "manual") else {
            entries[i].state = .review; entries[i].address = r.geocode?.best?.formattedAddress; entries[i].note = String(localized: "Toca para revisar"); return
        }
        if model.isLimited(store.isPro) && (model.work?.deliveries.count ?? 0) >= PlanLimits.freeStops {
            speech.stop(); dismiss(); model.paywall = .stops; return
        }
        if await model.addDelivery(d, isPro: store.isPro) {
            entries[i].state = .added; entries[i].address = d.formattedAddress
            UINotificationFeedbackGenerator().notificationOccurred(.success)
        } else {
            entries[i].state = .review; entries[i].note = String(localized: "Toca para revisar")
        }
    }
}

struct VoiceEntry: Identifiable {
    enum State { case working, added, review, failed }
    let id: UUID
    var text: String
    var state: State
    var address: String?
    var note: String?
    var result: RecognitionResult?

    var icon: String {
        switch state {
        case .working: "ellipsis.circle"
        case .added: "checkmark.circle.fill"
        case .review: "exclamationmark.circle.fill"
        case .failed: "xmark.circle.fill"
        }
    }
    var color: Color {
        switch state {
        case .working: Theme.muted
        case .added: Theme.success
        case .review: Theme.warnInk
        case .failed: Theme.danger
        }
    }
}

/// Speech to text with Apple's recogniser (on the device when the language allows it).
/// A pause of about 1,5 s ends a phrase, which is handed to `onPhrase`, and listening goes on.
@MainActor
final class SpeechListener: ObservableObject {
    @Published var listening = false
    @Published var transcript = ""
    @Published var level: Float = 0
    @Published var problem: String?
    var onPhrase: ((String) -> Void)?
    private(set) var wasListening = false

    private let engine = AVAudioEngine()
    private var request: SFSpeechAudioBufferRecognitionRequest?
    private var task: SFSpeechRecognitionTask?
    private var recognizer: SFSpeechRecognizer?
    private var lastChange = Date()
    private var timer: Timer?

    func start() {
        problem = nil
        SFSpeechRecognizer.requestAuthorization { status in
            Task { @MainActor in
                guard status == .authorized else { self.problem = String(localized: "Permite el reconocimiento de voz en Ajustes para dictar direcciones."); return }
                AVAudioApplication.requestRecordPermission { ok in
                    Task { @MainActor in
                        guard ok else { self.problem = String(localized: "Permite el micrófono en Ajustes para dictar direcciones."); return }
                        self.begin()
                    }
                }
            }
        }
    }

    private func begin() {
        guard !listening else { return }
        let rec = SFSpeechRecognizer(locale: Locale.current) ?? SFSpeechRecognizer(locale: Locale(identifier: "es-ES"))
        guard let rec, rec.isAvailable else { problem = String(localized: "El dictado no está disponible ahora."); return }
        recognizer = rec
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.record, mode: .measurement, options: .duckOthers)
            try session.setActive(true, options: .notifyOthersOnDeactivation)
            let input = engine.inputNode
            let format = input.outputFormat(forBus: 0)
            input.removeTap(onBus: 0)
            input.installTap(onBus: 0, bufferSize: 1024, format: format) { [weak self] buffer, _ in
                self?.request?.append(buffer)
                let n = Int(buffer.frameLength)
                guard n > 0, let ch = buffer.floatChannelData?[0] else { return }
                var sum: Float = 0
                for i in 0..<n { sum += ch[i] * ch[i] }
                let rms = min(1, sqrt(sum / Float(n)) * 12)
                Task { @MainActor in self?.level = rms }
            }
            engine.prepare()
            try engine.start()
            listening = true
            wasListening = true
            newPhrase()
            timer?.invalidate()
            timer = Timer.scheduledTimer(withTimeInterval: 0.3, repeats: true) { [weak self] _ in
                Task { @MainActor in self?.checkPause() }
            }
        } catch {
            problem = String(localized: "No hemos podido usar el micrófono.")
            stop()
        }
    }

    private func newPhrase() {
        task?.cancel()
        let req = SFSpeechAudioBufferRecognitionRequest()
        req.shouldReportPartialResults = true
        req.addsPunctuation = true
        if recognizer?.supportsOnDeviceRecognition == true { req.requiresOnDeviceRecognition = true }
        request = req
        transcript = ""
        lastChange = Date()
        task = recognizer?.recognitionTask(with: req) { [weak self] result, _ in
            guard let result else { return }
            let text = result.bestTranscription.formattedString
            Task { @MainActor in
                guard let self, self.request === req else { return }
                if text != self.transcript { self.transcript = text; self.lastChange = Date() }
            }
        }
    }

    private func checkPause() {
        guard listening, !transcript.isEmpty, Date().timeIntervalSince(lastChange) > 1.5 else { return }
        let phrase = transcript.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "."))
        request?.endAudio()
        newPhrase()
        if phrase.count >= 4 { onPhrase?(phrase) }
    }

    /// Stops while a sheet is open; `wasListening` says whether to resume.
    func pause() {
        let was = listening
        stop()
        wasListening = was
    }

    func stop() {
        timer?.invalidate(); timer = nil
        if engine.isRunning { engine.stop() }
        engine.inputNode.removeTap(onBus: 0)
        request?.endAudio(); task?.cancel()
        request = nil; task = nil
        listening = false
        wasListening = false
        level = 0
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }
}
