import XCTest

/// The welcome slides of a new install. The app is not paired here.
final class WelcomeUITests: XCTestCase {
    @MainActor
    func testContinueWalksThroughTheSlidesToConnect() {
        let app = launchUnpaired()
        for name in ["Team", "Computer", "Approval"] {
            let next = app.buttons["welcome-continue"]
            XCTAssertTrue(next.waitForExistence(timeout: 5))
            if name == "Approval" { Thread.sleep(forTimeInterval: 2) }
            recordScreenshot(name, in: app)
            next.tap()
        }
        XCTAssertTrue(app.buttons["welcome-connect"].waitForExistence(timeout: 5))
        recordScreenshot("Routines", in: app)
    }

    @MainActor
    func testSwipeMovesToTheNextSlide() {
        let app = launchUnpaired()
        XCTAssertTrue(app.staticTexts["Your whole AI team, in one chat."].waitForExistence(timeout: 5))
        app.swipeLeft()
        XCTAssertTrue(app.staticTexts["Bots that work on a real computer."].waitForExistence(timeout: 5))
    }

    @MainActor
    func testSkipOpensTheUnpairedHome() {
        let app = launchUnpaired()
        app.buttons["welcome-skip"].tap()
        XCTAssertTrue(app.buttons["Connect computer"].waitForExistence(timeout: 5))
        recordScreenshot("Unpaired home", in: app)
    }

    @MainActor
    func testConnectOpensPairing() {
        let app = launchUnpaired()
        for _ in 0..<3 { app.buttons["welcome-continue"].tap() }
        app.buttons["welcome-connect"].tap()
        XCTAssertTrue(app.buttons["welcome-connect"].waitForNonExistence(timeout: 5))
        XCTAssertFalse(app.buttons["Connect computer"].exists)
        recordScreenshot("Pairing", in: app)
    }

    @MainActor
    private func launchUnpaired() -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.terminate()
        app.launchArguments = [
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US",
            "-reset-welcome"
        ]
        app.launch()
        XCTAssertTrue(app.buttons["welcome-skip"].waitForExistence(timeout: 15))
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
