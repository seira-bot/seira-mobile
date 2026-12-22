import XCTest

/// The Estates page, against bundled made-up data. No computer is paired.
final class EstatesUITests: XCTestCase {
    @MainActor
    func testTheListShowsItsAppsAndARefusedDelete() {
        let app = launchPreview("full")
        openEstates(app)
        XCTAssertTrue(app.buttons["estate-open-page-menu"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["estate-open-included-shop"].exists)
        recordScreenshot("Estates", in: app)

        app.buttons["estate-delete-page-menu"].tap()
        let confirm = app.alerts.buttons["Delete"]
        XCTAssertTrue(confirm.waitForExistence(timeout: 5))
        recordScreenshot("Estates, confirm delete", in: app)
        confirm.tap()
        XCTAssertTrue(app.staticTexts["This app isn't yours to delete."].waitForExistence(timeout: 5))
        recordScreenshot("Estates, refused delete", in: app)
    }

    @MainActor
    func testAnEmptyListAndAComputerWithoutTheRoute() {
        var app = launchPreview("empty")
        openEstates(app)
        XCTAssertTrue(app.staticTexts["No Estates yet"].waitForExistence(timeout: 5))
        recordScreenshot("Estates empty", in: app)

        app = launchPreview("missing")
        openEstates(app)
        XCTAssertTrue(app.staticTexts["Your Estates couldn't be loaded."].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["Try again"].exists)
        recordScreenshot("Estates not offered", in: app)
    }

    @MainActor
    func testSimpleModeHasNoEstates() {
        let app = launchPreview("full", advanced: false)
        app.buttons["home-menu"].tap()
        XCTAssertTrue(app.buttons["home-menu-feature-request"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["home-menu-estates"].exists)
    }

    @MainActor
    private func openEstates(_ app: XCUIApplication) {
        app.buttons["home-menu"].tap()
        let estates = app.buttons["home-menu-estates"]
        XCTAssertTrue(estates.waitForExistence(timeout: 5))
        estates.tap()
        XCTAssertTrue(app.navigationBars["Estates"].waitForExistence(timeout: 5))
    }

    @MainActor
    private func launchPreview(_ kind: String, advanced: Bool = true) -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.terminate()
        app.launchArguments = [
            "-store-preview", "-board-preview", "-board-preview-kind", kind,
            "-companion.prefs.advancedMode", advanced ? "YES" : "NO",
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US",
            "-companion.prefs.islandIntro", "never",
            "-companion.onboarding.welcomeSeen", "YES",
            "-companion.onboarding.notificationsSeen", "YES"
        ]
        app.launch()
        let menu = app.buttons["home-menu"]
        if !menu.waitForExistence(timeout: 10) {
            app.terminate()
            app.launch()
        }
        XCTAssertTrue(menu.waitForExistence(timeout: 10))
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
