import CoreLocation
import XCTest

/// The arrival notification with another app in front (demo mode, simulator in Spanish):
/// xcodebuild test -scheme Rutea -only-testing:RuteaShots/ArrivalTests
final class ArrivalTests: XCTestCase {
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
    private var app: XCUIApplication!

    override func setUp() {
        continueAfterFailure = false
        go(36.60, -4.65)
        app = XCUIApplication()
        app.resetAuthorizationStatus(for: .location)
        app.launchArguments = ["-demo", "-noSplash", "-forcePro", "-arrivalAlerts", "YES", "-AppleLanguages", "(es)"]
        app.launch()
    }

    private func go(_ lat: Double, _ lng: Double) { XCUIDevice.shared.location = XCUILocation(location: CLLocation(latitude: lat, longitude: lng)) }

    private func tap(_ id: String) {
        let e = app.descendants(matching: .any)[id].firstMatch
        XCTAssertTrue(e.waitForExistence(timeout: 10), "missing \(id)")
        e.tap()
    }

    private func allow(_ labels: [String]) {
        for l in labels where springboard.buttons[l].waitForExistence(timeout: 4) { springboard.buttons[l].tap(); return }
    }

    private func shot(_ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["SHOT_DIR"] else { return }
        Thread.sleep(forTimeInterval: 1)
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: "\(dir)/\(name).png"))
    }

    /// Waits for the banner of `street` and opens its buttons.
    private func expand(_ street: String, _ name: String) {
        let banner = springboard.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Has llegado' AND label CONTAINS %@", street)).firstMatch
        XCTAssertTrue(banner.waitForExistence(timeout: 20), "no arrival at \(street)")
        shot(name)
        banner.press(forDuration: 1.2)
        XCTAssertTrue(springboard.buttons["No entregado"].waitForExistence(timeout: 5), springboard.debugDescription)
        shot(name + "_open")
    }

    func testArrivalWithAnotherAppInFront() {
        tap("hoy.main")
        tap("plan.main")
        Thread.sleep(forTimeInterval: 2)
        tap("plan.main")
        allow(["Permitir"])
        allow(["Permitir al usarse la app", "Al usar la app"])
        tap("delivery.done")
        let safari = XCUIApplication(bundleIdentifier: "com.apple.mobilesafari")
        safari.launch()
        Thread.sleep(forTimeInterval: 3)

        // Marked from the notification, without leaving the other app.
        go(36.6290, -4.4990)
        expand("Calle Cauce", "r1")
        springboard.buttons["Entregado"].tap()
        Thread.sleep(forTimeInterval: 2)
        XCTAssertEqual(safari.state, .runningForeground)

        // "No entregado" opens Rutea asking for the reason.
        go(36.7125, -4.4330)
        expand("Calle Hilera", "r2")
        springboard.buttons["No entregado"].tap()
        let reason = app.buttons["Cliente ausente"]
        XCTAssertTrue(reason.waitForExistence(timeout: 10), "no reason dialog")
        shot("r3_reason")
        reason.tap()
        XCTAssertTrue(app.staticTexts["3 hechas"].waitForExistence(timeout: 5), app.debugDescription)

        // "Entregado y navegar" goes on to the maps app with the next stop.
        safari.activate()
        Thread.sleep(forTimeInterval: 2)
        go(36.7177, -4.4296)
        expand("Avenida de Andalucía", "r4")
        springboard.buttons["Entregado y navegar a la siguiente"].tap()
        XCTAssertTrue(XCUIApplication(bundleIdentifier: "com.apple.Maps").wait(for: .runningForeground, timeout: 15), "maps not opened")
        shot("r5_maps")

        // The switch in Ajustes.
        app.activate()
        XCTAssertTrue(app.staticTexts["4 hechas"].waitForExistence(timeout: 5))
        tap("delivery.back")
        tap("tab.ajustes")
        shot("r6_settings")
    }

    func testBlockedLocationIsExplained() {
        tap("hoy.main")
        tap("plan.main")
        Thread.sleep(forTimeInterval: 2)
        tap("plan.main")
        allow(["Permitir"])
        allow(["No permitir"])
        tap("delivery.back")
        tap("tab.ajustes")
        let blocked = app.descendants(matching: .any)["ajustes.arrivalBlocked"].firstMatch
        if !blocked.waitForExistence(timeout: 5) { app.swipeUp() }  // rows below the screen don't exist yet
        shot("r7_blocked")
        XCTAssertTrue(blocked.waitForExistence(timeout: 5))
    }
}
