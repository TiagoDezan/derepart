import StoreKit
import SwiftUI

struct AjustesView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var store: Store
    /// Pro, or a company whose routes don't need it.
    private var canProve: Bool { store.isPro || !model.companies.isEmpty }
    @Environment(\.scenePhase) private var phase
    @State private var arrivalBlocked = false
    @State private var confirmDelete = false
    @State private var manage = false
    @State private var confirmErase = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    if store.isPro {
                        Label("Rutea Pro activo", systemImage: "checkmark.seal.fill").foregroundStyle(Theme.softInk)
                        Button("Gestionar suscripción") { manage = true }
                    } else {
                        Button { model.paywall = .settings } label: {
                            Label("Pásate a Rutea Pro", systemImage: "sparkles")
                        }
                        Text(String(localized: "Plan gratuito: hasta \(PlanLimits.freeStops) paradas por ruta y perfil Equilibrado."))
                            .font(.footnote).foregroundStyle(Theme.muted)
                    }
                    Button("Restaurar compras") { Task { await store.restore() } }
                } header: { Text("Plan") }

                Section("Mi trabajo") {
                    NavigationLink { VehicleView() } label: {
                        LabeledContent { Text((model.vehicle?.type ?? .car).label) } label: { Label("Vehículo", systemImage: (model.vehicle?.type ?? .car).icon) }
                    }
                    .accessibilityIdentifier("ajustes.vehicle")
                    NavigationLink { SavedPlacesView() } label: {
                        LabeledContent { Text("\(model.places.count)") } label: { Label("Mis lugares", systemImage: "bookmark.fill") }
                    }
                    .accessibilityIdentifier("ajustes.places")
                }

                CompanySection()

                Section {
                    Picker("Abrir destinos con", selection: Binding(get: { model.navApp.rawValue }, set: { v in
                        if v == NavApp.rutea.rawValue, !store.isPro { model.paywall = .gps } else { model.navAppRaw = v }
                    })) {
                        ForEach([NavApp.rutea, .apple, .google, .waze]) { Text($0 == .rutea && !store.isPro ? "Rutea (Pro)" : $0.label).tag($0.rawValue) }
                    }
                    Toggle("Avisarme al llegar", isOn: $model.arrivalAlerts)
                        .tint(Theme.primary)
                        .onChange(of: model.arrivalAlerts) { ArrivalMonitor.shared.update(model.route) }
                    if model.arrivalAlerts, arrivalBlocked, let url = URL(string: UIApplication.openSettingsURLString) {
                        Link(destination: url) { Label("Permite la ubicación y las notificaciones", systemImage: "exclamationmark.triangle.fill") }
                            .foregroundStyle(Theme.warnInk)
                            .accessibilityIdentifier("ajustes.arrivalBlocked")
                    }
                } header: { Text("Navegación") } footer: {
                    Text("Durante la ruta, Rutea te avisa en cada parada para marcar la entrega, también con Waze o Maps abierto. Usa el GPS hasta que terminas.")
                }

                Section {
                    Toggle("Pedir comprobante al entregar", isOn: Binding(get: { model.askProof && canProve }, set: { on in
                        if on, !canProve { model.paywall = .proof } else { model.askProof = on }
                    })).tint(Theme.primary)
                    Button("Borrar comprobantes y notas de direcciones", role: .destructive) { confirmErase = true }
                        .disabled(model.records.proofs.isEmpty && model.records.places.isEmpty)
                } header: { Text("Entregas") } footer: {
                    Text(model.companies.isEmpty ? "" : String(localized: "En las rutas de una empresa, ella recibe los comprobantes y todo el equipo ve las notas y los puntos de las puertas.") + "\n") + Text(String(localized: "Los comprobantes, las notas y los puntos exactos de tus rutas se guardan solo en este iPhone. Los comprobantes se borran a los \(LocalRecords.proofDays) días. Desde el aviso de llegada se entrega sin comprobante; puedes añadirlo después."))
                }

                Section("Apariencia") {
                    Picker("Tema", selection: $model.appearance) {
                        Text("Automático").tag("system")
                        Text("Claro").tag("light")
                        Text("Oscuro").tag("dark")
                    }
                    .pickerStyle(.segmented)
                }

                Section {
                    Text(model.companies.isEmpty ? "La foto de la etiqueta se lee en el iPhone y no se envía. La ubicación solo se usa para calcular la ruta y avisarte al llegar a cada parada. No se guarda." : "La foto de la etiqueta se lee en el iPhone y no se envía. La ubicación se usa para calcular la ruta y avisarte al llegar a cada parada. Tu empresa solo la ve si aceptas compartirla, mientras haces una ruta suya: se guarda el último punto y se borra al terminar.")
                        .font(.footnote).foregroundStyle(Theme.muted)
                } header: { Text("Privacidad") }

                Section("Cuenta") {
                    if let me = model.me { LabeledContent("Correo", value: me.user.email) }
                    Button(model.session == .demo ? "Salir del modo demo" : "Cerrar sesión") { model.signOut() }
                    if model.session == .signedIn {
                        Button("Eliminar mi cuenta", role: .destructive) { confirmDelete = true }
                    }
                }

                Section {
                    Link(destination: URL(string: "https://apps.apple.com/app/id6842566701?action=write-review")!) {
                        Label("Valorar y escribir una reseña", systemImage: "star.fill")
                    }
                    .accessibilityIdentifier("ajustes.review")
                    LabeledContent("Versión", value: Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "")
                }
            }
            .aboveMenu()
            .scrollContentBackground(.hidden)
            .background(Theme.background)
            .navigationTitle("Ajustes")
            .onAppear { model.companyDraft = nil; model.hideTabBar = false }
            .task { await model.loadCompanies() }
            .task(id: phase) { arrivalBlocked = await ArrivalMonitor.shared.isBlocked() }
            .manageSubscriptionsSheet(isPresented: $manage)
            .alert("¿Borrar todos los comprobantes y notas de direcciones?", isPresented: $confirmErase) {
                Button("Borrar", role: .destructive) { model.records.eraseAll() }
                Button("Cancelar", role: .cancel) {}
            } message: { Text("No se pueden recuperar.") }
            .alert("¿Eliminar tu cuenta?", isPresented: $confirmDelete) {
                Button("Eliminar", role: .destructive) { Task { await model.deleteAccount() } }
                Button("Cancelar", role: .cancel) {}
            } message: {
                Text("Se borrarán tus rutas y datos. Esta acción no se puede deshacer. Si tienes Pro, cancela también la suscripción en Ajustes del iPhone.")
            }
            .alert("Aviso", isPresented: Binding(get: { store.lastError != nil }, set: { if !$0 { store.lastError = nil } })) {
                Button("Vale", role: .cancel) {}
            } message: { Text(store.lastError ?? "") }
        }
        .id(model.settingsStack)
    }
}
