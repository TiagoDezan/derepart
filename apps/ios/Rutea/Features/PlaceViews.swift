import MapKit
import SwiftUI

/// Suggestions under a text field while the driver types.
struct PlaceSuggestionList: View {
    @ObservedObject var places: PlaceSearch
    var onPick: (FoundPlace) -> Void
    @State private var resolving: String?

    var body: some View {
        VStack(spacing: 0) {
            ForEach(places.suggestions) { s in
                Button {
                    Task {
                        resolving = s.id
                        let found = await places.resolve(s)
                        resolving = nil
                        if let found { onPick(found) }
                    }
                } label: {
                    HStack {
                        PlaceRow(title: s.title, subtitle: s.subtitle)
                        if resolving == s.id { ProgressView() }
                    }
                    .padding(.horizontal, 12).padding(.vertical, 10)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled(resolving != nil)
                .accessibilityIdentifier("place.suggestion")
                if s.id != places.suggestions.last?.id { Divider().padding(.leading, 44) }
            }
        }
        .background(Theme.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(Theme.line))
    }
}

struct PlaceRow: View {
    let title: String
    let subtitle: String

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: "mappin.circle.fill").font(.system(size: 20)).foregroundStyle(Theme.primary)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.ink)
                if !subtitle.isEmpty { Text(subtitle).font(.system(size: 13)).foregroundStyle(Theme.muted) }
            }
            .lineLimit(2).multilineTextAlignment(.leading)
            Spacer(minLength: 0)
        }
    }
}

/// The map moves under a fixed pin: easier than dragging a small marker with one thumb.
struct PointPickerView: View {
    @Environment(\.dismiss) private var dismiss
    let start: CLLocationCoordinate2D
    var onPick: (CLLocationCoordinate2D) -> Void
    @State private var center: CLLocationCoordinate2D?

    var body: some View {
        NavigationStack {
            Map(initialPosition: .region(MKCoordinateRegion(center: start, latitudinalMeters: 500, longitudinalMeters: 500))) { UserAnnotation() }
                .mapStyle(.hybrid)
                .mapControls { MapUserLocationButton(); MapCompass(); MapScaleView() }
                .onMapCameraChange(frequency: .continuous) { center = $0.region.center }
                .overlay {
                    // The tip of the pin, not its middle, marks the spot.
                    Image(systemName: "mappin").font(.system(size: 44, weight: .bold)).foregroundStyle(Theme.mint)
                        .shadow(color: .black.opacity(0.6), radius: 4, y: 2)
                        .alignmentGuide(VerticalAlignment.center) { $0[.bottom] }
                        .allowsHitTesting(false)
                        .accessibilityHidden(true)
                }
                .safeAreaInset(edge: .bottom) {
                    VStack(spacing: 10) {
                        Text("Mueve el mapa hasta que el marcador quede en el punto de entrega.")
                            .font(.system(size: 14)).foregroundStyle(Theme.muted).multilineTextAlignment(.center)
                        Button("Usar este punto") { onPick(center ?? start); dismiss() }
                            .buttonStyle(PrimaryButtonStyle())
                            .accessibilityIdentifier("point.use")
                    }
                    .padding(16)
                    .background(Theme.surface)
                }
                .navigationTitle("Punto de entrega")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } } }
        }
        .interactiveDismissDisabled()
    }
}
