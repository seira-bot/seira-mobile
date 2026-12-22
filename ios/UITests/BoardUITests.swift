import XCTest

/// The Board in the Inbox, against bundled made-up data. No computer is paired.
final class BoardUITests: XCTestCase {
    @MainActor
    func testTheFullBoardOpensALinkedChat() {
        let app = launchInbox("full")
        openBoard(app)
        for text in ["To do", "Working", "Needs you"] {
            XCTAssertTrue(app.staticTexts[text].firstMatch.waitForExistence(timeout: 5), text)
        }
        recordScreenshot("Board full", in: app)

        app.swipeUp()
        recordScreenshot("Board full, end", in: app)
        app.swipeDown()

        let card = app.buttons.containing(NSPredicate(format: "label CONTAINS %@", "Release build")).firstMatch
        XCTAssertTrue(card.waitForExistence(timeout: 5))
        card.tap()
        XCTAssertTrue(app.buttons["tab-inbox"].waitForNonExistence(timeout: 5), "the chat covers the home tabs")
        recordScreenshot("Chat from the Board", in: app)
    }

    @MainActor
    func testAnEmptyBoardStaysVisible() {
        let app = launchInbox("empty")
        openBoard(app)
        XCTAssertTrue(app.staticTexts["Work you hand to bots shows up here."].waitForExistence(timeout: 5))
        recordScreenshot("Board empty", in: app)
    }

    @MainActor
    func testARefusalAndAFailureShowInPlace() {
        var app = launchInbox("refused")
        openBoard(app)
        XCTAssertTrue(app.staticTexts["This phone has no permission to see the Board."].waitForExistence(timeout: 5))
        recordScreenshot("Board refused", in: app)

        app = launchInbox("offline")
        openBoard(app)
        XCTAssertTrue(app.staticTexts["Couldn't load the Board."].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["Try again"].exists)
        recordScreenshot("Board offline", in: app)
    }

    @MainActor
    func testAComputerWithoutTheRouteShowsNoSwitch() {
        let app = launchInbox("missing")
        XCTAssertFalse(app.buttons["Board"].waitForExistence(timeout: 3))
        recordScreenshot("Inbox without a Board", in: app)
    }

    @MainActor
    private func openBoard(_ app: XCUIApplication) {
        let board = app.buttons["Board"]
        XCTAssertTrue(board.waitForExistence(timeout: 10))
        board.tap()
    }

    @MainActor
    private func launchInbox(_ kind: String) -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.terminate()
        app.launchArguments = [
            "-store-preview", "-board-preview", "-board-preview-kind", kind,
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US",
            "-companion.prefs.islandIntro", "never",
            "-companion.onboarding.welcomeSeen", "YES",
            "-companion.onboarding.notificationsSeen", "YES"
        ]
        app.launch()
        let inbox = app.buttons["tab-inbox"]
        if !inbox.waitForExistence(timeout: 10) {
            app.terminate()
            app.launch()
        }
        XCTAssertTrue(inbox.waitForExistence(timeout: 10))
        inbox.tap()
        XCTAssertTrue(app.staticTexts["Updates"].waitForExistence(timeout: 5))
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
