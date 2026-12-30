import SwiftUI

/// "Vehículo: Moto — Cambiar", on the plan.
struct VehicleCard: View {
    @EnvironmentObject var model: AppModel
    @State private var choosing = false

    var body: some View {
        let type = model.currentVehicle ?? .car
        Button { choosing = true } label: { ChoiceRow(icon: type.icon, title: "Vehículo", value: type.label) }
            .buttonStyle(.plain)
            .disabled(model.busy)
            .accessibilityIdentifier("vehicle.change")
            .sheet(isPresented: $choosing) { NavigationStack { VehicleView(closable: true) }.environmentObject(model) }
    }
}

/// What the driver goes in, and the size of the truck.
struct VehicleView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    var closable = false
    @State private var type = VehicleType.car
    @State private var height = ""
    @State private var width = ""
    @State private var length = ""
    @State private var weight = ""
    @State private var plate = ""
    @State private var brand = ""
    @State private var name = ""
    @State private var capacity = ""
    @State private var saving = false

    /// A type the server no longer offers stays visible while it is the driver's own.
    private var types: [VehicleType] { VehicleType.allCases.filter { model.vehicleTypes.contains($0) || $0 == model.vehicle?.type } }
    // Same limits as the server.
    private var valid: Bool {
        type != .truck || (ok(height, 1...5) && ok(width, 1...4) && ok(length, 2...30) && ok(weight, 0.5...100))
    }

    var body: some View {
        Form {
            Section {
                ForEach(types) { t in
                    Button { type = t } label: {
                        HStack(spacing: 12) {
                            Image(systemName: t.icon).font(.system(size: 17)).foregroundStyle(Theme.softInk).frame(width: 32)
                            Text(t.label).foregroundStyle(Theme.ink)
                            Spacer()
                            if type == t { Image(systemName: "checkmark").fontWeight(.semibold).foregroundStyle(Theme.primary) }
                        }
                        .frame(minHeight: 32)
                        .contentShape(Rectangle())
                    }
                    .accessibilityIdentifier("vehicle.\(t.rawValue)")
                    .accessibilityAddTraits(type == t ? .isSelected : [])
                }
            } footer: {
                Text("La ruta, los tiempos y el GPS de Rutea se calculan para este vehículo.")
            }
            Section { VehicleIdentityFields(plate: $plate, brand: $brand, model: $name, capacity: model.companies.isEmpty ? nil : $capacity) } footer: {
                Text(model.companies.isEmpty ? "Es opcional: no cambia la ruta." : "Es opcional: no cambia la ruta. Tu empresa también lo ve.")
            }
            if type == .truck {
                Section {
                    size("Altura", $height, "m", 1...5).accessibilityIdentifier("truck.height")
                    size("Anchura", $width, "m", 1...4)
                    size("Longitud", $length, "m", 2...30)
                    size("Peso total", $weight, "t", 0.5...100)
                } header: { Text("Medidas del camión") } footer: {
                    Text("Con la carga incluida. Lo que dejes vacío se calcula con las medidas de un camión grande.")
                }
                Section {
                    Label("Los límites de altura y peso salen de OpenStreetMap y pueden faltar o estar anticuados. Respeta siempre las señales.", systemImage: "exclamationmark.triangle.fill")
                    Label("Waze, Google Maps y Apple Maps te guían como a un coche. Para el camión, usa el GPS de Rutea.", systemImage: "location.north.fill")
                }
                .font(.footnote).foregroundStyle(Theme.warnInk)
            }
        }
        .aboveMenu(!closable)
        .scrollContentBackground(.hidden)
        .background(Theme.background)
        .navigationTitle("Vehículo")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if closable { ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } } }
            ToolbarItem(placement: .confirmationAction) {
                Button("Guardar") { Task { await save() } }
                    .disabled(saving || !valid)
                    .accessibilityIdentifier("vehicle.save")
            }
        }
        .onAppear {
            guard let v = model.vehicle else { return }
            type = v.type
            plate = v.plate ?? ""; brand = v.brand ?? ""; name = v.model ?? ""; capacity = v.capacity.map(String.init) ?? ""
            height = text(v.truck?.heightM); width = text(v.truck?.widthM); length = text(v.truck?.lengthM); weight = text(v.truck?.weightT)
        }
    }

    private func size(_ label: LocalizedStringKey, _ value: Binding<String>, _ unit: String, _ range: ClosedRange<Double>) -> some View {
        HStack {
            Text(label)
            Spacer()
            TextField("—", text: value).keyboardType(.decimalPad).multilineTextAlignment(.trailing).frame(maxWidth: 90)
                .foregroundStyle(ok(value.wrappedValue, range) ? Theme.ink : .red)
            Text(unit).foregroundStyle(Theme.muted)
        }
    }

    private func number(_ s: String) -> Double? { Double(s.replacingOccurrences(of: ",", with: ".").trimmingCharacters(in: .whitespaces)) }
    private func text(_ d: Double?) -> String { d.map { $0.formatted(.number.precision(.fractionLength(0...2)).grouping(.never)) } ?? "" }
    private func ok(_ s: String, _ range: ClosedRange<Double>) -> Bool { s.nilIfEmpty == nil || number(s).map(range.contains) == true }

    private func save() async {
        saving = true
        defer { saving = false }
        var v = model.vehicle ?? VehicleDto(name: String(localized: "Mi vehículo"))
        v.type = type
        v.plate = plate; v.brand = brand; v.model = name; v.capacity = Int(capacity).flatMap { $0 > 0 ? $0 : nil }
        if type == .truck { v.truck = TruckSize(heightM: number(height), widthM: number(width), lengthM: number(length), weightT: number(weight)) }
        if await model.saveVehicle(v) { dismiss() }
    }
}
