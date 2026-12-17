import XCTest

/// Runs exclusively against the bundled ThreadPreview fleet. No account,
/// paired computer, message sends, or server mutations are involved.
final class ThreadNavigationUITests: XCTestCase {
    @MainActor
    func testPlusThreadsAndBackPreserveTheDraftAndUseOneList() {
        let app = launchPreview()
        openGmail(in: app)
        assertThread("Triage Gmail", in: app)
        let input = app.descendants(matching: .any).matching(identifier: "message-input").firstMatch
        input.tap()
        input.typeText("Gmail draft only")
        app.buttons["composer-plus"].tap()
        let sheet = app.scrollViews["chat-add-actions"]
        XCTAssertTrue(sheet.waitForExistence(timeout: 10))
        let threads = app.buttons["chat-add.tasks"]
        for _ in 0..<4 where !threads.exists || !threads.isHittable {
            sheet.swipeUp(velocity: .slow)
        }
        XCTAssertTrue(threads.isHittable)
        threads.tap()
        let active = app.buttons["thread-filter.active"]
        XCTAssertTrue(active.waitForExistence(timeout: 5))
        XCTAssertTrue(active.label.contains("3"))
        XCTAssertFalse(app.buttons["thread-list-row.preview-routine"].exists)
        app.buttons["thread-filter.waiting"].tap()
        XCTAssertTrue(app.staticTexts["No threads in this filter."].waitForExistence(timeout: 5))
        active.tap()
        let icloud = app.buttons["thread-list-row.preview-icloud"]
        XCTAssertTrue(icloud.waitForExistence(timeout: 10))
        icloud.tap()
        assertThread("Triage iCloud", in: app)
        XCTAssertNotEqual(input.value as? String, "Gmail draft only")
        app.buttons["Back"].tap()
        let gmail = app.buttons["thread-list-row.preview-gmail"]
        XCTAssertTrue(gmail.waitForExistence(timeout: 5))
        gmail.tap()
        assertThread("Triage Gmail", in: app)
        XCTAssertEqual(input.value as? String, "Gmail draft only")
        app.returnFromChatToHome()
        XCTAssertTrue(app.buttons["chat-row.preview-pepper"].waitForExistence(timeout: 5))
    }

    @MainActor
    func testOfflineCreationKeepsTheListAndManageActionAvailable() {
        let app = launchPreview()
        openGmail(in: app)
        assertThread("Triage Gmail", in: app)
        app.buttons["Back"].tap()
        let create = app.buttons["thread-list-new"]
        XCTAssertTrue(create.waitForExistence(timeout: 5))
        create.tap()
        XCTAssertTrue(app.staticTexts["thread-list-error"].waitForExistence(timeout: 5))
        XCTAssertTrue(create.isEnabled)
        app.buttons["thread-list-manage"].tap()
        XCTAssertTrue(app.buttons["select-threads"].waitForExistence(timeout: 5))
    }

    @MainActor
    func testReopeningBotRemembersSelectedThreadAcrossAppLaunches() {
        let app = launchPreview()
        openGmail(in: app)
        selectThread("preview-icloud", title: "Triage iCloud", in: app)
        app.returnFromChatToHome()
        app.buttons["chat-row.preview-pepper"].tap()
        recordScreenshot("Bot reopened after choosing iCloud", in: app)
        assertThread("Triage iCloud", in: app)
        app.terminate()
        app.launch()
        XCTAssertTrue(app.buttons["row-threads-toggle.preview-pepper"].waitForExistence(timeout: 10))
        app.buttons["chat-row.preview-pepper"].tap()
        assertThread("Triage iCloud", in: app)
        recordScreenshot("Remembered iCloud thread after relaunch", in: app)
    }

    @MainActor
    func testTopBarOpensThreadsWithIslandIntroEnabledAndSwitches() {
        let app = launchPreview(islandIntro: "always")
        openGmail(in: app)

        let topBarThreads = app.buttons["chat-menu"]
        // The chat header settles late on a loaded CI runner. 5s timed out
        // here while the thread open itself was correct, same as assertThread.
        XCTAssertTrue(topBarThreads.waitForExistence(timeout: 10))
        app.openAllThreads()
        let iCloud = app.buttons["thread-preview-icloud"]
        XCTAssertTrue(iCloud.waitForExistence(timeout: 5))
        recordScreenshot("Top bar opens the thread picker", in: app)
        iCloud.tap()
        assertThread("Triage iCloud", in: app)
        XCTAssertTrue(transcriptContains("I am reviewing iCloud here", in: app))

        // The same button switches again: it is the chat's one way to its
        // threads now that the name pill under the face is gone.
        app.openAllThreads()
        let weekend = app.buttons["thread-preview-weekend"]
        XCTAssertTrue(weekend.waitForExistence(timeout: 5))
        weekend.tap()
        assertThread("Plan weekend", in: app)
        XCTAssertFalse(transcriptContains("I am reviewing iCloud here", in: app))
    }

    @MainActor
    func testRosterShowsFolderThreadsAndSwitchesLocally() {
        rosterShowsFolderThreadsAndSwitchesLocally(density: nil)
    }

    /// Comfortable is still a choice in Settings: its Threads row and folder
    /// disclosure get the same check.
    @MainActor
    func testRosterShowsFolderThreadsAndSwitchesLocallyInComfortable() {
        rosterShowsFolderThreadsAndSwitchesLocally(density: "comfortable")
    }

    @MainActor
    private func rosterShowsFolderThreadsAndSwitchesLocally(density: String?) {
        let app = launchPreview(density: density)
        openGmail(in: app)
        assertThread("Triage Gmail", in: app)
        XCTAssertTrue(transcriptContains("I’m reviewing Gmail here", in: app))

        app.openAllThreads()
        let iCloud = app.buttons["thread-preview-icloud"]
        XCTAssertTrue(iCloud.waitForExistence(timeout: 5))
        XCTAssertTrue(iCloud.label.contains("Unread"))
        XCTAssertTrue(app.buttons["thread-preview-weekend"].label.contains("Queued"))
        XCTAssertFalse(app.buttons["thread-preview-routine"].exists)
        recordScreenshot("Thread picker with folder and runtime states", in: app)
        iCloud.tap()
        assertThread("Triage iCloud", in: app)
        XCTAssertTrue(transcriptContains("I am reviewing iCloud here", in: app))
        XCTAssertFalse(transcriptContains("I’m reviewing Gmail here", in: app))

        app.returnFromChatToHome()
        XCTAssertTrue(app.buttons["threads-toggle.preview-pepper"].waitForExistence(timeout: 5))
        app.buttons["thread.preview-gmail"].tap()
        assertThread("Triage Gmail", in: app)
        XCTAssertTrue(transcriptContains("I’m reviewing Gmail here", in: app))
        XCTAssertFalse(transcriptContains("I am reviewing iCloud here", in: app))
    }

    @MainActor
    func testGmailRendersATableAndTasks() {
        let app = launchPreview()
        openGmail(in: app)
        let wide = String(repeating: "W", count: 80)

        let grid = app.descendants(matching: .any)["message-preview-gmail-grid"]
        XCTAssertTrue(grid.waitForExistence(timeout: 5))
        func cell(_ label: String) -> XCUIElement {
            grid.descendants(matching: .any).matching(NSPredicate(format: "label == %@", label)).firstMatch
        }
        let labels = ["Alpha", "Beta", "one", wide]
        for label in labels {
            XCTAssertTrue(cell(label).waitForExistence(timeout: 5), label)
        }
        let alpha = cell("Alpha")
        let beta = cell("Beta")
        let one = cell("one")
        let token = cell(wide)
        XCTAssertEqual(alpha.frame.midY, beta.frame.midY, accuracy: 1)
        XCTAssertEqual(one.frame.midY, token.frame.midY, accuracy: 1)
        XCTAssertGreaterThan(one.frame.midY, alpha.frame.midY)
        XCTAssertEqual(alpha.frame.width, one.frame.width, accuracy: 1)
        XCTAssertEqual(beta.frame.width, token.frame.width, accuracy: 1)
        XCTAssertEqual(token.frame.height, one.frame.height, accuracy: 1)
        let cellIds = [
            "message-preview-gmail-grid-scroll-cell-0-0",
            "message-preview-gmail-grid-scroll-cell-0-1",
            "message-preview-gmail-grid-scroll-cell-1-0",
            "message-preview-gmail-grid-scroll-cell-1-1",
        ]
        let identified = cellIds.map { grid.descendants(matching: .any)[$0] }
        for (element, label) in zip(identified, labels) {
            XCTAssertTrue(element.waitForExistence(timeout: 5))
            XCTAssertEqual(element.label, label)
        }
        let order = identified.map(\.label)
        XCTAssertEqual(order, labels)
        func absent(_ label: String, in element: XCUIElement) {
            let match = element.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", label)).firstMatch
            XCTAssertFalse(match.exists, label)
        }
        absent("DATA TABLE", in: grid)
        absent("Copy CSV", in: grid)
        absent("rows", in: grid)
        absent("| --- | --- |", in: grid)

        let scroll = app.descendants(matching: .any)["message-preview-gmail-grid-scroll"]
        XCTAssertTrue(scroll.waitForExistence(timeout: 5))
        dragBelowHeader(token, in: app)
        let before = token.frame.origin.x
        token.swipeLeft()
        XCTAssertLessThan(token.frame.origin.x, before)

        let tasks = app.descendants(matching: .any)["message-preview-gmail-tasks"]
        XCTAssertTrue(tasks.waitForExistence(timeout: 5))
        XCTAssertTrue(tasks.descendants(matching: .any)["Quant baskets"].waitForExistence(timeout: 5))
        XCTAssertTrue(tasks.staticTexts["1."].exists)
        XCTAssertTrue(tasks.descendants(matching: .any)["completed, Ship the notes"].exists)
        XCTAssertFalse(tasks.buttons["completed, Ship the notes"].exists)
        XCTAssertTrue(tasks.descendants(matching: .any)["not completed, waiting"].exists)
        XCTAssertFalse(tasks.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "**")).firstMatch.exists)
        XCTAssertFalse(tasks.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "[x] Ship the notes")).firstMatch.exists)

        let mine = app.descendants(matching: .any)["message-preview-gmail-user-md"]
        XCTAssertTrue(mine.waitForExistence(timeout: 5))
        XCTAssertTrue(mine.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "| --- | --- |")).firstMatch.exists)
        XCTAssertTrue(mine.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "[x] done")).firstMatch.exists)
        recordScreenshot("Gmail table and task list", in: app)
    }

    @MainActor
    func testHomeSearchOpensAPageWithFilters() {
        homeSearchOpensAPageWithFilters(density: nil)
    }

    @MainActor
    func testHomeSearchOpensAPageWithFiltersInComfortable() {
        homeSearchOpensAPageWithFilters(density: "comfortable")
    }

    @MainActor
    private func homeSearchOpensAPageWithFilters(density: String?) {
        let app = launchPreview(density: density)
        app.buttons["home-search"].tap()
        let search = app.textFields["Search"]
        XCTAssertTrue(search.waitForExistence(timeout: 5))
        search.tap()
        search.typeText("iCloud")
        for chip in ["All", "Messages", "Bots", "Groups", "Routines"] {
            XCTAssertTrue(app.buttons[chip].exists, chip)
        }
        recordScreenshot("Home search for iCloud", in: app)
    }

    @MainActor
    func testSwitchingThreadsKeepsSeparateUnsentDrafts() {
        let app = launchPreview()
        openGmail(in: app)
        let input = app.descendants(matching: .any).matching(identifier: "message-input").firstMatch
        XCTAssertTrue(input.waitForExistence(timeout: 5))
        input.tap()
        input.typeText("Gmail draft only")

        selectThread("preview-icloud", title: "Triage iCloud", in: app)
        XCTAssertNotEqual(input.value as? String, "Gmail draft only")
        input.tap()
        input.typeText("iCloud draft only")

        selectThread("preview-gmail", title: "Triage Gmail", in: app)
        XCTAssertEqual(input.value as? String, "Gmail draft only")
        selectThread("preview-icloud", title: "Triage iCloud", in: app)
        XCTAssertEqual(input.value as? String, "iCloud draft only")
        recordScreenshot("Restored iCloud draft after switching threads", in: app)
    }

    @MainActor
    func testFailedCreationKeepsThreadPickerOpenWithError() {
        let app = launchPreview()
        openGmail(in: app)
        app.openAllThreads()
        let create = app.buttons["new-thread"]
        XCTAssertTrue(create.waitForExistence(timeout: 5))
        // The preview deliberately has no API client, so this cannot write
        // anywhere and exercises the failure path deterministically.
        create.tap()
        let error = app.descendants(matching: .any).matching(identifier: "thread-action-error").firstMatch
        XCTAssertTrue(error.waitForExistence(timeout: 5))
        XCTAssertTrue(error.label.contains("Couldn't create the thread"))
        XCTAssertTrue(create.exists)
        XCTAssertTrue(create.isEnabled)
        XCTAssertTrue(app.buttons["thread-preview-gmail"].exists)
        recordScreenshot("Failed creation keeps thread picker open", in: app)
        app.buttons["Done"].tap()
        assertThread("Triage Gmail", in: app)
    }

    @MainActor
    func testUpdatesKeepSiblingThreadsSeparate() {
        let app = launchPreview()
        app.buttons["updates-button"].tap()
        let gmail = app.buttons["update-preview-gmail"]
        let iCloud = app.buttons["update-preview-icloud"]
        let weekend = app.buttons["update-preview-weekend"]
        XCTAssertTrue(gmail.waitForExistence(timeout: 5))
        XCTAssertTrue(iCloud.exists)
        XCTAssertTrue(weekend.exists)
        XCTAssertTrue(gmail.label.contains("Triage Gmail"))
        XCTAssertTrue(iCloud.label.contains("Triage iCloud"))
        XCTAssertTrue(weekend.label.contains("Plan weekend"))
        XCTAssertFalse(app.buttons["update-preview-routine"].exists)
        XCTAssertTrue(app.staticTexts["3 active"].exists)
        if !iCloud.isHittable { app.swipeUp() }
        recordScreenshot("Separate updates for sibling threads", in: app)
        iCloud.tap()
        assertThread("Triage iCloud", in: app)
    }

    @MainActor
    func testBulkDeletionKeepsCurrentAndWorkingThread() {
        let app = launchPreview(extraArguments: ["-threads-preview-deletion"])
        openGmail(in: app)
        app.openAllThreads()
        app.buttons["select-threads"].tap()

        XCTAssertFalse(app.buttons["select-thread-preview-gmail"].isEnabled)
        XCTAssertFalse(app.buttons["select-thread-preview-routine"].exists)
        app.buttons["select-all-threads"].tap()
        XCTAssertTrue(app.buttons["delete-selected-threads"].label.contains("2"))
        app.buttons["delete-selected-threads"].tap()
        let confirmation = app.buttons["Delete 2 threads"]
        XCTAssertTrue(confirmation.waitForExistence(timeout: 5))
        recordScreenshot("Bulk delete confirmation with count", in: app)
        confirmation.tap()

        assertMissing(app.buttons["select-thread-preview-icloud"])
        assertMissing(app.buttons["select-thread-preview-weekend"])
        XCTAssertTrue(app.buttons["thread-preview-gmail"].waitForExistence(timeout: 5))
        app.buttons["Done"].tap()
        assertThread("Triage Gmail", in: app)
        XCTAssertTrue(transcriptContains("I’m reviewing Gmail here", in: app))
        app.returnFromChatToHome()
        // One thread is left, so the opened list holds only that thread.
        XCTAssertTrue(app.buttons["chat-row.preview-pepper"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["thread.preview-gmail"].waitForExistence(timeout: 5))
        assertMissing(app.buttons["thread.preview-icloud"])
        assertMissing(app.buttons["thread.preview-weekend"])
    }

    @MainActor
    func testBulkDeletionStopsOnFailureAndKeepsRemainingSelection() {
        let app = launchPreview(extraArguments: [
            "-threads-preview-deletion", "-threads-preview-deletion-fails-weekend"
        ])
        openGmail(in: app)
        app.openAllThreads()
        app.buttons["select-threads"].tap()
        app.buttons["select-all-threads"].tap()
        app.buttons["delete-selected-threads"].tap()
        let confirmation = app.buttons["Delete 2 threads"]
        XCTAssertTrue(confirmation.waitForExistence(timeout: 5))
        confirmation.tap()

        let error = app.descendants(matching: .any).matching(identifier: "thread-action-error").firstMatch
        XCTAssertTrue(error.waitForExistence(timeout: 5))
        XCTAssertTrue(error.label.contains("Deleted 1 of 2 threads"))
        XCTAssertTrue(error.label.contains("Synthetic deletion failure"))
        assertMissing(app.buttons["select-thread-preview-icloud"])
        let remaining = app.buttons["select-thread-preview-weekend"]
        XCTAssertTrue(remaining.exists)
        XCTAssertTrue(remaining.label.contains("Deselect"))
        XCTAssertTrue(app.buttons["delete-selected-threads"].label.contains("1"))
        recordScreenshot("Partial bulk deletion keeps the remaining thread selected", in: app)
    }

    /// These tests run the Advanced home, which lists threads under each bot.
    /// `density` nil starts from the install default (compact), whatever an
    /// earlier run saved; otherwise that density for this launch only.
    @MainActor
    private func launchPreview(
        extraArguments: [String] = [], islandIntro: String = "never", density: String? = nil
    ) -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        // Xcode may prelaunch the app after installing an updated build.
        // Restart it so Session initializes with the offline fixture flags.
        app.terminate()
        let densityArguments = density.map { ["-companion.prefs.rosterDensity", $0] }
            ?? ["-reset-list-density"]
        app.launchArguments = [
            "-store-preview", "-threads-preview",
            "-companion.prefs.advancedMode", "YES",
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US",
            "-companion.prefs.islandIntro", islandIntro,
            "-companion.onboarding.welcomeSeen", "YES",
            "-companion.onboarding.notificationsSeen", "YES"
        ] + densityArguments + extraArguments
        app.launch()
        // Simulator installation can restore an unpaired, prewarmed scene
        // without the preview arguments once. Restart only that wrong route;
        // a missing thread in an already-loaded fixture must still fail.
        if app.buttons["Connect computer"].exists {
            app.terminate()
            app.launch()
        }
        XCTAssertTrue(app.buttons["row-threads-toggle.preview-pepper"].waitForExistence(timeout: 10))
        return app
    }

    @MainActor
    private func openGmail(in app: XCUIApplication) {
        app.buttons["row-threads-toggle.preview-pepper"].tap()
        let toggle = app.buttons["threads-toggle.preview-pepper"]
        XCTAssertTrue(toggle.waitForExistence(timeout: 5))
        XCTAssertEqual(toggle.value as? String, "Expanded, 3 threads")
        let gmail = app.buttons["thread.preview-gmail"]
        XCTAssertTrue(gmail.waitForExistence(timeout: 5))
        XCTAssertTrue(gmail.label.contains("Working"))
        XCTAssertTrue(app.buttons["thread.preview-icloud"].label.contains("Unread"))
        XCTAssertTrue(app.buttons["thread.preview-weekend"].label.contains("Queued"))
        XCTAssertFalse(app.buttons["thread.preview-routine"].exists)
        recordScreenshot("Expanded home threads with Email folder", in: app)
        gmail.tap()
    }

    @MainActor
    private func selectThread(_ id: String, title: String, in app: XCUIApplication) {
        app.openAllThreads()
        let row = app.buttons["thread-\(id)"]
        XCTAssertTrue(row.waitForExistence(timeout: 5))
        row.tap()
        assertThread(title, in: app)
    }

    @MainActor
    private func assertThread(_ title: String, in app: XCUIApplication) {
        let header = app.buttons["chat-menu"]
        let expected = NSPredicate(format: "value == %@", title)
        let appeared = XCTNSPredicateExpectation(predicate: expected, object: header)
        // Thread headers settle late on a loaded CI runner; 5s timed out on
        // PRs 1576 and 1615 while the switch itself was correct.
        XCTAssertEqual(XCTWaiter.wait(for: [appeared], timeout: 10), .completed)
    }

    /// The chat opens at its end. A row under the floating header or the
    /// status bar does not get a swipe that starts on it.
    @MainActor
    private func dragBelowHeader(_ element: XCUIElement, in app: XCUIApplication) {
        let header = app.buttons["chat-menu"]
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        for _ in 0..<6 where element.frame.minY < header.frame.maxY + 12 {
            start.press(
                forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: 0, dy: 150)),
                withVelocity: .slow, thenHoldForDuration: 0.3
            )
        }
        XCTAssertGreaterThan(element.frame.minY, header.frame.maxY)
    }

    @MainActor
    private func transcriptContains(_ text: String, in app: XCUIApplication) -> Bool {
        app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch.exists
    }

    @MainActor
    private func assertMissing(_ element: XCUIElement) {
        let expectation = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "exists == false"), object: element
        )
        XCTAssertEqual(XCTWaiter.wait(for: [expectation], timeout: 5), .completed)
    }

    @MainActor
    private func recordScreenshot(_ name: String, in app: XCUIApplication) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
