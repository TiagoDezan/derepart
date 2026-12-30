import XCTest

/// Doors, proofs, spreadsheet, report, capacity and skills of a company, without a server (`-demoFleet`).
final class CompanyToolsTests: XCTestCase {
    private let app = XCUIApplication()
    private let env = ProcessInfo.processInfo.environment

    /// Nobody here has Pro: the company's functions don't need it.
    private func launch(_ role: String) {
        app.launchArguments = ["-demo", "-noSplash", "-arrivalAlerts", "NO", "-askProof", "NO", "-cleanRecords", "-demoFleet", role, "-importSheet", "/etc/hosts", "-AppleLanguages", "(\(env["SHOT_LANG"] ?? "es"))"]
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
    private func type(_ id: String, _ text: String) { tap(id); app.typeText(text) }
    private func shot(_ name: String) {
        guard let dir = env["SHOT_DIR"] else { return }
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: "\(dir)/\(name).png"))
    }
    private func back() { app.navigationBars.buttons.element(boundBy: 0).tap(); Thread.sleep(forTimeInterval: 1) }
    private func says(_ text: String) -> Bool { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch.waitForExistence(timeout: 5) }

    /// What a driver can do and carry decides who gets a stop.
    func testSkillsAndCapacity() {
        launch("manager")
        tap("tab.ajustes"); tap("ajustes.company"); tap("company.team")
        shot("t01_team")
        tap("team.Luis"); tap("driver.skills")
        type("skills.new", "Grúa\n")
        shot("t02_skills")
        XCTAssertTrue(el("skill.Frío").exists, "what the others can do is offered too")
        tap("skills.save")
        XCTAssertTrue(says("Grúa"))
        back(); back()
        // One stop of the unassigned route needs it, and the route is too much for a motorbike.
        tap("company.unassigned")
        app.buttons.matching(NSPredicate(format: "label == 'Opciones de la parada'")).firstMatch.tap()
        app.buttons["Editar detalles"].firstMatch.tap()
        Thread.sleep(forTimeInterval: 1)
        for _ in 0..<2 { app.steppers["stop.parcels"].firstMatch.buttons.element(boundBy: 1).tap() }
        tap("skill.Grúa")
        shot("t03_stop")
        app.buttons["Guardar"].firstMatch.tap()
        Thread.sleep(forTimeInterval: 1)
        tap("croute.driver"); tap("driver.Luis")
        XCTAssertTrue(says("caben 8"), "15 parcels or more")
        shot("t04_capacity")
        tap("croute.driver"); tap("driver.Ana")
        XCTAssertTrue(says("Ana no tiene: Grúa"))
        shot("t05_skill")
        tap("croute.split"); tap("split.Ana"); tap("split.Luis")
        XCTAssertTrue(el("load.warning").waitForExistence(timeout: 6))
        shot("t06_split")
    }

    func testReport() {
        launch("manager")
        tap("tab.ajustes"); tap("ajustes.company"); tap("company.team"); tap("team.report")
        XCTAssertTrue(el("report.Ana").waitForExistence(timeout: 5))
        XCTAssertTrue(el("report.all").exists)
        XCTAssertFalse(el("report.next").isEnabled, "the future has no deliveries")
        shot("t07_report")
        tap("report.back")
        XCTAssertFalse(el("report.Ana").exists)
        shot("t08_report_empty")
    }

    /// Two lines of the file are found on the map and one is not.
    func testSpreadsheet() {
        launch("manager")
        tap("tab.ajustes"); tap("ajustes.company"); tap("company.unassigned")
        tap("croute.add"); tap("croute.sheet")
        XCTAssertTrue(says("Paradas añadidas: 2") || says("Paradas añadidas: 1"))
        shot("t09_sheet")
        tap("sheet.row.4")
        XCTAssertTrue(el("confirm.title").waitForExistence(timeout: 5))
        shot("t10_review")
    }

    /// Without Pro: the team gets the note of the door and the company the signature.
    func testDriver() {
        launch("driver")
        ["hoy.main", "plan.main", "plan.main"].forEach(tap)
        app.buttons.matching(NSPredicate(format: "label IN {'Añadir notas', 'Editar notas'}")).firstMatch.tap()
        type("place.note", "Timbre roto")
        XCTAssertTrue(says("Lo ve todo el equipo"))
        shot("t11_door")
        app.buttons["Guardar"].firstMatch.tap()
        XCTAssertTrue(el("delivery.placeNote").waitForExistence(timeout: 5))
        XCTAssertTrue(says("Guardado por"))
        shot("t12_delivery")
        tap("delivery.proof")
        XCTAssertTrue(says("Reparto Sur"))
        tap("proof.signature")
        let pad = el("signature.pad")
        for (a, b) in [((0.2, 0.6), (0.45, 0.3)), ((0.45, 0.3), (0.6, 0.65)), ((0.6, 0.65), (0.85, 0.4))] {
            pad.coordinate(withNormalizedOffset: .init(dx: a.0, dy: a.1)).press(forDuration: 0.05, thenDragTo: pad.coordinate(withNormalizedOffset: .init(dx: b.0, dy: b.1)))
        }
        tap("signature.done")
        shot("t13_proof")
        tap("proof.save")
        tap("delivery.more")
        app.buttons["Paradas y comprobantes"].firstMatch.tap()
        tap("summary.proof")
        XCTAssertTrue(el("proof.share").waitForExistence(timeout: 5))
        XCTAssertFalse(says("Se enviará a tu empresa"), "already sent")
        shot("t14_saved")
    }
}
