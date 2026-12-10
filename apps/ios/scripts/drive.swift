// Prints the road between two points as "lat,lng" lines, to drive the simulator along it:
//   swift scripts/drive.swift 36.6237,-4.5003 36.6290,-4.4990 | xcrun simctl location <device> start --speed=12 -
import MapKit

let p = CommandLine.arguments.dropFirst().map { $0.split(separator: ",").compactMap { Double($0) } }.map { CLLocationCoordinate2D(latitude: $0[0], longitude: $0[1]) }
let r = MKDirections.Request()
r.source = MKMapItem(placemark: MKPlacemark(coordinate: p[0]))
r.destination = MKMapItem(placemark: MKPlacemark(coordinate: p[1]))
r.transportType = .automobile
MKDirections(request: r).calculate { res, error in
    guard let line = res?.routes.first?.polyline else { print(error as Any); exit(1) }
    var c = [CLLocationCoordinate2D](repeating: .init(), count: line.pointCount)
    line.getCoordinates(&c, range: NSRange(location: 0, length: line.pointCount))
    for x in c { print("\(x.latitude),\(x.longitude)") }
    exit(0)
}
RunLoop.main.run()
