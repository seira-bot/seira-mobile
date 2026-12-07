import XCTest

/// The iPhone Duo layouts, drawn on an ordinary simulator with `-duo-form`, against the bundled offline fleet.
final class DuoLayoutUITests: XCTestCase {
    @MainActor
    func testClosedMovesTheTabsToTheRail() {
        let app = launchPreview(form: "closed")
        XCTAssertTrue(app.buttons["home-search"].exists)
        XCTAssertTrue(app.buttons["home-new-chat"].exists)
        recordScreenshot("Closed, Chats", in: app)

        app.buttons["tab-inbox"].tap()
        XCTAssertTrue(app.staticTexts["Updates"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["tab-inbox"].isSelected)
        recordScreenshot("Closed, Inbox", in: app)
    }

    @MainActor
    func testOpenKeepsTheListBesideTheChat() {
        let app = launchPreview(form: "open")
        let list = app.scrollViews["roster-list"]
        XCTAssertTrue(list.waitForExistence(timeout: 10))
        let input = app.descendants(matching: .any).matching(identifier: "message-input").firstMatch
        XCTAssertTrue(input.waitForExistence(timeout: 10), "the chief opens on the right")

        let row = list.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "chat-row.")).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 5))
        row.tap()
        XCTAssertTrue(input.waitForExistence(timeout: 5))
        XCTAssertTrue(list.exists, "the list stays on the left")
        recordScreenshot("Open, list and chat", in: app)
    }

    @MainActor
    private func launchPreview(form: String) -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.terminate()
        app.launchArguments = [
            "-store-preview", "-threads-preview",
            "-duo-form", form,
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US",
            "-companion.prefs.islandIntro", "never",
            "-companion.onboarding.welcomeSeen", "YES",
            "-companion.onboarding.notificationsSeen", "YES"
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
