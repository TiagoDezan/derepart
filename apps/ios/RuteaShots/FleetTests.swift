import XCTest

/// The company screens, without a server (`-demoFleet`).
final class FleetTests: XCTestCase {
    private let app = XCUIApplication()
    private let env = ProcessInfo.processInfo.environment

    private func launch(_ role: String, pro: Bool = true) {
        addUIInterruptionMonitor(withDescription: "location") { a in
            let b = a.buttons.element(boundBy: 1)
            guard b.exists else { return false }
            b.tap(); return true
        }
        app.launchArguments = ["-demo", "-noSplash", "-arrivalAlerts", "NO", "-demoFleet", role, "-AppleLanguages", "(\(env["SHOT_LANG"] ?? "es"))"] + (pro ? ["-forcePro"] : [])
        app.launch()
        if !el("hoy.main").waitForExistence(timeout: 8) { app.terminate(); app.launch() }
    }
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
    private func back() { app.navigationBars.buttons.element(boundBy: 0).tap(); Thread.sleep(forTimeInterval: 1) }

    /// The day, the live map, one driver and their vehicle.
    func testManagerFollows() {
        launch("manager")
        tap("tab.ajustes")
        shot("f01_ajustes")
        tap("ajustes.company")
        XCTAssertTrue(el("company.route").waitForExistence(timeout: 5))
        shot("f02_day")
        tap("company.map")
        Thread.sleep(forTimeInterval: 3)
        shot("f06_live")
        back()
        tap("company.team")
        XCTAssertTrue(el("team.Ana").waitForExistence(timeout: 5))
        shot("f05_team")
        tap("team.Luis")
        XCTAssertTrue(el("driver.noFollow").exists, "Luis doesn't share the location")
        shot("f11_luis")
        back()
        tap("team.Ana")
        XCTAssertTrue(el("driver.follow").waitForExistence(timeout: 5))
        shot("f11_ana")
        tap("driver.follow")
        Thread.sleep(forTimeInterval: 4)
        shot("f12_follow")
        back()
        tap("driver.vehicle")
        let plate = app.textFields["vehicle.plate"].firstMatch
        XCTAssertTrue(plate.waitForExistence(timeout: 5))
        plate.tap()
        plate.typeText("Z")
        shot("f13_vehicle")
        tap("member.save")
        XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Z' AND label CONTAINS '1234 BCD'")).firstMatch.waitForExistence(timeout: 5))
        back()
        tap("team.invite")
        tap("invite.driver")
        XCTAssertTrue(el("invite.code").waitForExistence(timeout: 5))
        shot("f05_invite")
    }

    /// The unassigned route is given to one driver, and later another one is divided.
    func testManagerAssignsAndSplits() {
        launch("manager")
        tap("tab.ajustes"); tap("ajustes.company")
        tap("company.unassigned")
        tap("croute.split")
        tap("split.Ana"); tap("split.Luis")
        Thread.sleep(forTimeInterval: 3)
        shot("f04_split")
        tap("split.main")
        XCTAssertTrue(el("company.new").waitForExistence(timeout: 8))
        XCTAssertFalse(el("company.unassigned").exists, "the stops belong to two drivers now")
        XCTAssertEqual(app.buttons.matching(identifier: "company.route").count, 5)
        shot("f02_after_split")
        app.swipeUp()
        app.buttons.matching(identifier: "company.route").element(boundBy: 0).tap()
        Thread.sleep(forTimeInterval: 2)
        shot("f03_existing")
    }

    /// A route from nothing, by someone without Pro: the stops go to it, not to the manager's own day.
    func testManagerCreates() {
        launch("manager", pro: false)
        tap("tab.ajustes"); tap("ajustes.company"); tap("company.new")
        XCTAssertFalse(el("croute.save").isEnabled, "no stops yet")
        shot("f03_new")
        tap("croute.start")
        XCTAssertTrue(el("start.place").waitForExistence(timeout: 5))
        tap("start.place")
        tap("croute.add"); tap("croute.addAddress")
        tap("places.chip")
        tap("confirm.main")
        XCTAssertTrue(el("croute.save").waitForExistence(timeout: 5))
        tap("croute.driver"); tap("driver.Carla")
        shot("f03_filled")
        tap("croute.save")
        XCTAssertTrue(el("company.new").waitForExistence(timeout: 8))
        XCTAssertEqual(app.buttons.matching(identifier: "company.route").count, 4)
        back()
        tap("tab.hoy")
        XCTAssertFalse(el("hoy.company").exists, "the manager's own day has no route")
    }

    func testDriver() {
        launch("driver")
        XCTAssertTrue(el("hoy.company").waitForExistence(timeout: 5))
        XCTAssertTrue(el("hoy.assigned").waitForExistence(timeout: 5))
        shot("f09_hoy")
        tap("hoy.own")
        XCTAssertFalse(el("hoy.company").exists, "the driver's own route is on screen")
        shot("f09_own")
        tap("tab.ajustes"); tap("ajustes.company")
        shot("f10_me")
        let share = app.switches["company.share"].firstMatch
        share.coordinate(withNormalizedOffset: .init(dx: 0.93, dy: 0.5)).tap()
        Thread.sleep(forTimeInterval: 2)
        shot("f10_prompt")
        let allow = XCUIApplication(bundleIdentifier: "com.apple.springboard").alerts.buttons.element(boundBy: 1)
        if allow.waitForExistence(timeout: 2) { allow.tap(); Thread.sleep(forTimeInterval: 1) }
        shot("f10_shared")
        XCTAssertEqual(share.value as? String, "1")
    }

    func testJoin() {
        launch("new")
        tap("tab.ajustes"); tap("ajustes.companyNew")
        shot("f01_intro")
        tap("company.join")
        XCTAssertFalse(el("join.main").isEnabled)
        app.textFields["join.code"].firstMatch.typeText("k7mp4rxa")
        shot("f07_join")
        tap("join.main")
        XCTAssertTrue(el("share.yes").waitForExistence(timeout: 5))
        shot("f08_share")
        tap("share.no")
        XCTAssertTrue(el("ajustes.company").waitForExistence(timeout: 5))
    }
}
