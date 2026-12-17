import XCTest

final class TextFilePreviewUITests: XCTestCase {
    @MainActor
    func testWrapToggleAndReopen() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = [
            "-store-preview", "-text-preview",
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US",
            "-companion.prefs.advancedMode", "NO",
            "-companion.prefs.islandIntro", "never",
            "-companion.onboarding.welcomeSeen", "YES",
            "-companion.onboarding.notificationsSeen", "YES",
        ]
        app.launch()
        let card = app.buttons["File: long-lines.txt"]
        if !card.waitForExistence(timeout: 3) {
            if app.buttons["Back"].exists { app.returnFromChatToHome() }
            let row = app.buttons["chat-row.preview-text"]
            XCTAssertTrue(row.waitForExistence(timeout: 10))
            row.tap()
        }
        XCTAssertTrue(card.waitForExistence(timeout: 5))
        card.tap()

        let toggle = app.switches["Wrap lines"]
        XCTAssertTrue(toggle.waitForExistence(timeout: 10))
        XCTAssertEqual(toggle.value as? String, "1")
        let literal = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "<sample> **literal** & text")).firstMatch
        XCTAssertTrue(literal.waitForExistence(timeout: 5))
        record("Default wrapped text", app)

        set(toggle, to: "0")
        XCTAssertTrue(literal.exists)
        record("Unwrapped text before horizontal swipe", app)
        let scroll = app.scrollViews.firstMatch
        XCTAssertTrue(scroll.exists)
        scroll.swipeLeft()
        record("Unwrapped text after horizontal swipe", app)

        set(toggle, to: "1")
        XCTAssertTrue(literal.exists)
        set(toggle, to: "0")
        app.buttons["Done"].tap()
        XCTAssertTrue(card.waitForExistence(timeout: 5))
        card.tap()
        XCTAssertTrue(toggle.waitForExistence(timeout: 10))
        XCTAssertEqual(toggle.value as? String, "1", "a new preview starts wrapped")
        XCTAssertTrue(literal.exists)
        record("Wrapped again after reopen", app)
    }

    @MainActor
    private func set(_ toggle: XCUIElement, to value: String) {
        toggle.tap()
        expectation(for: NSPredicate(format: "value == %@", value), evaluatedWith: toggle)
        waitForExpectations(timeout: 5)
        XCTAssertEqual(toggle.value as? String, value)
    }

    @MainActor
    private func record(_ name: String, _ app: XCUIApplication) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
