import XCTest

/// The workflows on Automations, against bundled made-up data. No computer is paired.
final class WorkflowUITests: XCTestCase {
    @MainActor
    func testAFailedStepRunsAgainAndOpensItsChat() {
        let app = launchAutomations("full")
        let row = app.buttons.matching(NSPredicate(
            format: "identifier == %@ AND label CONTAINS %@", "workflow-row-preview-digest", "Used by Friday digest"
        )).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 10))
        recordScreenshot("Workflows full", in: app)

        row.tap()
        XCTAssertTrue(app.buttons["workflow-start-preview-routine"].waitForExistence(timeout: 10))
        recordScreenshot("Workflow", in: app)
        let run = app.buttons["workflow-run-preview-run-failed"]
        scroll(to: run, in: app)
        recordScreenshot("Workflow runs", in: app)

        let tapped = run.frame
        run.tap()
        let status = app.staticTexts["workflow-run-status"]
        XCTAssertTrue(status.waitForExistence(timeout: 10), "tapped \(tapped) in \(app.frame): \(app.debugDescription)")
        XCTAssertEqual(status.label, "Failed at Forge")
        recordScreenshot("Workflow run", in: app)
        let again = app.buttons["workflow-again-publish"]
        scroll(to: again, in: app)
        recordScreenshot("Workflow run, failed step", in: app)

        again.tap()
        XCTAssertTrue(app.staticTexts["Started a new run from Forge"].waitForExistence(timeout: 5))
        XCTAssertFalse(again.exists, "one start on this page")
        recordScreenshot("Workflow run, started again", in: app)

        let chat = app.buttons["workflow-chat-publish"]
        scroll(to: chat, in: app)
        chat.tap()
        XCTAssertTrue(chat.waitForNonExistence(timeout: 5), "the chat replaces the run")
        recordScreenshot("Chat from a workflow step", in: app)
    }

    @MainActor
    func testAnEmptyListSaysWhereWorkflowsAreMade() {
        let app = launchAutomations("empty")
        XCTAssertTrue(
            app.staticTexts["You have no workflows yet. Make one in Seira on your computer."]
                .waitForExistence(timeout: 10)
        )
        recordScreenshot("Workflows empty", in: app)
    }

    @MainActor
    func testARefusalAndAFailureShowInPlace() {
        var app = launchAutomations("refused")
        XCTAssertTrue(app.staticTexts["This phone has no permission to see workflows."].waitForExistence(timeout: 10))
        recordScreenshot("Workflows refused", in: app)

        app = launchAutomations("offline")
        XCTAssertTrue(
            app.staticTexts["Couldn't load your workflows. Check that you're online and try again."]
                .waitForExistence(timeout: 10)
        )
        XCTAssertTrue(app.buttons["Try again"].exists)
        recordScreenshot("Workflows offline", in: app)
    }

    @MainActor
    func testAComputerWithoutTheRouteShowsNoGroup() {
        let app = launchAutomations("missing")
        XCTAssertTrue(app.staticTexts["No routines"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.staticTexts["Workflows"].waitForExistence(timeout: 3))
        recordScreenshot("Automations without workflows", in: app)
    }

    @MainActor
    func testNewWordsOfAStepAreSaved() {
        let app = launchAutomations("full")
        openStep("skip", in: app, named: "Workflow, steps to change")
        let text = app.descendants(matching: .any)["workflow-words-text"].firstMatch
        XCTAssertTrue(text.waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["workflow-words-save"].isEnabled, "nothing changed yet")
        text.tap()
        text.typeText(" See you next Friday.")
        recordScreenshot("Workflow step, new words", in: app)
        app.buttons["workflow-words-save"].tap()
        XCTAssertTrue(app.buttons["workflow-words-save"].waitForNonExistence(timeout: 10))
        let step = app.buttons.matching(NSPredicate(
            format: "identifier == %@ AND label CONTAINS %@", "workflow-step-skip", "See you next Friday."
        )).firstMatch
        XCTAssertTrue(step.waitForExistence(timeout: 5))
        recordScreenshot("Workflow, new words saved", in: app)
    }

    @MainActor
    func testAFailedSaveKeepsTheTextAndSaysWhy() {
        for (kind, words) in [
            ("words-changed", "This workflow changed in the meantime."),
            ("words-refused", "You can chat with Forge, but not change it."),
            ("words-missing", "Update Seira on it.")
        ] {
            let app = launchAutomations(kind)
            openStep("publish", in: app)
            let text = app.descendants(matching: .any)["workflow-words-text"].firstMatch
            XCTAssertTrue(text.waitForExistence(timeout: 5))
            text.tap()
            text.typeText(" Tell the team.")
            app.buttons["workflow-words-save"].tap()
            let problem = app.staticTexts["workflow-words-problem"]
            XCTAssertTrue(problem.waitForExistence(timeout: 10), kind)
            XCTAssertTrue(problem.label.contains(words), problem.label)
            XCTAssertTrue((text.value as? String ?? "").contains("Tell the team."), kind)
            XCTAssertEqual(app.staticTexts["workflow-words-newer"].exists, kind == "words-changed", kind)
            recordScreenshot("Workflow step, \(kind)", in: app)
        }
    }

    @MainActor
    func testAnOlderComputerOffersNoChange() {
        let app = launchAutomations("words-old")
        let row = app.buttons["workflow-row-preview-digest"]
        XCTAssertTrue(row.waitForExistence(timeout: 10))
        row.tap()
        XCTAssertTrue(app.buttons["workflow-start-preview-routine"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.buttons["workflow-step-collect"].waitForExistence(timeout: 3))
        recordScreenshot("Workflow on an older computer", in: app)
    }

    @MainActor
    private func openStep(_ id: String, in app: XCUIApplication, named name: String? = nil) {
        let row = app.buttons["workflow-row-preview-digest"]
        XCTAssertTrue(row.waitForExistence(timeout: 10))
        row.tap()
        XCTAssertTrue(app.buttons["workflow-step-collect"].waitForExistence(timeout: 10))
        let step = app.buttons["workflow-step-\(id)"]
        scroll(to: step, in: app)
        if let name { recordScreenshot(name, in: app) }
        step.tap()
    }

    @MainActor
    private func scroll(to element: XCUIElement, in app: XCUIApplication) {
        // Clear of the tab bar too: a row behind it can count as hittable while the bar takes the tap.
        let clear = app.frame.maxY - 140
        for _ in 0..<6 where !(element.exists && element.isHittable && element.frame.maxY < clear) { app.swipeUp() }
        XCTAssertTrue(element.waitForExistence(timeout: 5))
    }

    @MainActor
    private func launchAutomations(_ kind: String) -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.terminate()
        app.launchArguments = [
            "-store-preview", "-workflow-preview", "-workflow-preview-kind", kind,
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US",
            "-companion.prefs.islandIntro", "never",
            "-companion.onboarding.welcomeSeen", "YES",
            "-companion.onboarding.notificationsSeen", "YES"
        ]
        app.launch()
        let automations = app.buttons["tab-automations"]
        if !automations.waitForExistence(timeout: 10) {
            app.terminate()
            app.launch()
        }
        XCTAssertTrue(automations.waitForExistence(timeout: 10))
        automations.tap()
        XCTAssertTrue(app.buttons["automations-what-should-happen"].waitForExistence(timeout: 5))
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
