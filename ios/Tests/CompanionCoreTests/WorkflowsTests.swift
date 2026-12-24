import Foundation
import XCTest
@testable import CompanionCore

private final class WorkflowStub: URLProtocol {
    static var statusCode = 200
    static var responseBody = Data()
    static var failure: URLError?
    static var capturedRequest: URLRequest?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.capturedRequest = request
        if let failure = Self.failure {
            client?.urlProtocol(self, didFailWithError: failure)
            return
        }
        let response = HTTPURLResponse(
            url: request.url!, statusCode: Self.statusCode, httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Self.responseBody)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

/// The `workflow*.json` files are the bodies that the server's own workflow routes give for made-up work.
@MainActor
final class WorkflowsTests: XCTestCase {
    private var session: URLSession!
    private var client: CompanionClient!
    private let binding = AccessBinding(runtime: RuntimeBinding(generation: 1, connectionID: "mac"), access: 0)

    override func setUp() async throws {
        WorkflowStub.statusCode = 200
        WorkflowStub.responseBody = Data()
        WorkflowStub.failure = nil
        WorkflowStub.capturedRequest = nil
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [WorkflowStub.self]
        session = URLSession(configuration: configuration)
        client = CompanionClient(
            connection: Connection(name: "Mac", host: "127.0.0.1", port: 8810),
            token: "paired-token",
            session: session
        )
    }

    override func tearDown() async throws {
        session.invalidateAndCancel()
        session = nil
        client = nil
    }

    private func fixture(_ name: String) throws -> Data {
        guard let url = Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures")
            ?? Bundle.module.url(forResource: name, withExtension: "json")
        else { throw CocoaError(.fileNoSuchFile) }
        return try Data(contentsOf: url)
    }

    private func answer(_ status: Int, _ name: String) throws {
        WorkflowStub.statusCode = status
        WorkflowStub.responseBody = try fixture(name)
        WorkflowStub.failure = nil
    }

    private func answer(_ status: Int, text: String) {
        WorkflowStub.statusCode = status
        WorkflowStub.responseBody = Data(text.utf8)
        WorkflowStub.failure = nil
    }

    private func readRun(_ name: String) async throws -> WorkflowRun {
        try answer(200, name)
        return try await client.workflowRun(id: "fixture-run")
    }

    private func refresh(_ model: WorkflowsModel) async {
        let client = self.client!
        await model.refresh(for: binding, current: { binding }) { try await client.workflows() }
    }

    private func again() async -> WorkflowAgainOutcome {
        do {
            return .started(try await client.runWorkflowStepAgain(runId: "fixture-run-failed", stepId: "write"))
        } catch {
            return WorkflowAgainOutcome(error: error)
        }
    }

    private func assertRequest(_ method: String, _ path: String, line: UInt = #line) {
        XCTAssertEqual(WorkflowStub.capturedRequest?.httpMethod, method, line: line)
        XCTAssertEqual(WorkflowStub.capturedRequest?.url?.path, path, line: line)
    }

    func testTheListAndOneWorkflowKeepTheirSteps() async throws {
        try answer(200, "workflows")
        let list = try await client.workflows()
        assertRequest("GET", "/api/workflows")
        XCTAssertEqual(list.map(\.id), ["fixture-workflow"])

        try answer(200, "workflow")
        let workflow = try await client.workflow(id: "fixture-workflow")
        assertRequest("GET", "/api/workflows/fixture-workflow")
        XCTAssertEqual(workflow, list.first)
        XCTAssertEqual(workflow.name, "Findings")
        XCTAssertEqual(workflow.graph.ordered.map(\.id), ["collect", "write"])
        XCTAssertEqual(workflow.graph.steps.map(\.knownKind), [.bot, .bot])
        XCTAssertEqual(workflow.graph.connections.map(\.id), ["collect-write"])
    }

    func testTheRunsComeNewestFirstWithoutAGraph() async throws {
        try answer(200, "workflow-runs")
        let runs = try await client.workflowRuns(id: "fixture-workflow")
        assertRequest("GET", "/api/workflows/fixture-workflow/runs")
        XCTAssertEqual(runs.map(\.runId), ["fixture-run-again", "fixture-run-failed"])
        XCTAssertEqual(runs.map(\.knownStatus), [.completed, .failed])
        XCTAssertTrue(runs.allSatisfy { $0.graph == nil })
    }

    func testOnlyTheFailedStepOfAnEndedRunCanRunAgain() async throws {
        var run = try await readRun("workflow-run-failed")
        assertRequest("GET", "/api/workflow-runs/fixture-run")
        XCTAssertEqual(run.failedStepId, "write")
        XCTAssertEqual(run.stepRun("write")?.errorCode, "turn_failed")
        XCTAssertEqual(run.stepRun("write")?.threadId, "fixture-thread-failed-writer")
        XCTAssertTrue(run.canRunAgain(from: "write"))
        XCTAssertFalse(run.canRunAgain(from: "collect"))

        run.status = "active"
        XCTAssertFalse(run.canRunAgain(from: "write"))
        run.status = "later"
        XCTAssertFalse(run.canRunAgain(from: "write"))
        run.status = "failed"
        run.start = WorkflowRunStart(kind: "run", id: "another-run")
        XCTAssertFalse(run.canRunAgain(from: "write"), "a review of another run does not start again")
    }

    func testARunFromAFailedStepCarriesTheEarlierResults() async throws {
        let run = try await readRun("workflow-run-completed")
        XCTAssertEqual(run.fromRunId, "fixture-run-failed")
        XCTAssertEqual(run.stepRun("collect")?.carried, true)
        XCTAssertEqual(run.stepRun("write")?.carried, false)
        XCTAssertEqual(run.stepRun("write")?.output, "The write-up is ready.")
        XCTAssertNil(run.failedStepId)
    }

    func testAGraphFromALaterServerKeepsWhatThisBuildCanRead() throws {
        let later = """
        {"steps":[{"id":"a","kind":"dance"},{"kind":"bot"},7,{"id":"b","kind":"bot"}],
         "connections":[{"id":"c","from":"a","to":"b"},null]}
        """
        let graph = try JSONDecoder().decode(WorkflowGraph.self, from: Data(later.utf8))
        XCTAssertEqual(graph.ordered.map(\.id), ["a", "b"])
        XCTAssertNil(graph.step("a")?.knownKind)
        XCTAssertEqual(graph.connections.map(\.id), ["c"])
    }

    func testAListThatIsNotAListIsAnError() async {
        answer(200, text: #"{"workflows":{}}"#)
        do {
            _ = try await client.workflows()
            XCTFail("an object is not a list of workflows")
        } catch {
            XCTAssertEqual(WorkflowsAnswer(error: error), .failed)
        }
    }

    func testYesComesBeforeNoAndALoopEnds() throws {
        let json = """
        {"steps":[{"id":"ask","kind":"check"},{"id":"no","kind":"post"},{"id":"yes","kind":"bot"},
                  {"id":"memo","kind":"note"},{"id":"x","kind":"bot"},{"id":"y","kind":"bot"}],
         "connections":[{"id":"1","from":"ask","to":"no","branch":"no"},{"id":"2","from":"ask","to":"yes","branch":"yes"},
                        {"id":"3","from":"x","to":"y"},{"id":"4","from":"y","to":"x"}]}
        """
        let graph = try JSONDecoder().decode(WorkflowGraph.self, from: Data(json.utf8))
        XCTAssertEqual(graph.ordered.map(\.id), ["ask", "yes", "no", "x", "y"])
        XCTAssertEqual(graph.notes.map(\.id), ["memo"])
    }

    func testAComputerWithoutWorkflowsShowsNoGroup() async throws {
        for (status, name) in [(404, "board-no-route"), (403, "board-admin-only")] {
            let model = WorkflowsModel()
            try answer(status, name)
            await refresh(model)
            XCTAssertFalse(model.state(for: binding).isOffered, name)

            answer(500, text: "{}")
            await refresh(model)
            XCTAssertFalse(model.state(for: binding).isOffered, "a later failure does not bring the group back")
        }
    }

    func testAFailureKeepsTheLastListAndARefusalClearsIt() async throws {
        let model = WorkflowsModel()
        try answer(200, "workflows")
        await refresh(model)
        XCTAssertEqual(model.state(for: binding).workflows?.count, 1)

        WorkflowStub.failure = URLError(.cannotConnectToHost)
        await refresh(model)
        XCTAssertEqual(model.state(for: binding).workflows?.count, 1)
        XCTAssertEqual(model.state(for: binding).problem, .failed)

        try answer(403, "board-no-permission")
        await refresh(model)
        XCTAssertNil(model.state(for: binding).workflows)
        XCTAssertEqual(model.state(for: binding).problem, .refused)

        try answer(200, "workflows-empty")
        await refresh(model)
        XCTAssertTrue(model.state(for: binding).isEmpty)
        XCTAssertNil(model.state(for: binding).problem)
        XCTAssertEqual(model.state(for: nil), WorkflowsState(), "another computer does not see this list")
    }

    func testAReadTellsGoneFromRefusedAndFailed() async throws {
        var reads: [WorkflowRead<Workflow>] = []
        for status in [404, 403, 500] {
            answer(status, text: "{}")
            do {
                reads.append(.found(try await client.workflow(id: "fixture-workflow")))
            } catch {
                reads.append(WorkflowRead(error: error))
            }
        }
        XCTAssertEqual(reads, [.gone, .refused, .failed])

        try answer(200, "workflow")
        let found = WorkflowRead.found(try await client.workflow(id: "fixture-workflow"))
        XCTAssertEqual(WorkflowRead<Workflow>.failed.orLast(found), found)
        XCTAssertEqual(WorkflowRead<Workflow>.gone.orLast(found), .gone)
        XCTAssertEqual(WorkflowRead<Workflow>.failed.orLast(.gone), .failed)
    }

    func testRunAgainStartsANewRunOrSaysWhyNot() async throws {
        let answers = try XCTUnwrap(
            JSONSerialization.jsonObject(with: fixture("workflow-run-again")) as? [String: [String: Any]]
        )
        func give(_ name: String) throws {
            let body = try XCTUnwrap(answers[name]?["body"])
            WorkflowStub.statusCode = try XCTUnwrap(answers[name]?["status"] as? Int)
            WorkflowStub.responseBody = try JSONSerialization.data(withJSONObject: body)
        }

        try give("accepted")
        guard case let .started(run) = await again() else { return XCTFail("the computer took the run") }
        XCTAssertEqual(run.id, "fixture-run-again")
        assertRequest("POST", "/api/workflow-runs/fixture-run-failed/steps/write/run-again")

        try give("refused")
        let refused = await again()
        XCTAssertEqual(refused, .conflict("Only a failed step can run again."))

        for (status, expected) in [(404, WorkflowAgainOutcome.gone), (403, .refused), (500, .failed)] {
            answer(status, text: "{}")
            let outcome = await again()
            XCTAssertEqual(outcome, expected)
        }
    }
}
