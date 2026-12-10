import SwiftUI
import WidgetKit

@main
struct RuteaWidgetsBundle: WidgetBundle {
    var body: some Widget {
        RouteWidget()
        RouteLiveActivity()
    }
}

struct RouteEntry: TimelineEntry {
    let date: Date
    let route: RouteSnapshot?
}

/// The app reloads the timeline on every change of the route, so one entry is enough.
struct RouteProvider: TimelineProvider {
    func placeholder(in context: Context) -> RouteEntry { RouteEntry(date: .now, route: .sample) }
    func getSnapshot(in context: Context, completion: @escaping (RouteEntry) -> Void) {
        completion(RouteEntry(date: .now, route: RouteSnapshot.load() ?? (context.isPreview ? .sample : nil)))
    }
    func getTimeline(in context: Context, completion: @escaping (Timeline<RouteEntry>) -> Void) {
        completion(Timeline(entries: [RouteEntry(date: .now, route: RouteSnapshot.load())], policy: .never))
    }
}

struct RouteWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "RouteWidget", provider: RouteProvider()) { entry in
            RouteWidgetView(route: entry.route)
                .containerBackground(Theme.surface, for: .widget)
                .widgetURL((entry.route == nil ? AppLink.scan : .route).url)
        }
        .configurationDisplayName("Ruta de hoy")
        .description("La próxima parada y cuántas te quedan.")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge, .accessoryRectangular, .accessoryCircular, .accessoryInline])
    }
}

struct RouteWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let route: RouteSnapshot?

    var body: some View {
        switch family {
        case .accessoryInline: inline
        case .accessoryCircular: circular
        case .accessoryRectangular: rectangular
        case .systemSmall: small
        case .systemLarge: large
        default: medium
        }
    }

    // MARK: - Home screen

    @ViewBuilder private var small: some View {
        if let r = route {
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    ProgressRing(route: r, size: 46)
                    Spacer()
                    AppMark(size: 26)
                }
                Spacer(minLength: 0)
                headline(r)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        } else { empty }
    }

    @ViewBuilder private var medium: some View {
        if let r = route {
            VStack(alignment: .leading, spacing: 8) {
                top(r)
                Spacer(minLength: 0)
                HStack(alignment: .bottom, spacing: 12) {
                    headline(r)
                    Spacer(minLength: 0)
                    if r.phase == .driving { NavigateLink() }
                }
            }
        } else { empty }
    }

    @ViewBuilder private var large: some View {
        if let r = route {
            VStack(alignment: .leading, spacing: 12) {
                top(r)
                HStack(alignment: .bottom, spacing: 12) {
                    headline(r)
                    Spacer(minLength: 0)
                    if r.phase == .driving { NavigateLink() }
                }
                .padding(12)
                .background(Theme.soft, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                if !r.upcoming.isEmpty {
                    Text("Después").font(.system(size: 12, weight: .bold)).foregroundStyle(Theme.muted)
                    ForEach(Array(r.upcoming.enumerated()), id: \.offset) { i, s in
                        if i > 0 { Divider() }
                        HStack {
                            VStack(alignment: .leading, spacing: 1) {
                                Text(s.street).font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.ink)
                                Text(s.town).font(.system(size: 12)).foregroundStyle(Theme.muted)
                            }
                            .lineLimit(1)
                            Spacer()
                            if let eta = s.eta { Text("≈ \(eta, style: .time)").font(.system(size: 12, weight: .semibold)).foregroundStyle(Theme.muted) }
                        }
                    }
                }
                Spacer(minLength: 0)
            }
        } else { empty }
    }

    private func top(_ r: RouteSnapshot) -> some View {
        VStack(spacing: 7) {
            HStack(spacing: 8) {
                AppMark(size: 22)
                Text("\(r.done) de \(r.total) paradas").font(.system(size: 13, weight: .bold)).foregroundStyle(Theme.ink)
                Spacer()
                if r.phase == .driving, let end = r.end {
                    Text("Fin ≈ \(end, style: .time)").font(.system(size: 12, weight: .semibold)).foregroundStyle(Theme.muted)
                }
            }
            RouteBar(progress: r.progress)
        }
    }

    @ViewBuilder private func headline(_ r: RouteSnapshot) -> some View {
        switch r.phase {
        case .driving:
            if let s = r.next { NextStop(stop: s) }
        case .planning:
            VStack(alignment: .leading, spacing: 2) {
                Text("\(r.total) paradas").font(.system(size: 17, weight: .heavy)).foregroundStyle(Theme.ink)
                Text("Lista para empezar").font(.system(size: 13)).foregroundStyle(Theme.muted)
            }
        case .finished:
            VStack(alignment: .leading, spacing: 2) {
                Text("¡Ruta terminada!").font(.system(size: 17, weight: .heavy)).foregroundStyle(Theme.ink)
                Text("\(r.total) paradas").font(.system(size: 13)).foregroundStyle(Theme.muted)
            }
        }
    }

    private var empty: some View {
        VStack(alignment: .leading, spacing: 4) {
            AppMark(size: 34)
            Spacer(minLength: 0)
            Text("Sin ruta").font(.system(size: 17, weight: .heavy)).foregroundStyle(Theme.ink)
            Label("Escanear etiquetas", systemImage: "viewfinder").font(.system(size: 13, weight: .semibold)).foregroundStyle(Theme.primary)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    }

    // MARK: - Lock Screen

    private var inline: some View {
        Group {
            if let r = route, r.phase == .driving, let s = r.next {
                Label("\(r.remaining) · \(s.street)", systemImage: "shippingbox.fill")
            } else if let r = route {
                Label("\(r.done) de \(r.total) paradas", systemImage: "shippingbox.fill")
            } else {
                Label("Sin ruta", systemImage: "shippingbox")
            }
        }
    }

    private var circular: some View {
        Gauge(value: route?.progress ?? 0) {
            Image(systemName: "shippingbox.fill")
        } currentValueLabel: {
            if let r = route { Text("\(r.remaining)") } else { Image(systemName: "viewfinder") }
        }
        .gaugeStyle(.accessoryCircularCapacity)
        .accessibilityLabel(route.map { Text("Quedan \($0.remaining)") } ?? Text("Sin ruta"))
    }

    @ViewBuilder private var rectangular: some View {
        if let r = route {
            VStack(alignment: .leading, spacing: 2) {
                if r.phase == .driving, let s = r.next {
                    Text(s.street).font(.headline).widgetAccentable().lineLimit(1)
                    Text(s.town).font(.caption).lineLimit(1)
                } else {
                    Text(r.phase == .finished ? "¡Ruta terminada!" : "Lista para empezar").font(.headline).widgetAccentable().lineLimit(1)
                }
                HStack(spacing: 6) {
                    Gauge(value: r.progress) { EmptyView() }.gaugeStyle(.accessoryLinearCapacity)
                    Text(verbatim: "\(r.done)/\(r.total)").font(.caption2.bold())
                }
            }
        } else {
            Label("Sin ruta", systemImage: "shippingbox").font(.headline)
        }
    }
}

extension RouteSnapshot {
    /// Shown in the widget gallery.
    static let sample = RouteSnapshot(
        phase: .driving, total: 12, done: 5,
        next: Stop(street: "Calle San Miguel, 15", town: "Torremolinos", eta: .now.addingTimeInterval(480)),
        upcoming: [Stop(street: "Avenida Palma de Mallorca, 20", town: "Torremolinos", eta: .now.addingTimeInterval(960)),
                   Stop(street: "Avenida Antonio Machado, 30", town: "Benalmádena", eta: .now.addingTimeInterval(1800)),
                   Stop(street: "Paseo Marítimo Rey de España, 1", town: "Fuengirola", eta: .now.addingTimeInterval(3000))],
        end: .now.addingTimeInterval(7200))
}
