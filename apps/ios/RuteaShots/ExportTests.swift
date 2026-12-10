import XCTest

/// Sends the route to another maps app (demo mode, simulator in Spanish).
final class ExportTests: XCTestCase {
    private func export(_ app: String, to bundle: String, _ name: String) {
        let rutea = XCUIApplication()
        rutea.launchArguments = ["-demo", "-noSplash", "-forcePro", "-arrivalAlerts", "NO", "-AppleLanguages", "(es)"]
        rutea.launch()
        for id in ["hoy.main", "plan.main", "plan.main", "delivery.export"] {
            let e = rutea.descendants(matching: .any)[id].firstMatch
            XCTAssertTrue(e.waitForExistence(timeout: 10), "missing \(id)")
            e.tap()
            Thread.sleep(forTimeInterval: 2)
        }
        shot(name + "_menu")
        rutea.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", app)).firstMatch.tap()
        XCTAssertTrue(XCUIApplication(bundleIdentifier: bundle).wait(for: .runningForeground, timeout: 15))
        Thread.sleep(forTimeInterval: 8)
        shot(name)
    }

    private func shot(_ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["SHOT_DIR"] else { return }
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: "\(dir)/\(name).png"))
    }

    func testAppleMaps() { export("Apple Maps", to: "com.apple.Maps", "x1") }
    /// Google Maps isn't in the simulator: the link opens in Safari with the browser's shorter block.
    func testGoogleMapsInBrowser() { export("Google Maps", to: "com.apple.mobilesafari", "x2") }
}
