import ActivityKit
import SwiftUI
import WidgetKit

/// The route in progress on the Lock Screen and in the Dynamic Island, also while the driver is in Maps or Waze.
struct RouteLiveActivity: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: RouteActivityAttributes.self) { context in
            // Always dark: the system resolves the tint once, so one that follows light/dark ends up against the wrong text.
            LockScreenRoute(route: context.state)
                .environment(\.colorScheme, .dark)
                .activityBackgroundTint(Color(hex: 0x141B20))
                .activitySystemActionForegroundColor(Color(hex: 0xF1F5F4))
                .widgetURL(AppLink.route.url)
        } dynamicIsland: { context in
            let r = context.state
            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    AppMark(size: 38).padding(.leading, 4)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    VStack(alignment: .trailing, spacing: 0) {
                        Text(verbatim: "\(r.done)/\(r.total)").font(.system(size: 18, weight: .heavy)).foregroundStyle(Theme.mint)
                        if let eta = r.next?.eta { Text("≈ \(eta, style: .time)").font(.system(size: 12, weight: .semibold)).foregroundStyle(.white.opacity(0.7)) }
                    }
                    .fixedSize()
                    .padding(.trailing, 4)
                }
                DynamicIslandExpandedRegion(.center) {
                    VStack(alignment: .leading, spacing: 1) {
                        Text(r.next?.street ?? String(localized: "¡Ruta terminada!")).font(.system(size: 16, weight: .bold)).foregroundStyle(.white)
                        if let s = r.next { Text(s.town).font(.system(size: 13)).foregroundStyle(.white.opacity(0.7)) }
                    }
                    .lineLimit(1).minimumScaleFactor(0.8)
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    HStack(spacing: 12) {
                        RouteBar(progress: r.progress, track: .white.opacity(0.2), fill: Theme.mint)
                        if r.phase == .driving { NavigateLink(background: Theme.mint, foreground: Theme.onMint) }
                    }
                    .padding(.horizontal, 4).padding(.top, 4)
                }
            } compactLeading: {
                Image(systemName: "shippingbox.fill").foregroundStyle(Theme.mint)
            } compactTrailing: {
                Text(verbatim: "\(r.done)/\(r.total)").font(.system(size: 14, weight: .bold)).foregroundStyle(Theme.mint)
                    .accessibilityLabel("\(r.done) de \(r.total) paradas")
            } minimal: {
                Text(verbatim: "\(r.remaining)").font(.system(size: 14, weight: .heavy)).foregroundStyle(Theme.mint)
                    .accessibilityLabel("Quedan \(r.remaining)")
            }
            .widgetURL(AppLink.route.url)
            .keylineTint(Theme.mint)
        }
    }
}

private struct LockScreenRoute: View {
    let route: RouteSnapshot

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                AppMark(size: 22)
                Text("\(route.done) de \(route.total) paradas").font(.system(size: 13, weight: .bold)).foregroundStyle(Theme.ink)
                Spacer()
                if route.phase == .driving, let end = route.end {
                    Text("Fin ≈ \(end, style: .time)").font(.system(size: 12, weight: .semibold)).foregroundStyle(Theme.muted)
                }
            }
            RouteBar(progress: route.progress, track: .white.opacity(0.15))
            if route.phase == .driving, let s = route.next {
                HStack(alignment: .bottom, spacing: 12) {
                    NextStop(stop: s)
                    Spacer(minLength: 0)
                    NavigateLink()
                }
            } else {
                Label("¡Ruta terminada!", systemImage: "checkmark.seal.fill").font(.system(size: 18, weight: .heavy)).foregroundStyle(Theme.success)
            }
        }
        .padding(16)
    }
}
