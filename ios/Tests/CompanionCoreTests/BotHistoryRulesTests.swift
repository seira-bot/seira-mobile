import XCTest
@testable import CompanionCore

final class BotHistoryRulesTests: XCTestCase {
    private let restorable = BotHistoryRow(id: "h1", at: 1_000, actor: "you", via: "desktop", field: "soul", summary: "Instructions changed", canRestore: true)
    private let lost = BotHistoryRow(id: "h2", at: 3_000, actor: "Kiwi", via: "tool", field: "soul", summary: "Instructions rewritten", restoreUnavailableReason: "Too old to restore.")
    private let title = BotHistoryRow(id: "h3", at: 2_000, actor: "you", via: "phone", field: "title", summary: "Title changed")

    func testSortsNewestFirst() {
        XCTAssertEqual(BotHistoryRules.sorted([restorable, lost, title]).map(\.id), ["h2", "h3", "h1"])
    }

    func testOnlyAnAdminCanUndoARestorableInstructionsChange() {
        XCTAssertTrue(BotHistoryRules.canUndo(restorable, canAdminister: true))
        XCTAssertFalse(BotHistoryRules.canUndo(restorable, canAdminister: false))
        XCTAssertFalse(BotHistoryRules.canUndo(lost, canAdminister: true))
        XCTAssertFalse(BotHistoryRules.canUndo(title, canAdminister: true))
    }

    func testAnInstructionsChangeThatCannotBeRestoredSaysWhy() {
        XCTAssertTrue(BotHistoryRules.showsReason(lost))
        XCTAssertFalse(BotHistoryRules.showsReason(restorable))
        XCTAssertFalse(BotHistoryRules.showsReason(title))
    }
}
