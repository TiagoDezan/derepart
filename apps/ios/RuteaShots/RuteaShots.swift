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
}
