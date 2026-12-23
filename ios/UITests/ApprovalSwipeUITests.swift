import XCTest

/// The swipe on the approval card in a chat, against the bundled ApprovalSwipePreview fleet: Scout asks to run a
/// command, and a reply that starts with "Your answer arrived." shows only after an answer was sent. The rest of the
/// reply tells which answer it was.
final class ApprovalSwipeUITests: XCTestCase {
    @MainActor
    func testRightSwipeSendsOnlyAfterConfirm() {
        let app = openSwipeChat()
        swipe(app, from: 0.2, to: 0.85, capture: "Card during a right swipe")

        let prompt = app.staticTexts["approval-swipe-prompt"]
        XCTAssertTrue(prompt.waitForExistence(timeout: 5), "a swipe asks on the card")
        XCTAssertEqual(prompt.label, "Allow this request?")
        XCTAssertFalse(app.buttons["Allow"].exists, "the question takes the place of the buttons")
        record("Confirm step after a right swipe", app)
        XCTAssertFalse(reply(app).waitForExistence(timeout: 4), "nothing is sent before Confirm")
        XCTAssertTrue(prompt.exists)

        app.buttons["approval-swipe-cancel"].tap()
        XCTAssertTrue(app.buttons["Allow"].waitForExistence(timeout: 5), "Cancel brings the buttons back")
        XCTAssertFalse(prompt.exists)
        XCTAssertFalse(reply(app).waitForExistence(timeout: 3), "Cancel sends nothing")

        swipe(app, from: 0.2, to: 0.85)
        XCTAssertTrue(prompt.waitForExistence(timeout: 5))
        app.buttons["approval-swipe-confirm"].tap()
        assertAnswered(app, outcome: "Allowed", reply: "The tests are running")
        XCTAssertFalse(prompt.exists)
        record("Chat after Confirm", app)
    }

    @MainActor
    func testLeftSwipeAsksToDeny() {
        let app = openSwipeChat()
        swipe(app, from: 0.85, to: 0.2, capture: "Card during a left swipe")

        let prompt = app.staticTexts["approval-swipe-prompt"]
        XCTAssertTrue(prompt.waitForExistence(timeout: 5))
        XCTAssertEqual(prompt.label, "Deny this request?")
        XCTAssertFalse(reply(app).waitForExistence(timeout: 3), "nothing is sent before Confirm")
        record("Confirm step after a left swipe", app)
        app.buttons["approval-swipe-confirm"].tap()
        assertAnswered(app, outcome: "Denied", reply: "The tests did not run")
        XCTAssertFalse(prompt.exists)
        record("Chat after a confirmed deny", app)
    }

    @MainActor
    func testAVerticalDragOnTheCardScrollsTheChat() {
        let app = openSwipeChat()
        let summary = app.staticTexts["approval-summary"].firstMatch
        let before = summary.frame.minY
        let start = point(app, x: 0.5, y: summary.frame.midY)
        start.press(
            forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: 0, dy: 160)),
            withVelocity: .default, thenHoldForDuration: 0.3
        )
        record("Chat scrolled from the card", app)
        XCTAssertTrue(summary.exists)
        XCTAssertGreaterThan(
            summary.frame.minY, before + 60, "the transcript follows a vertical drag that starts on the card")
        XCTAssertFalse(app.staticTexts["approval-swipe-prompt"].exists)
    }

    /// A press that slides along a wide button and ends on it is a swipe, not a tap.
    @MainActor
    func testASwipeAlongAButtonDoesNotPressIt() {
        let app = openSwipeChat()
        let always = app.buttons["Always allow this tool"]
        XCTAssertTrue(always.waitForExistence(timeout: 5))
        swipe(app, from: 0.25, to: 0.75, y: always.frame.midY)
        XCTAssertTrue(app.staticTexts["approval-swipe-prompt"].waitForExistence(timeout: 5))
        XCTAssertFalse(reply(app).waitForExistence(timeout: 4), "the button under the finger sent nothing")
    }

    /// A card that sends something out keeps its explicit buttons.
    @MainActor
    func testAnOutboundCardDoesNotSwipe() {
        let app = openChat("preview-kiwi", fixture: ["-approval-preview"])
        let title = app.staticTexts["Send to Linear?"].firstMatch
        XCTAssertTrue(title.waitForExistence(timeout: 10))
        swipe(app, from: 0.2, to: 0.85, y: title.frame.midY)
        XCTAssertFalse(app.staticTexts["approval-swipe-prompt"].waitForExistence(timeout: 2))
        XCTAssertTrue(app.buttons["Allow"].exists)
        XCTAssertTrue(app.buttons["Deny"].exists)
    }

    // MARK: Helpers

    @MainActor
    private func openSwipeChat() -> XCUIApplication {
        // Below full detail an answered permission card leaves the chat, and its outcome with it.
        let app = openChat("preview-scout", fixture: [
            "-approval-swipe-preview", "-listing-demo", "-companion.prefs.activityDetail", "full"
        ])
        XCTAssertTrue(app.buttons["Allow"].waitForExistence(timeout: 15), "the request arrives in the open chat")
        XCTAssertTrue(app.staticTexts["approval-summary"].firstMatch.exists)
        // The card slides in; a frame read during that is already stale at the touch.
        Thread.sleep(forTimeInterval: 1)
        return app
    }

    @MainActor
    private func openChat(_ bot: String, fixture: [String]) -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.terminate()
        app.launchArguments = ["-store-preview"] + fixture + [
            "-store-no-activities",
            "-companion.prefs.advancedMode", "NO",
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
        let input = app.descendants(matching: .any)["message-input"]
        let row = app.buttons["chat-row.\(bot)"]
        if !input.waitForExistence(timeout: 3) {
            XCTAssertTrue(row.waitForExistence(timeout: 20), "\(bot) is on the roster")
            // A waiting approval raises the island over the roster at first, and a tap then lands on the island.
            for _ in 0..<4 where !input.exists {
                if row.exists { row.tap() }
                _ = input.waitForExistence(timeout: 4)
            }
        }
        XCTAssertTrue(input.exists, "the chat opened")
        return app
    }

    @MainActor
    private func reply(_ app: XCUIApplication, _ text: String = "Your answer arrived") -> XCUIElement {
        app.descendants(matching: .any)
            .matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    @MainActor
    private func assertAnswered(
        _ app: XCUIApplication, outcome: String, reply text: String, file: StaticString = #filePath, line: UInt = #line
    ) {
        let pill = app.descendants(matching: .any)["approval-outcome"].firstMatch
        XCTAssertTrue(pill.waitForExistence(timeout: 10), "the card shows its outcome", file: file, line: line)
        XCTAssertTrue(pill.label.contains(outcome), "the outcome is \(pill.label)", file: file, line: line)
        XCTAssertTrue(
            reply(app, text).waitForExistence(timeout: 10), "Confirm sends the answer of its side",
            file: file, line: line
        )
    }

    @MainActor
    private func point(_ app: XCUIApplication, x: CGFloat, y: CGFloat) -> XCUICoordinate {
        app.coordinate(withNormalizedOffset: .zero)
            .withOffset(CGVector(dx: app.frame.width * x, dy: y))
    }

    /// Drags across the card and holds at the end, so the distance decides and not the speed.
    @MainActor
    private func swipe(
        _ app: XCUIApplication, from: CGFloat, to: CGFloat, y: CGFloat? = nil, capture: String? = nil
    ) {
        let line = y ?? app.staticTexts["approval-summary"].firstMatch.frame.midY
        let shot = MidSwipeShot()
        if capture != nil { shot.start() }
        point(app, x: from, y: line).press(
            forDuration: 0.05, thenDragTo: point(app, x: to, y: line),
            withVelocity: .default, thenHoldForDuration: capture == nil ? 0.4 : 2.5
        )
        shot.stop()
        guard let capture else { return }
        for (index, image) in shot.images.enumerated() {
            attach(image, "\(capture) \(index + 1)")
        }
    }

    @MainActor
    private func record(_ name: String, _ app: XCUIApplication) {
        attach(app.screenshot(), name)
    }

    @MainActor
    private func attach(_ screenshot: XCUIScreenshot, _ name: String) {
        let attachment = XCTAttachment(screenshot: screenshot)
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}

/// Screenshots taken while a drag still holds. The drag call blocks the test, but it runs the main run loop.
@MainActor
private final class MidSwipeShot {
    private(set) var images: [XCUIScreenshot] = []
    private var timer: Timer?

    func start() {
        let timer = Timer(timeInterval: 0.8, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated {
                guard let self, self.images.count < 4 else { return }
                self.images.append(XCUIScreen.main.screenshot())
            }
        }
        RunLoop.main.add(timer, forMode: .common)
        self.timer = timer
    }

    func stop() {
        timer?.invalidate()
        timer = nil
    }
}
