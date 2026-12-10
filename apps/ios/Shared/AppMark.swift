import SwiftUI

/// The Rutea mark: Derepart's pin with a parcel inside, on mint.
struct AppMark: View {
    var size: CGFloat = 64
    var body: some View {
        RoundedRectangle(cornerRadius: size * 0.225, style: .continuous)
            .fill(Theme.mint)
            .frame(width: size, height: size)
            .overlay(PinShape().fill(Color(hex: 0x0E1A1F)).padding(size * 0.12))
            .overlay(BoxShape().fill(Theme.mint).padding(size * 0.12))
            .accessibilityHidden(true)
    }
}

struct PinShape: Shape {
    func path(in rect: CGRect) -> Path {
        let s = min(rect.width, rect.height) / 100
        func p(_ x: CGFloat, _ y: CGFloat) -> CGPoint { CGPoint(x: rect.minX + x * s, y: rect.minY + y * s) }
        var path = Path()
        path.move(to: p(50, 8))
        path.addCurve(to: p(17, 40), control1: p(31, 8), control2: p(17, 22))
        path.addCurve(to: p(50, 92), control1: p(17, 63), control2: p(50, 92))
        path.addCurve(to: p(83, 40), control1: p(50, 92), control2: p(83, 63))
        path.addCurve(to: p(50, 8), control1: p(83, 22), control2: p(69, 8))
        return path
    }
}

struct BoxShape: Shape {
    func path(in rect: CGRect) -> Path {
        let s = min(rect.width, rect.height) / 100
        func p(_ x: CGFloat, _ y: CGFloat) -> CGPoint { CGPoint(x: rect.minX + x * s, y: rect.minY + y * s) }
        var path = Path()
        path.addLines([p(35, 32), p(50, 24.5), p(65, 32), p(65, 48), p(50, 55.5), p(35, 48)])
        path.closeSubpath()
        return path
    }
}
