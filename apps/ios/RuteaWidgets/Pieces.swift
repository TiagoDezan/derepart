import SwiftUI
import WidgetKit

struct NextStop: View {
    let stop: RouteSnapshot.Stop

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Group {
                if let deadline = stop.deadline { Text("Antes de las \(deadline)").foregroundStyle(Theme.warnInk) }
                else if stop.urgent { Text("Urgente").foregroundStyle(Theme.warnInk) }
                else if let eta = stop.eta { Text("Próxima ≈ \(eta, style: .time)").foregroundStyle(Theme.softInk) }
                else { Text("Próxima").foregroundStyle(Theme.softInk) }
            }
            .font(.system(size: 12, weight: .bold)).lineLimit(1)
            Text(stop.street).font(.system(size: 17, weight: .heavy)).foregroundStyle(Theme.ink)
                .lineLimit(2).minimumScaleFactor(0.75).widgetAccentable()
            if !stop.town.isEmpty { Text(stop.town).font(.system(size: 13)).foregroundStyle(Theme.muted).lineLimit(1) }
        }
    }
}

/// Opens the driver's maps app on the next stop.
struct NavigateLink: View {
    var background: Color = Theme.primary
    var foreground: Color = Theme.onPrimary

    var body: some View {
        Link(destination: AppLink.navigate.url) {
            Label("Navegar", systemImage: "location.north.fill")
                .font(.system(size: 14, weight: .bold)).lineLimit(1).fixedSize()
                .padding(.horizontal, 14).padding(.vertical, 10)
                .foregroundStyle(foreground)
                .background(background, in: Capsule())
        }
    }
}

struct RouteBar: View {
    let progress: Double
    var track: Color = Theme.surface2
    var fill: Color = Theme.mint

    var body: some View {
        GeometryReader { g in
            ZStack(alignment: .leading) {
                Capsule().fill(track)
                if progress > 0 { Capsule().fill(fill).frame(width: max(8, g.size.width * progress)).widgetAccentable() }
            }
        }
        .frame(height: 8)
        .accessibilityHidden(true)
    }
}

struct ProgressRing: View {
    let route: RouteSnapshot
    let size: CGFloat

    var body: some View {
        ZStack {
            Circle().stroke(Theme.surface2, lineWidth: 5)
            Circle().trim(from: 0, to: route.progress).stroke(Theme.mint, style: StrokeStyle(lineWidth: 5, lineCap: .round))
                .rotationEffect(.degrees(-90)).widgetAccentable()
            Text(verbatim: "\(route.done)/\(route.total)").font(.system(size: 12, weight: .heavy)).foregroundStyle(Theme.ink)
                .minimumScaleFactor(0.6).padding(7).lineLimit(1)
        }
        .frame(width: size, height: size)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(route.done) de \(route.total) paradas")
    }
}
