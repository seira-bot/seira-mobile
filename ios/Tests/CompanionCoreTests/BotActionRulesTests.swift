import XCTest
@testable import CompanionCore

final class BotActionRulesTests: XCTestCase {
    private func bot(threadId: String, pinned: Bool? = nil, tasks: [BotTask]? = nil) -> Bot {
        var bot = Bot(
            id: "b", threadId: threadId, name: "Scout", title: "", description: "",
            notifications: true, color: "green", unread: false,
            modelSelection: ModelSelection(instanceId: "codex", model: "m"), createdAt: 1
        )
        bot.pinned = pinned
        bot.tasks = tasks
        return bot
    }

    private func task(_ id: String, busy: Bool? = nil, activity: String? = nil, routineRunId: String? = nil) -> BotTask {
        var task = BotTask(threadId: id, title: "x", createdAt: 1)
        task.busy = busy
        task.activity = activity
        task.routineRunId = routineRunId
        return task
    }

    func testCopyIsHiddenWhenTheBotHasNoConversation() {
        XCTAssertEqual(BotActionRules.visible(for: bot(threadId: "")), [.newThread, .pin, .markUnread, .markAllRead, .move])
        XCTAssertTrue(BotActionRules.visible(for: bot(threadId: "t1")).contains(.copyID))
    }

    func testAnAdminSeesOnlyTheSupportedBotActions() {
        let bot = bot(threadId: "t1", tasks: [task("t1"), task("t2")])
        XCTAssertEqual(
            BotActionRules.visible(for: bot, canAdminister: true, pause: PauseState()),
            [.newThread, .pin, .markUnread, .markAllRead, .move, .pause, .pauseAll, .copyID, .archive, .deleteAll]
        )
    }

    func testPausingShowsForAnAdminOnceThePauseStateIsKnown() {
        let known = PauseState()
        XCTAssertFalse(BotActionRules.visible(for: bot(threadId: "t1"), canAdminister: false, pause: known).contains(.pause))
        XCTAssertFalse(BotActionRules.visible(for: bot(threadId: "t1"), canAdminister: true, pause: nil).contains(.pause))
        XCTAssertEqual(
            BotActionRules.visible(for: bot(threadId: "t1"), canAdminister: true, pause: known),
            [.newThread, .pin, .markUnread, .markAllRead, .move, .pause, .pauseAll, .copyID, .archive]
        )
    }

    func testABotPausedWithItsDepartmentOrEveryBotIsResumedFromThere() {
        XCTAssertTrue(BotActionRules.pauseHeldElsewhere(bot(threadId: "t1"), PauseState(departments: ["Sales"], heldBots: ["b"])))
        XCTAssertFalse(BotActionRules.pauseHeldElsewhere(bot(threadId: "t1"), PauseState(bots: ["b"], heldBots: ["b"])))
        XCTAssertFalse(BotActionRules.pauseHeldElsewhere(bot(threadId: "t1"), PauseState()))
    }

    func testDeleteAllNeedsAnAdminAndTwoThreadsAndSkipsARoutinesRuns() {
        let two = bot(threadId: "t1", tasks: [task("t1"), task("t2")])
        let oneAndARun = bot(threadId: "t1", tasks: [task("t1"), task("r1", routineRunId: "run")])
        XCTAssertTrue(BotActionRules.visible(for: two, canAdminister: true).contains(.deleteAll))
        XCTAssertFalse(BotActionRules.visible(for: two, canAdminister: false).contains(.deleteAll))
        XCTAssertFalse(BotActionRules.visible(for: oneAndARun, canAdminister: true).contains(.deleteAll))
        XCTAssertEqual(BotActionRules.deletableThreads(oneAndARun).map(\.threadId), ["t1"])
    }

    func testARunningThreadMeansNoFreshConversation() {
        XCTAssertTrue(BotActionRules.deleteAllStartsFresh(bot(threadId: "t1", tasks: [task("t1"), task("t2")])))
        XCTAssertFalse(BotActionRules.deleteAllStartsFresh(bot(threadId: "t1", tasks: [task("t1"), task("t2", busy: true)])))
        XCTAssertFalse(BotActionRules.deleteAllStartsFresh(bot(threadId: "t1", tasks: [task("t1", activity: "working"), task("t2")])))
    }

    func testBulkDeleteSplitsIntoChunksAndSumsTheAnswers() throws {
        let ids = (0..<450).map { "t\($0)" }
        XCTAssertEqual(BulkDeleteOutcome.chunks(ids).map(\.count), [200, 200, 50])
        XCTAssertEqual(BulkDeleteOutcome.chunks([]), [])

        let answer = try JSONDecoder().decode(
            BulkDeleteResponse.self,
            from: Data(#"{"deleted":["t1","t2"],"refused":[{"threadId":"t3","reason":"busy"},{"threadId":"t4","reason":"not-found"}]}"#.utf8)
        )
        var outcome = BulkDeleteOutcome()
        outcome.add(answer)
        outcome.add(answer)
        XCTAssertEqual(outcome, BulkDeleteOutcome(deleted: 4, busy: 2, missing: 2))
    }

    func testArchiveIsForAnAdminNeverTheBuiltInBotAndKeepsAChiefAndTheLastActiveBot() {
        let plain = bot(threadId: "t1")
        XCTAssertFalse(BotActionRules.visible(for: plain, canAdminister: false).contains(.archive))
        var builtIn = bot(threadId: "t0")
        builtIn.defaultBot = .object([:])
        XCTAssertFalse(BotActionRules.visible(for: builtIn, canAdminister: true).contains(.archive))
        var chief = plain
        chief.chiefOfStaff = true
        var other = bot(threadId: "t2")
        XCTAssertEqual(BotActionRules.archiveBlock(chief, bots: [chief, other]), .chief)
        XCTAssertNil(BotActionRules.archiveBlock(plain, bots: [plain, other]))
        other.hidden = true
        XCTAssertEqual(BotActionRules.archiveBlock(plain, bots: [plain, other]), .last)
        XCTAssertEqual(ArchivedBots.of([plain, other]).map(\.threadId), ["t2"])
        var moved = bot(threadId: "t3")
        moved.hidden = true
        moved.movedTo = .object(["state": .string("moved")])
        XCTAssertEqual(ArchivedBots.of([plain, other, moved]).map(\.threadId), ["t2"])
    }

    func testOnlyTheBuiltInBotCanLeaveTheSidebarForAnyPairing() {
        let plain = bot(threadId: "t1")
        var builtIn = bot(threadId: "t0")
        builtIn.defaultBot = .object([:])
        for admin in [false, true] {
            XCTAssertTrue(BotActionRules.visible(for: builtIn, canAdminister: admin).contains(.sidebar))
            XCTAssertFalse(BotActionRules.visible(for: plain, canAdminister: admin).contains(.sidebar))
        }
        XCTAssertFalse(BotActionRules.isOffSidebar(builtIn))
        builtIn.sidebarHidden = true
        XCTAssertTrue(BotActionRules.isOffSidebar(builtIn))
        XCTAssertTrue(BotActionRules.visible(for: builtIn).contains(.sidebar))
        var other = plain
        other.sidebarHidden = true
        XCTAssertFalse(BotActionRules.isOffSidebar(other))
        XCTAssertFalse(BotActionRules.visible(for: other).contains(.sidebar))
    }

    func testPinReadsFromTheBot() {
        XCTAssertFalse(BotActionRules.isPinned(bot(threadId: "t1")))
        XCTAssertTrue(BotActionRules.isPinned(bot(threadId: "t1", pinned: true)))
    }

    func testDuplicateNeedsTheComputersOfferAndAnUnpausedSharedBot() {
        let plain = bot(threadId: "t1")
        let known = PauseState()
        XCTAssertFalse(BotActionRules.visible(for: plain, canAdminister: true, pause: known).contains(.duplicate))
        XCTAssertTrue(BotActionRules.visible(for: plain, canAdminister: true, pause: known, canDuplicate: true).contains(.duplicate))
        XCTAssertTrue(BotActionRules.visible(for: plain, canDuplicate: true).contains(.duplicate))
        XCTAssertFalse(BotActionRules.visible(for: plain, canAdminister: true, pause: nil, canDuplicate: true).contains(.duplicate))
        var own = plain
        own.defaultBot = .object(["person": .string("sam@example.com")])
        XCTAssertFalse(BotActionRules.visible(for: own, canDuplicate: true).contains(.duplicate))
    }
}
