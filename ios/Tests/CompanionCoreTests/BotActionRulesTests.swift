import XCTest
@testable import CompanionCore

final class BotActionRulesTests: XCTestCase {
    private func bot(threadId: String, pinned: Bool? = nil) -> Bot {
        var bot = Bot(
            id: "b", threadId: threadId, name: "Scout", title: "", description: "",
            notifications: true, color: "green", unread: false,
            modelSelection: ModelSelection(instanceId: "codex", model: "m"), createdAt: 1
        )
        bot.pinned = pinned
        return bot
    }

    func testCopyIsHiddenWhenTheBotHasNoConversation() {
        XCTAssertEqual(BotActionRules.visible(for: bot(threadId: "")), [.newThread, .pin, .markUnread, .markAllRead, .move])
        XCTAssertTrue(BotActionRules.visible(for: bot(threadId: "t1")).contains(.copyID))
    }

    func testPausingShowsForAnAdminOnceThePauseStateIsKnown() {
        let known = PauseState()
        XCTAssertFalse(BotActionRules.visible(for: bot(threadId: "t1"), canAdminister: false, pause: known).contains(.pause))
        XCTAssertFalse(BotActionRules.visible(for: bot(threadId: "t1"), canAdminister: true, pause: nil).contains(.pause))
        XCTAssertEqual(
            BotActionRules.visible(for: bot(threadId: "t1"), canAdminister: true, pause: known),
            [.newThread, .pin, .markUnread, .markAllRead, .move, .pause, .pauseAll, .copyID]
        )
    }

    func testABotPausedWithItsDepartmentOrEveryBotIsResumedFromThere() {
        XCTAssertTrue(BotActionRules.pauseHeldElsewhere(bot(threadId: "t1"), PauseState(departments: ["Sales"], heldBots: ["b"])))
        XCTAssertFalse(BotActionRules.pauseHeldElsewhere(bot(threadId: "t1"), PauseState(bots: ["b"], heldBots: ["b"])))
        XCTAssertFalse(BotActionRules.pauseHeldElsewhere(bot(threadId: "t1"), PauseState()))
    }

    func testPinReadsFromTheBot() {
        XCTAssertFalse(BotActionRules.isPinned(bot(threadId: "t1")))
        XCTAssertTrue(BotActionRules.isPinned(bot(threadId: "t1", pinned: true)))
    }
}
