import StoreKitTest
import XCTest

/// Rutea Empresas: what is asked without a plan, and buying it from the local StoreKit file.
/// The purchase needs a local API with FLEET_ENABLED: TEST_RUNNER_API_URL and TEST_RUNNER_API_TOKEN of a new account.
final class CompanyPlanTests: XCTestCase {
    private let app = XCUIApplication()
    private let env = ProcessInfo.processInfo.environment
    private var language: [String] { ["-noSplash", "-arrivalAlerts", "NO", "-AppleLanguages", "(\(env["SHOT_LANG"] ?? "es"))"] }

    private func el(_ id: String) -> XCUIElement { app.descendants(matching: .any)[id].firstMatch }
    private func tap(_ id: String) {
        let e = el(id)
        if !e.waitForExistence(timeout: 10) { shot("missing"); XCTFail("missing \(id)") }
        for _ in 0..<4 where !e.isHittable { app.swipeUp() }
        e.tap()
        Thread.sleep(forTimeInterval: 1)
    }
    private func shot(_ name: String) {
        guard let dir = env["SHOT_DIR"] else { return }
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: "\(dir)/\(name).png"))
    }

    func testWithoutPlan() {
        app.launchArguments = ["-demo", "-demoFleet", "manager", "-demoNoPlan"] + language
        app.launch()
        tap("tab.ajustes"); tap("ajustes.company")
        XCTAssertTrue(el("plan.notice").waitForExistence(timeout: 5))
        XCTAssertFalse(el("company.new").exists, "no plan, no new routes")
        shot("p01_day")
        tap("plan.notice")
        XCTAssertTrue(el("plan.size5").waitForExistence(timeout: 5))
        shot("p02_plans")
        tap("plan.size15")
        app.segmentedControls.buttons.element(boundBy: 1).tap()
        Thread.sleep(forTimeInterval: 1)
        shot("p03_yearly")
    }

    func testBuys() throws {
        guard let url = env["API_URL"], let token = env["API_TOKEN"] else { throw XCTSkip("no local API") }
        let session = try SKTestSession(configurationFileNamed: "Rutea")
        session.resetToDefaultState()
        session.clearTransactions()
        session.disableDialogs = true
        app.launchArguments = ["-apiBaseURL", url, "-apiToken", token] + language
        app.launch()
        tap("tab.ajustes"); tap("ajustes.companyNew"); tap("company.create")
        app.alerts.textFields.firstMatch.typeText("Reparto Norte")
        app.alerts.buttons["Crear"].tap()
        tap("ajustes.company")
        XCTAssertFalse(el("company.new").exists)
        tap("plan.notice")
        shot("p04_real")
        XCTAssertTrue(el("plan.buy").isEnabled, "prices loaded")
        tap("plan.buy")
        XCTAssertTrue(el("company.new").waitForExistence(timeout: 15), "the server took the purchase")
        XCTAssertFalse(el("plan.notice").exists)
        shot("p05_active")
        tap("company.team"); tap("team.me")
        XCTAssertTrue(el("company.plan").waitForExistence(timeout: 5))
        shot("p06_me")
        tap("company.plan"); tap("plan.size15"); tap("plan.buy")
        Thread.sleep(forTimeInterval: 4)
        shot("p07_bigger")
        XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS '15'")).firstMatch.exists, "the bigger plan")
    }
}
