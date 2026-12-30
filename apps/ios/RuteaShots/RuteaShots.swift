import XCTest

/// App Store screenshots. Not a functional test: run it per language with
/// TEST_RUNNER_SHOT_LANG=pt-BR TEST_RUNNER_SHOT_DIR=/path xcodebuild test -scheme Rutea -only-testing:RuteaShots/RuteaShots
final class RuteaShots: XCTestCase {
    private var dir = ""
    private var lang = "es"

    override func setUp() {
        continueAfterFailure = false
        let env = ProcessInfo.processInfo.environment
        lang = env["SHOT_LANG"] ?? "es"
        dir = (env["SHOT_DIR"] ?? NSTemporaryDirectory()) + "/" + lang
        try? FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
    }

    private var locale: String {
        ["es": "es_ES", "pt-BR": "pt_BR", "en": "en_GB", "fr": "fr_FR", "it": "it_IT", "de": "de_DE"][lang] ?? "es_ES"
    }

    private func launch(pro: Bool, extra: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        var args = ["-demo", "-noSplash", "-arrivalAlerts", "NO", "-AppleLanguages", "(\(lang))", "-AppleLocale", locale] + extra
        if pro { args.append("-forcePro") }
        if let label = ProcessInfo.processInfo.environment["SHOT_LABEL"] { args += ["-shotScan", label] }
        app.launchArguments = args
        app.launch()
        return app
    }

    private func shot(_ name: String, wait: Double = 1.2) {
        Thread.sleep(forTimeInterval: wait)
        let png = XCUIScreen.main.screenshot().pngRepresentation
        try? png.write(to: URL(fileURLWithPath: "\(dir)/\(name).png"))
    }

    private func tap(_ app: XCUIApplication, _ id: String, timeout: Double = 8) {
        let e = app.descendants(matching: .any)[id].firstMatch
        XCTAssertTrue(e.waitForExistence(timeout: timeout), "missing \(id)")
        e.tap()
    }

    func testScreenshots() {
        let app = launch(pro: true)
        tap(app, "hoy.main")
        tap(app, "plan.main")          // optimize
        shot("03_plan", wait: 3)
        tap(app, "plan.main")          // start route
        shot("04_delivery", wait: 2.5)
        tap(app, "delivery.map")
        shot("05_map", wait: 3)
        tap(app, "map.close")
        for _ in 0..<3 { tap(app, "delivery.done"); Thread.sleep(forTimeInterval: 0.8) }
        tap(app, "delivery.back")
        tap(app, "tab.rutas")
        tap(app, "tab.hoy")
        shot("01_hoy", wait: 1.5)
        tap(app, "tab.resumen")
        shot("07_resumen", wait: 2)
        tap(app, "tab.scan")
        shot("02_scan", wait: 1.5)
        tap(app, "scan.shutter")
        shot("06_confirm", wait: 4)
        app.terminate()

        let free = launch(pro: false)
        tap(free, "hoy.pro")
        shot("08_paywall", wait: 2.5)
        free.terminate()

        let env = ProcessInfo.processInfo.environment
        if let dir = env["SHOT_IMPORT"] {
            let imp = launch(pro: true, extra: ["-emptyDemo", "-importDir", dir])
            tap(imp, "hoy.import")
            shot("09_import", wait: 24)
            imp.terminate()
        }
        let samples = ["es": "Calle Granada 20, Málaga|Calle Victoria 10, Málaga|Avenida de Velázquez 100, Málaga"][lang]
            ?? "Calle Granada 20, Málaga|Calle Victoria 10, Málaga|Avenida de Velázquez 100, Málaga"
        let voice = launch(pro: true, extra: ["-emptyDemo", "-voiceSamples", samples])
        tap(voice, "hoy.voice")
        shot("10_voice", wait: 20)
    }

    /// The 1.1 set. The device must be driving near the second stop of the demo route (simctl location start).
    func testScreenshots11() {
        let app = launch(pro: true, extra: ["-cleanRecords", "-askProof", "NO", "-navApp", "apple", "-activity.dismissedRoute", "none"])
        tap(app, "hoy.main")
        tap(app, "plan.main")
        shot("03_plan", wait: 3)
        tap(app, "plan.main")
        shot("04_delivery", wait: 2.5)
        tap(app, "delivery.proof")
        tap(app, "proof.signature")
        let pad = app.descendants(matching: .any)["signature.pad"].firstMatch
        XCTAssertTrue(pad.waitForExistence(timeout: 8))
        // Loops and a tail, drawn in short segments.
        let strokes = (0...26).map { i -> (Double, Double) in
            let t = Double(i) / 26
            return (0.14 + 0.7 * t + 0.07 * sin(t * 25), 0.5 - (0.2 - 0.14 * t) * cos(t * 25))
        }
        for (a, b) in zip(strokes, strokes.dropFirst()) {
            pad.coordinate(withNormalizedOffset: .init(dx: a.0, dy: a.1)).press(forDuration: 0.01, thenDragTo: pad.coordinate(withNormalizedOffset: .init(dx: b.0, dy: b.1)))
        }
        tap(app, "signature.done")
        shot("12_proof", wait: 2)
        tap(app, "proof.save")
        Thread.sleep(forTimeInterval: 1.5)
        tap(app, "delivery.map")
        XCTAssertTrue(app.staticTexts["gps.instruction"].waitForExistence(timeout: 40), "no guidance")
        shot("11_gps", wait: 6)
        tap(app, "map.close")
        Thread.sleep(forTimeInterval: 1)
        for _ in 0..<4 { tap(app, "delivery.done"); Thread.sleep(forTimeInterval: 1) }
        tap(app, "delivery.more")
        let list = app.buttons.matching(NSPredicate(format: "label IN %@", ["Paradas y comprobantes", "Paradas e comprovantes", "Stops and proofs", "Arrêts et preuves", "Fermate e prove", "Stopps und Nachweise"])).firstMatch
        XCTAssertTrue(list.waitForExistence(timeout: 5)); list.tap()
        shot("14_summary", wait: 2.5)
    }

    /// The 1.2 change: the plan with "Libre" in the mode menu, optimised and in the driver's own order.
    func testPlan12() {
        let app = launch(pro: true)
        tap(app, "hoy.main")
        tap(app, "plan.main")
        shot("03_plan", wait: 3)
        tap(app, "plan.free")
        shot("15_free", wait: 3)
    }

    /// Rutea Empresas: the day of the company and its drivers on the map.
    func testScreenshots13() {
        let app = launch(pro: true, extra: ["-demoFleet", "manager"])
        tap(app, "tab.ajustes")
        tap(app, "ajustes.company")
        XCTAssertTrue(app.descendants(matching: .any)["company.route"].firstMatch.waitForExistence(timeout: 8))
        shot("16_company", wait: 2)
        tap(app, "company.map")
        shot("17_live", wait: 5)
    }

    /// The Live Activity card. The system must be in the same language: it draws the card.
    func testLockScreen11() {
        let app = launch(pro: true, extra: ["-askProof", "NO", "-activity.dismissedRoute", "none"])
        tap(app, "hoy.main")
        tap(app, "plan.main")
        Thread.sleep(forTimeInterval: 2)
        tap(app, "plan.main")
        for _ in 0..<5 { tap(app, "delivery.done"); Thread.sleep(forTimeInterval: 1) }
        XCUIDevice.shared.press(.home)
        Thread.sleep(forTimeInterval: 4)
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let card = springboard.staticTexts.containing(NSPredicate(format: "label CONTAINS 'Mauricio Moro'")).firstMatch
        // Notification Center shows the same card as the Lock Screen.
        for _ in 0..<3 {
            springboard.coordinate(withNormalizedOffset: .init(dx: 0.1, dy: 0.002))
                .press(forDuration: 0.1, thenDragTo: springboard.coordinate(withNormalizedOffset: .init(dx: 0.1, dy: 0.8)))
            if card.waitForExistence(timeout: 6) { break }
            XCUIDevice.shared.press(.home)
            Thread.sleep(forTimeInterval: 2)
        }
        XCTAssertTrue(card.exists, "no Live Activity")
        // The first times, iOS asks under the card whether to keep showing it.
        let allow = springboard.buttons.matching(NSPredicate(format: "label IN %@", ["Permitir", "Permitir siempre", "Permitir sempre", "Allow", "Always Allow", "Autoriser", "Toujours autoriser", "Consenti", "Consenti sempre", "Erlauben", "Immer erlauben"])).firstMatch
        for _ in 0..<2 where allow.waitForExistence(timeout: 2) { allow.tap(); Thread.sleep(forTimeInterval: 1.5) }
        shot("13_lock", wait: 1.5)
    }

    func testScan11() {
        let app = launch(pro: true)
        tap(app, "tab.scan")
        shot("02_scan", wait: 2)
    }
}
