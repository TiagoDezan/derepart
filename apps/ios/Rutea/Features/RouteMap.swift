import MapKit
import SwiftUI

/// Route on a map: numbered stops, the planned line and the driver's position.
struct RouteMap: View {
    let route: RouteDto
    var highlight: String?
    @Binding var position: MapCameraPosition
    var interactive = true
    /// The road to the next stop while the GPS guides.
    var guide: [CLLocationCoordinate2D] = []
    /// Set while the camera looks where the driver goes: the position is an arrow pointing up.
    var driver: CLLocationCoordinate2D?

    var body: some View {
        Map(position: $position, interactionModes: interactive ? .all : []) {
            if let driver {
                Annotation("", coordinate: driver, anchor: .center) {
                    Image(systemName: "location.north.fill").font(.system(size: 24, weight: .heavy)).foregroundStyle(.white)
                        .frame(width: 48, height: 48)
                        .background(Color(hex: 0x1D6FF2), in: Circle())
                        .overlay(Circle().stroke(.white, lineWidth: 4))
                        .shadow(color: .black.opacity(0.35), radius: 5, y: 2)
                }
            } else {
                UserAnnotation()
            }
            if !line.isEmpty {
                MapPolyline(coordinates: line)
                    .stroke(Theme.primary.opacity(guide.isEmpty ? 1 : 0.3), style: StrokeStyle(lineWidth: guide.isEmpty ? 6 : 4, lineCap: .round, lineJoin: .round))
            }
            if !guide.isEmpty {
                MapPolyline(coordinates: guide)
                    .stroke(Color(hex: 0x1D6FF2), style: StrokeStyle(lineWidth: 9, lineCap: .round, lineJoin: .round))
            }
            ForEach(Array(route.ordered.enumerated()), id: \.element.id) { idx, d in
                if let c = d.coordinate {
                    Annotation(d.line1, coordinate: c, anchor: .center) {
                        StopDot(number: d.sequence ?? idx + 1, status: d.status, priority: d.priority, current: d.id == highlight)
                    }
                    .annotationTitles(.hidden)
                }
            }
        }
        .mapStyle(.standard(pointsOfInterest: .excludingAll, showsTraffic: !guide.isEmpty))
        .mapControls { if interactive { MapScaleView() } }
    }

    /// The server's road geometry when there is one; otherwise straight legs between open stops.
    private var line: [CLLocationCoordinate2D] {
        if let g = route.plan?.geometry, !g.isEmpty { return Polyline.decode(g) }
        guard route.isOptimized else { return [] }
        var pts: [CLLocationCoordinate2D] = []
        if let lat = route.start.lat, let lng = route.start.lng { pts.append(.init(latitude: lat, longitude: lng)) }
        pts += route.ordered.compactMap(\.coordinate)
        return pts
    }

    static func overview(_ route: RouteDto) -> MapCameraPosition {
        let coords = route.deliveries.compactMap(\.coordinate)
        guard !coords.isEmpty else { return .userLocation(fallback: .automatic) }
        var rect = MKMapRect.null
        for c in coords {
            let p = MKMapPoint(c)
            rect = rect.union(MKMapRect(x: p.x, y: p.y, width: 0.1, height: 0.1))
        }
        let pad = max(rect.width, rect.height) * 0.25 + 2000
        return .rect(rect.insetBy(dx: -pad, dy: -pad))
    }
}

struct StopDot: View {
    let number: Int
    let status: DeliveryStatus
    let priority: Priority
    var current = false

    var body: some View {
        Text("\(number)")
            .font(.system(size: current ? 15 : 12, weight: .heavy))
            .foregroundStyle(fg)
            .frame(width: current ? 36 : 26, height: current ? 36 : 26)
            .background(bg, in: Circle())
            .overlay(Circle().stroke(current ? Color(hex: 0x0E1A1F) : .white, lineWidth: current ? 3 : 2))
            .shadow(color: .black.opacity(0.2), radius: 2, y: 1)
    }

    private var bg: Color {
        if current { return Theme.mint }
        switch status {
        case .delivered: return Color(hex: 0x12805C)
        case .failed: return Color(hex: 0xC42B1C)
        case .skipped: return Color(hex: 0x9AA5A1)
        default: return priority == .urgent ? Color(hex: 0xB45309) : Color(hex: 0x0B7A55)
        }
    }

    private var fg: Color { current ? Theme.onMint : .white }
}
