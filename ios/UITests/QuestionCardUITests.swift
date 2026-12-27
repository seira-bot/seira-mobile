import XCTest

/// Runs against the bundled QuestionPreview fleet. Mochi waits on a flat
/// question with nothing to pick, under an earlier one already answered; Pip
/// on a flat question with options; Juniper on a structured question with no
/// options; Fern on a flat question whose options are "Allow" and "Deny". No
/// paired computer and no API client, so nothing is sent.
final class QuestionCardUITests: XCTestCase {
    /// The computer's `ask_user` with no choices used to leave nothing to tap.
    /// The card opens to an answer field, and the composer answers it too.
    @MainActor
    func testAFlatQuestionWithNothingToPickOpensAnAnswerField() {
        let app = launchPreview(bot: "Mochi")

        XCTAssertTrue(app.staticTexts["Which email address should the reminder come from?"].firstMatch.waitForExistence(timeout: 5))
        let field = app.descendants(matching: .any)["card-answer-field"].firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 3), "the answer field is open")
        XCTAssertEqual(field.placeholderValue, "Type your answer")
        let send = app.buttons["card-answer-send"]
        XCTAssertTrue(send.exists)
        XCTAssertFalse(send.isEnabled, "nothing typed, nothing to send")

        // The earlier question shows the words it was answered with.
        XCTAssertTrue(app.staticTexts["Friday, after lunch"].exists)

        let input = messageInput(app)
        XCTAssertEqual(input.placeholderValue, "Answer Mochi…")
        screenshot("Flat question with no options", in: app)

        field.tap()
        field.typeText("billing@example.com")
        XCTAssertTrue(send.isEnabled)
        screenshot("Flat question answer typed", in: app)
    }

    /// Options stay stacked; the field sits under them for anything else.
    @MainActor
    func testAFlatQuestionWithOptionsTakesWordsUnderThem() {
        let app = launchPreview(bot: "Pip")

        let last = app.buttons["Keep it short: Invoice due"]
        XCTAssertTrue(last.waitForExistence(timeout: 5))
        XCTAssertTrue(app.descendants(matching: .any)["card-options-stacked"].exists)
        let field = app.descendants(matching: .any)["card-answer-field"].firstMatch
        XCTAssertTrue(field.exists)
        XCTAssertEqual(field.placeholderValue, "Type your own answer")
        XCTAssertGreaterThanOrEqual(field.frame.minY, last.frame.maxY, "under the options")

        XCTAssertEqual(messageInput(app).placeholderValue, "Answer Pip…")
        screenshot("Flat question with options and an answer field", in: app)
    }

    /// A structured question with no options opens straight to its field
    /// instead of a lone "Other" row.
    @MainActor
    func testAStructuredQuestionWithNothingToPickOpensItsField() {
        let app = launchPreview(bot: "Juniper")

        XCTAssertTrue(app.staticTexts["Which folder should they go in?"].firstMatch.waitForExistence(timeout: 5))
        XCTAssertTrue(app.descendants(matching: .any)["question-answer-field"].exists)
        XCTAssertFalse(app.buttons["Other"].exists, "no lone Other row to tap first")
        XCTAssertTrue(app.buttons["Submit answer"].exists)
        XCTAssertEqual(messageInput(app).placeholderValue, "Answer Juniper…")
        screenshot("Structured question with no options", in: app)
    }

    /// A question's "Allow" and "Deny" are the bot's own words, not the
    /// computer's permission answers: Indonesian shows them as sent.
    @MainActor
    func testIndonesianShowsAQuestionsAllowAndDenyAsSent() {
        let app = launchPreview(bot: "Fern", language: "id")

        XCTAssertTrue(app.staticTexts["Should the filter allow or deny newsletters?"].firstMatch.waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["Allow"].firstMatch.exists, "Allow shows as sent")
        XCTAssertTrue(app.buttons["Deny"].firstMatch.exists, "Deny shows as sent")
        XCTAssertFalse(app.buttons["Izinkan"].exists, "a question's option is not translated")
        XCTAssertFalse(app.buttons["Tolak"].exists, "a question's option is not translated")
        XCTAssertTrue(app.descendants(matching: .any)["card-options-stacked"].exists, "laid out as a question")
        screenshot("Question with Allow and Deny, in Indonesian", in: app)
    }

    @MainActor
    private func launchPreview(bot: String, language: String = "en") -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.terminate()
        let locale = language == "id"
            ? ["-AppleLanguages", "(id)", "-AppleLocale", "id_ID"]
            : ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        let back = language == "id" ? "Kembali" : "Back"
        let placeholder = language == "id" ? "Jawab \(bot)…" : "Answer \(bot)…"
        app.launchArguments = locale + [
            "-store-preview", "-question-preview",
            "-companion.prefs.islandIntro", "never",
            "-companion.prefs.rosterDensity", "comfortable",
            "-companion.onboarding.welcomeSeen", "YES",
            "-companion.onboarding.notificationsSeen", "YES"
        ]
        app.launch()
        if app.buttons[language == "id" ? "Hubungkan komputer" : "Connect computer"].exists {
            app.terminate()
            app.launch()
        }
        let input = messageInput(app)
        // A restored chat may be another bot's: go back to the roster first.
        if input.waitForExistence(timeout: 3), input.placeholderValue != placeholder,
           app.buttons[back].exists {
            app.buttons[back].tap()
            _ = input.waitForNonExistence(timeout: 3)
        }
        if !input.exists || input.placeholderValue != placeholder {
            let row = app.buttons["chat-row.preview-\(bot.lowercased())"].firstMatch
            XCTAssertTrue(app.revealOnRoster(row), "\(bot) on the roster, clear of the bottom bar")
            // A slow simulator needs more than a few seconds to open the chat.
            // Tap again only when the roster is still there.
            for _ in 0..<3 where !input.exists && row.exists {
                row.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.88)).tap()
                _ = input.waitForExistence(timeout: 15)
            }
            _ = input.waitForExistence(timeout: 5)
        }
        XCTAssertTrue(input.exists, "\(bot)'s chat opened")
        return app
    }

    /// The box around the field has the same identifier.
    @MainActor
    private func messageInput(_ app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(
            format: "identifier == %@ AND elementType IN %@", "message-input",
            [XCUIElement.ElementType.textField.rawValue, XCUIElement.ElementType.textView.rawValue]
        )).firstMatch
    }

    @MainActor
    private func screenshot(_ name: String, in app: XCUIApplication) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
