import MapKit
import SwiftUI

/// Everyone who is on the road for the company and lets it be seen.
struct LiveMapView: View {
    @ObservedObject var fleet: CompanyModel
    @State private var camera: MapCameraPosition = .automatic

    private var active: [RouteSummaryDto] { fleet.routes.filter { $0.status == .in_progress } }
    private func position(_ r: RouteSummaryDto) -> DriverPositionDto? { fleet.positions.first { $0.routeId == r.id } }

    var body: some View {
        MapWithSheet(camera: $camera) {
            ForEach(active) { r in
                if let d = fleet.details[r.id] { RoadAhead(route: d, color: fleet.color(r.driver?.id)) }
            }
            ForEach(fleet.positions, id: \.driver.id) { p in DriverMark(position: p, color: fleet.color(p.driver.id)) }
        } sheet: {
            RowCard {
                ForEach(active) { r in
                    let p = position(r)
                    NavigationLink { if let d = r.driver { FollowDriverView(fleet: fleet, id: d.id, routeId: r.id) } } label: {
                        InfoRow(title: r.driver?.name ?? r.name, detail: [fleet.details[r.id]?.current?.line1, p.map { Fmt.ago($0.date) } ?? String(localized: "Sin ubicación")].compactMap { $0 }.joined(separator: " · ")) {
                            Avatar(name: r.driver?.name ?? "–", color: fleet.color(r.driver?.id))
                        } trail: { Pill(text: "\(r.closed)/\(r.deliveriesTotal)", background: Theme.soft, foreground: Theme.softInk) }
                    }
                    .buttonStyle(.plain).disabled(p == nil).accessibilityIdentifier("live.driver")
                    if r.id != active.last?.id { RowLine() }
                }
            }
            Footnote("Solo aparecen quienes aceptaron compartir su ubicación y mientras hacen una ruta de la empresa.")
        }
        .navigationTitle("Mapa en vivo")
        .polling(every: 20) {
            await fleet.loadPositions()
            await fleet.loadRoutes()
            await fleet.loadDetails(active.map(\.id))
        }
    }
}

/// One driver: the way ahead, the next stop and when they were last seen.
struct FollowDriverView: View {
    @ObservedObject var fleet: CompanyModel
    let id: String
    let routeId: String
    @State private var camera: MapCameraPosition = .automatic
    @State private var checked = false

    private var member: CompanyMemberDto? { fleet.members.first { $0.userId == id } }
    private var position: DriverPositionDto? { fleet.positions.first { $0.driver.id == id } }
    private var route: RouteDto? { fleet.details[routeId] }

    var body: some View {
        MapWithSheet(camera: $camera) {
            if let r = route {
                RoadAhead(route: r, color: fleet.color(id))
                ForEach(Array(r.ordered.enumerated()), id: \.element.id) { i, d in
                    if let c = d.coordinate { Annotation(d.line1, coordinate: c) { StopDot(number: d.sequence ?? i + 1, status: d.status, priority: d.priority, current: d.id == r.current?.id) }.annotationTitles(.hidden) }
                }
            }
            if let p = position { DriverMark(position: p, color: fleet.color(id)) }
        } sheet: {
            RowCard {
                InfoRow(title: member?.name ?? "", detail: [member?.vehicle.name, member?.vehicle.plate?.nilIfEmpty].compactMap { $0 }.joined(separator: " · ")) { Avatar(name: member?.name ?? "", color: fleet.color(id)) } trail: {
                    if position?.isLive == true { Pill(text: String(localized: "En directo"), background: Theme.soft, foreground: Theme.softInk) }
                }
                if let r = route {
                    RowLine()
                    VStack(alignment: .leading, spacing: 8) {
                        Text(r.summary.progressText).font(.system(size: 13)).foregroundStyle(Theme.muted)
                        ProgressLine(value: r.summary.progress, color: fleet.color(id))
                    }
                    .padding(14)
                    if let next = r.current {
                        RowLine()
                        InfoRow(icon: "shippingbox.fill", title: String(localized: "Próxima: \(next.line1)"),
                                detail: [next.sequence.map { String(localized: "Parada \($0)") }, next.etaAt.flatMap(Fmt.parse).map { String(localized: "llega sobre las \(Fmt.time($0))") }].compactMap { $0 }.joined(separator: " · ")) {}
                    }
                }
                RowLine()
                TimelineView(.periodic(from: .now, by: 5)) { _ in
                    InfoRow(icon: "clock", title: String(localized: "Última posición"), detail: position.map { Fmt.ago($0.date) } ?? (checked ? String(localized: "Sin ubicación") : "…")) {}
                }
            }
            Footnote("Se ve solo mientras hace una ruta de la empresa. \(member?.name ?? "") puede dejar de compartir cuando quiera.")
        }
        .navigationTitle(member?.name ?? "")
        .polling(every: 15) {
            let first = !checked
            await fleet.loadPositions()
            await fleet.loadDetails([routeId])
            checked = true
            if first, let p = position { camera = .region(.init(center: p.coordinate, latitudinalMeters: 5000, longitudinalMeters: 5000)) }
        }
    }
}

/// The map fills the screen and the cards stay below, scrolling when there are many.
struct MapWithSheet<Marks: MapContent, Sheet: View>: View {
    @EnvironmentObject var model: AppModel
    @Binding var camera: MapCameraPosition
    @MapContentBuilder var marks: Marks
    @ViewBuilder var sheet: Sheet
    @State private var height: CGFloat = 200

    var body: some View {
        Map(position: $camera) { marks }
            .mapStyle(.standard(pointsOfInterest: .excludingAll))
            .safeAreaInset(edge: .bottom) {
                ScrollView {
                    VStack(spacing: 10) { sheet }.padding(16)
                        .background(GeometryReader { g in Color.clear.onChange(of: g.size.height, initial: true) { _, h in height = h } })
                }
                .scrollBounceBehavior(.basedOnSize)
                .frame(height: min(height, 360))
                .background(Theme.background, in: UnevenRoundedRectangle(topLeadingRadius: 26, topTrailingRadius: 26))
                .background(Theme.background.padding(.top, 60).ignoresSafeArea())
            }
            .navigationBarTitleDisplayMode(.inline)
            .onAppear { model.hideTabBar = true }
    }
}

/// Dashed from here to the last stop.
struct RoadAhead: MapContent {
    let route: RouteDto
    let color: Color
    var body: some MapContent {
        let done = route.ordered.last { !$0.status.isOpen }?.coordinate ?? route.start.coordinate
        MapPolyline(coordinates: ([done] + route.ordered.filter(\.status.isOpen).map(\.coordinate)).compactMap { $0 })
            .stroke(color, style: StrokeStyle(lineWidth: 4, lineCap: .round, lineJoin: .round, dash: [2, 9]))
    }
}

struct DriverMark: MapContent {
    let position: DriverPositionDto
    let color: Color
    var body: some MapContent {
        Annotation(position.driver.name, coordinate: position.coordinate) {
            Avatar(name: position.driver.name, color: color, size: 40)
                .overlay(Circle().stroke(.white, lineWidth: 3))
                .background(Circle().fill(color.opacity(0.2)).padding(-12))
                .opacity(position.isLive ? 1 : 0.6)
                .accessibilityHidden(false).accessibilityLabel(position.driver.name)
        }
    }
}
