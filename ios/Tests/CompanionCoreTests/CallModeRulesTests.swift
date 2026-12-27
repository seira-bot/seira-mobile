import XCTest
@testable import CompanionCore

final class CallModeRulesTests: XCTestCase {
    private let ada = LiveCallMachine.Target(botId: "b", botName: "Ada", threadId: "t")

    private var direct: Chat {
        .bot(Bot(
            id: "b", threadId: "t", name: "Ada", title: "", description: "", notifications: true,
            color: "blue", unread: false, modelSelection: ModelSelection(instanceId: "i", model: "m"), createdAt: 1
        ))
    }

    private func group(dm: Bool = false) -> Chat {
        var room = Room(
            id: "r", threadId: "rt", name: "Channel", memberIds: [],
            defaultResponder: GroupResponder(kind: "all"), bulletin: "", unread: false, createdAt: 1,
            tasks: []
        )
        room.dm = dm
        return .room(room)
    }

    private func line(_ status: LiveCallState.Status = .live) -> LiveCallState {
        LiveCallState(
            callId: "c1", botId: "b2", threadId: "t2", client: "desktop", voice: "marin", startedAt: 1, status: status
        )
    }

    private func block(
        _ machine: LiveCallMachine = LiveCallMachine(), line: LiveCallState? = nil, configured: Bool? = true
    ) -> CallModeBlock? {
        CallModeRules.block(machine: machine, threadId: "t", line: line, configured: configured)
    }

    func testTheRowIsForAdvancedModeInAChatWithOneBot() {
        XCTAssertTrue(CallModeRules.shows(direct, advanced: true))
        XCTAssertFalse(CallModeRules.shows(direct, advanced: false))
        XCTAssertFalse(CallModeRules.shows(group(), advanced: true))
        XCTAssertFalse(CallModeRules.shows(group(), advanced: false))
        XCTAssertFalse(CallModeRules.shows(group(dm: true), advanced: true))
    }

    func testAPossibleCallHasNoReason() {
        XCTAssertTrue(LiveCallMachine().offersCall(onThread: "t", line: nil))
        XCTAssertTrue(LiveCallMachine().offersCall(onThread: "t", line: line(.ended)))
        XCTAssertNil(block())
        XCTAssertNil(block(line: line(.ended)))
    }

    func testAnUnknownSetupIsNotCalledAMissingKey() {
        XCTAssertNil(block(configured: nil))
    }

    func testAComputerWithoutAKeyIsTheReason() {
        XCTAssertEqual(block(configured: false), .needsKey)
    }

    func testARunningCallIsTheReasonBeforeAMissingKey() {
        XCTAssertFalse(LiveCallMachine().offersCall(onThread: "t", line: line()))
        XCTAssertEqual(block(line: line(), configured: false), .busy(line()))

        var calling = LiveCallMachine()
        _ = calling.handle(.start(ada))
        XCTAssertFalse(calling.offersCall(onThread: "t", line: nil))
        XCTAssertEqual(block(calling, line: line()), .onThisPhone)
    }

    func testACallThatStoppedInThisChatSaysWhy() {
        var denied = LiveCallMachine()
        _ = denied.handle(.start(ada))
        _ = denied.handle(.micDenied)
        XCTAssertEqual(block(denied), .stopped(.micDenied))
        XCTAssertNil(CallModeRules.block(machine: denied, threadId: "t2", line: nil, configured: true))

        var refused = LiveCallMachine()
        _ = refused.handle(.start(ada))
        _ = refused.handle(.startFailed(.needsKey))
        XCTAssertEqual(block(refused), .needsKey)
    }
}
