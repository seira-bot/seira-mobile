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

        run.tap()
        let status = app.staticTexts["workflow-run-status"]
        XCTAssertTrue(status.waitForExistence(timeout: 10))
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
    private func scroll(to element: XCUIElement, in app: XCUIApplication) {
        for _ in 0..<6 where !(element.exists && element.isHittable) { app.swipeUp() }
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
