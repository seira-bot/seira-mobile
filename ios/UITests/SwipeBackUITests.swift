import XCTest

/// The system edge-swipe back gesture on the conversation screen, against the
/// bundled ThreadPreview fleet exactly like ThreadNavigationUITests: no
/// account, no paired computer, no server mutations.
final class SwipeBackUITests: XCTestCase {
    @MainActor
    func testEdgeSwipesReturnToTheThreadListThenHome() {
        let app = launchPreview()
        openConversation(in: app)
        recordScreenshot("Conversation before edge swipe", in: app)

        swipeBackToHome(in: app)
        recordScreenshot("Home after both edge swipes", in: app)
    }

    @MainActor
    func testSwipeAwayFromTheLeftEdgeDoesNotPopAndTranscriptStillScrolls() {
        let app = launchPreview()
        openConversation(in: app)

        // A drag that starts mid-screen is not a back swipe; the recognizer
        // only owns the left bezel zone.
        let center = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        let right = app.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5))
        center.press(forDuration: 0.05, thenDragTo: right)

        assertOnThread("Triage Gmail", in: app)
        assertGone(app.buttons["row-threads-toggle.preview-pepper"], in: app)

        // Vertical scrolling in the transcript keeps working.
        app.swipeUp()
        assertOnThread("Triage Gmail", in: app)
    }

    @MainActor
    func testBackToBackSwipePopsKeepTheStackHealthy() {
        let app = launchPreview()

        for _ in 0..<2 {
            openConversation(in: app)
            swipeBackToHome(in: app)
        }
        recordScreenshot("Home after two visits", in: app)
    }

    @MainActor
    private func swipeBackToHome(in app: XCUIApplication) {
        swipeBack(to: app.buttons["thread-list-back"], in: app)
        assertGone(app.buttons["chat-menu"], in: app)
        swipeBack(to: app.buttons["row-threads-toggle.preview-pepper"], in: app)
        assertGone(app.buttons["thread-list-back"], in: app)
    }

    @MainActor
    private func swipeBack(to destination: XCUIElement, in app: XCUIApplication) {
        for _ in 0..<2 {
            edgeSwipe(in: app)
            if destination.waitForExistence(timeout: 5) { return }
        }
        XCTFail("The edge swipe did not reveal \(destination).")
    }

    @MainActor
    private func edgeSwipe(in app: XCUIApplication) {
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.008, dy: 0.5))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.98, dy: 0.5))
        start.press(forDuration: 0.25, thenDragTo: end, withVelocity: XCUIGestureVelocity(400), thenHoldForDuration: 0.2)
    }

    @MainActor
    private func launchPreview() -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        // Xcode may prelaunch the app after installing an updated build.
        // Restart it so Session initializes with the offline fixture flags.
        app.terminate()
        app.launchArguments = [
            "-store-preview", "-threads-preview",
            "-companion.prefs.advancedMode", "YES",
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US",
            "-companion.prefs.islandIntro", "never",
            "-companion.onboarding.welcomeSeen", "YES",
            "-companion.onboarding.notificationsSeen", "YES",
            // Advanced home: Pepper's threads open from the chevron of its row.
            "-reset-list-density"
        ]
        app.launch()
        // Simulator installation can restore an unpaired, prewarmed scene
        // without the preview arguments once. Restart only that wrong route.
        if app.buttons["Connect computer"].exists {
            app.terminate()
            app.launch()
        }
        XCTAssertTrue(app.buttons["row-threads-toggle.preview-pepper"].waitForExistence(timeout: 10))
        return app
    }

    @MainActor
    private func openConversation(in app: XCUIApplication) {
        // On a fresh launch the bot row is collapsed, so expand it first.
        // After a swipe pop the roster still carries that expanded state —
        // tapping the toggle again would collapse it — and the bot row
        // itself reopens the remembered thread, the same route
        // ThreadNavigationUITests takes after tapping Back.
        let gmail = app.buttons["thread.preview-gmail"]
        if gmail.waitForExistence(timeout: 2) {
            gmail.tap()
        } else {
            let toggle = app.buttons["row-threads-toggle.preview-pepper"]
            toggle.tap()
            XCTAssertTrue(gmail.waitForExistence(timeout: 5))
            gmail.tap()
        }
        assertOnThread("Triage Gmail", in: app)
    }

    @MainActor
    private func assertOnThread(_ title: String, in app: XCUIApplication) {
        let header = app.buttons["chat-menu"]
        let expected = NSPredicate(format: "value == %@", title)
        let appeared = XCTNSPredicateExpectation(predicate: expected, object: header)
        // Thread headers settle late on a loaded CI runner, matching the
        // timeouts ThreadNavigationUITests already carries.
        XCTAssertEqual(XCTWaiter.wait(for: [appeared], timeout: 10), .completed)
    }

    @MainActor
    private func assertGone(_ element: XCUIElement, in app: XCUIApplication) {
        let expectation = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "exists == false"), object: element
        )
        XCTAssertEqual(XCTWaiter.wait(for: [expectation], timeout: 2), .completed)
    }

    @MainActor
    private func recordScreenshot(_ name: String, in app: XCUIApplication) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
