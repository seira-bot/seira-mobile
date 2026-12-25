import Foundation
import XCTest
@testable import CompanionCore

/// `board-needs-you.json` is the server's own Board of one question, one failed hand-off, one failed run and one todo
/// with no bot. `board-needs-you-answered.json` is the same Board after the person answered the question.
@MainActor
final class NeedsYouTests: XCTestCase {
    private let binding = AccessBinding(runtime: RuntimeBinding(generation: 1, connectionID: "mac"), access: 0)

    private func fixture(_ name: String) throws -> Data {
        guard let url = Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures")
            ?? Bundle.module.url(forResource: name, withExtension: "json")
        else { throw CocoaError(.fileNoSuchFile) }
        return try Data(contentsOf: url)
    }

    private func view(_ name: String) throws -> BoardView {
        try JSONDecoder().decode(BoardView.self, from: try fixture(name))
    }

    private func board(_ name: String, asked: Set<String> = []) throws -> BoardState {
        var state = BoardState()
        state.take(.view(try view(name)), asked: asked)
        return state
    }

    /// Atlas with its main thread, and one more thread that waits for the person while `asking`.
    private func fleet(asking: Bool, unread: Bool = false) throws -> CompanionState {
        let activity = asking ? #","activity":"waiting-on-you""# : ""
        let json = """
        {"id":"bot-atlas","threadId":"thread-atlas","name":"Atlas","title":"","description":"",
         "notifications":true,"color":"green","unread":\(unread),"pinned":false,"createdAt":1,
         "modelSelection":{"instanceId":"codex","model":"gpt-5"},
         "tasks":[{"threadId":"thread-atlas","title":"Launch","createdAt":1,"unread":\(unread)},
                  {"threadId":"thread-other","title":"Pick a mailing list","createdAt":2\(activity)}]}
        """
        var state = CompanionState()
        state.bots = [try JSONDecoder().decode(Bot.self, from: Data(json.utf8))]
        return state
    }

    private func needs(_ state: CompanionState, _ board: BoardState) -> NeedsYou {
        NeedsYou(updates: state.updates(detail: .phoneDefault), board: board)
    }

    func testAQuestionAFailedHandOffAndAFailedRunAreThreeEverywhere() throws {
        let state = try fleet(asking: true)
        let board = try self.board("board-needs-you", asked: ["thread-other"])
        let before = needs(state, board)

        XCTAssertEqual(before.count, 3)
        XCTAssertEqual(before.chats.map(\.chat.threadId), ["thread-other"])
        XCTAssertEqual(before.cards.map(\.id), ["routine:r1", "handoff:h1"], "the question has no second row")
        XCTAssertEqual(board.count(in: .needsYou), 3)
        XCTAssertEqual(before.chatsOffBoard, [])
        XCTAssertEqual(board.cards(in: .todo).map(\.id), ["todo:t1"], "a todo with no bot waits in To do")
        XCTAssertEqual(NeedsYou(updates: state.asking(), board: board), before, "the app icon reads the same list")
    }

    func testOneAnswerLeavesTwoBeforeAndAfterTheNextRead() throws {
        let state = try fleet(asking: false)
        let stale = try self.board("board-needs-you", asked: ["thread-other"])
        let between = needs(state, stale)
        XCTAssertEqual(between.count, 2)
        XCTAssertEqual(stale.cards(in: .needsYou).filter(between.isAnswered).map(\.id), ["thread:thread-other"])

        let read = try self.board("board-needs-you-answered")
        XCTAssertEqual(needs(state, read).count, 2)
        XCTAssertEqual(read.count(in: .needsYou), 2)
    }

    func testAQuestionThatThePhoneDoesNotKnowOfStaysACard() throws {
        let result = needs(try fleet(asking: false), try self.board("board-needs-you"))
        XCTAssertEqual(result.count, 3)
        XCTAssertEqual(result.cards.map(\.id), ["thread:thread-other", "routine:r1", "handoff:h1"])
    }

    func testTheNumberIsZeroWhenNothingIsLeft() throws {
        let state = try fleet(asking: false, unread: true)
        XCTAssertEqual(state.unreadCount, 1)
        XCTAssertEqual(needs(state, try self.board("board-empty")).count, 0, "an unread reply does not count")
    }

    func testAChatThatTheBoardDoesNotHoldStillCounts() throws {
        let result = needs(try fleet(asking: true), try self.board("board-needs-you-answered"))
        XCTAssertEqual(result.count, 3)
        XCTAssertEqual(result.chatsOffBoard.map(\.chat.threadId), ["thread-other"])
    }

    func testAFailureInAChatThatAsksIsItsOwnItem() throws {
        var board = BoardState()
        board.take(.view(BoardView(cards: [
            BoardCard(id: "handoff:a", column: .needsYou, state: .failed, threadId: "thread-other"),
            BoardCard(id: "handoff:b", column: .needsYou, state: .needsInput, threadId: "thread-other")
        ])))
        let result = needs(try fleet(asking: true), board)
        XCTAssertEqual(result.cards.map(\.id), ["handoff:a"])
        XCTAssertEqual(result.count, 2)
    }

    func testStuckWorkCounts() throws {
        var board = BoardState()
        board.take(.view(BoardView(cards: [
            BoardCard(id: "thread:thread-atlas", column: .needsYou, state: .waitingOnYou, threadId: "thread-atlas", isStuck: true)
        ])))
        XCTAssertEqual(needs(try fleet(asking: true), board).count, 2)
    }

    func testAComputerWithoutTheBoardRouteCountsTheChats() async throws {
        let model = BoardModel()
        let missing = try XCTUnwrap(
            JSONSerialization.jsonObject(with: try fixture("board-no-route")) as? [String: String]
        )["error"]
        await model.refresh(for: binding, current: { self.binding }, read: { throw APIError.status(code: 404, message: missing) })

        let board = model.state(for: binding)
        XCTAssertTrue(board.isSettled)
        XCTAssertFalse(board.isOffered)
        XCTAssertEqual(needs(try fleet(asking: true), board).count, 1)
        XCTAssertEqual(needs(try fleet(asking: true), board).cards, [])
        XCTAssertEqual(needs(try fleet(asking: false), board).count, 0)
    }

    func testALostReadKeepsTheNumber() async throws {
        let model = BoardModel()
        let full = try view("board-needs-you")
        await model.refresh(for: binding, current: { self.binding }, read: { full })
        await model.refresh(for: binding, current: { self.binding }, read: { throw URLError(.timedOut) })
        XCTAssertEqual(needs(try fleet(asking: true), model.state(for: binding)).count, 3)

        let other = AccessBinding(runtime: RuntimeBinding(generation: 2, connectionID: "pro"), access: 0)
        XCTAssertFalse(model.state(for: other).isSettled)
        XCTAssertEqual(needs(CompanionState(), model.state(for: other)).count, 0, "another computer starts without cards")
    }

    func testTheFirstBoardIsSettledAfterThreeLostReads() {
        var board = BoardState()
        XCTAssertFalse(board.isSettled)
        board.take(.failed)
        board.take(.failed)
        XCTAssertFalse(board.isSettled)
        board.take(.failed)
        XCTAssertTrue(board.isSettled)
    }

    func testALostReadIsTriedAgainAFewTimes() throws {
        var board = BoardState()
        XCTAssertFalse(board.wantsAnotherRead)
        let full = try view("board-needs-you")
        board.take(.view(full))
        XCTAssertFalse(board.wantsAnotherRead)
        board.take(.failed)
        XCTAssertTrue(board.wantsAnotherRead)
        board.take(.failed)
        XCTAssertTrue(board.wantsAnotherRead)
        board.take(.failed)
        XCTAssertFalse(board.wantsAnotherRead)
        board.take(.failed)
        XCTAssertFalse(board.wantsAnotherRead)
        XCTAssertEqual(board.cards, full.cards)

        board.take(.view(full))
        XCTAssertFalse(board.wantsAnotherRead)
        board.take(.failed)
        XCTAssertTrue(board.wantsAnotherRead, "a read that arrives starts the count again")

        board.take(.unavailable)
        board.take(.failed)
        XCTAssertFalse(board.wantsAnotherRead, "a computer without a Board is not asked again")
    }

    func testCaughtUpWaitsForTheBoard() throws {
        let idle = try fleet(asking: false)
        var board = BoardState()
        XCTAssertFalse(needs(idle, board).isCaughtUp)
        for _ in 0..<3 { board.take(.failed) }
        XCTAssertTrue(board.isSettled)
        XCTAssertFalse(needs(idle, board).isCaughtUp, "the Board was never read")

        board.take(.view(BoardView(cards: [])))
        XCTAssertTrue(needs(idle, board).isCaughtUp)
        board.take(.failed)
        XCTAssertTrue(needs(idle, board).isCaughtUp)
        XCTAssertFalse(needs(try fleet(asking: true), board).isCaughtUp)
        XCTAssertFalse(needs(idle, try self.board("board-needs-you-answered")).isCaughtUp)

        for answer in [BoardAnswer.unavailable, .refused] {
            var none = BoardState()
            none.take(answer)
            XCTAssertTrue(needs(idle, none).isCaughtUp)
        }
    }

    func testAFailedRunInNeedsYouIsRecognized() throws {
        func run(_ id: String) throws -> RoutineRun {
            try JSONDecoder().decode(RoutineRun.self, from: Data("""
            {"id":"\(id)","routineId":"weekly","routineName":"Weekly report","botId":"bot-atlas","runOn":"local",
             "scheduledFor":1,"status":"failed","manual":false,"createdAt":1}
            """.utf8))
        }
        let result = needs(try fleet(asking: false), try self.board("board-needs-you-answered"))
        XCTAssertTrue(result.lists(try run("r1")))
        XCTAssertFalse(result.lists(try run("r2")))
    }

    func testOnlySomeFramesReadTheBoardAgain() {
        XCTAssertTrue(Frame.unknown(kind: "todos").changesNeedsYou)
        XCTAssertTrue(Frame.unknown(kind: "routine.run").changesNeedsYou)
        XCTAssertTrue(Frame.runtime(RuntimeEvent(type: "turn.completed", threadId: "t")).changesNeedsYou)
        XCTAssertFalse(Frame.runtime(RuntimeEvent(type: "content.delta", threadId: "t")).changesNeedsYou)
        XCTAssertFalse(Frame.config.changesNeedsYou)
    }
}
