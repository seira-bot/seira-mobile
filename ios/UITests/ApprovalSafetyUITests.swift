import XCTest

/// The approval controls the redesign must keep, against the bundled store fleet, where Scout waits for an
/// approval.
final class ApprovalSafetyUITests: XCTestCase {
    @MainActor
    func testBasicChatShowsTheApprovalMode() {
        let app = launchFleet(advanced: false)
        openScout(app)
        let chip = app.buttons["composer-mode-chip"]
        XCTAssertTrue(chip.waitForExistence(timeout: 5), "Basic shows the approval mode")
        XCTAssertTrue(chip.isHittable, "Basic can change the approval mode")
        record("Basic chat with the approval mode", app)
    }

    @MainActor
    func testAdvancedChatShowsTheApprovalMode() {
        let app = launchFleet(advanced: true)
        openScout(app)
        let chip = app.buttons["composer-mode-chip"]
        XCTAssertTrue(chip.waitForExistence(timeout: 5), "Advanced shows the approval mode")
        XCTAssertTrue(chip.isHittable, "Advanced can change the approval mode")
    }

    /// A right swipe asks first and names the request; Cancel sends nothing and the card stays.
    @MainActor
    func testSwipeAsksWithTheRequestAndCancelSendsNothing() {
        let app = launchFleet(advanced: false)
        app.buttons["tab-inbox"].tap()
        let card = app.otherElements["decision-card"]
        XCTAssertTrue(card.waitForExistence(timeout: 10), "Scout's approval is in the Inbox")

        // The request as the card words it: the line under the bot's name.
        let texts = card.staticTexts.allElementsBoundByIndex.map(\.label).filter { !$0.isEmpty }
        XCTAssertGreaterThanOrEqual(texts.count, 2, "the card names the bot and the request")
        let requestLine = texts[1]

        card.swipeRight()
        let dialog = confirmation(app)
        XCTAssertTrue(dialog.exists, "a swipe asks before it answers")
        let shown = dialog.staticTexts.allElementsBoundByIndex.map(\.label).joined(separator: "\n")
        XCTAssertTrue(shown.contains(requestLine), "the confirmation shows the request: \(requestLine) in \(shown)")
        record("Swipe confirmation with the request", app)

        // iOS 26 shows the dialog as a popover with no Cancel button; a tap outside it cancels.
        let cancel = app.buttons["Cancel"]
        if cancel.exists, cancel.isHittable {
            cancel.tap()
        } else {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.04, dy: 0.6)).tap()
        }
        XCTAssertTrue(waitUntilGone(dialog), "cancelling closes the confirmation")
        XCTAssertTrue(card.exists, "Cancel leaves the request waiting")
        XCTAssertTrue(app.buttons["tab-inbox"].label.contains("1 waiting"), "nothing was answered")
    }

    /// A left swipe only puts the card off; it never answers, and Show brings the card back.
    @MainActor
    func testLeftSwipeAnswersNothing() {
        let app = launchFleet(advanced: false)
        app.buttons["tab-inbox"].tap()
        let card = app.otherElements["decision-card"]
        XCTAssertTrue(card.waitForExistence(timeout: 10))
        card.swipeLeft()
        XCTAssertFalse(confirmation(app, timeout: 2).exists, "a left swipe asks nothing")
        XCTAssertTrue(waitUntilGone(card), "the only card left the stack")
        XCTAssertTrue(app.descendants(matching: .any)["decision-all-later"].exists, "the Inbox says where the card went")
        XCTAssertTrue(app.buttons["tab-inbox"].label.contains("1 waiting"), "nothing was answered")
        record("Everything put off", app)
        app.buttons["decision-later-show"].tap()
        XCTAssertTrue(card.waitForExistence(timeout: 5), "Show brings the card back")
    }

    @MainActor
    private func launchFleet(advanced: Bool) -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.terminate()
        app.launchArguments = [
            "-store-preview", "-listing-preview", "-store-no-activities",
            "-companion.prefs.advancedMode", advanced ? "YES" : "NO",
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
        XCTAssertTrue(app.buttons["chat-row.preview-scout"].waitForExistence(timeout: 20), "Scout is on the roster")
        // The island announces the waiting approval over the roster; a tap below it lets it go.
        if app.buttons["Deny"].waitForExistence(timeout: 6), !app.otherElements["decision-card"].exists {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.75)).tap()
        }
        return app
    }

    @MainActor
    private func openScout(_ app: XCUIApplication) {
        let input = app.descendants(matching: .any)["message-input"]
        let row = app.buttons["chat-row.preview-scout"]
        for _ in 0..<3 where !input.exists {
            if row.exists { row.tap() }
            _ = input.waitForExistence(timeout: 4)
        }
        XCTAssertTrue(input.exists, "Scout's chat opened")
    }

    /// The confirmation, which iOS shows as an action sheet or, on some sizes, as an alert.
    @MainActor
    private func confirmation(_ app: XCUIApplication, timeout: TimeInterval = 5) -> XCUIElement {
        let sheet = app.sheets.firstMatch
        let alert = app.alerts.firstMatch
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if sheet.exists { return sheet }
            if alert.exists { return alert }
            Thread.sleep(forTimeInterval: 0.25)
        }
        return sheet
    }

    @MainActor
    private func waitUntilGone(_ element: XCUIElement) -> Bool {
        let gone = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: element)
        return XCTWaiter.wait(for: [gone], timeout: 5) == .completed
    }

    @MainActor
    private func record(_ name: String, _ app: XCUIApplication) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
