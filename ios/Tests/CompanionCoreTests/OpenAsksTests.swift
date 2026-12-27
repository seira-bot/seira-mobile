import Foundation
import XCTest
@testable import CompanionCore

/// `inbox.json` is the computer's own answer while one question waits.
final class OpenAsksTests: XCTestCase {
    private let thread = "thread-atlas"

    private func read(_ json: String) throws -> OpenAsks {
        try JSONDecoder().decode(InboxResponse.self, from: Data(json.utf8)).openAsks
    }

    private func fleet(_ messages: [Message] = [], activity: String? = nil) throws -> CompanionState {
        let waiting = activity.map { #","activity":"\#($0)""# } ?? ""
        let json = """
        {"id":"atlas","threadId":"thread-atlas","name":"Atlas","title":"","description":"",
         "notifications":true,"color":"green","unread":false,"pinned":false,"createdAt":1,
         "modelSelection":{"instanceId":"codex","model":"gpt-5"},
         "tasks":[{"threadId":"thread-atlas","title":"Launch","createdAt":1\(waiting)}]}
        """
        var state = CompanionState()
        state.bots = [try JSONDecoder().decode(Bot.self, from: Data(json.utf8))]
        state.messages = [thread: messages]
        return state
    }

    private func question(_ id: String, at: Double = 1) -> Message {
        var card = OptionCard(title: "Your bot has a question", subtitle: "Which list?", options: ["Warm leads", "All leads"])
        card.requestType = "question"
        return asked(id, at, card)
    }

    private func approval(_ id: String, at: Double = 1) -> Message {
        var card = OptionCard(title: "Run a command", subtitle: "npm test", options: ["Allow", "Deny"])
        card.requestType = "permission"
        card.tool = "Bash"
        return asked(id, at, card)
    }

    private func asked(_ id: String, _ at: Double, _ card: OptionCard) -> Message {
        var message = Message(id: "m-\(id)", role: .bot, kind: .options, at: at)
        message.card = card
        message.card?.requestId = id
        return message
    }

    private func said(_ id: String, at: Double) -> Message {
        var message = Message(id: id, role: .user, kind: .text, at: at)
        message.text = "Warm leads, please"
        return message
    }

    private func listed(_ ids: String...) throws -> OpenAsks {
        OpenAsks(cards: try ids.map { id in
            OpenAsk(threadId: thread, messageId: "m-\(id)", at: 1, card: try XCTUnwrap(question(id).card))
        })
    }

    private func asks(_ state: CompanionState) -> [String] {
        state.pendingApprovals.compactMap(\.message.card?.requestId)
    }

    // MARK: - The list

    func testReadsTheOpenQuestionOfTheComputersOwnAnswer() throws {
        let url = try XCTUnwrap(Bundle.module.url(forResource: "inbox", withExtension: "json", subdirectory: "Fixtures")
            ?? Bundle.module.url(forResource: "inbox", withExtension: "json"))
        let list = try JSONDecoder().decode(InboxResponse.self, from: Data(contentsOf: url)).openAsks

        XCTAssertEqual(list.cards.count, 1)
        let ask = try XCTUnwrap(list.cards.first)
        XCTAssertEqual(ask.threadId, "fixture-id-3")
        XCTAssertEqual(ask.messageId, "fixture-id-1")
        XCTAssertEqual(ask.card.requestId, "fixture-id-4")
        XCTAssertEqual(ask.card.options, ["Warm leads", "All leads"])
        XCTAssertTrue(list.complete)
    }

    func testAListThatCanMissAnAskHidesNoCard() throws {
        let broken = try read(#"{"rows":[{"id":"x","kind":"ask"}]}"#)
        XCTAssertFalse(broken.complete)
        let row = #"{"id":"n","kind":"notice","tab":"info","at":1}"#
        let full = Array(repeating: row, count: OpenAsks.maximumRows).joined(separator: ",")
        XCTAssertFalse(try read(#"{"rows":[\#(full)]}"#).complete)

        var state = try fleet([question("q1")])
        state.takeOpenAsks(broken, held: state.heldAsks())
        XCTAssertEqual(asks(state), ["q1"])
    }

    func testATeamServersInboxHidesNoCardOfThePersonsOwnChat() throws {
        let team = try read(#"{"botId":"inbox-bot","threadId":"t","rows":[]}"#)
        XCTAssertFalse(team.complete)
        var state = try fleet([approval("a1"), question("q1", at: 2), said("s1", at: 3)])
        state.takeOpenAsks(team, held: state.heldAsks())
        XCTAssertEqual(asks(state), ["a1"], "the phone's own rules fill the gap")
    }

    func testACardTheListLeavesOutIsGoneAndOneThatArrivedSinceStays() throws {
        var state = try fleet([question("old"), approval("new", at: 2)])
        XCTAssertEqual(asks(state), ["new", "old"])
        state.takeOpenAsks(OpenAsks(), held: ["old"])
        XCTAssertEqual(asks(state), ["new"])
    }

    func testACardTheComputerListsAgainIsBack() throws {
        var state = try fleet([question("q1")])
        state.takeOpenAsks(OpenAsks(), held: state.heldAsks())
        XCTAssertEqual(asks(state), [])
        state.takeOpenAsks(try listed("q1"), held: state.heldAsks())
        XCTAssertEqual(asks(state), ["q1"])
    }

    func testAListedCardShowsWithoutItsChatUntilThePhoneHoldsAnAnsweredCopy() throws {
        var state = try fleet()
        state.takeOpenAsks(try listed("q1"), held: [])
        XCTAssertEqual(asks(state), ["q1"])
        XCTAssertEqual(state.decisions().map(\.messageId), ["m-q1"])

        var answered = question("q1")
        answered.card?.answered = "answer"
        state.messages[thread] = [answered]
        XCTAssertEqual(asks(state), [])
    }

    func testOneRequestInTwoChatsShowsWhereItWasAsked() throws {
        var state = try fleet([question("q1")])
        state.bots[0].tasks?.append(BotTask(threadId: "thread-inbox", title: "Inbox", createdAt: 2))
        state.messages["thread-inbox"] = [question("q1")]
        state.takeOpenAsks(try listed("q1"), held: state.heldAsks())
        XCTAssertEqual(state.pendingApprovals.map(\.threadId), [thread])
    }

    func testAChatThatWaitsWithoutACardShowsTheComputersWords() throws {
        var state = try fleet(activity: "waiting-on-you")
        state.takeOpenAsks(OpenAsks(words: [thread: "Enter the password for the server"]), held: [])
        XCTAssertEqual(state.decisions().map(\.line), ["Enter the password for the server"])
    }

    // MARK: - An answer from this phone

    func testAnAnsweredCardLeavesAtOnceAndAnOldCopyDoesNotBringItBack() throws {
        var state = try fleet([question("q1")], activity: "waiting-on-you")
        XCTAssertEqual(state.asking().count, 1)

        state.settleAsk("q1", threadId: thread)
        XCTAssertEqual(asks(state), [])
        XCTAssertTrue(state.asking().isEmpty, "the chat does not stay as a card without words")

        state.takeOpenAsks(try listed("q1"), held: [])
        XCTAssertEqual(asks(state), [], "a list read before the answer")
        state.hydrate(Fleet(bots: state.bots, groups: []))
        state.messages[thread] = [question("q1")]
        XCTAssertEqual(asks(state), [], "an old copy after a new connection")
    }

    func testASecondCardKeepsTheChatWaiting() throws {
        var state = try fleet([question("q1"), approval("q2", at: 2)], activity: "waiting-on-you")
        XCTAssertEqual(state.moreAsks(), 1)
        XCTAssertEqual(state.decisions().count, 2)
        XCTAssertEqual(NeedsYou(updates: state.asking(), board: BoardState(), moreAsks: state.moreAsks()).count, 2)
        state.settleAsk("q1", threadId: thread)
        XCTAssertEqual(asks(state), ["q2"])
        XCTAssertEqual(state.asking().count, 1)
        XCTAssertEqual(state.moreAsks(), 0)
    }

    // MARK: - The phone's own reading, on a computer without the list

    func testAQuestionThePersonWrotePastDoesNotWait() throws {
        XCTAssertEqual(asks(try fleet([question("q1"), said("s1", at: 2)])), [])
        XCTAssertEqual(asks(try fleet([said("s1", at: 0.5), question("q1")])), ["q1"])
        XCTAssertEqual(asks(try fleet([approval("a1"), said("s1", at: 2)])), ["a1"], "an approval still waits")
        var other = said("s1", at: 2)
        other.via = "api"
        XCTAssertEqual(asks(try fleet([question("q1"), other])), ["q1"], "a line from a script is not the person's")
    }

    func testInARoomOnlyAReplyToTheQuestionPassesIt() {
        XCTAssertEqual(CompanionState.passedQuestions(in: [question("q1"), said("s1", at: 2)], room: true), [])
        var reply = said("s1", at: 2)
        reply.replyToId = "m-q1"
        XCTAssertEqual(CompanionState.passedQuestions(in: [question("q1"), reply], room: true), ["m-q1"])
    }

    // MARK: - Notifications

    func testANotificationLeavesWithItsAskAndANewOneWaitsForTheList() throws {
        let now = Date(timeIntervalSince1970: 1_000)
        let old = now.addingTimeInterval(-60)
        var state = try fleet([question("q1")])
        state.takeOpenAsks(OpenAsks(), held: [], readAt: now)
        func closed(_ id: String, _ postedAt: Date, listed: Bool = true) -> Bool {
            state.isAskClosed(id, threadId: thread, postedAt: postedAt, listed: listed)
        }
        XCTAssertFalse(closed("q1", old), "the phone still holds the open card")
        XCTAssertTrue(closed("gone", old))
        XCTAssertFalse(closed("gone", now), "a list read before the notification")
        XCTAssertFalse(closed("gone", old, listed: false), "another computer sent it")
        state.settleAsk("q1", threadId: thread)
        XCTAssertTrue(closed("q1", now))
    }

    // MARK: - The stack

    func testThePutOffCardLeavesTheStackAndAnUnsentAnswerComesFirst() throws {
        let asks = try fleet([question("a", at: 3), question("b", at: 2), question("c")]).decisions()
        let ids = asks.map(\.askID)
        XCTAssertEqual(ids.count, 3)
        XCTAssertEqual(InboxLogic.stack(asks, later: [ids[0]]).map(\.askID), [ids[1], ids[2]])
        XCTAssertEqual(InboxLogic.stack(asks, later: [], unsent: [ids[2]]).map(\.askID), [ids[2], ids[0], ids[1]])
        XCTAssertEqual(InboxLogic.stack(asks, later: ids), [])
    }
}
