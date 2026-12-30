import AVFoundation
import SwiftUI

/// Photo or signature of a delivery. From an open stop it also marks it as delivered.
struct ProofCaptureView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let delivery: DeliveryDto
    /// When the stop is of a company, it gets a copy.
    var company: NamedRef?
    @State private var photo: UIImage?
    @State private var signature: UIImage?
    @State private var receivedBy = ""
    @State private var camera = false
    @State private var signing = false
    @State private var cameraDenied = false
    @State private var failed = false

    private var open: Bool { delivery.status.isOpen }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    VStack(alignment: .leading, spacing: 2) {
                        if let name = delivery.recipientName { Text(name).font(.system(size: 20, weight: .heavy)).foregroundStyle(Theme.ink) }
                        Text(delivery.line1).font(.system(size: 15)).foregroundStyle(Theme.muted)
                    }
                    HStack(spacing: 12) {
                        tile("Foto", icon: "camera.fill", image: photo, fill: true) { takePhoto() }
                            .accessibilityIdentifier("proof.photo")
                        tile("Firma", icon: "signature", image: signature, fill: false) { signing = true }
                            .accessibilityIdentifier("proof.signature")
                    }
                    if cameraDenied, let url = URL(string: UIApplication.openSettingsURLString) {
                        Link(destination: url) { Label("Permite la cámara en Ajustes", systemImage: "exclamationmark.triangle.fill") }
                            .font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.warnInk)
                    }
                    TextField("Recibido por (opcional)", text: $receivedBy)
                        .textContentType(.name).textInputAutocapitalization(.words)
                        .padding(14).background(Theme.surface2, in: RoundedRectangle(cornerRadius: 12))
                        .accessibilityIdentifier("proof.name")
                    Text(company.map { String(localized: "Se guarda en este iPhone y se envía a \($0.name), que puede verlo durante \(LocalRecords.proofDays) días.") }
                         ?? String(localized: "Se guarda en este iPhone durante \(LocalRecords.proofDays) días. No se envía a ningún sitio."))
                        .font(.system(size: 13)).foregroundStyle(Theme.muted)
                }
                .padding(20)
            }
            .background(Theme.surface)
            .safeAreaInset(edge: .bottom) {
                VStack(spacing: 4) {
                    Button(open ? "Guardar y marcar entregado" : "Guardar comprobante") { save() }
                        .buttonStyle(PrimaryButtonStyle(color: Theme.success, foreground: Theme.onSuccess))
                        .disabled(photo == nil && signature == nil)
                        .opacity(photo == nil && signature == nil ? 0.45 : 1)
                        .accessibilityIdentifier("proof.save")
                    if open {
                        Button("Entregar sin comprobante") { model.mark(delivery, .delivery_completed); dismiss() }
                            .font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.primary).frame(minHeight: 44)
                    }
                }
                .padding(.horizontal, 20).padding(.vertical, 8)
                .background(Theme.surface)
            }
            .navigationTitle("Comprobante")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } } }
            .fullScreenCover(isPresented: $camera) { CameraPicker { photo = $0 }.ignoresSafeArea() }
            .fullScreenCover(isPresented: $signing) { SignatureView { signature = $0 } }
            .alert("No se ha podido guardar", isPresented: $failed) {
                Button("Vale", role: .cancel) {}
            } message: { Text("Comprueba que queda espacio en el iPhone.") }
        }
        .interactiveDismissDisabled(photo != nil || signature != nil)
    }

    private func tile(_ label: LocalizedStringKey, icon: String, image: UIImage?, fill: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            ZStack {
                RoundedRectangle(cornerRadius: 18, style: .continuous).fill(image != nil && !fill ? Color.white : Theme.surface2)
                if let image {
                    Image(uiImage: image).resizable().aspectRatio(contentMode: fill ? .fill : .fit).padding(fill ? 0 : 10)
                } else {
                    VStack(spacing: 8) {
                        Image(systemName: icon).font(.system(size: 30, weight: .semibold))
                        Text(label).font(.system(size: 16, weight: .bold))
                    }
                    .foregroundStyle(Theme.primary)
                }
            }
            .frame(maxWidth: .infinity).frame(height: 150)
            .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(Theme.line))
            .contentShape(RoundedRectangle(cornerRadius: 18))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
        .accessibilityValue(image == nil ? Text("") : Text("Hecho"))
    }

    private func takePhoto() {
        Task {
            // The simulator has no camera: the picker shows the library there.
            let ok = !UIImagePickerController.isSourceTypeAvailable(.camera) ? true : await AVCaptureDevice.requestAccess(for: .video)
            cameraDenied = !ok
            camera = ok
        }
    }

    private func save() {
        let proof = DeliveryProof(id: delivery.id, at: open ? .now : delivery.deliveredAt.flatMap(Fmt.parse) ?? .now, addedAt: open ? nil : .now, address: [delivery.line1, delivery.line2].filter { !$0.isEmpty }.joined(separator: ", "),
                                  recipient: delivery.recipientName, receivedBy: receivedBy.nilIfEmpty, company: company?.name, sendTo: company == nil ? nil : delivery.routeId)
        guard model.records.save(proof, photo: photo, signature: signature) else { failed = true; return }
        if open { model.mark(delivery, .delivery_completed) }
        Task { await model.sendProofs() }
        dismiss()
    }
}

private struct CameraPicker: UIViewControllerRepresentable {
    var onPhoto: (UIImage) -> Void
    @Environment(\.dismiss) private var dismiss

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let c = UIImagePickerController()
        c.sourceType = UIImagePickerController.isSourceTypeAvailable(.camera) ? .camera : .photoLibrary
        c.delegate = context.coordinator
        return c
    }
    func updateUIViewController(_ c: UIImagePickerController, context: Context) {}
    func makeCoordinator() -> Coordinator { Coordinator(self) }

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        let parent: CameraPicker
        init(_ p: CameraPicker) { parent = p }
        func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            if let i = info[.originalImage] as? UIImage { parent.onPhoto(i) }
            parent.dismiss()
        }
        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) { parent.dismiss() }
    }
}

/// Full screen, so the recipient only sees where to sign.
private struct SignatureView: View {
    var onDone: (UIImage) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var lines: [[CGPoint]] = []
    @State private var size = CGSize.zero

    var body: some View {
        VStack(spacing: 14) {
            Text("Firma aquí con el dedo").font(.system(size: 20, weight: .heavy)).foregroundStyle(Theme.ink)
            GeometryReader { geo in
                drawing
                    .background(Color.white, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).stroke(Theme.line, lineWidth: 2))
                    .contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance: 0)
                        .onChanged { v in
                            size = geo.size
                            if v.translation == .zero || lines.isEmpty { lines.append([v.location]) } else { lines[lines.count - 1].append(v.location) }
                        })
            }
            .accessibilityElement()
            .accessibilityLabel("Firma aquí con el dedo")
            .accessibilityIdentifier("signature.pad")
            HStack(spacing: 10) {
                Button("Cancelar") { dismiss() }.buttonStyle(SecondaryButtonStyle())
                Button("Borrar") { lines = [] }.buttonStyle(SecondaryButtonStyle()).disabled(lines.isEmpty)
                Button("Hecho") { finish() }
                    .buttonStyle(PrimaryButtonStyle(height: 48)).disabled(!signed).opacity(signed ? 1 : 0.45)
                    .accessibilityIdentifier("signature.done")
            }
        }
        .padding(20)
        .background(Theme.background)
    }

    /// A tap by mistake isn't a signature.
    private var signed: Bool { lines.reduce(0) { $0 + $1.count } > 8 }

    private var drawing: some View {
        Canvas { ctx, _ in
            for l in lines {
                var p = Path()
                p.addLines(l.count == 1 ? [l[0], l[0]] : l)
                ctx.stroke(p, with: .color(.black), style: StrokeStyle(lineWidth: 4, lineCap: .round, lineJoin: .round))
            }
        }
    }

    private func finish() {
        let r = ImageRenderer(content: drawing.frame(width: size.width, height: size.height))
        r.scale = 2
        if let full = r.uiImage?.cgImage {
            let all = lines.joined()
            let box = CGRect(x: (all.map(\.x).min() ?? 0) - 12, y: (all.map(\.y).min() ?? 0) - 12,
                             width: (all.map(\.x).max() ?? 0) - (all.map(\.x).min() ?? 0) + 24, height: (all.map(\.y).max() ?? 0) - (all.map(\.y).min() ?? 0) + 24)
            let px = CGRect(x: box.minX * 2, y: box.minY * 2, width: box.width * 2, height: box.height * 2)
            onDone(UIImage(cgImage: full.cropping(to: px) ?? full))
        }
        dismiss()
    }
}

/// The saved proof, ready to send to the recipient or the company.
struct ProofView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let proof: DeliveryProof
    /// Set when the images are in the company's copy and not on this phone.
    var routeId: String?
    @State private var photo: UIImage?
    @State private var signature: UIImage?
    @State private var loading = true
    @State private var failed = false
    /// Not in the company yet. It may leave while this is on screen.
    @State private var waiting = false
    @State private var file: URL?
    @State private var confirmDelete = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    sheet
                    if loading { ProgressView().padding(20) }
                    if failed {
                        Text("No hemos podido cargar las imágenes.").font(.system(size: 15)).foregroundStyle(Theme.muted)
                        Button("Reintentar") { Task { await load() } }.buttonStyle(SecondaryButtonStyle())
                    }
                    if waiting { Label("Se enviará a tu empresa cuando haya conexión.", systemImage: "icloud.and.arrow.up").font(.system(size: 14)).foregroundStyle(Theme.muted) }
                }
                .padding(16)
            }
                .background(Theme.background)
                .navigationTitle("Comprobante")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } }
                    ToolbarItem(placement: .primaryAction) {
                        if let file { ShareLink(item: file).accessibilityIdentifier("proof.share") }
                    }
                    if routeId == nil { ToolbarItem(placement: .bottomBar) {
                        Button("Borrar comprobante", role: .destructive) { confirmDelete = true }.foregroundStyle(Theme.danger)
                    } }
                }
                .confirmationDialog(proof.company != nil && proof.sendTo == nil ? "¿Borrarlo de este iPhone? Tu empresa conserva su copia." : "¿Borrar este comprobante? No se puede recuperar.", isPresented: $confirmDelete, titleVisibility: .visible) {
                    Button("Borrar", role: .destructive) { model.records.remove(proof: proof.id); dismiss() }
                }
        }
        .onReceive(model.records.$proofs) { waiting = $0[proof.id]?.sendTo != nil }
        .task { await load() }
    }

    private func load() async {
        loading = true; failed = false
        if let routeId {
            func image(_ kind: ProofImage) async throws -> UIImage? { UIImage(data: try await model.backend.proofImage(routeId, proof.id, kind)) }
            do {
                if proof.hasPhoto { photo = try await image(.photo) }
                if proof.hasSignature { signature = try await image(.signature) }
            } catch { failed = true }
        } else {
            photo = model.records.photo(proof); signature = model.records.signature(proof)
        }
        loading = false
        if !failed { file = export() }
    }

    private var sheet: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Entrega realizada").font(.system(size: 22, weight: .heavy))
            VStack(alignment: .leading, spacing: 3) {
                Text(proof.at.formatted(date: .long, time: .shortened)).font(.system(size: 16, weight: .bold))
                if let added = proof.addedAt { Text(String(localized: "Comprobante añadido: \(added.formatted(date: .abbreviated, time: .shortened))")).font(.system(size: 14)) }
                if let r = proof.recipient { Text(r).font(.system(size: 16)) }
                Text(proof.address).font(.system(size: 16))
                if let by = proof.receivedBy { Text(String(localized: "Recibido por \(by)")).font(.system(size: 16, weight: .semibold)) }
            }
            if let photo {
                Image(uiImage: photo).resizable().scaledToFit().clipShape(RoundedRectangle(cornerRadius: 12))
            }
            if let s = signature {
                Image(uiImage: s).resizable().scaledToFit().frame(maxWidth: .infinity).frame(height: 130)
                    .padding(10).overlay(RoundedRectangle(cornerRadius: 12).stroke(Color.black.opacity(0.15)))
            }
        }
        // Paper: the same in light and dark, as it is what gets shared.
        .foregroundStyle(.black)
        .padding(18)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(.white, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func export() -> URL? {
        let r = ImageRenderer(content: sheet.frame(width: 420).environmentObject(model))
        r.scale = 2
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("Rutea \(proof.at.formatted(.iso8601.year().month().day())).jpg")
        guard let data = r.uiImage?.jpegData(compressionQuality: 0.85), (try? data.write(to: url, options: .atomic)) != nil else { return nil }
        return url
    }
}

extension DeliveryProof {
    /// The company's copy of a stop.
    init?(_ d: DeliveryDto) {
        guard let p = d.proof else { return nil }
        self.init(id: d.id, at: Fmt.parse(p.at) ?? .now, addedAt: p.addedAt.flatMap(Fmt.parse), address: [d.line1, d.line2].filter { !$0.isEmpty }.joined(separator: ", "),
                  recipient: d.recipientName, receivedBy: p.receivedBy, hasPhoto: p.hasPhoto, hasSignature: p.hasSignature)
    }
}
