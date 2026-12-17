import XCTest

/// The floating tab bar of the home screen, against the bundled offline fleet.
final class HomeTabBarUITests: XCTestCase {
    @MainActor
    func testTapsChangeTheTab() {
        let app = launchPreview()
        app.buttons["tab-inbox"].tap()
        XCTAssertTrue(app.staticTexts["Updates"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["tab-inbox"].isSelected)
        recordScreenshot("Inbox", in: app)

        app.buttons["tab-chats"].tap()
        XCTAssertTrue(app.scrollViews["roster-list"].waitForExistence(timeout: 5))
        recordScreenshot("Chats", in: app)
    }

    @MainActor
    func testDragAlongTheBarSelectsTheTabUnderTheFinger() {
        let app = launchPreview()
        let start = app.buttons["tab-chats"].coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        let end = app.buttons["tab-automations"].coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        start.press(forDuration: 0.1, thenDragTo: end, withVelocity: .slow, thenHoldForDuration: 0.3)

        XCTAssertTrue(app.buttons["automations-what-should-happen"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["tab-automations"].isSelected)
        recordScreenshot("Automations after a drag", in: app)
    }

    @MainActor
    func testTheLastRosterRowScrollsClearOfTheBar() {
        let app = launchPreview()
        let list = app.scrollViews["roster-list"]
        for _ in 0..<6 { list.swipeUp(velocity: .fast) }
        let rows = list.buttons.allElementsBoundByIndex.filter { $0.exists && $0.isHittable }
        let lowest = rows.map(\.frame.maxY).max() ?? 0
        XCTAssertLessThanOrEqual(lowest, app.buttons["tab-chats"].frame.minY)
        recordScreenshot("End of the roster", in: app)
    }

    @MainActor
    func testTheSearchButtonOpensSearch() {
        let app = launchPreview()
        app.buttons["home-search"].tap()
        XCTAssertTrue(app.textFields["Search"].waitForExistence(timeout: 5))
        recordScreenshot("Search", in: app)
    }

    @MainActor
    func testFeatureRequestAppearsInBothHomeMenus() {
        for advanced in [false, true] {
            let app = launchPreview(advanced: advanced)
            let menu = app.buttons["home-menu"]
            XCTAssertTrue(menu.waitForExistence(timeout: 5))
            menu.tap()
            let request = app.buttons["home-menu-feature-request"]
            XCTAssertTrue(request.waitForExistence(timeout: 5))
            XCTAssertTrue(request.isEnabled)
            XCTAssertTrue(request.label.contains("Request a feature"))
        }
    }

    @MainActor
    private func launchPreview(advanced: Bool = true) -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.terminate()
        app.launchArguments = [
            "-store-preview", "-threads-preview",
            "-companion.prefs.advancedMode", advanced ? "YES" : "NO",
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US",
            "-companion.prefs.islandIntro", "never",
            "-companion.onboarding.welcomeSeen", "YES",
            "-companion.onboarding.notificationsSeen", "YES",
            "-reset-list-density"
        ]
        app.launch()
        if app.buttons["Connect computer"].exists {
            app.terminate()
            app.launch()
        }
        XCTAssertTrue(app.buttons["tab-chats"].waitForExistence(timeout: 10))
        return app
    }

    @MainActor
    private func recordScreenshot(_ name: String, in app: XCUIApplication) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
