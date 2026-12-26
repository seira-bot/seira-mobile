import XCTest
@testable import CompanionCore

/// A confirmed answer goes out only for the runtime and the request it was confirmed for. A confirmation that
/// retired before the request leaves sends nothing.
final class ConfirmedAnswerTests: XCTestCase {
    private let shown = RuntimeBinding(generation: 2, connectionID: "air")

    private func ask(_ requestId: String, answered: String? = nil, dismissed: Bool? = nil, expired: Bool? = nil) -> Message {
        var message = Message(id: "m-\(requestId)", role: .bot, kind: .options, at: 1)
        var card = OptionCard(title: "Approval needed", subtitle: "git push", options: ["Allow", "Deny"])
        card.requestId = requestId
        card.tool = "Bash"
        card.answered = answered
        card.dismissed = dismissed
        card.expired = expired
        message.card = card
        return message
    }

    private func state(_ messages: [String: [Message]]) -> CompanionState {
        var state = CompanionState()
        state.messages = messages
        return state
    }

    private func confirmed(thread: String = "t1", request: String = "r1") -> ConfirmedAnswer {
        ConfirmedAnswer(runtime: shown, threadId: thread, requestId: request)
    }

    func testSendsWhileTheSameRuntimeAndTheSameRequestStillWait() {
        XCTAssertTrue(confirmed().authorizes(current: shown, in: state(["t1": [ask("r1")]])))
    }

    func testARetiredRuntimeSendsNothing() {
        let live = state(["t1": [ask("r1")]])
        // Another computer, a new workspace or a re-pair of the same computer, and no pairing at all.
        for current in [
            RuntimeBinding(generation: 2, connectionID: "pro"),
            RuntimeBinding(generation: 3, connectionID: "air"),
            RuntimeBinding(generation: 2, connectionID: nil),
        ] {
            XCTAssertFalse(confirmed().authorizes(current: current, in: live), "\(current)")
        }
    }

    func testARequestThatSettledSendsNothing() {
        for settled in [ask("r1", answered: "Allow"), ask("r1", dismissed: true), ask("r1", expired: true)] {
            XCTAssertFalse(confirmed().authorizes(current: shown, in: state(["t1": [settled]])))
        }
    }

    func testAnAnswerFromThisPhoneOrTheComputersListRetiresTheConfirmation() {
        var settled = state(["t1": [ask("r1")]])
        settled.settleAsk("r1", threadId: "t1")
        XCTAssertFalse(confirmed().authorizes(current: shown, in: settled))

        var closed = state(["t1": [ask("r1")]])
        closed.takeOpenAsks(OpenAsks(), held: ["r1"])
        XCTAssertFalse(confirmed().authorizes(current: shown, in: closed))
    }

    func testAListedRequestAuthorizesOnlyInItsOwnThread() throws {
        var live = state([:])
        let card = try XCTUnwrap(ask("r1").card)
        live.takeOpenAsks(OpenAsks(cards: [OpenAsk(threadId: "t1", messageId: "m-r1", at: 1, card: card)]), held: [])
        XCTAssertTrue(confirmed().authorizes(current: shown, in: live))
        XCTAssertFalse(confirmed(thread: "t2").authorizes(current: shown, in: live))
        XCTAssertFalse(confirmed(request: "r2").authorizes(current: shown, in: live))
    }

    func testARequestThatLeftTheStateSendsNothing() {
        XCTAssertFalse(confirmed().authorizes(current: shown, in: state([:])))
        XCTAssertFalse(confirmed().authorizes(current: shown, in: state(["t1": []])))
    }

    func testAnotherRequestInTheSameThreadDoesNotAuthorize() {
        XCTAssertFalse(confirmed().authorizes(current: shown, in: state(["t1": [ask("r2")]])))
    }

    func testTheSameRequestIdInAnotherThreadDoesNotAuthorize() {
        XCTAssertFalse(confirmed(thread: "t1").authorizes(current: shown, in: state(["t2": [ask("r1")]])))
    }

    func testTheRequestSettlingAfterTheConfirmationRetiresIt() {
        var live = state(["t1": [ask("r1")]])
        let answer = confirmed()
        XCTAssertTrue(answer.authorizes(current: shown, in: live))
        // The same request is answered on another device before the task runs.
        live.messages = ["t1": [ask("r1", answered: "Deny")]]
        XCTAssertFalse(answer.authorizes(current: shown, in: live))
    }
}
