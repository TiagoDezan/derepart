import SwiftUI
import UIKit

/// Rutea colors. Light = "Dirección A", dark = "Dirección B" (noche, alto contraste).
enum Theme {
    static let mint = Color(hex: 0x3DDC97)
    static let onMint = Color(hex: 0x05130C)

    static let background = dynamic(light: 0xF4F6F5, dark: 0x0A0F12)
    static let surface = dynamic(light: 0xFFFFFF, dark: 0x141B20)
    static let surface2 = dynamic(light: 0xEEF1F0, dark: 0x1B242A)
    static let ink = dynamic(light: 0x0E1A1F, dark: 0xF1F5F4)
    static let muted = dynamic(light: 0x5A6670, dark: 0x93A1A8)
    static let line = dynamic(light: 0xE3E8E6, dark: 0x222C33)
    /// Main action color: deep green on light (white text), mint on dark (dark text).
    static let primary = dynamic(light: 0x0B7A55, dark: 0x3DDC97)
    static let onPrimary = dynamic(light: 0xFFFFFF, dark: 0x05130C)
    static let soft = dynamic(light: 0xDDF7EB, dark: 0x12301F)
    static let softInk = dynamic(light: 0x0B7A55, dark: 0x3DDC97)
    static let success = dynamic(light: 0x12805C, dark: 0x3DDC97)
    static let onSuccess = dynamic(light: 0xFFFFFF, dark: 0x05130C)
    static let danger = dynamic(light: 0xC42B1C, dark: 0xFCA5A5)
    static let dangerSoft = dynamic(light: 0xFFFFFF, dark: 0x2A1414)
    static let warnBg = dynamic(light: 0xFEF3C7, dark: 0x3A2A06)
    static let warnInk = dynamic(light: 0x92400E, dark: 0xFCD34D)
    static let userBlue = Color(hex: 0x1D4ED8)

    static func dynamic(light: UInt32, dark: UInt32) -> Color {
        Color(UIColor { $0.userInterfaceStyle == .dark ? UIColor(hex: dark) : UIColor(hex: light) })
    }
}

extension UIColor {
    convenience init(hex: UInt32, alpha: CGFloat = 1) {
        self.init(red: CGFloat((hex >> 16) & 0xFF) / 255, green: CGFloat((hex >> 8) & 0xFF) / 255,
                  blue: CGFloat(hex & 0xFF) / 255, alpha: alpha)
    }
}

extension Color {
    init(hex: UInt32) { self.init(uiColor: UIColor(hex: hex)) }
}

/// Card container used across the app.
struct Card<Content: View>: View {
    var padding: CGFloat = 16
    @ViewBuilder var content: Content
    var body: some View {
        content
            .padding(padding)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Theme.surface, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).stroke(Theme.line, lineWidth: 1))
    }
}

struct PrimaryButtonStyle: ButtonStyle {
    var color: Color = Theme.primary
    var foreground: Color = Theme.onPrimary
    var height: CGFloat = 56
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(size: 17, weight: .bold))
            .frame(maxWidth: .infinity, minHeight: height)
            .foregroundStyle(foreground)
            .background(color, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            .opacity(configuration.isPressed ? 0.85 : 1)
            .scaleEffect(configuration.isPressed ? 0.98 : 1)
    }
}

struct SecondaryButtonStyle: ButtonStyle {
    var height: CGFloat = 44
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(size: 15, weight: .semibold))
            .frame(maxWidth: .infinity, minHeight: height)
            .foregroundStyle(Theme.ink)
            .background(Theme.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Theme.line, lineWidth: 1))
            .opacity(configuration.isPressed ? 0.7 : 1)
    }
}

struct Pill: View {
    let text: String
    var background: Color = Theme.surface2
    var foreground: Color = Theme.ink
    var body: some View {
        Text(text)
            .font(.system(size: 13, weight: .bold))
            .padding(.horizontal, 10).padding(.vertical, 6)
            .foregroundStyle(foreground)
            .background(background, in: Capsule())
    }
}
