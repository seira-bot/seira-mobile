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
    func testTheInboxListsWhatTheBoardNeedsAndTheBoardListsTheApproval() {
        let app = launchInbox("full")
        XCTAssertTrue(row("Upload the press kit", showing: "The folder is full.", in: app).waitForExistence(timeout: 10))
        XCTAssertTrue(row("App Store screenshots", showing: "Asked you something", in: app).exists)
        recordScreenshot("Inbox with work that needs you", in: app)

        openBoard(app)
        let approval = app.buttons["board-chat.preview-scout"]
        for _ in 0..<4 where !approval.waitForExistence(timeout: 2) { app.swipeUp(velocity: .slow) }
        XCTAssertTrue(approval.exists, "an approval that the Board does not hold shows in Needs you")
        recordScreenshot("Board with an approval", in: app)
    }

    @MainActor
    func testACardMovesThroughItsMenu() {
        let app = launchInbox("full")
        openBoard(app)
        let renew = moveMenu("todo:2", in: app)
        XCTAssertEqual(renew.label, "Move Renew the domain")
        XCTAssertFalse(app.buttons["board-move.todo:1"].exists, "a todo without a bot has no move")
        renew.tap()
        XCTAssertTrue(app.buttons["Start now"].waitForExistence(timeout: 5))
        recordScreenshot("Board move menu", in: app)
        app.buttons["Start now"].tap()
        XCTAssertTrue(renew.waitForNonExistence(timeout: 5))
        XCTAssertTrue(row("Renew the domain", showing: "Working", in: app).waitForExistence(timeout: 5))
        recordScreenshot("Board after a move", in: app)

        moveMenu("handoff:3", in: app).tap()
        choose("Move to Done", in: app)
        let refused = app.descendants(matching: .any).matching(
            NSPredicate(format: "label CONTAINS %@", "Couldn't move this card: Forge is still working on it.")
        ).firstMatch
        XCTAssertTrue(refused.waitForExistence(timeout: 5))
        recordScreenshot("Board move refused", in: app)
    }

    @MainActor
    func testFinishedWorkAsksBeforeItStartsAgain() {
        let app = launchInbox("full")
        openBoard(app)
        let plan = moveMenu("todo:3", in: app)
        plan.tap()
        choose("Move to To do", in: app)
        let alert = app.alerts["Do this work again?"]
        XCTAssertTrue(alert.waitForExistence(timeout: 5))
        recordScreenshot("Board redo question", in: app)
        alert.buttons["Cancel"].tap()
        XCTAssertTrue(alert.waitForNonExistence(timeout: 5))
        XCTAssertTrue(plan.exists)

        plan.tap()
        choose("Move to To do", in: app)
        XCTAssertTrue(alert.waitForExistence(timeout: 5))
        alert.buttons["Do it again"].tap()
        XCTAssertTrue(alert.waitForNonExistence(timeout: 5))
        app.swipeDown()
        XCTAssertTrue(row("Write the plan", showing: "Waiting for a bot", in: app).waitForExistence(timeout: 5))
        recordScreenshot("Board after a redo", in: app)
    }

    @MainActor
    func testAGoalIsOneCardThatOpensItsParts() {
        let app = launchInbox("goals")
        openBoard(app)
        let goal = app.buttons["board-goal.goal:1"]
        XCTAssertTrue(goal.waitForExistence(timeout: 5))
        XCTAssertTrue(goal.label.contains("1 of 3 done · 1 needs you"), goal.label)
        XCTAssertFalse(row("Draw the header", showing: "Asked you something", in: app).exists)
        XCTAssertTrue(row("Compare hotel prices", showing: "Finished", in: app).exists)
        recordScreenshot("Board with a goal", in: app)

        goal.tap()
        let asking = row("Draw the header", showing: "Light or dark background?", in: app)
        XCTAssertTrue(asking.waitForExistence(timeout: 5))
        let working = row("Build the order form", showing: "Working", in: app)
        let finished = row("Write the menu text", showing: "Finished", in: app)
        XCTAssertLessThan(asking.frame.minY, working.frame.minY)
        XCTAssertLessThan(working.frame.minY, finished.frame.minY)
        XCTAssertTrue(app.buttons["board-move.handoff:13"].waitForExistence(timeout: 5))
        recordScreenshot("Goal page", in: app)

        app.buttons["Back"].firstMatch.tap()
        XCTAssertTrue(goal.waitForExistence(timeout: 5), "Back returns to the Board")
        goal.tap()
        XCTAssertTrue(working.waitForExistence(timeout: 5))
        working.tap()
        XCTAssertTrue(working.waitForNonExistence(timeout: 5))
        recordScreenshot("Chat from a goal", in: app)
    }

    @MainActor
    private func row(_ title: String, showing state: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any).matching(
            NSPredicate(format: "label CONTAINS %@ AND label CONTAINS %@", title, state)
        ).firstMatch
    }

    @MainActor
    private func choose(_ action: String, in app: XCUIApplication) {
        let button = app.buttons[action]
        XCTAssertTrue(button.waitForExistence(timeout: 5), action)
        button.tap()
    }

    /// The menu of a card, scrolled clear of the tab bar.
    @MainActor
    private func moveMenu(_ id: String, in app: XCUIApplication) -> XCUIElement {
        let menu = app.buttons["board-move.\(id)"]
        let limit = app.frame.maxY - 140
        for _ in 0..<6 where !menu.waitForExistence(timeout: 2) || menu.frame.maxY > limit {
            app.swipeUp(velocity: .slow)
        }
        XCTAssertTrue(menu.exists, id)
        return menu
    }

    @MainActor
    func testAnEmptyBoardStaysVisible() {
        let app = launchInbox("empty")
        openBoard(app)
        XCTAssertTrue(app.staticTexts["Nothing here"].firstMatch.waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["board-chat.preview-scout"].exists, "the approval of the preview shows in Needs you")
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
    func testANewTodoShowsOnTheBoardAndARefusedOneKeepsItsText() {
        let app = launchInbox("full")
        openBoard(app)
        let plus = app.buttons["board-todo-add"]
        XCTAssertTrue(plus.waitForExistence(timeout: 10))
        plus.tap()
        let title = app.textFields["new-todo-title"]
        XCTAssertTrue(title.waitForExistence(timeout: 5))
        let add = app.buttons["new-todo-add"]
        XCTAssertFalse(add.isEnabled, "a todo needs a title")
        title.tap()
        title.typeText("Refuse")
        recordScreenshot("New todo", in: app)
        add.tap()
        XCTAssertTrue(app.staticTexts["Couldn't add this todo: You cannot give work to this bot."].waitForExistence(timeout: 5))
        XCTAssertEqual(title.value as? String, "Refuse")
        recordScreenshot("New todo refused", in: app)

        title.tap()
        title.typeText("d the deposit")
        add.tap()
        XCTAssertTrue(title.waitForNonExistence(timeout: 5))
        XCTAssertTrue(row("Refused the deposit", showing: "Waiting for a bot", in: app).waitForExistence(timeout: 5))
        recordScreenshot("Board with the new todo", in: app)
    }

    @MainActor
    func testAComputerWithoutTheTodoRouteShowsNoPlus() {
        let app = launchInbox("goals")
        openBoard(app)
        XCTAssertFalse(app.buttons["board-todo-add"].waitForExistence(timeout: 5))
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
        // The store preview always holds one approval, at the top of the Inbox.
        let decision = app.otherElements["decision-card"]
        // The first tap after a slow launch on a new simulator can have no effect.
        if !decision.waitForExistence(timeout: 5), !inbox.isSelected {
            recordScreenshot("Inbox needed a second tap", in: app)
            inbox.tap()
        }
        XCTAssertTrue(decision.waitForExistence(timeout: 10))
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
