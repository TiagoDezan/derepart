import XCTest

/// Proof of delivery, message to the customer, address notes and the day summary (demo mode).
final class DeliveryDayTests: XCTestCase {
    private let app = XCUIApplication()
    private let env = ProcessInfo.processInfo.environment

    private func launch(_ extra: [String] = []) {
        app.launchArguments = ["-demo", "-noSplash", "-forcePro", "-arrivalAlerts", "NO", "-askProof", "NO", "-AppleLanguages", "(\(env["SHOT_LANG"] ?? "es"))"] + extra
        app.launch()
        // Right after an install, iOS may have started the app itself (Live Activity), without these arguments.
        if !app.descendants(matching: .any)["hoy.main"].firstMatch.waitForExistence(timeout: 8) { app.terminate(); app.launch() }
    }
    private func tap(_ id: String) {
        let e = app.descendants(matching: .any)[id].firstMatch
        if !e.waitForExistence(timeout: 10) { shot("missing"); XCTFail("missing \(id)") }
        for _ in 0..<4 where !e.isHittable { app.swipeUp() }
        e.tap()
        Thread.sleep(forTimeInterval: 1.5)
    }
    private func exists(_ id: String) -> Bool { app.descendants(matching: .any)[id].firstMatch.waitForExistence(timeout: 6) }
    private func startRoute() { ["hoy.main", "plan.main", "plan.main"].forEach(tap) }
    private func shot(_ name: String) {
        guard let dir = env["SHOT_DIR"] else { return }
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: "\(dir)/\(name).png"))
    }

    func testProofAndSummary() {
        launch(["-cleanRecords"])
        startRoute()
        shot("d0")
        tap("delivery.proof")
        XCTAssertFalse(app.buttons["proof.save"].isEnabled, "nothing to save yet")
        tap("proof.signature")
        let pad = app.descendants(matching: .any)["signature.pad"].firstMatch
        for (a, b) in [((0.2, 0.6), (0.45, 0.3)), ((0.45, 0.3), (0.6, 0.65)), ((0.6, 0.65), (0.85, 0.4))] {
            pad.coordinate(withNormalizedOffset: .init(dx: a.0, dy: a.1)).press(forDuration: 0.05, thenDragTo: pad.coordinate(withNormalizedOffset: .init(dx: b.0, dy: b.1)))
        }
        shot("d1")
        tap("signature.done")
        tap("proof.name")
        app.typeText("Juan")
        shot("d2")
        tap("proof.save")
        // The next stop is on screen: one without proof, one that fails, and the rest is closed.
        tap("delivery.done")
        tap("delivery.more")
        app.buttons.matching(NSPredicate(format: "label IN {'Paradas y comprobantes', 'Stopps und Nachweise'}")).firstMatch.tap()
        XCTAssertTrue(exists("summary.addProof"), "the second stop can still get one")
        shot("d3")
        tap("summary.proof")
        Thread.sleep(forTimeInterval: 1)
        shot("d4")
        XCTAssertTrue(exists("proof.share"))
    }

    func testSummaryAtTheEnd() {
        launch()
        startRoute()
        for _ in 0..<12 { tap("delivery.done") }
        tap("delivery.summary")
        Thread.sleep(forTimeInterval: 2)
        shot("d5")
        XCTAssertTrue(exists("summary.pdf"))
        XCTAssertTrue(exists("summary.csv"))
        tap("summary.pdf")
        Thread.sleep(forTimeInterval: 2)
        shot("d6")
    }

    func testAddressNoteComesBack() {
        launch(["-cleanRecords"])
        startRoute()
        app.buttons.matching(NSPredicate(format: "label IN {'Añadir notas', 'Notizen hinzufügen'}")).firstMatch.tap()
        Thread.sleep(forTimeInterval: 1.5)
        let phone = app.textFields.firstMatch
        phone.tap()
        app.typeText("600112233")
        tap("place.note")
        app.typeText("Portal 4821")
        tap("place.point")
        Thread.sleep(forTimeInterval: 10)
        shot("d7")
        app.navigationBars.buttons.element(boundBy: 1).tap()
        XCTAssertTrue(exists("delivery.placeNote"))
        tap("delivery.message")
        shot("d8")
        app.buttons["SMS"].firstMatch.tap()
        XCTAssertTrue(XCUIApplication(bundleIdentifier: "com.apple.MobileSMS").wait(for: .runningForeground, timeout: 15))
        Thread.sleep(forTimeInterval: 10)
        shot("d9")
        // Another day: the note is still there.
        launch()
        startRoute()
        XCTAssertTrue(exists("delivery.placeNote"))
    }
}
