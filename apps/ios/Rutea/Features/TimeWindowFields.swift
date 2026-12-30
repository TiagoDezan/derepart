import SwiftUI

/// "No antes de" and "Antes de": either one, or both for a slot.
struct TimeWindowFields: View {
    @Binding var window: TimeWindow

    /// The server refuses a slot that ends before it starts.
    static func valid(_ w: TimeWindow) -> Bool { w.start == nil || w.end == nil || w.start! < w.end! }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Franja horaria").font(.system(size: 13, weight: .bold)).foregroundStyle(Theme.muted)
            row("No antes de", "window.start", $window.start, 9)
            row("Antes de", "window.end", $window.end, 14)
            if !Self.valid(window) {
                Text("La hora final debe ser posterior a la inicial.").font(.system(size: 13)).foregroundStyle(Theme.warnInk)
            }
        }
    }

    private func row(_ label: LocalizedStringKey, _ id: String, _ value: Binding<String?>, _ hour: Int) -> some View {
        HStack {
            Toggle(isOn: Binding(get: { value.wrappedValue != nil }, set: { value.wrappedValue = $0 ? String(format: "%02d:00", hour) : nil })) {
                Text(label).font(.system(size: 15))
            }
            .tint(Theme.primary)
            .accessibilityIdentifier(id)
            if value.wrappedValue != nil {
                DatePicker("", selection: Binding(get: { Self.date(value.wrappedValue) }, set: { value.wrappedValue = Self.text($0) }), displayedComponents: .hourAndMinute)
                    .labelsHidden()
            }
        }
        .frame(minHeight: 40)
    }

    private static func date(_ s: String?) -> Date { DemoBackend.time(s) ?? .now }
    /// Always 24 h and Latin digits, whatever the phone uses.
    private static func text(_ d: Date) -> String {
        let c = Calendar.current.dateComponents([.hour, .minute], from: d)
        return String(format: "%02d:%02d", c.hour ?? 0, c.minute ?? 0)
    }
}
