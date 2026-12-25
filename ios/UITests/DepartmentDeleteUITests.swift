import XCTest

/// Department deletion and pause on the home screen, against two made-up servers. No computer is paired.
final class DepartmentDeleteUITests: XCTestCase {
    @MainActor
    func testTheConfirmationClosesWithoutADeleteWhenAdminAccessIsRemoved() {
        let app = launchPreview()
        openConfirmation(app)
        recordScreenshot("Delete department confirmation", in: app)

        CFNotificationCenterPostNotification(
            CFNotificationCenterGetDarwinNotifyCenter(),
            CFNotificationName("bot.seira.preview.admin-access-removed" as CFString), nil, nil, true
        )
        XCTAssertTrue(confirmation(app).waitForNonExistence(timeout: 10))
        recordScreenshot("Confirmation closed after access was removed", in: app)

        // A DELETE would move the app to the new server, which declares Archive.
        XCTAssertFalse(menu("Archive", app).waitForExistence(timeout: 3))
        menu("Research", app).tap()
        XCTAssertTrue(app.buttons["Add bots"].firstMatch.waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["Delete department"].exists)
        recordScreenshot("Department menu without admin access", in: app)
    }

    @MainActor
    func testTheNewServerCanDeleteWhileTheOldRequestStillRuns() {
        let app = launchPreview()
        openConfirmation(app)
        confirm(app)
        XCTAssertTrue(menu("Archive", app).waitForExistence(timeout: 10), "the new server is shown")
        recordScreenshot("New server while the old request runs", in: app)

        // The fixture answers this DELETE only while the old request is still held, and sends the old 401 first.
        openConfirmation(app)
        confirm(app)
        XCTAssertTrue(menu("Research", app).waitForNonExistence(timeout: 10))
        XCTAssertTrue(menu("Archive", app).exists)
        XCTAssertFalse(app.alerts.firstMatch.exists)
        recordScreenshot("Department deleted on the new server", in: app)
    }

    @MainActor
    func testPauseAsksFirstAndTheRowTurnsIntoResume() {
        let app = launchPreview()
        XCTAssertTrue(menu("Research", app).waitForExistence(timeout: 10))
        tapRow("Pause department", app)
        XCTAssertTrue(app.staticTexts["Pause Research department?"].waitForExistence(timeout: 5))
        recordScreenshot("Pause department confirmation", in: app)
        app.buttons["Pause department"].firstMatch.tap()

        let note = app.alerts["Paused. Some work may still be running."]
        XCTAssertTrue(note.waitForExistence(timeout: 10))
        recordScreenshot("Paused with work left", in: app)
        note.buttons["Try again"].tap()
        XCTAssertTrue(note.waitForNonExistence(timeout: 5))
        XCTAssertFalse(app.alerts.firstMatch.waitForExistence(timeout: 2))

        tapRow("Resume department", app)
        XCTAssertFalse(app.staticTexts["Pause Research department?"].waitForExistence(timeout: 2))
        tapRow("Pause department", app)
        XCTAssertTrue(app.staticTexts["Pause Research department?"].waitForExistence(timeout: 5))
    }

    /// The row follows the computer's answer, so the menu is opened again until it shows `row`.
    @MainActor
    private func tapRow(_ row: String, _ app: XCUIApplication) {
        let button = app.buttons[row].firstMatch
        for _ in 0 ..< 5 {
            menu("Research", app).tap()
            if button.waitForExistence(timeout: 3) { break }
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.95)).tap()
        }
        XCTAssertTrue(button.exists)
        button.tap()
    }

    @MainActor
    private func menu(_ department: String, _ app: XCUIApplication) -> XCUIElement {
        app.buttons["Actions for \(department) department"]
    }

    @MainActor
    private func confirmation(_ app: XCUIApplication) -> XCUIElement {
        app.staticTexts["Delete Research department?"]
    }

    @MainActor
    private func openConfirmation(_ app: XCUIApplication) {
        XCTAssertTrue(menu("Research", app).waitForExistence(timeout: 10))
        menu("Research", app).tap()
        let delete = app.buttons["Delete department"].firstMatch
        XCTAssertTrue(delete.waitForExistence(timeout: 5))
        delete.tap()
        XCTAssertTrue(confirmation(app).waitForExistence(timeout: 5))
    }

    @MainActor
    private func confirm(_ app: XCUIApplication) {
        let delete = app.buttons["Delete department"].firstMatch
        XCTAssertTrue(delete.waitForExistence(timeout: 5))
        delete.tap()
        XCTAssertTrue(confirmation(app).waitForNonExistence(timeout: 5))
    }

    @MainActor
    private func launchPreview() -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.terminate()
        // `-board-preview` keeps the live event stream closed.
        app.launchArguments = [
            "-store-preview", "-board-preview", "-department-delete-preview",
            "-companion.prefs.advancedMode", "NO",
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US",
            "-companion.prefs.islandIntro", "never",
            "-companion.onboarding.welcomeSeen", "YES",
            "-companion.onboarding.notificationsSeen", "YES"
        ]
        app.launch()
        let chats = app.buttons["tab-chats"]
        if !chats.waitForExistence(timeout: 10) {
            app.terminate()
            app.launch()
        }
        XCTAssertTrue(chats.waitForExistence(timeout: 10))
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
