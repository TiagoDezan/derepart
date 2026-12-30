import XCTest

/// The last row of Settings can always be scrolled above the floating menu, without a server.
final class SettingsScrollTests: XCTestCase {
    private let app = XCUIApplication()
    private let env = ProcessInfo.processInfo.environment

    private func el(_ id: String) -> XCUIElement { app.descendants(matching: .any)[id].firstMatch }
    private func open(_ extra: [String]) {
        app.launchArguments = ["-demo", "-noSplash", "-arrivalAlerts", "NO", "-askProof", "NO", "-cleanRecords", "-AppleLanguages", "(es)"] + extra
        app.launch()
        XCTAssertTrue(el("tab.ajustes").waitForExistence(timeout: 15))
        el("tab.ajustes").tap()
        Thread.sleep(forTimeInterval: 1)
    }
    private func shot(_ name: String) {
        guard let dir = env["SHOT_DIR"] else { return }
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: "\(dir)/\(name).png"))
    }
    private func checkVersion(_ name: String) {
        for _ in 0..<6 { app.swipeUp() }
        Thread.sleep(forTimeInterval: 1)
        shot(name)
        let row = app.staticTexts["Versión"].firstMatch.frame, menu = el("tab.scan").frame
        XCTAssertGreaterThan(row.height, 0)
        XCTAssertLessThanOrEqual(row.maxY, menu.minY, "\(name): the version is behind the menu")
    }

    func testFreshSettings() {
        open([])
        checkVersion("s1_fresh")
    }

    /// The company screens hide the menu; coming back must leave its room again.
    func testAfterCompany() {
        open(["-demoFleet", "manager"])
        let company = el("ajustes.company")
        for _ in 0..<4 where !company.isHittable { app.swipeUp() }
        company.tap()
        Thread.sleep(forTimeInterval: 1)
        app.navigationBars.buttons.element(boundBy: 0).tap()
        Thread.sleep(forTimeInterval: 1)
        checkVersion("s2_company")
    }

    /// The other screens that keep the menu: their last element also gets clear of it.
    func testOtherScreens() {
        open([])
        for _ in 0..<4 where !el("ajustes.vehicle").isHittable { app.swipeUp() }
        el("ajustes.vehicle").tap()
        Thread.sleep(forTimeInterval: 1)
        for _ in 0..<3 { app.swipeUp() }
        shot("s3_vehicle")
        let last = app.staticTexts["Es opcional: no cambia la ruta."].firstMatch.frame
        XCTAssertGreaterThan(last.height, 0)
        XCTAssertLessThanOrEqual(last.maxY, el("tab.scan").frame.minY, "vehicle")
        for tab in ["hoy", "rutas", "resumen"] {
            el("tab.\(tab)").tap()
            Thread.sleep(forTimeInterval: 1)
            for _ in 0..<3 { app.swipeUp() }
            Thread.sleep(forTimeInterval: 1)
            shot("s4_\(tab)")
        }
    }
}
