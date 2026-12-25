import XCTest
@testable import CompanionCore

private let oldEnvironment = "env-old"
private let newEnvironment = "env-new"
private let operation = "0123456789abcdef0123456789abcdef"

private func switchIn(_ state: String) -> PhoneWorkspaceSwitch {
    PhoneWorkspaceSwitch(id: operation, workspaceId: "trading", environmentId: newEnvironment, state: state)
}

/// A switch the phone starts, through `WorkspaceSwitchFlow`. The Kotlin twin is `WorkspaceSwitchFlowTest.kt`.
@MainActor
final class WorkspaceSwitchFlowTests: XCTestCase {
    private final class Computer: WorkspaceSwitchTransport, @unchecked Sendable {
        var pairing = "pairing-1"
        var listed: [PhoneWorkspace]? = [
            PhoneWorkspace(id: "default", environmentId: oldEnvironment, current: true),
            PhoneWorkspace(id: "trading", environmentId: newEnvironment),
            PhoneWorkspace(id: "empty"),
            PhoneWorkspace(id: "gone", environmentId: "env-gone", state: "unavailable"),
        ]
        var accepted: PhoneWorkspaceSwitch? = switchIn("pending")
        var status: PhoneWorkspaceSwitch? = switchIn("pending")
        var failure: Error?
        var proof: (PhoneWorkspaceSwitch) -> WorkspaceSwitchCompletion? = {
            WorkspaceSwitchCompletion(
                operationId: $0.id, workspaceId: $0.workspaceId, environmentId: $0.environmentId ?? "",
                authenticatedByPairing: true
            )
        }
        /// Holds the answer to a start and to a status read.
        var gate: Gate?
        var calls: [String] = []

        func workspaces() async throws -> [PhoneWorkspace]? {
            calls.append("list")
            return listed
        }

        func startWorkspaceSwitch(_ id: String) async throws -> PhoneWorkspaceSwitchResponse {
            calls.append("start")
            await gate?.pass()
            if let failure { throw failure }
            return PhoneWorkspaceSwitchResponse(workspaces: listed ?? [], switchInFlight: accepted)
        }

        func workspaceSwitch(_ operationId: String) async throws -> PhoneWorkspaceSwitch? {
            calls.append("status \(operationId)")
            await gate?.pass()
            if let failure { throw failure }
            return status
        }

        func prove(
            _ finished: PhoneWorkspaceSwitch, now: @escaping @Sendable () -> Int64
        ) async -> WorkspaceSwitchCompletion? {
            calls.append("prove")
            return proof(finished)
        }
    }

    @MainActor
    private final class Gate {
        private(set) var isReached = false
        var isOpen = false

        func pass() async {
            isReached = true
            while !isOpen { await Task.yield() }
        }

        /// Returns once a request waits here and every other call had time to go on.
        func settle() async {
            while !isReached { await Task.yield() }
            for _ in 0..<100 { await Task.yield() }
        }
    }

    private final class Clock: @unchecked Sendable {
        var millis: Int64 = 1_000
    }

    private let computer = Computer()
    private let clock = Clock()
    private lazy var flow = WorkspaceSwitchFlow(now: { [clock] in clock.millis })

    private func start(_ id: String = "trading") async throws -> WorkspaceSwitchResult {
        try await flow.start(workspaceId: id, transport: computer)
    }

    private func finish() async throws -> WorkspaceSwitchResult {
        try await flow.finish(transport: computer)
    }

    private func assertFails(
        _ work: () async throws -> WorkspaceSwitchResult, file: StaticString = #filePath, line: UInt = #line
    ) async {
        do {
            let result = try await work()
            XCTFail("got \(result)", file: file, line: line)
        } catch {
            XCTAssertTrue(error is URLError, "\(error)", file: file, line: line)
        }
    }

    func testAFinishedSwitchCountsOnceAndOnlyWithItsProof() async throws {
        computer.accepted = switchIn("done")
        let result = try await start()
        XCTAssertEqual(result, .switched(environmentId: newEnvironment))
        XCTAssertEqual(computer.calls, ["list", "start", "prove"])
        let again = try await finish()
        XCTAssertEqual(again, .rejected(.noPendingSwitch))
    }

    func testAProofThatDoesNotFitTheSwitchIsRejected() async throws {
        func completion(
            id: String = operation, workspace: String = "trading", environment: String = newEnvironment,
            authenticated: Bool = true
        ) -> WorkspaceSwitchCompletion {
            WorkspaceSwitchCompletion(
                operationId: id, workspaceId: workspace, environmentId: environment,
                authenticatedByPairing: authenticated
            )
        }
        let answers: [(WorkspaceSwitchRejection, WorkspaceSwitchCompletion?)] = [
            (.verificationFailed, nil),
            (.notAuthenticated, completion(authenticated: false)),
            (.wrongOperation, completion(id: String(repeating: "f", count: 32))),
            (.wrongWorkspace, completion(workspace: "default")),
            (.wrongEnvironment, completion(environment: "env-other")),
        ]
        computer.accepted = switchIn("done")
        for (reason, answer) in answers {
            computer.proof = { _ in answer }
            let result = try await start()
            XCTAssertEqual(result, .rejected(reason))
            let again = try await finish()
            XCTAssertEqual(again, .rejected(.noPendingSwitch))
        }
    }

    func testAWorkspaceThatCannotBeOpenedStartsNothing() async throws {
        for id in ["default", "gone", "unknown", ""] {
            let result = try await start(id)
            XCTAssertEqual(result, .rejected(.wrongWorkspace), id)
        }
        let neverRan = try await start("empty")
        XCTAssertEqual(neverRan, .needsPairing)
        computer.listed?[0].environmentId = nil
        let unnamed = try await start()
        XCTAssertEqual(unnamed, .needsPairing)
        computer.listed = nil
        let unlisted = try await start()
        XCTAssertEqual(unlisted, .needsPairing)
        XCTAssertTrue(computer.calls.allSatisfy { $0 == "list" }, "\(computer.calls)")
    }

    func testAnAnswerThatNamesAnotherSwitchIsRejected() async throws {
        let answers: [PhoneWorkspaceSwitch?] = [
            nil,
            PhoneWorkspaceSwitch(id: operation, workspaceId: "trading", environmentId: "env-other", state: "done"),
            PhoneWorkspaceSwitch(id: operation, workspaceId: "trading", environmentId: nil, state: "done"),
            PhoneWorkspaceSwitch(id: operation, workspaceId: "default", environmentId: newEnvironment, state: "done"),
            PhoneWorkspaceSwitch(id: " ", workspaceId: "trading", environmentId: newEnvironment, state: "done"),
        ]
        for answer in answers {
            computer.accepted = answer
            let result = try await start()
            XCTAssertEqual(result, .rejected(.wrongOperation))
        }
        XCTAssertFalse(computer.calls.contains("prove"))
    }

    func testASwitchThatWaitsFinishesAfterTheWorkspaceChanged() async throws {
        let started = try await start()
        XCTAssertEqual(started, .waiting(computer.listed ?? []))
        clock.millis += 29 * 60_000
        let waiting = try await finish()
        XCTAssertEqual(waiting, .waiting([]))
        XCTAssertFalse(computer.calls.contains("prove"))
        computer.status = switchIn("done")
        let result = try await finish()
        XCTAssertEqual(result, .switched(environmentId: newEnvironment))
        let again = try await finish()
        XCTAssertEqual(again, .rejected(.noPendingSwitch))
        XCTAssertEqual(computer.calls.filter { $0 == "prove" }.count, 1)
        XCTAssertTrue(computer.calls.contains("status \(operation)"))
    }

    func testASwitchThatEndedOrExpiredDoesNotCount() async throws {
        for state in ["failed", "cancelled", "superseded"] {
            computer.accepted = switchIn(state)
            let atOnce = try await start()
            XCTAssertEqual(atOnce, .ended(state))
            computer.accepted = switchIn("pending")
            _ = try await start()
            computer.status = switchIn(state)
            let later = try await finish()
            XCTAssertEqual(later, .ended(state))
            let again = try await finish()
            XCTAssertEqual(again, .rejected(.noPendingSwitch))
        }
        _ = try await start()
        computer.status = nil
        let forgotten = try await finish()
        XCTAssertEqual(forgotten, .ended("expired"))
        XCTAssertFalse(computer.calls.contains("prove"))

        _ = try await start()
        clock.millis += 30 * 60_000
        computer.status = switchIn("done")
        let late = try await finish()
        XCTAssertEqual(late, .rejected(.expired))
    }

    func testAReadThatFailsKeepsTheSwitchForALaterTry() async throws {
        _ = try await start()
        computer.failure = URLError(.networkConnectionLost)
        await assertFails { try await finish() }
        await assertFails { try await start() }
        computer.failure = nil
        computer.status = switchIn("done")
        let result = try await finish()
        XCTAssertEqual(result, .switched(environmentId: newEnvironment))
    }

    func testARefusedStartKeepsTheSwitchThatWaits() async throws {
        _ = try await start()
        computer.accepted = nil
        let refused = try await start()
        XCTAssertEqual(refused, .rejected(.wrongOperation))
        let waiting = try await finish()
        XCTAssertEqual(waiting, .waiting([]))
    }

    func testAnotherPairingEndsTheSwitchBeforeAnyRequest() async throws {
        _ = try await start()
        let other = Computer()
        other.pairing = "pairing-2"
        let result = try await flow.finish(transport: other)
        XCTAssertEqual(result, .rejected(.pairingChanged))
        XCTAssertEqual(other.calls, [])
        let again = try await finish()
        XCTAssertEqual(again, .rejected(.noPendingSwitch))
    }

    func testACallWaitsForTheOneBeforeIt() async throws {
        let answers = Gate()
        computer.gate = answers
        let first = Task { try await self.start() }
        await answers.settle()
        let second = Task { try await self.start() }
        await answers.settle()
        let third = Task { try await self.finish() }
        await answers.settle()
        XCTAssertEqual(computer.calls, ["list", "start"])
        answers.isOpen = true
        _ = try await first.value
        _ = try await second.value
        let waiting = try await third.value
        XCTAssertEqual(waiting, .waiting([]))
        XCTAssertEqual(computer.calls, ["list", "start", "list", "start", "status \(operation)"])

        computer.calls = []
        let status = Gate()
        computer.gate = status
        let read = Task { try await self.finish() }
        await status.settle()
        let next = Task { try await self.start() }
        await status.settle()
        XCTAssertEqual(computer.calls, ["status \(operation)"])
        status.isOpen = true
        _ = try await read.value
        _ = try await next.value
        XCTAssertEqual(computer.calls, ["status \(operation)", "list", "start"])
    }

    func testEachPartOfAPairingCounts() {
        func pairing(
            id: String = "connection-1", device: String = "device-1", key: String = "key-1", host: String = "192.0.2.1"
        ) -> String {
            var connection = Connection(id: id, name: "Computer", host: host, port: 8810, companionDeviceId: device)
            connection.transportPublicKey = key
            return connection.switchPairing
        }
        XCTAssertNotEqual(pairing(), pairing(id: "connection-2"))
        XCTAssertNotEqual(pairing(), pairing(device: "device-2"))
        XCTAssertNotEqual(pairing(), pairing(key: "key-2"))
        XCTAssertEqual(pairing(), pairing(host: "192.0.2.2"))
    }
}
