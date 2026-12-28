import Foundation
import XCTest
@testable import CompanionCore

private final class WordsStub: URLProtocol {
    static var statusCode = 200
    static var responseBody = Data()
    static var failure: URLError?
    static var requests: [URLRequest] = []
    static var capturedBody: Data?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.requests.append(request)
        Self.capturedBody = request.httpBody ?? request.httpBodyStream.map { Self.read($0) }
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

    private static func read(_ stream: InputStream) -> Data {
        stream.open()
        defer { stream.close() }
        var data = Data()
        var buffer = [UInt8](repeating: 0, count: 4_096)
        while true {
            let count = stream.read(&buffer, maxLength: buffer.count)
            guard count > 0 else { break }
            data.append(contentsOf: buffer[0..<count])
        }
        return data
    }
}

/// `workflow-words.json` holds one request and the answers that the server's own route gives to it.
@MainActor
final class WorkflowWordsTests: XCTestCase {
    private var session: URLSession!
    private var client: CompanionClient!

    override func setUp() async throws {
        WordsStub.statusCode = 200
        WordsStub.responseBody = Data()
        WordsStub.failure = nil
        WordsStub.requests = []
        WordsStub.capturedBody = nil
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [WordsStub.self]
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

    private func object(_ data: Data) throws -> [String: Any] {
        try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    /// The status and the body of one answer of the fixture.
    private func answer(_ name: String) throws -> (status: Int, body: Data) {
        let all = try object(fixture("workflow-words"))
        let one = try XCTUnwrap(all[name] as? [String: Any])
        let body = try XCTUnwrap(one["body"] as? [String: Any])
        return (try XCTUnwrap(one["status"] as? Int), try JSONSerialization.data(withJSONObject: body))
    }

    private func give(_ name: String) throws {
        let given = try answer(name)
        WordsStub.statusCode = given.status
        WordsStub.responseBody = given.body
    }

    private func give(_ status: Int, text: String) {
        WordsStub.statusCode = status
        WordsStub.responseBody = Data(text.utf8)
    }

    private func readWorkflow() throws -> Workflow {
        try JSONDecoder().decode(WorkflowResponse.self, from: fixture("workflow")).workflow
    }

    private func newerWorkflow() throws -> Workflow {
        try JSONDecoder().decode(WorkflowResponse.self, from: answer("saved").body).workflow
    }

    private func edit(_ text: String, step: String = "write") throws -> WorkflowWordsEdit {
        let workflow = try readWorkflow()
        var edit = try XCTUnwrap(WorkflowWordsEdit(stepId: step, in: workflow))
        edit.text = text
        return edit
    }

    private func save(_ edit: WorkflowWordsEdit, read: WorkflowRead<Workflow> = .failed) async -> WorkflowWordsEdit {
        let client = self.client!
        return await edit.saved(
            send: { change in
                do {
                    return .saved(try await client.changeWorkflowWords(id: edit.workflow.id, change))
                } catch {
                    return WorkflowWordsOutcome(error: error)
                }
            },
            read: { read }
        )
    }

    func testASaveSendsOnlyTheChangedTextAndTheVersionThatWasRead() async throws {
        try give("saved")
        let ended = await save(try edit("Write them up in five lines."))

        let request = try XCTUnwrap(WordsStub.requests.first)
        XCTAssertEqual(request.httpMethod, "PATCH")
        XCTAssertEqual(request.url?.path, "/api/workflows/fixture-workflow/words")
        let sent = try object(XCTUnwrap(WordsStub.capturedBody))
        let expected = try XCTUnwrap(object(fixture("workflow-words"))["request"] as? [String: Any])
        XCTAssertEqual(sent as NSDictionary, expected as NSDictionary)

        XCTAssertTrue(ended.isSaved)
        XCTAssertNil(ended.problem)
        let saved = try XCTUnwrap(object(answer("saved").body)["workflow"] as? [String: Any])
        XCTAssertEqual(ended.workflow.updatedAt, saved["updatedAt"] as? Double)
        XCTAssertEqual(ended.step?.words, "Write them up in five lines.")
    }

    func testARefusalKeepsTheTextAndSaysWhy() async throws {
        try give("refused")
        let refused = await save(try edit("Write less."))
        XCTAssertEqual(refused.problem, .refused(reason: "Writer: tell the bot what to do in this step."))
        XCTAssertEqual(refused.text, "Write less.")
        XCTAssertFalse(refused.isSaved)
        XCTAssertTrue(refused.canSave, "the person can try again")

        give(403, text: #"{"error":"You can chat with Writer, but not change it."}"#)
        let denied = await save(try edit("Write less."))
        XCTAssertEqual(denied.problem, .refused(reason: "You can chat with Writer, but not change it."))
    }

    func testAChangeInTheMeantimeLoadsTheNewVersionAndKeepsTheText() async throws {
        try give("stale")
        let newer = try newerWorkflow()
        let ended = await save(try edit("Write one line."), read: .found(newer))
        XCTAssertEqual(WordsStub.requests.count, 1, "the person decides about the second save")
        XCTAssertEqual(ended.problem, .changed)
        XCTAssertEqual(ended.text, "Write one line.")
        XCTAssertEqual(ended.newerWords, "Write them up in five lines.")
        XCTAssertEqual(ended.workflow, newer)
        XCTAssertTrue(ended.canSave)

        try give("saved")
        let again = await save(ended)
        XCTAssertTrue(again.isSaved)
        let sent = try object(XCTUnwrap(WordsStub.capturedBody))
        XCTAssertEqual(sent["updatedAt"] as? Double, newer.updatedAt)
    }

    func testAChangeOfAnotherStepShowsNoNewerWords() async throws {
        try give("stale")
        let newer = try newerWorkflow()
        let ended = await save(try edit("Collect less.", step: "collect"), read: .found(newer))
        XCTAssertEqual(ended.problem, .changed)
        XCTAssertNil(ended.newerWords)
    }

    func testASaveWhoseAnswerWasLostIsFoundAgain() async throws {
        WordsStub.failure = URLError(.networkConnectionLost)
        let lost = await save(try edit("Write them up in five lines."))
        XCTAssertEqual(lost.problem, .failed)
        XCTAssertEqual(lost.text, "Write them up in five lines.")

        WordsStub.failure = nil
        try give("stale")
        let newer = try newerWorkflow()
        let ended = await save(lost, read: .found(newer))
        XCTAssertTrue(ended.isSaved)
        XCTAssertNil(ended.problem)
    }

    func testANewVersionThatCannotBeUsedKeepsTheText() async throws {
        try give("stale")
        let unread = await save(try edit("Write less."), read: .failed)
        XCTAssertEqual(unread.problem, .changedUnread)
        XCTAssertTrue(unread.canSave)

        let gone = await save(try edit("Write less."), read: .gone)
        XCTAssertEqual(gone.problem, .gone)
        XCTAssertFalse(gone.canSave)

        var without = try newerWorkflow()
        without.graph.steps.removeAll { $0.id == "write" }
        let stepGone = await save(try edit("Write less."), read: .found(without))
        XCTAssertEqual(stepGone.problem, .stepGone)
        XCTAssertFalse(stepGone.canSave)
        for edit in [unread, gone, stepGone] { XCTAssertEqual(edit.text, "Write less.") }
    }

    func testAComputerWithoutTheRouteKeepsTheText() async throws {
        let answers = [
            (404, #"{"error":"no route: PATCH /api/workflows/fixture-workflow/words"}"#),
            (403, #"{"error":"forbidden: this session lacks the admin scope"}"#)
        ]
        for (status, body) in answers {
            give(status, text: body)
            let ended = await save(try edit("Write less."))
            XCTAssertEqual(ended.problem, .noRoute, body)
            XCTAssertEqual(ended.text, "Write less.")
            XCTAssertFalse(ended.canSave)
        }
    }

    func testOtherAnswersAreNotTakenForASave() async throws {
        let answers: [(Int, String, WorkflowWordsEdit.Problem)] = [
            (404, #"{"error":"no such workflow"}"#, .gone),
            (404, "<html></html>", .failed),
            (200, "<html>Sign in</html>", .failed),
            (302, "", .failed),
            (502, "", .failed)
        ]
        for (status, body, problem) in answers {
            give(status, text: body)
            let ended = await save(try edit("Write less."))
            XCTAssertEqual(ended.problem, problem, "\(status) \(body)")
            XCTAssertFalse(ended.isSaved)
        }
    }

    func testTheVersionTellsWhetherWordsCanChange() {
        for version in ["0.1.246", "0.1.99", " 0.1.200 "] {
            XCTAssertFalse(WorkflowWords.mayBeTaken(byVersion: version), version)
        }
        for version in ["0.1.247", "0.2.0", "1.0.0", "unknown", ""] {
            XCTAssertTrue(WorkflowWords.mayBeTaken(byVersion: version), version)
        }
        XCTAssertTrue(WorkflowWords.mayBeTaken(byVersion: nil))
    }

    func testOnlyThreeKindsOfStepsHaveWordsToChange() throws {
        let json = """
        {"id":"w","name":"All","updatedAt":1,"connections":[],"steps":[
          {"id":"bot","kind":"bot","instruction":"Do it."},{"id":"check","kind":"check","question":"Is it done?"},
          {"id":"post","kind":"post","text":"Hello"},{"id":"wait","kind":"wait","minutes":5},
          {"id":"note","kind":"note","text":"Hi"},{"id":"rule","kind":"rule","field":"a","operator":"exists"},
          {"id":"input","kind":"input"},{"id":"new","kind":"dance"}]}
        """
        let workflow = try JSONDecoder().decode(Workflow.self, from: Data(json.utf8))
        let words: [String?] = workflow.graph.steps.map { $0.words }
        XCTAssertEqual(words, ["Do it.", "Is it done?", "Hello", nil, nil, nil, nil, nil])
        XCTAssertNil(WorkflowWordsEdit(stepId: "note", in: workflow))
        XCTAssertNil(WorkflowWordsEdit(stepId: "none", in: workflow))

        var check = try XCTUnwrap(WorkflowWordsEdit(stepId: "check", in: workflow))
        XCTAssertFalse(check.canSave, "nothing changed")
        check.text = " \n"
        XCTAssertFalse(check.canSave, "a check needs a question")
        check.text = String(repeating: "a", count: 2_000)
        XCTAssertTrue(check.canSave)
        check.text += "a"
        XCTAssertFalse(check.canSave, "too long for the computer")

        var post = try XCTUnwrap(WorkflowWordsEdit(stepId: "post", in: workflow))
        post.text = ""
        XCTAssertTrue(post.canSave, "a post without a message sends the result before it")
    }
}
