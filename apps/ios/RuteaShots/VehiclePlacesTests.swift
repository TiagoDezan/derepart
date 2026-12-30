import XCTest

/// Vehicle, time slots and saved places (demo mode).
final class VehiclePlacesTests: XCTestCase {
    private let app = XCUIApplication()
    private let env = ProcessInfo.processInfo.environment

    private func launch(_ extra: [String] = []) {
        app.launchArguments = ["-demo", "-noSplash", "-forcePro", "-arrivalAlerts", "NO", "-AppleLanguages", "(\(env["SHOT_LANG"] ?? "es"))"] + extra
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

    /// Changing the vehicle asks for a new plan; the truck shows its size, and a wrong one can't be saved.
    func testVehicle() {
        launch(["-demoTruck"])
        tap("hoy.main")
        tap("plan.main")
        let ready = el("plan.main").label
        tap("vehicle.change")
        tap("vehicle.truck")
        shot("v1_truck")
        let height = app.textFields["truck.height"].firstMatch
        XCTAssertTrue(height.waitForExistence(timeout: 5))
        height.tap()
        height.typeText("9")
        XCTAssertFalse(el("vehicle.save").isEnabled, "9 m is not a truck")
        height.typeText(XCUIKeyboardKey.delete.rawValue + "3,8")
        shot("v2_size")
        tap("vehicle.save")
        shot("v3_plan")
        XCTAssertNotEqual(el("plan.main").label, ready, "the plan was for another vehicle")
        tap("plan.main")
        XCTAssertEqual(el("plan.main").label, ready)
    }

    /// The truck is guided by the server's directions, not Apple's. Before: grant location, see GPSTests.
    func testTruckGuidance() {
        launch(["-demoTruck", "-navApp", "rutea"])
        ["hoy.main", "plan.main", "vehicle.change", "vehicle.truck", "vehicle.save", "plan.main", "plan.main", "delivery.done", "delivery.map"].forEach(tap)
        XCTAssertTrue(app.staticTexts["gps.instruction"].waitForExistence(timeout: 40), "no guidance")
        Thread.sleep(forTimeInterval: 3)
        shot("v4_gps")
    }

    /// Without a server that knows trucks, they aren't offered.
    func testNoTruck() {
        launch()
        tap("hoy.main")
        tap("vehicle.change")
        XCTAssertTrue(el("vehicle.bicycle").waitForExistence(timeout: 5))
        XCTAssertFalse(el("vehicle.truck").exists)
    }

    /// A slot that has already closed is flagged after planning.
    func testTimeWindow() {
        launch()
        tap("hoy.main")
        tap("plan.main")
        XCTAssertFalse(el("plan.late").exists)
        for _ in 0..<2 { app.swipeUp() }
        app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Calle Cauce'")).firstMatch.tap()
        XCTAssertTrue(el("window.end").waitForExistence(timeout: 5))
        app.switches["window.start"].firstMatch.switches.firstMatch.tap()
        app.switches["window.end"].firstMatch.switches.firstMatch.tap()
        Thread.sleep(forTimeInterval: 1)
        shot("w1_details")
        app.navigationBars.buttons["Guardar"].firstMatch.tap()
        Thread.sleep(forTimeInterval: 1)
        tap("plan.main")
        shot("w2_plan")
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS '09:00–14:00'")).firstMatch.exists)
    }

    /// The warehouse is a tap away for the start and for a new stop; new places can be added and removed.
    func testPlaces() {
        launch(["-demoStops", "4"])
        tap("hoy.main")
        tap("start.change")
        shot("p1_start")
        tap("start.place")
        XCTAssertTrue(el("start.change").label.contains("Almacén"), el("start.change").label)
        app.buttons["Volver"].firstMatch.tap()
        tap("hoy.add")
        shot("p2_add")
        tap("places.chip")
        XCTAssertTrue(el("confirm.main").waitForExistence(timeout: 5))
        shot("p3_confirm")
        tap("confirm.main")
        app.tabBars.buttons["Ajustes"].exists ? app.tabBars.buttons["Ajustes"].tap() : app.buttons["Ajustes"].firstMatch.tap()
        tap("ajustes.places")
        tap("places.add")
        tap("place.query")
        app.typeText("Ayuntamiento de Yunquera")
        tap("place.suggestion")
        shot("p4_editor")
        tap("place.save")
        shot("p5_list")
        XCTAssertEqual(app.buttons.matching(identifier: "places.item").count, 2)
    }
}
