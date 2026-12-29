import XCTest

/// Proof of delivery, message to the customer, address notes and the day summary (demo mode).
final class DeliveryDayTests: XCTestCase {
    private let app = XCUIApplication()
    private let env = ProcessInfo.processInfo.environment

    private func launch(_ extra: [String] = [], pro: Bool = true) {
        app.launchArguments = ["-demo", "-noSplash", "-arrivalAlerts", "NO", "-AppleLanguages", "(\(env["SHOT_LANG"] ?? "es"))"] + (pro ? ["-forcePro", "-askProof", "NO"] : []) + extra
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

    private func label(_ id: String) -> String { app.descendants(matching: .any)[id].firstMatch.label }

    /// The driver picks the first stop, and later any other one, whatever the plan says. Free plan.
    func testFreeStart() {
        launch(["-demoStops", "8"], pro: false)
        tap("hoy.main")
        tap("plan.main")
        shot("f0")
        tap("first.change")
        shot("f1")
        let chosen = app.descendants(matching: .any)["stop.pick.4"].firstMatch.label
        tap("stop.pick.4")
        shot("f2")
        let street = chosen.components(separatedBy: ", ").first { $0.rangeOfCharacter(from: .letters) != nil } ?? chosen
        XCTAssertTrue(label("first.change").contains(street), "\(label("first.change")) / \(chosen)")
        tap("plan.main")
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", street)).firstMatch.waitForExistence(timeout: 6), "driving to \(street)")
        shot("f3")
        tap("delivery.other")
        shot("f4")
        let other = app.descendants(matching: .any)["stop.pick.3"].firstMatch.label.components(separatedBy: ", ").first { $0.rangeOfCharacter(from: .letters) != nil } ?? ""
        tap("stop.pick.3")
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", other)).firstMatch.waitForExistence(timeout: 6), "driving to \(other)")
        Thread.sleep(forTimeInterval: 2)
        shot("f5")
        tap("delivery.done")
        shot("f6")
    }

    /// "Libre": the order the stops were added in, the first one the driver wants, and nothing optimised.
    func testFreeMode() {
        launch(["-demoStops", "5"], pro: false)
        tap("hoy.main")
        tap("plan.free")
        XCTAssertTrue(label("first.change").contains("Calle San Miguel"), "in the order they were added")
        shot("n0")
        tap("first.change")
        shot("n1")
        tap("stop.pick.3")
        XCTAssertTrue(label("first.change").contains("Calle Carretería"), label("first.change"))
        shot("n2")
        // Another mode has to optimise again; back in "Libre" the route can start as it is.
        app.buttons["Equilibrada"].firstMatch.tap()
        XCTAssertEqual(label("plan.main"), "Optimizar ruta")
        tap("plan.free")
        XCTAssertEqual(label("plan.main"), "Empezar ruta")
        tap("plan.main")
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Calle Carretería'")).firstMatch.waitForExistence(timeout: 6))
        tap("delivery.done")
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Calle San Miguel'")).firstMatch.waitForExistence(timeout: 6), "the others keep their order")
        shot("n3")
    }

    /// The app offers Pro by itself on Hoy, once, and asks for a review when a route ends. Free plan.
    func testNudges() {
        launch(["-demoStops", "2", "-nudgesDue"], pro: false)
        XCTAssertTrue(exists("paywall.close"), "Pro is offered")
        shot("v0")
        tap("paywall.close")
        XCUIDevice.shared.press(.home)
        app.activate()
        XCTAssertFalse(app.descendants(matching: .any)["paywall.close"].firstMatch.waitForExistence(timeout: 4), "only once")
        tap("hoy.main")
        tap("plan.free")
        tap("plan.main")
        tap("delivery.done")
        tap("delivery.done")
        XCTAssertTrue(exists("delivery.summary"))
        Thread.sleep(forTimeInterval: 4)
        shot("v1")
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

    /// Without a subscription, also right after one ends (GPS and proofs still chosen in Ajustes).
    func testFreePlan() {
        launch(["-demoStops", "9", "-wasPro", "NO", "-askProof", "YES", "-navApp", "rutea"], pro: false)
        startRoute()
        shot("f0")
        tap("delivery.proof")
        XCTAssertTrue(exists("paywall.close")); shot("f1")
        tap("paywall.close")
        tap("delivery.map")
        XCTAssertTrue(exists("gps.pro")); shot("f2")
        XCTAssertFalse(app.staticTexts["gps.instruction"].exists, "the GPS is Pro")
        tap("gps.pro")
        XCTAssertTrue(exists("paywall.close"), "the plans open over the map")
        tap("paywall.close")
        tap("map.close")
        tap("delivery.done")  // straight, without asking for a proof
        tap("delivery.more")
        app.buttons.matching(NSPredicate(format: "label IN {'Paradas y comprobantes', 'Stopps und Nachweise'}")).firstMatch.tap()
        tap("summary.pdf")
        XCTAssertTrue(exists("paywall.close")); shot("f3")
        tap("paywall.close")
        tap("summary.addProof")
        XCTAssertTrue(exists("paywall.close"))
        tap("paywall.close")
        shot("f4")
    }
}
