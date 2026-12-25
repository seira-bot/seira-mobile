import Foundation
import XCTest
@testable import CompanionCore

@MainActor
final class AutomationProblemsTests: XCTestCase {
    private let binding = AccessBinding(runtime: RuntimeBinding(generation: 1, connectionID: "mac"), access: 0)
    private let other = AccessBinding(runtime: RuntimeBinding(generation: 2, connectionID: "pro"), access: 0)

    private func routine() throws -> Routine {
        let json = """
        {"id":"routine-1","name":"Pulse","prompt":"Check","botId":"bot-atlas","runOn":"maus","enabled":true,
         "schedule":{"type":"daily","time":"09:00"},"durationMinutes":30,"createdAt":1,"updatedAt":1}
        """
        return try JSONDecoder().decode(Routine.self, from: Data(json.utf8))
    }

    private func atlas() throws -> Bot {
        let json = """
        {"id":"bot-atlas","threadId":"thread-atlas","name":"Atlas","title":"","description":"",
         "notifications":true,"color":"green","unread":false,"pinned":false,"createdAt":1,
         "modelSelection":{"instanceId":"codex","model":"gpt-5"}}
        """
        return try JSONDecoder().decode(Bot.self, from: Data(json.utf8))
    }

    private func run(_ id: String, _ status: String, seenAt: Double? = nil, of routineId: String = "routine-1") throws -> RoutineRun {
        let seen = seenAt.map { #","seenAt":\#($0)"# } ?? ""
        let json = """
        {"id":"\(id)","routineId":"\(routineId)","routineName":"Pulse","botId":"bot-atlas","runOn":"maus",
         "scheduledFor":1,"status":"\(status)","manual":false,"createdAt":1\(seen)}
        """
        return try JSONDecoder().decode(RoutineRun.self, from: Data(json.utf8))
    }

    private func problems(_ runs: [RoutineRun]) throws -> [String] {
        UnseenProblemRun.of(routines: [try routine()], runs: runs).map(\.id)
    }

    private func take(_ runs: [RoutineRun], into model: AutomationProblemsModel) throws {
        let read = model.startRead(for: binding)
        model.finish(read, routines: [try routine()], runs: runs, current: binding)
    }

    private func unseen(_ model: AutomationProblemsModel) -> [String] {
        model.unseen(for: binding).map(\.id)
    }

    func testAFailedAndAMissedRunNeedALook() throws {
        XCTAssertEqual(try problems([run("a", "failed"), run("b", "missed")]), ["a", "b"])
    }

    func testASeenRunDoesNot() throws {
        XCTAssertEqual(try problems([run("a", "failed", seenAt: 5)]), [])
    }

    func testARunThatFinishedStillRunsOrWasStoppedDoesNot() throws {
        let runs = try ["completed", "running", "queued", "waiting", "cancelled", "later"].map { try run($0, $0) }
        XCTAssertEqual(try problems(runs), [])
    }

    func testARunOfAnAutomationThatIsNotListedDoesNot() throws {
        XCTAssertEqual(try problems([run("a", "failed", of: "deleted")]), [])
    }

    func testARunOfAnAutomationWhoseBotIsGoneDoesNot() throws {
        let unseen = UnseenProblemRun.of(routines: [try routine()], runs: [try run("a", "failed")])
        XCTAssertEqual(unseen.ofBots([try atlas()]).count, 1)
        XCTAssertEqual(unseen.ofBots([]), [])
    }

    func testOpeningTheTabMarksEachRunOnce() async throws {
        let model = AutomationProblemsModel()
        let bots = [try atlas()]
        try take([run("a", "failed"), run("b", "missed"), run("c", "completed"), run("d", "failed", seenAt: 1)], into: model)
        var sent: [String] = []
        let binding = binding
        await model.markSeen(for: binding, bots: bots, current: { binding }) { id in
            sent.append(id)
            await model.markSeen(for: binding, bots: bots, current: { binding }) { sent.append($0) }
        }
        await model.markSeen(for: binding, bots: bots, current: { binding }) { sent.append($0) }

        XCTAssertEqual(sent.sorted(), ["a", "b"])
        XCTAssertEqual(unseen(model), [])
    }

    func testARefusedCallKeepsItsRunForTheNextTime() async throws {
        let model = AutomationProblemsModel()
        let bots = [try atlas()]
        let binding = binding
        try take([run("a", "failed"), run("b", "failed")], into: model)
        await model.markSeen(for: binding, bots: bots, current: { binding }) { id in
            if id == "a" { throw APIError.status(code: 404, message: nil) }
        }
        XCTAssertEqual(unseen(model), ["a"])

        var sent: [String] = []
        await model.markSeen(for: binding, bots: bots, current: { binding }) { sent.append($0) }
        XCTAssertEqual(sent, ["a"])
        XCTAssertEqual(unseen(model), [])
    }

    func testALostConnectionStopsAndKeepsEveryRun() async throws {
        let model = AutomationProblemsModel()
        let binding = binding
        try take([run("a", "failed"), run("b", "failed")], into: model)
        var sent: [String] = []
        await model.markSeen(for: binding, bots: [try atlas()], current: { binding }) { id in
            sent.append(id)
            throw APIError.transport("offline")
        }
        XCTAssertEqual(sent, ["a"])
        XCTAssertEqual(unseen(model), ["a", "b"])
    }

    func testAReadThatStartedBeforeTheMarkDoesNotBringTheRunBack() async throws {
        let model = AutomationProblemsModel()
        let binding = binding
        let failed = try run("a", "failed")
        try take([failed], into: model)
        let late = model.startRead(for: binding)
        await model.markSeen(for: binding, bots: [try atlas()], current: { binding }) { _ in }
        model.finish(late, routines: [try routine()], runs: [failed], current: binding)
        XCTAssertEqual(unseen(model), [])

        try take([failed], into: model)
        XCTAssertEqual(unseen(model), ["a"], "the computer can ask for attention again")
    }

    func testAReadOfTheComputerBeforeIsDropped() throws {
        let model = AutomationProblemsModel()
        let late = model.startRead(for: binding)
        _ = model.startRead(for: other)
        model.finish(late, routines: [try routine()], runs: [try run("a", "failed")], current: other)
        XCTAssertEqual(model.unseen(for: other), [])
        XCTAssertEqual(model.unseen(for: binding), [])
    }

    func testARunFrameChangesTheAutomations() {
        XCTAssertTrue(Frame.unknown(kind: "routine.run").changesAutomations)
        XCTAssertTrue(Frame.unknown(kind: "routine.deleted").changesAutomations)
        XCTAssertFalse(Frame.unknown(kind: "todos").changesAutomations)
    }
}
