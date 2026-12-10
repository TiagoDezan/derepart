import XCTest

/// Address help, in demo mode with the real Apple Maps search (needs network):
/// xcodebuild test -scheme Rutea -only-testing:RuteaShots/AddressFlowTests
final class AddressFlowTests: XCTestCase {
    private var app: XCUIApplication!

    override func setUp() {
        continueAfterFailure = false
        app = XCUIApplication()
        let lang = ProcessInfo.processInfo.environment["SHOT_LANG"] ?? "es"
        app.launchArguments = ["-demo", "-emptyDemo", "-noSplash", "-forcePro", "-AppleLanguages", "(\(lang))"]
        app.launch()
    }

    private func el(_ id: String) -> XCUIElement { app.descendants(matching: .any)[id].firstMatch }

    private func shot(_ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["SHOT_DIR"] else { return }
        Thread.sleep(forTimeInterval: 1.5)
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: "\(dir)/\(name).png"))
    }

    private func openAdd(_ text: String) {
        XCTAssertTrue(el("hoy.add").waitForExistence(timeout: 8))
        el("hoy.add").tap()
        XCTAssertTrue(el("add.text").waitForExistence(timeout: 5))
        el("add.text").typeText(text)
    }

    /// A public building by name, as in a maps app.
    func testPlaceSuggestion() {
        openAdd("Ayuntamiento de Yunquera")
        let s = el("place.suggestion")
        XCTAssertTrue(s.waitForExistence(timeout: 10))
        shot("a1_suggestions")
        s.tap()
        XCTAssertTrue(el("confirm.main").waitForExistence(timeout: 10))
        shot("a2_confirm")
        XCTAssertTrue(app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'Yunquera'")).firstMatch.exists)
        el("confirm.main").tap()
        XCTAssertTrue(el("hoy.main").waitForExistence(timeout: 8))
    }

    /// A rural address the map doesn't know: nearby places, then a corrected address.
    func testNotFoundThenNearbyAndEdit() {
        openAdd("FLORIDO GOMEZ VICTOR MANUEL\nCalle Partido Comparate 21\n29566 Casarabonela")
        el("add.find").tap()
        XCTAssertTrue(el("confirm.nearby").waitForExistence(timeout: 20))
        shot("b1_nearby")
        el("confirm.nearby").tap()
        shot("b2_approximate")
        el("confirm.adjust").tap()
        XCTAssertTrue(el("point.use").waitForExistence(timeout: 5))
        shot("b3_point")
        el("point.use").tap()
        shot("b4_pinned")
        // Edit: the search button stays above the keyboard.
        el("confirm.edit").tap()
        let street = el("confirm.street")
        XCTAssertTrue(street.waitForExistence(timeout: 5))
        street.tap()
        street.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 40) + "Calle Real")
        shot("b5_editing")
        XCTAssertTrue(el("confirm.main").isHittable)
        el("confirm.main").tap()
        Thread.sleep(forTimeInterval: 5)
        shot("b6_after_search")
    }
}
