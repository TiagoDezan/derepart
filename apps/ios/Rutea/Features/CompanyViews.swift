import SwiftUI

/// "Empresa" in Ajustes. Hidden until the server allows it, unless the person already belongs to one.
struct CompanySection: View {
    @EnvironmentObject var model: AppModel

    var body: some View {
        if model.fleetEnabled || !model.companies.isEmpty {
            Section("Empresa") {
                ForEach(model.companies) { c in
                    NavigationLink {
                        if c.role.isManager { CompanyDayView(CompanyModel(c, app: model)) } else { CompanyMeView(company: c) }
                    } label: {
                        LabeledContent { Text(c.role.label) } label: { Label(c.name, systemImage: "building.2.fill") }
                    }
                    .accessibilityIdentifier("ajustes.company")
                }
                if model.fleetEnabled {
                    NavigationLink { CompanyIntroView() } label: { Label(model.companies.isEmpty ? "Reparte en equipo" : "Crear o unirme a otra empresa", systemImage: "person.2.fill") }
                        .accessibilityIdentifier("ajustes.companyNew")
                }
            }
        }
    }
}

struct CompanyIntroView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var naming = false
    @State private var name = ""

    var body: some View {
        CardScreen(title: String(localized: "Empresa")) {
            Hero(icon: "building.2.fill", title: String(localized: "Reparte en equipo"), text: String(localized: "Crea las rutas del día, dáselas a tus repartidores y mira cómo van."))
            RowCard {
                Button { naming = true } label: { InfoRow(icon: "plus", title: String(localized: "Crear mi empresa"), detail: String(localized: "Seré quien organiza las rutas")) { Chevron() } }
                    .accessibilityIdentifier("company.create")
                RowLine()
                NavigationLink { JoinCompanyView() } label: { InfoRow(icon: "key.fill", title: String(localized: "Tengo un código"), detail: String(localized: "Me ha invitado una empresa")) { Chevron() } }
                    .accessibilityIdentifier("company.join")
            }
            .buttonStyle(.plain)
            Footnote("Tus rutas personales siguen siendo solo tuyas. La empresa no las ve.")
        }
        .alert("Nombre de la empresa", isPresented: $naming) {
            TextField("Nombre", text: $name)
            Button("Crear") {
                Task {
                    guard let n = name.nilIfEmpty else { return }
                    do {
                        _ = try await model.backend.createCompany(name: String(n.prefix(80)))
                        await model.loadCompanies()
                        dismiss()
                    } catch { model.error = error.localizedDescription }
                }
            }
            Button("Cancelar", role: .cancel) {}
        }
    }
}

struct JoinCompanyView: View {
    @EnvironmentObject var model: AppModel
    @State private var code = ""
    @State private var joining = false
    @State private var joined: CompanyDto?
    @FocusState private var focused: Bool

    private var clean: String { code.uppercased().filter { $0.isASCII && ($0.isLetter || $0.isNumber) } }

    var body: some View {
        CardScreen(title: String(localized: "Unirme a una empresa")) {
            Hero(icon: "key.fill", title: String(localized: "Escribe tu código"), text: String(localized: "Te lo da la persona que organiza las rutas."))
            TextField("K7MP 4RXA", text: $code)
                .font(.system(size: 28, weight: .heavy).monospaced())
                .multilineTextAlignment(.center)
                .textInputAutocapitalization(.characters).autocorrectionDisabled().keyboardType(.asciiCapable)
                .focused($focused)
                .padding(16)
                .background(Theme.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(Theme.primary, lineWidth: 2))
                .accessibilityIdentifier("join.code")
        } bottom: {
            Button {
                Task {
                    joining = true
                    defer { joining = false }
                    do {
                        let c = try await model.backend.joinCompany(code: clean)
                        await model.refresh()
                        await model.loadCompanies()
                        focused = false
                        joined = c
                    } catch { model.error = error.localizedDescription }
                }
            } label: { if joining { ProgressView().tint(Theme.onPrimary) } else { Text("Unirme") } }
                .buttonStyle(PrimaryButtonStyle())
                .disabled(clean.count != 8 || joining)
                .opacity(clean.count == 8 ? 1 : 0.5)
                .accessibilityIdentifier("join.main")
        }
        .onAppear { focused = true }
        .fullScreenCover(item: $joined, onDismiss: { model.settingsStack += 1 }) { ShareLocationView(company: $0) }
    }
}

/// Asked once, right after joining. The answer can be changed in the company's settings.
struct ShareLocationView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let company: CompanyDto
    @State private var saving = false

    var body: some View {
        CardScreen(title: "") {
            Hero(icon: "mappin.and.ellipse", title: String(localized: "¿Compartir tu ubicación con \(company.name)?"),
                 text: String(localized: "Tu empresa verá dónde estás solo mientras haces una ruta suya. Al terminar, se borra."))
            RowCard {
                InfoRow(icon: "checkmark", title: String(localized: "Solo en rutas de la empresa"), detail: String(localized: "Nunca en tus rutas personales")) {}
                RowLine()
                InfoRow(icon: "checkmark", title: String(localized: "Sin historial"), detail: String(localized: "Solo se guarda el último punto")) {}
                RowLine()
                InfoRow(icon: "person.fill", title: String(localized: "El cliente, solo cuando vas hacia él"), detail: String(localized: "Si le mandas el enlace para seguir su entrega")) {}
                RowLine()
                InfoRow(icon: "checkmark", title: String(localized: "Tú decides"), detail: String(localized: "Cámbialo cuando quieras en Ajustes")) {}
            }
        } bottom: {
            Button {
                Task { saving = true; if await model.setShareLocation(company, true) { dismiss() }; saving = false }
            } label: { if saving { ProgressView().tint(Theme.onPrimary) } else { Text("Compartir en ruta") } }
                .buttonStyle(PrimaryButtonStyle())
                .disabled(saving)
                .accessibilityIdentifier("share.yes")
            Button("Ahora no") { dismiss() }.buttonStyle(SecondaryButtonStyle(height: 48)).accessibilityIdentifier("share.no")
        }
        .interactiveDismissDisabled()
    }
}

/// What one person decides about their company: the location, and leaving. The owner also renames or deletes it.
struct CompanyMeView: View {
    @EnvironmentObject var model: AppModel
    let company: CompanyDto
    @State private var leaving = false
    @State private var renaming = false
    @State private var choosing = false
    @State private var name = ""

    private var current: CompanyDto { model.companies.first { $0.id == company.id } ?? company }

    var body: some View {
        CardScreen(title: current.name) {
            RowCard {
                InfoRow(icon: "building.2.fill", title: current.name, detail: String(localized: "Tu papel: \(current.role.label)")) {
                    if current.role == .owner {
                        Button("Cambiar") { name = current.name; renaming = true }.font(.system(size: 14, weight: .bold)).foregroundStyle(Theme.primary)
                    }
                }
            }
            if current.role == .owner, let plan = current.plan {
                RowCard {
                    Button { choosing = true } label: {
                        InfoRow(icon: "creditcard.fill", title: String(localized: "Plan Rutea Empresas"), detail: plan.active ? String(localized: "\(plan.drivers) de \(plan.maxDrivers) repartidores") : String(localized: "Sin plan activo")) { Chevron() }
                    }
                    .buttonStyle(.plain).accessibilityIdentifier("company.plan")
                }
            }
            RowCard {
                Toggle(isOn: Binding(get: { current.shareLocation }, set: { on in Task { _ = await model.setShareLocation(current, on) } })) {
                    HStack(spacing: 12) {
                        IconTile(icon: "mappin.and.ellipse")
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Compartir mi ubicación").font(.system(size: 15, weight: .bold)).foregroundStyle(Theme.ink)
                            Text("Solo durante sus rutas").font(.system(size: 13)).foregroundStyle(Theme.muted)
                        }
                    }
                }
                .tint(Theme.primary)
                .padding(.horizontal, 14).padding(.vertical, 12)
                .accessibilityIdentifier("company.share")
            }
            if current.shareLocation { Footnote("Te ven tus gestores y, si le mandas el enlace, el cliente de la siguiente parada mientras vas hacia él.") }
            if current.shareLocation, model.location.denied, let url = URL(string: UIApplication.openSettingsURLString) {
                Link(destination: url) { Label("Permite la ubicación en los Ajustes del iPhone", systemImage: "exclamationmark.triangle.fill") }
                    .font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.warnInk).frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 6)
            }
            if current.role != .owner { Footnote("Si sales de la empresa, las rutas que no hayas empezado vuelven a ella.") }
            RowCard {
                Button { leaving = true } label: {
                    Text(current.role == .owner ? "Eliminar empresa" : "Salir de la empresa").font(.system(size: 16, weight: .bold)).foregroundStyle(Theme.danger).frame(maxWidth: .infinity, minHeight: 50)
                }
                .accessibilityIdentifier("company.leave")
            }
        }
        .sheet(isPresented: $choosing) { CompanyPlanView(companyId: company.id) }
        .alert(current.role == .owner ? "¿Eliminar la empresa?" : "¿Salir de la empresa?", isPresented: $leaving) {
            Button(current.role == .owner ? "Eliminar" : "Salir", role: .destructive) { Task { await leave() } }
            Button("Cancelar", role: .cancel) {}
        } message: {
            Text(current.role == .owner ? "Se borran todas sus rutas, también las de tus repartidores. No se pueden recuperar. La suscripción no se cancela sola: hazlo en la App Store o en Google Play." : "Para volver a entrar necesitarás otro código.")
        }
        .alert("Nombre de la empresa", isPresented: $renaming) {
            TextField("Nombre", text: $name)
            Button("Guardar") {
                Task {
                    guard let n = name.nilIfEmpty else { return }
                    do { _ = try await model.backend.renameCompany(company.id, name: String(n.prefix(80))); await model.loadCompanies() } catch { model.error = error.localizedDescription }
                }
            }
            Button("Cancelar", role: .cancel) {}
        }
    }

    private func leave() async {
        do {
            if current.role == .owner { try await model.backend.deleteCompany(company.id) } else if let me = model.me?.user.id { try await model.backend.removeMember(company.id, member: me) }
            if model.route?.company?.id == company.id { model.setRoute(nil) }
            model.companies.removeAll { $0.id == company.id }
            await model.refresh()
            model.settingsStack += 1
        } catch { model.error = error.localizedDescription }
    }
}

/// Under the route of the day: the other ones of the company, and the driver's own.
struct CompanyHoySection: View {
    @EnvironmentObject var model: AppModel

    var body: some View {
        if !model.companies.isEmpty {
            VStack(spacing: 10) {
                if !model.assignedRoutes.isEmpty {
                    SectionLabel(model.route?.company == nil ? "De tu empresa" : "También de tu empresa")
                    RowCard {
                        ForEach(model.assignedRoutes) { r in
                            Button { Task { await model.switchRoute(to: r.id) } } label: {
                                InfoRow(icon: "calendar", title: r.name, detail: [Day.date(r.scheduledOn).map(Day.label), r.progressText].compactMap { $0 }.joined(separator: " · ")) { Chevron() }
                            }
                            .buttonStyle(.plain).accessibilityIdentifier("hoy.assigned")
                            if r.id != model.assignedRoutes.last?.id { RowLine() }
                        }
                    }
                }
                if model.route?.company != nil {
                    SectionLabel("Tu propia ruta")
                    RowCard {
                        Button { Task { if let own = model.ownOpenRoute { await model.switchRoute(to: own.id) } else { await model.newOwnRoute() } } } label: {
                            InfoRow(icon: model.ownOpenRoute == nil ? "plus" : "person.fill", title: model.ownOpenRoute?.name ?? String(localized: "Crear una ruta personal"), detail: String(localized: "La empresa no la ve")) { Chevron() }
                        }
                        .buttonStyle(.plain).accessibilityIdentifier("hoy.own")
                    }
                }
            }
            .task(id: model.route?.id) { await model.loadCompanies() }
        }
    }
}
