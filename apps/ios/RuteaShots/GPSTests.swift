import XCTest

/// Rutea's own GPS (demo mode). The drive comes from outside: see scripts/drive.swift.
/// Before: xcrun simctl privacy <device> grant location app.rutea.ios
final class GPSTests: XCTestCase {
    func testDrive() {
        let env = ProcessInfo.processInfo.environment
        let app = XCUIApplication()
        app.launchArguments = ["-demo", "-noSplash", "-forcePro", "-arrivalAlerts", "NO", "-navApp", "rutea", "-AppleLanguages", "(\(env["SHOT_LANG"] ?? "es"))"]
        app.launch()
        for id in ["hoy.main", "plan.main", "plan.main", "delivery.done", "delivery.map"] {
            let e = app.descendants(matching: .any)[id].firstMatch
            XCTAssertTrue(e.waitForExistence(timeout: 10), "missing \(id)")
            e.tap()
            Thread.sleep(forTimeInterval: 1.5)
        }
        XCTAssertTrue(app.staticTexts["gps.instruction"].waitForExistence(timeout: 40), "no guidance")
        if env["SHOT_LANDSCAPE"] != nil { XCUIDevice.shared.orientation = .landscapeLeft; Thread.sleep(forTimeInterval: 2) }
        defer { XCUIDevice.shared.orientation = .portrait }
        for i in 0..<Int(env["SHOT_COUNT"] ?? "8")! {
            if let dir = env["SHOT_DIR"] {
                try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: "\(dir)/g\(i).png"))
            }
            Thread.sleep(forTimeInterval: 9)
        }
    }
}
