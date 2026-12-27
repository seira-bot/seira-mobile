import CompanionCore
import XCTest
@testable import SeiraCompanion

/// Pause and Resume of a department on the home screen, against a made-up computer.
@MainActor
final class DepartmentPauseModelTests: XCTestCase {
    private let paused = #"{"departments":["Work"],"bots":[],"heldBots":["b1"],"all":false,"stopped":1,"mayStillRun":0}"#
    private let resumed = #"{"departments":[],"bots":[],"heldBots":[],"all":false,"stopped":0,"mayStillRun":0}"#
    private var session: Session!
    private var model: DepartmentPauseModel!

    override func setUp() async throws {
        try await super.setUp()
        PauseReplies.reset()
        session = Session()
        model = DepartmentPauseModel()
        serve("air")
    }

    private func serve(_ id: String, scopes: [String] = ["admin"]) {
        let server = Connection(
            id: id, name: id, host: "\(id).local", port: 8799, serverEnvironmentId: "env-\(id)", serverScopes: scopes
        )
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [PauseReplies.self]
        let client = CompanionClient(
            connection: server, token: "token-\(id)", session: URLSession(configuration: configuration)
        )
        session.adoptRuntimeForTesting(connection: server, client: client)
    }

    private var row: DepartmentPauseRow? { model.row("Work", session: session) }

    private func load(_ body: String) async {
        PauseReplies.add(200, body)
        await model.load(session: session)
        PauseReplies.seen.removeAll()
    }

    private func change(_ paused: Bool) async {
        let target = DepartmentPauseModel.Target(name: "Work", access: session.accessBinding()!)
        await model.change(target, paused: paused, session: session)
    }

    func testTheRowIsHiddenUntilTheComputerSaysWhatIsPaused() async {
        XCTAssertNil(row)
        await load(resumed)
        XCTAssertEqual(row?.paused, false)
        XCTAssertNil(model.row("", session: session))
        await load(paused)
        XCTAssertEqual(row?.paused, true)
    }

    func testAnOlderComputerOrAFailedReadHidesTheRow() async {
        await load(paused)
        PauseReplies.add(404, #"{"error":"no route"}"#)
        await model.load(session: session)
        XCTAssertNil(row)
        XCTAssertNil(session.actionError)
        XCTAssertNil(model.notice)
    }

    func testAPersonWithoutAdminAccessSeesNoRowAndSendsNothing() async {
        serve("air", scopes: ["client"])
        await model.load(session: session)
        XCTAssertNil(row)
        await change(true)
        XCTAssertEqual(PauseReplies.seen, [])
    }

    func testPauseAsksFirstAndResumeDoesNot() async {
        await load(resumed)
        row?.action()
        XCTAssertEqual(model.confirming?.name, "Work")
        XCTAssertEqual(PauseReplies.seen, [])
        model.confirming = nil

        await load(paused)
        PauseReplies.add(200, resumed)
        row?.action()
        XCTAssertNil(model.confirming)
        await until { self.row?.paused == false }
        XCTAssertEqual(PauseReplies.seen, ["POST"])
    }

    func testTheRowIsOffAndKeepsTheOldStateWhileTheRequestRuns() async {
        await load(resumed)
        PauseReplies.hold = true
        PauseReplies.add(200, paused)
        let request = Task { await change(true) }
        await until { PauseReplies.seen == ["POST"] }
        XCTAssertEqual(row?.running, true)
        XCTAssertEqual(row?.paused, false)
        await change(true)
        await model.load(session: session)
        XCTAssertEqual(PauseReplies.seen, ["POST"], "nothing else is sent while it runs")

        PauseReplies.release()
        await request.value
        XCTAssertEqual(row?.running, false)
        XCTAssertEqual(row?.paused, true)
        XCTAssertNil(model.notice)
    }

    func testAFailedPauseReadsTheStateOnceAndDoesNotRepeatTheRequest() async {
        await load(resumed)
        PauseReplies.add(504, "{}")
        PauseReplies.add(200, paused)
        await change(true)
        XCTAssertEqual(PauseReplies.seen, ["POST", "GET"])
        XCTAssertEqual(row?.paused, true)
        XCTAssertEqual(model.notice?.note, .mayStillRun)

        PauseReplies.seen.removeAll()
        PauseReplies.add(404, "{}")
        PauseReplies.add(200, paused)
        await change(false)
        XCTAssertEqual(PauseReplies.seen, ["POST", "GET"])
        XCTAssertEqual(row?.paused, true)
        XCTAssertEqual(model.notice?.note, .notResumed)
        XCTAssertNil(session.actionError)
    }

    func testTheRowIsHiddenWhenTheStateCannotBeReadAfterAFailure() async {
        await load(resumed)
        PauseReplies.add(504, "{}")
        PauseReplies.add(504, "{}")
        await change(true)
        XCTAssertNil(row)
        XCTAssertEqual(model.notice?.note, .unknown)
    }

    func testAnAnswerOfTheComputerThatThePhoneLeftChangesNothing() async {
        await load(resumed)
        PauseReplies.hold = true
        PauseReplies.add(200, paused)
        let request = Task { await change(true) }
        await until { PauseReplies.seen == ["POST"] }
        serve("pro")
        XCTAssertNil(row, "the old computer's state is not shown for the new one")
        PauseReplies.hold = false
        await load(resumed)
        XCTAssertEqual(row?.running, false, "a request of the old computer does not turn the row off")

        PauseReplies.release()
        await request.value
        XCTAssertEqual(row?.paused, false)
        XCTAssertNil(model.notice)
        XCTAssertEqual(session.status, .live)
    }

    func testAReadThatStartedBeforeAPauseDoesNotUndoIt() async {
        await load(resumed)
        PauseReplies.hold = true
        PauseReplies.add(200, resumed)
        let read = Task { await model.load(session: session) }
        await until { PauseReplies.seen == ["GET"] }
        PauseReplies.hold = false
        PauseReplies.add(200, paused)
        await change(true)
        XCTAssertEqual(row?.paused, true)

        PauseReplies.release()
        await read.value
        XCTAssertEqual(row?.paused, true)
    }

    func testARenameNeedsANewRead() async {
        let before = DepartmentPauseModel.subject(session)
        XCTAssertNotNil(before)
        XCTAssertEqual(DepartmentPauseModel.subject(session), before)
        PauseReplies.add(200, #"{"sections":["Lab"]}"#)
        let renamed = await session.renameSection(name: "Work", to: "Lab")
        XCTAssertEqual(renamed, .renamed)
        XCTAssertNotEqual(DepartmentPauseModel.subject(session), before)
    }

    func testAChangeWithoutAConnectionSaysThatItDidNotWork() async {
        await load(resumed)
        session.setStatusForTesting(.offline("gone"))
        await change(true)
        XCTAssertEqual(PauseReplies.seen, [])
        XCTAssertEqual(model.notice?.note, .notPaused)

        session.setStatusForTesting(.live)
        await load(paused)
        session.setStatusForTesting(.offline("gone"))
        await change(true)
        XCTAssertEqual(model.notice?.note, .mayStillRun, "a department that is paused already stays paused")
    }

    func testA401EndsTheAccess() async {
        await load(resumed)
        PauseReplies.add(401, #"{"error":"revoked"}"#)
        await change(true)
        XCTAssertEqual(PauseReplies.seen, ["POST"])
        XCTAssertEqual(session.status, .unauthorized)
        XCTAssertNil(row)
        XCTAssertNil(model.notice)
    }

    func testAQuestionAndANoteCloseWithTheAccess() async {
        await load(resumed)
        let target = DepartmentPauseModel.Target(name: "Work", access: session.accessBinding()!)
        model.confirming = target
        model.notice = DepartmentPauseModel.Notice(note: .notPaused, target: target)
        session.setStatusForTesting(.connecting)
        model.closeStale(session: session)
        XCTAssertNil(model.confirming)
        XCTAssertNotNil(model.notice, "a note about this computer stays while it reconnects")
        serve("pro")
        model.closeStale(session: session)
        XCTAssertNil(model.notice)
    }

    private func until(_ done: @MainActor () -> Bool) async {
        let deadline = Date().addingTimeInterval(10)
        while !done(), Date() < deadline { try? await Task.sleep(nanoseconds: 10_000_000) }
        XCTAssertTrue(done())
    }
}

/// Answers each request with the next reply, or keeps it until `release()`.
private final class PauseReplies: URLProtocol {
    private static let lock = NSLock()
    private static var replies: [(status: Int, body: String)] = []
    private static var held: [(request: PauseReplies, status: Int, body: String)] = []
    private static var methods: [String] = []
    private static var holds = false

    static var seen: [String] {
        get { lock.withLock { methods } }
        set { lock.withLock { methods = newValue } }
    }

    static var hold: Bool {
        get { lock.withLock { holds } }
        set { lock.withLock { holds = newValue } }
    }

    static func reset() {
        lock.withLock {
            replies = []
            held = []
            methods = []
            holds = false
        }
    }

    static func add(_ status: Int, _ body: String) {
        lock.withLock { replies.append((status, body)) }
    }

    static func release() {
        let waiting = lock.withLock {
            defer { held = [] }
            return held
        }
        for item in waiting { item.request.answer(item.status, item.body) }
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.lock.lock()
        Self.methods.append(request.httpMethod ?? "")
        let reply = Self.replies.isEmpty ? (status: 500, body: "{}") : Self.replies.removeFirst()
        let holds = Self.holds
        if holds { Self.held.append((self, reply.status, reply.body)) }
        Self.lock.unlock()
        if !holds { answer(reply.status, reply.body) }
    }

    override func stopLoading() {}

    private func answer(_ status: Int, _ body: String) {
        let response = HTTPURLResponse(
            url: request.url!, statusCode: status, httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
}
