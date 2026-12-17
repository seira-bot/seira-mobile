import XCTest

/// Iris's chat in the bundled ImagePreview fleet ends on a settled reply with
/// one code block. Offline: no API client or paired user data.
final class CodeCopyUITests: XCTestCase {
    @MainActor
    func testTheCopyButtonOfASettledCodeBlockIsTappableAndSaysCopied() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.terminate()
        app.launchArguments = [
            "-store-preview", "-images-preview",
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US",
            "-companion.prefs.islandIntro", "never",
            "-companion.onboarding.welcomeSeen", "YES",
            "-companion.onboarding.notificationsSeen", "YES",
        ]
        app.launch()
        if app.buttons["Back"].waitForExistence(timeout: 3) { app.returnFromChatToHome() }
        let row = app.buttons["chat-row.preview-iris"]
        XCTAssertTrue(row.waitForExistence(timeout: 10), "Iris on the roster")
        let input = app.descendants(matching: .any)["message-input"]
        for _ in 0..<3 where !input.exists {
            row.tap()
            _ = input.waitForExistence(timeout: 3)
        }
        XCTAssertTrue(input.exists, "Iris's chat opened")

        let copy = app.buttons["code-copy"]
        XCTAssertTrue(copy.waitForExistence(timeout: 5), "the settled code block offers Copy")
        XCTAssertEqual(copy.label, "Copy")
        XCTAssertTrue(copy.isHittable, "Copy can be tapped")
        XCTAssertGreaterThanOrEqual(copy.frame.width, 44, "Copy is at least 44 points wide")
        XCTAssertGreaterThanOrEqual(copy.frame.height, 44, "Copy is at least 44 points tall")

        copy.tap()
        let copied = NSPredicate(format: "label == %@", "Copied")
        expectation(for: copied, evaluatedWith: copy)
        waitForExpectations(timeout: 3)
        screenshot("Copy button after a tap")
    }

    @MainActor
    private func screenshot(_ name: String) {
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
