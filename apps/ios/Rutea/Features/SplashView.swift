import SwiftUI

/// Opening animation: the route draws itself, a parcel travels along it and is "delivered"
/// into the Rutea pin, then the name appears. Studio NoobPerdido's glasses sit at the foot.
/// The background matches the launch screen (LaunchBackground), so there is no flash.
struct SplashView: View {
    var onFinish: () -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var start = Date()
    @State private var finished = false

    private static let duration: TimeInterval = 2.1

    var body: some View {
        TimelineView(.animation(paused: finished)) { context in
            let e = reduceMotion ? Self.duration : context.date.timeIntervalSince(start)
            content(elapsed: e)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Theme.background.ignoresSafeArea())
        .task {
            try? await Task.sleep(for: .seconds(reduceMotion ? 0.8 : Self.duration))
            finished = true
            onFinish()
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Rutea, de Studio NoobPerdido")
    }

    private func content(elapsed e: TimeInterval) -> some View {
        // Phases (seconds): route + parcel 0–0.95 · delivery 0.95–1.2 · pin pop 1.1–1.45 · name 1.15–1.6
        let travel = ease(clamp(e / 0.95))
        let drop = clamp((e - 0.95) / 0.25)
        let pop = clamp((e - 1.1) / 0.35)
        let name = ease(clamp((e - 1.15) / 0.45))

        return VStack(spacing: 0) {
            Spacer()
            ZStack {
                // Route, drawn behind the parcel.
                Self.route
                    .trim(from: 0, to: travel)
                    .stroke(Theme.primary.opacity(0.55), style: StrokeStyle(lineWidth: 4, lineCap: .round, dash: [1, 10]))
                    .opacity(1 - pop * 0.6)
                // Starting point.
                Circle().fill(Theme.primary.opacity(0.35)).frame(width: 12, height: 12).position(Self.p0)

                // Delivery ring.
                Circle()
                    .stroke(Theme.mint, lineWidth: 3)
                    .frame(width: 96, height: 96)
                    .scaleEffect(1 + pop * 0.7)
                    .opacity(pop > 0 ? (1 - pop) * 0.8 : 0)
                    .position(Self.pin)

                AppMark(size: 92)
                    .scaleEffect(1 + bump(pop) * 0.14)
                    .shadow(color: Theme.mint.opacity(0.25 + 0.35 * bump(pop)), radius: 18, y: 8)
                    .position(Self.pin)

                // Parcel.
                Image(systemName: "shippingbox.fill")
                    .font(.system(size: 30, weight: .bold))
                    .foregroundStyle(Theme.primary)
                    .rotationEffect(.degrees(Double(-18 * (1 - travel))))
                    .scaleEffect(1 - drop * 0.75)
                    .opacity(1 - drop)
                    .position(drop > 0 ? mix(Self.p2, Self.pin, ease(drop)) : Self.point(travel))
            }
            .frame(width: 300, height: 190)

            VStack(spacing: 6) {
                Text(verbatim: "Rutea").font(.system(size: 42, weight: .heavy)).foregroundStyle(Theme.ink)
                Text("Reparte más. Conduce menos.").font(.system(size: 16, weight: .medium)).foregroundStyle(Theme.muted)
            }
            .opacity(name)
            .offset(y: (1 - name) * 12)
            .padding(.top, 8)
            Spacer()

            VStack(spacing: 6) {
                Image("StudioMark").resizable().scaledToFit().frame(width: 72)
                Text(verbatim: "Studio NoobPerdido").font(.system(size: 12, weight: .semibold)).foregroundStyle(Theme.muted)
            }
            .opacity(0.35 + 0.65 * name)
            .padding(.bottom, 18)
        }
    }

    // MARK: - geometry (points inside the 300×190 scene)

    private static let p0 = CGPoint(x: 24, y: 160)
    private static let p1 = CGPoint(x: 70, y: 30)
    private static let p2 = CGPoint(x: 176, y: 104)
    private static let pin = CGPoint(x: 226, y: 92)

    private static func point(_ t: CGFloat) -> CGPoint {
        let u = 1 - t
        return CGPoint(x: u * u * p0.x + 2 * u * t * p1.x + t * t * p2.x,
                       y: u * u * p0.y + 2 * u * t * p1.y + t * t * p2.y)
    }

    private static var route: Path {
        var p = Path()
        p.move(to: p0)
        p.addQuadCurve(to: p2, control: p1)
        return p
    }

    private func clamp(_ x: Double) -> CGFloat { CGFloat(min(max(x, 0), 1)) }
    private func ease(_ t: CGFloat) -> CGFloat { t < 0.5 ? 4 * t * t * t : 1 - pow(-2 * t + 2, 3) / 2 }
    /// 0 → 1 → 0, for the pin's pop.
    private func bump(_ t: CGFloat) -> CGFloat { sin(t * .pi) }
    private func mix(_ a: CGPoint, _ b: CGPoint, _ t: CGFloat) -> CGPoint { CGPoint(x: a.x + (b.x - a.x) * t, y: a.y + (b.y - a.y) * t) }
}
