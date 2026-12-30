import MapKit
import SwiftUI

struct TeamView: View {
    @EnvironmentObject var model: AppModel
    @ObservedObject var fleet: CompanyModel
    @State private var inviting = false

    private var managers: [CompanyMemberDto] {
        fleet.members.filter { $0.role != .driver }.sorted { ($0.userId == fleet.myId ? 0 : 1, $0.name) < ($1.userId == fleet.myId ? 0 : 1, $1.name) }
    }

    var body: some View {
        CardScreen(title: String(localized: "Equipo")) {
            CompanyPlanNotice(company: fleet.company, inviting: true)
            RowCard {
                ForEach(managers) { m in
                    NavigationLink {
                        if m.userId == fleet.myId { CompanyMeView(company: fleet.company) } else { DriverView(fleet: fleet, id: m.userId) }
                    } label: {
                        InfoRow(title: m.userId == fleet.myId ? String(localized: "Tú") : m.name, detail: m.role.label) { Avatar(name: m.name, color: fleet.color(m.userId)) } trail: { Chevron() }
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("team.\(m.userId == fleet.myId ? "me" : m.name)")
                    if m.id != managers.last?.id { RowLine() }
                }
            }
            RowCard {
                NavigationLink { TeamReportView(fleet: fleet) } label: { InfoRow(icon: "chart.bar.fill", title: String(localized: "Informe del equipo"), detail: String(localized: "Entregas de cada uno, por semana o mes")) { Chevron() } }
                    .buttonStyle(.plain).accessibilityIdentifier("team.report")
            }
            if !fleet.drivers.isEmpty {
                SectionLabel("Repartidores")
                RowCard {
                    ForEach(fleet.drivers) { m in
                        NavigationLink { DriverView(fleet: fleet, id: m.userId) } label: {
                            InfoRow(title: m.name, detail: m.vehicle.name) { Avatar(name: m.name, color: fleet.color(m.userId)) } trail: {
                                if let p = m.vehicle.plate?.nilIfEmpty { Plate(text: p) }
                                Chevron()
                            }
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("team.\(m.name)")
                        if m.id != fleet.drivers.last?.id { RowLine() }
                    }
                }
                Footnote("Toca a un repartidor para ver su vehículo, su ruta y seguirlo en el mapa.")
            } else {
                Hero(icon: "person.2.fill", title: String(localized: "Invita a tus repartidores"), text: String(localized: "Cada uno entra con un código desde Ajustes > Empresa."))
            }
        } bottom: {
            if fleet.company.plan?.active != false {
                Button { inviting = true } label: { Label("Invitar", systemImage: "plus") }.buttonStyle(PrimaryButtonStyle()).accessibilityIdentifier("team.invite")
            }
        }
        .task { await fleet.loadMembers(); await model.loadCompanies() }
        .refreshable { await fleet.loadMembers(); await model.loadCompanies() }
        .sheet(isPresented: $inviting, onDismiss: { Task { await fleet.loadMembers(); await model.loadCompanies() } }) { InviteView(fleet: fleet) }
    }
}

struct InviteView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var fleet: CompanyModel
    @State private var invites: [CompanyInviteDto] = []
    @State private var working = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    ForEach(invites) { i in
                        RowCard {
                            VStack(spacing: 6) {
                                Text(i.role == .driver ? "Código para un repartidor" : "Código para un gestor").font(.system(size: 13)).foregroundStyle(Theme.muted)
                                Text(i.spaced).font(.system(size: 32, weight: .heavy).monospaced()).foregroundStyle(Theme.ink).textSelection(.enabled).accessibilityIdentifier("invite.code")
                                Text("Sirve una vez · caduca el \(Fmt.parse(i.expiresAt)?.formatted(.dateTime.day().month(.wide)) ?? "")").font(.system(size: 13)).foregroundStyle(Theme.muted)
                                ShareLink(item: String(localized: "Únete a \(fleet.company.name) en Rutea. Abre Ajustes > Empresa > Tengo un código y escribe \(i.spaced)")) {
                                    Label("Compartir código", systemImage: "square.and.arrow.up")
                                }
                                .buttonStyle(SecondaryButtonStyle(height: 48)).padding(.top, 6)
                                Button("Anular", role: .destructive) { Task { if await fleet.perform({ try await model.backend.revokeInvite(fleet.company.id, invite: i.id) }) { await load() } } }
                                    .font(.system(size: 14, weight: .semibold)).frame(minHeight: 40)
                            }
                            .padding(16)
                        }
                    }
                    Button { make(.driver) } label: { if working { ProgressView().tint(Theme.onPrimary) } else { Label("Código para un repartidor", systemImage: "plus") } }
                        .buttonStyle(PrimaryButtonStyle()).disabled(working || fleet.company.plan?.isFull == true)
                        .opacity(fleet.company.plan?.isFull == true ? 0.45 : 1).accessibilityIdentifier("invite.driver")
                    if fleet.company.plan?.isFull == true { Footnote("Tu plan ya está completo. Para invitar a otro repartidor, cambia de plan en Equipo.") }
                    if fleet.company.role == .owner {
                        Button { make(.dispatcher) } label: { Label("Código para un gestor", systemImage: "plus") }.buttonStyle(SecondaryButtonStyle(height: 48)).disabled(working)
                        Footnote("Un gestor crea y reparte rutas. Solo el dueño puede nombrar gestores.")
                    }
                }
                .padding(16)
            }
            .background(Theme.background)
            .navigationTitle("Invitar").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } } }
            .task { await load() }
        }
    }

    private func load() async { do { invites = try await model.backend.invites(fleet.company.id) } catch { fleet.report(error) } }

    private func make(_ role: CompanyRole) {
        Task {
            working = true
            _ = await fleet.perform { invites.insert(try await model.backend.invite(fleet.company.id, role: role), at: 0) }
            working = false
        }
    }
}

/// One person of the company: where they are, what they drive and today's route.
struct DriverView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var fleet: CompanyModel
    let id: String
    @State private var today: [RouteSummaryDto] = []
    @State private var removing = false

    private var member: CompanyMemberDto? { fleet.members.first { $0.userId == id } }
    private var active: RouteSummaryDto? { today.first { $0.status == .in_progress } }
    private var position: DriverPositionDto? { fleet.positions.first { $0.driver.id == id } }
    private var isOwner: Bool { fleet.company.role == .owner }

    var body: some View {
        CardScreen(title: member?.name ?? "") {
            if let m = member {
                VStack(spacing: 4) {
                    Avatar(name: m.name, color: fleet.color(id), size: 76)
                    Text(m.name).font(.system(size: 24, weight: .heavy)).foregroundStyle(Theme.ink).padding(.top, 6)
                    Text(active == nil ? m.role.label : "\(m.role.label) · \(String(localized: "En ruta"))").font(.system(size: 16)).foregroundStyle(Theme.muted)
                }
                .padding(.vertical, 6)
                follow(m)
                SectionLabel("Vehículo")
                RowCard {
                    InfoRow(icon: m.vehicle.type.icon, title: m.vehicle.name, detail: [m.vehicle.name == m.vehicle.type.label ? nil : m.vehicle.type.label, m.vehicle.capacity.map { String(localized: "caben \(Fmt.parcels($0))") }].compactMap { $0 }.joined(separator: " · ").nilIfEmpty) { if let p = m.vehicle.plate?.nilIfEmpty { Plate(text: p) } }
                    RowLine()
                    NavigationLink { MemberVehicleView(fleet: fleet, member: m) } label: {
                        HStack { Text("Editar vehículo").font(.system(size: 15, weight: .bold)).foregroundStyle(Theme.primary); Spacer(); Chevron() }.padding(14).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain).accessibilityIdentifier("driver.vehicle")
                }
                SectionLabel("Competencias")
                RowCard {
                    NavigationLink { MemberSkillsView(fleet: fleet, member: m) } label: {
                        InfoRow(icon: "wrench.and.screwdriver.fill", title: m.skills?.joined(separator: ", ").nilIfEmpty ?? String(localized: "Ninguna"), detail: String(localized: "Lo que algunas entregas necesitan")) { Chevron() }
                    }
                    .buttonStyle(.plain).accessibilityIdentifier("driver.skills")
                }
                SectionLabel("Ruta de hoy")
                RowCard {
                    ForEach(today) { r in
                        NavigationLink { CompanyRouteView(fleet: fleet, id: r.id) } label: {
                            VStack(alignment: .leading, spacing: 8) {
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(r.name).font(.system(size: 15, weight: .bold)).foregroundStyle(Theme.ink)
                                        Text(r.progressText).font(.system(size: 13)).foregroundStyle(Theme.muted)
                                    }
                                    Spacer(); Chevron()
                                }
                                ProgressLine(value: r.progress, color: fleet.color(id))
                            }
                            .padding(14).contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        if r.id != today.last?.id { RowLine() }
                    }
                    if today.isEmpty { Text("Hoy no tiene ninguna ruta de la empresa.").font(.system(size: 15)).foregroundStyle(Theme.muted).frame(maxWidth: .infinity, alignment: .leading).padding(14) }
                }
                if m.role != .owner, isOwner || m.role == .driver {
                    RowCard {
                        if isOwner {
                            Button { Task { if await fleet.perform({ try await model.backend.setRole(fleet.company.id, member: id, role: m.role == .driver ? .dispatcher : .driver) }) { await fleet.loadMembers() } } } label: {
                                Text(m.role == .driver ? "Hacer gestor" : "Dejar como repartidor").font(.system(size: 16, weight: .bold)).foregroundStyle(Theme.primary).frame(maxWidth: .infinity, minHeight: 50)
                            }
                            RowLine()
                        }
                        Button { removing = true } label: { Text("Quitar de la empresa").font(.system(size: 16, weight: .bold)).foregroundStyle(Theme.danger).frame(maxWidth: .infinity, minHeight: 50) }
                            .accessibilityIdentifier("driver.remove")
                    }
                }
            }
        }
        .onAppear { model.companyDraft = nil }
        .polling(every: 20) {
            await fleet.loadPositions()
            today = await fleet.todayRoutes().filter { $0.driver?.id == id }
        }
        .alert("¿Quitar de la empresa?", isPresented: $removing) {
            Button("Quitar", role: .destructive) { Task { if await fleet.perform({ try await model.backend.removeMember(fleet.company.id, member: id) }) { dismiss(); await fleet.loadMembers(); await fleet.loadRoutes() } } }
            Button("Cancelar", role: .cancel) {}
        } message: { Text("Las rutas que no haya empezado se quedan en la empresa, sin asignar.") }
    }

    /// Following is possible while a route is on, if the driver agreed.
    @ViewBuilder private func follow(_ m: CompanyMemberDto) -> some View {
        if !m.shareLocation {
            disabled("Ubicación desactivada")
            Footnote("\(m.name) no comparte su ubicación. Puede activarla en sus Ajustes.")
        } else if let r = active {
            NavigationLink { FollowDriverView(fleet: fleet, id: id, routeId: r.id) } label: { Label("Seguir en el mapa", systemImage: "mappin.and.ellipse") }
                .buttonStyle(PrimaryButtonStyle()).accessibilityIdentifier("driver.follow")
            Footnote(position.map { "Última posición \(Fmt.ago($0.date))" } ?? "Todavía no ha llegado ninguna posición.")
        } else {
            disabled("Seguir en el mapa")
            Footnote("Se puede seguir mientras hace una ruta de la empresa.")
        }
    }

    private func disabled(_ text: LocalizedStringKey) -> some View {
        Label(text, systemImage: "mappin.slash").font(.system(size: 17, weight: .bold)).foregroundStyle(Theme.muted)
            .frame(maxWidth: .infinity, minHeight: 54).background(Theme.surface2, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .accessibilityIdentifier("driver.noFollow")
    }
}

/// Plate, brand and model; the same three wherever a vehicle is written.
struct VehicleIdentityFields: View {
    @Binding var plate: String
    @Binding var brand: String
    @Binding var model: String
    /// Only where a company uses it.
    var capacity: Binding<String>?

    var body: some View {
        field("Matrícula", $plate, "vehicle.plate", 16).textInputAutocapitalization(.characters).autocorrectionDisabled()
        field("Marca", $brand, "vehicle.brand", 40).textInputAutocapitalization(.words)
        field("Modelo", $model, "vehicle.model", 40).textInputAutocapitalization(.words)
        if let capacity {
            field("Bultos que caben", Binding(get: { capacity.wrappedValue }, set: { capacity.wrappedValue = $0.filter { ("0"..."9").contains($0) } }), "vehicle.capacity", 4).keyboardType(.numberPad)
        }
    }

    private func field(_ label: LocalizedStringKey, _ value: Binding<String>, _ id: String, _ limit: Int) -> some View {
        HStack {
            Text(label)
            Spacer()
            TextField("—", text: Binding(get: { value.wrappedValue }, set: { value.wrappedValue = String($0.prefix(limit)) })).multilineTextAlignment(.trailing).foregroundStyle(Theme.ink).accessibilityIdentifier(id)
        }
    }
}

struct MemberVehicleView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var fleet: CompanyModel
    let member: CompanyMemberDto
    @State private var type = VehicleType.car
    @State private var plate = ""
    @State private var brand = ""
    @State private var name = ""
    @State private var capacity = ""
    @State private var saving = false

    private var types: [VehicleType] { VehicleType.allCases.filter { model.vehicleTypes.contains($0) || $0 == member.vehicle.type } }

    var body: some View {
        Form {
            Section("Tipo") {
                Picker("Tipo", selection: $type) { ForEach(types) { Label($0.label, systemImage: $0.icon).tag($0) } }
                    .pickerStyle(.inline).labelsHidden()
            }
            Section { VehicleIdentityFields(plate: $plate, brand: $brand, model: $name, capacity: $capacity) } footer: {
                Text("Lo pueden cambiar el gestor y el propio repartidor. Con una bici, la matrícula no hace falta.")
            }
        }
        .scrollContentBackground(.hidden).background(Theme.background)
        .safeAreaInset(edge: .bottom) {
            Button { Task { await save() } } label: { if saving { ProgressView().tint(Theme.onPrimary) } else { Text("Guardar") } }
                .buttonStyle(PrimaryButtonStyle()).disabled(saving).accessibilityIdentifier("member.save")
                .padding(.horizontal, 16).padding(.bottom, 8).background(Theme.background)
        }
        .navigationTitle(String(localized: "Vehículo de \(member.name)")).navigationBarTitleDisplayMode(.inline)
        .onAppear { let v = member.vehicle; type = v.type; plate = v.plate ?? ""; brand = v.brand ?? ""; name = v.model ?? ""; capacity = v.capacity.map(String.init) ?? "" }
    }

    private func save() async {
        saving = true
        defer { saving = false }
        let v = VehicleIdentity(type: type, plate: plate, brand: brand, model: name, capacity: Int(capacity).flatMap { $0 > 0 ? $0 : nil })
        if await fleet.perform({ try await model.backend.setVehicle(fleet.company.id, member: member.userId, vehicle: v) }) { await fleet.loadMembers(); dismiss() }
    }
}
