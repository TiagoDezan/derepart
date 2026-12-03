// Renders the Rutea app icon (light, dark, tinted) as 1024×1024 PNGs.
// Usage: swift scripts/make_icon.swift Rutea/Resources/Assets.xcassets/AppIcon.appiconset
import CoreGraphics
import Foundation
import ImageIO
import UniformTypeIdentifiers

func rgb(_ hex: UInt32, _ a: CGFloat = 1) -> CGColor {
    CGColor(srgbRed: CGFloat((hex >> 16) & 0xFF) / 255, green: CGFloat((hex >> 8) & 0xFF) / 255, blue: CGFloat(hex & 0xFF) / 255, alpha: a)
}

struct Palette { let bg: CGColor; let pin: CGColor; let box: CGColor; let shadow: Bool; let tape: Bool }

let size = 1024
let scale: CGFloat = CGFloat(size) * 0.82 / 100
let offset: CGFloat = CGFloat(size) * 0.09

func p(_ x: CGFloat, _ y: CGFloat) -> CGPoint { CGPoint(x: offset + x * scale, y: offset + y * scale) }

func render(_ pal: Palette, to url: URL) {
    let ctx = CGContext(data: nil, width: size, height: size, bitsPerComponent: 8, bytesPerRow: 0,
                        space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
    // Flip so that y grows downwards, matching the SVG design.
    ctx.translateBy(x: 0, y: CGFloat(size))
    ctx.scaleBy(x: 1, y: -1)
    ctx.setFillColor(pal.bg)
    ctx.fill(CGRect(x: 0, y: 0, width: size, height: size))

    if pal.shadow {
        ctx.setFillColor(rgb(0x0E1A1F, 0.18))
        let c = p(50, 89)
        ctx.fillEllipse(in: CGRect(x: c.x - 14 * scale, y: c.y - 3 * scale, width: 28 * scale, height: 6 * scale))
    }

    let pin = CGMutablePath()
    pin.move(to: p(50, 12))
    pin.addCurve(to: p(21, 40.5), control1: p(33.5, 12), control2: p(21, 24.6))
    pin.addCurve(to: p(50, 86), control1: p(21, 61), control2: p(50, 86))
    pin.addCurve(to: p(79, 40.5), control1: p(50, 86), control2: p(79, 61))
    pin.addCurve(to: p(50, 12), control1: p(79, 24.6), control2: p(66.5, 12))
    pin.closeSubpath()
    ctx.addPath(pin)
    ctx.setFillColor(pal.pin)
    ctx.fillPath()

    let box = CGMutablePath()
    box.addLines(between: [p(37, 34), p(50, 27.5), p(63, 34), p(63, 48), p(50, 54.5), p(37, 48)])
    box.closeSubpath()
    ctx.addPath(box)
    ctx.setFillColor(pal.box)
    ctx.fillPath()

    ctx.setStrokeColor(pal.pin)
    ctx.setLineWidth(2.6 * scale)
    ctx.setLineJoin(.round)
    ctx.setLineCap(.round)
    let edges = CGMutablePath()
    edges.addLines(between: [p(37, 34), p(50, 40.5), p(63, 34)])
    edges.move(to: p(50, 40.5))
    edges.addLine(to: p(50, 54.5))
    if pal.tape {
        edges.move(to: p(43.5, 30.75))
        edges.addLine(to: p(56.5, 37.25))
    }
    ctx.addPath(edges)
    ctx.strokePath()

    let image = ctx.makeImage()!
    let dest = CGImageDestinationCreateWithURL(url as CFURL, UTType.png.identifier as CFString, 1, nil)!
    CGImageDestinationAddImage(dest, image, nil)
    CGImageDestinationFinalize(dest)
}

let dir = URL(fileURLWithPath: CommandLine.arguments.count > 1 ? CommandLine.arguments[1] : ".")
render(Palette(bg: rgb(0x3DDC97), pin: rgb(0x0E1A1F), box: rgb(0x3DDC97), shadow: true, tape: true), to: dir.appendingPathComponent("icon-light.png"))
render(Palette(bg: rgb(0x0A0F12), pin: rgb(0x3DDC97), box: rgb(0x0A0F12), shadow: false, tape: true), to: dir.appendingPathComponent("icon-dark.png"))
render(Palette(bg: rgb(0x000000), pin: rgb(0xD9D9D9), box: rgb(0x000000), shadow: false, tape: false), to: dir.appendingPathComponent("icon-tinted.png"))
print("icons written to \(dir.path)")
