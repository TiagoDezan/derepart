import XCTest

/// Live Activity and widget, in demo mode on an iPhone with Dynamic Island:
/// xcodebuild test -scheme Rutea -only-testing:RuteaShots/RoutePresenceTests
final class RoutePresenceTests: XCTestCase {
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
    private var app: XCUIApplication!

    override func setUp() {
        continueAfterFailure = false
        app = XCUIApplication()
        let lang = ProcessInfo.processInfo.environment["SHOT_LANG"] ?? "es"
        app.launchArguments = ["-demo", "-noSplash", "-forcePro", "-activity.dismissedRoute", "none", "-arrivalAlerts", "NO", "-AppleLanguages", "(\(lang))"]
        app.launch()
    }

    private func tap(_ id: String) {
        let e = app.descendants(matching: .any)[id].firstMatch
        XCTAssertTrue(e.waitForExistence(timeout: 10), "missing \(id)")
        e.tap()
    }

    private func shot(_ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["SHOT_DIR"] else { return }
        Thread.sleep(forTimeInterval: 1.5)
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: "\(dir)/\(name).png"))
    }

    func testLiveActivityFollowsTheRoute() {
        tap("hoy.main")
        tap("plan.main")  // optimize
        Thread.sleep(forTimeInterval: 2)
        tap("plan.main")  // start
        for _ in 0..<2 { tap("delivery.done"); Thread.sleep(forTimeInterval: 0.8) }
        XCUIDevice.shared.press(.home)
        Thread.sleep(forTimeInterval: 3)
        shot("w1_island")
        // Expand the island.
        springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.035)).press(forDuration: 1.2)
        shot("w2_expanded")
        XCUIDevice.shared.press(.home)
        // Notification Center shows the same card as the Lock Screen.
        springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.1, dy: 0.002))
            .press(forDuration: 0.1, thenDragTo: springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.1, dy: 0.8)))
        shot("w3_lock")
        let card = springboard.staticTexts.containing(NSPredicate(format: "label CONTAINS '2 '  AND label CONTAINS '12'")).firstMatch
        XCTAssertTrue(card.waitForExistence(timeout: 5), "no Live Activity")
        card.tap()
        // The card opens driving mode.
        XCTAssertTrue(app.descendants(matching: .any)["delivery.done"].firstMatch.waitForExistence(timeout: 10))
        // "Navegar" in the expanded island goes straight to the maps app.
        XCUIDevice.shared.press(.home)
        Thread.sleep(forTimeInterval: 3)
        springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.035)).press(forDuration: 1.2)
        Thread.sleep(forTimeInterval: 1)
        springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.82, dy: 0.135)).tap()
        Thread.sleep(forTimeInterval: 5)
        shot("w4_navigate")
        XCTAssertNotEqual(app.state, .runningForeground, "did not leave for the maps app")
    }

    /// Adds the three sizes from the widget gallery (the simulator must be in Spanish, with an empty first page).
    func testHomeScreenWidgets() {
        tap("hoy.main")
        tap("plan.main")
        Thread.sleep(forTimeInterval: 2)
        tap("plan.main")
        tap("delivery.done")
        for size in 0..<3 {
            XCUIDevice.shared.press(.home)
            XCUIDevice.shared.press(.home)
            springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.7)).press(forDuration: 2)
            press("Editar")
            press("Añadir widget")
            let search = springboard.searchFields.firstMatch
            XCTAssertTrue(search.waitForExistence(timeout: 10), springboard.debugDescription)
            search.tap()
            search.typeText("Rutea")
            Thread.sleep(forTimeInterval: 2)
            shot("h\(size)_gallery")
            let result = springboard.cells.containing(NSPredicate(format: "label CONTAINS 'Rutea'")).firstMatch
            XCTAssertTrue(result.waitForExistence(timeout: 5), springboard.debugDescription)
            result.tap()
            Thread.sleep(forTimeInterval: 2)
            for _ in 0..<size { springboard.swipeLeft(); Thread.sleep(forTimeInterval: 1) }
            shot("h\(size)_size")
            let add = springboard.buttons.containing(NSPredicate(format: "label CONTAINS 'Añadir widget'")).firstMatch
            XCTAssertTrue(add.waitForExistence(timeout: 5), springboard.debugDescription)
            add.tap()
            Thread.sleep(forTimeInterval: 2)
            XCUIDevice.shared.press(.home)
            shot("h\(size)_home")
        }
    }

    private func press(_ label: String) {
        let e = springboard.buttons[label].firstMatch
        XCTAssertTrue(e.waitForExistence(timeout: 8), "missing \(label)\n" + springboard.debugDescription)
        e.tap()
    }
}
