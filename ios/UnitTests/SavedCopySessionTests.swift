import CompanionCore
import XCTest
@testable import SeiraCompanion

/// The saved copy through the app's `Session`, with a store in a temporary folder and computers that answer only when
/// the test reads their fleet. The rules of the store itself are in `SavedCopyTests`.
@MainActor
final class SavedCopySessionTests: XCTestCase {
    private let directory = FileManager.default.temporaryDirectory
        .appendingPathComponent("saved-chats-\(UUID().uuidString)", isDirectory: true)
    private let air = Connection(id: "test-air", name: "MacBook Air", host: "air.local", port: 8810)
    private let pro = Connection(id: "test-pro", name: "MacBook Pro", host: "pro.local", port: 8810)

    override func setUp() async throws {
        FleetProtocol.replies.set([
            "air.local": fleet("air", "Scout", "air secret plan"),
            "pro.local": fleet("pro", "Ranger", "pro plan"),
        ])
    }

    override func tearDown() async throws {
        try? FileManager.default.removeItem(at: directory)
    }

    func testGoingFromOneComputerToAnotherAndBackNeverShowsAChatOfTheFirstOnTheSecond() async throws {
        let store = SavedCopyStore(directory: directory)
        let session = Session(savedCopies: store)
        try await answer(session, air, "air", store)

        show(session, pro)
        XCTAssertNil(session.state.savedCopy, "nothing is known about the second computer yet")
        XCTAssertTrue(session.state.bots.isEmpty)
        XCTAssertNil(session.savedCopyMoment(), "nothing is saved before the computer answers")

        try await answer(session, pro, "pro", store)
        XCTAssertEqual(session.state.bots.map(\.name), ["Ranger"])

        show(session, air)
        XCTAssertEqual(savedNames(session), ["Scout"])
        XCTAssertEqual(savedTexts(session), ["air secret plan"])

        show(session, pro)
        XCTAssertEqual(savedNames(session), ["Ranger"])
        XCTAssertEqual(savedTexts(session), ["pro plan"])
    }

    func testALiveAnswerTakesThePlaceOfTheSavedCopy() async throws {
        let store = SavedCopyStore(directory: directory)
        let session = Session(savedCopies: store)
        try await answer(session, air, "air", store)

        show(session, air)
        XCTAssertEqual(savedNames(session), ["Scout"])
        XCTAssertTrue(session.state.bots.isEmpty, "a saved row is never a live bot")
        XCTAssertTrue(session.state.visibleTranscript(forThread: "thread-air").isEmpty)
        XCTAssertFalse(session.state.answered)

        FleetProtocol.replies.set(["air.local": fleet("air", "Scout 2", "new")])
        try await session.hydrateForTesting()
        XCTAssertNil(session.state.savedCopy)
        XCTAssertTrue(session.state.answered)
        XCTAssertEqual(session.state.bots.map(\.name), ["Scout 2"])
    }

    func testSigningOutDeletesTheCopyAndASavePreparedBeforeItSavesNothing() async throws {
        let store = SavedCopyStore(directory: directory)
        let session = Session(savedCopies: store)
        try await answer(session, air, "air", store)
        let prepared = try XCTUnwrap(session.savedCopyMoment())

        session.signOut()
        XCTAssertEqual(copyFiles(), [])
        await SavedCopyKeeper(store: store).save(prepared)
        XCTAssertEqual(copyFiles(), [])
        XCTAssertNil(SavedCopyStore(directory: directory).load(for: air), "the next start finds nothing")
    }

    func testRemovingAComputerDeletesOnlyItsCopy() async throws {
        let store = SavedCopyStore(directory: directory)
        let session = Session(savedCopies: store)
        try await answer(session, pro, "pro", store)
        try await answer(session, air, "air", store)

        session.forgetConnection(id: pro.id)
        XCTAssertNil(store.load(for: pro))
        XCTAssertNotNil(store.load(for: air))
        XCTAssertEqual(copyFiles().count, 1)
    }

    func testARefusedTokenDeletesTheCopyAndHidesIt() async throws {
        let store = SavedCopyStore(directory: directory)
        let session = Session(savedCopies: store)
        try await answer(session, air, "air", store)
        show(session, air)
        XCTAssertNotNil(session.state.savedCopy)

        session.setStatusForTesting(.unauthorized)
        XCTAssertNil(session.state.savedCopy)
        XCTAssertNil(session.savedCopyMoment())
        XCTAssertEqual(copyFiles(), [])
    }

    func testAComputerThatDoesNotSayWhoseAnswerItGaveKeepsNoCopy() async throws {
        let store = SavedCopyStore(directory: directory)
        let session = Session(savedCopies: store)
        try await answer(session, air, "air", store)

        FleetProtocol.replies.set(["air.local": fleet("air", "Scout", "plan", names: false)])
        show(session, air)
        try await session.hydrateForTesting()
        XCTAssertNil(session.savedCopyMoment())
        XCTAssertEqual(copyFiles(), [])
    }

    func testAWorkspaceChangeHidesTheCopyOfTheOldWorkspace() async throws {
        let store = SavedCopyStore(directory: directory)
        let session = Session(savedCopies: store)
        try await answer(session, air, "air", store)
        let prepared = try XCTUnwrap(session.savedCopyMoment())

        FleetProtocol.replies.set([:])
        session.reloadAfterWorkspaceChange(environmentID: "env-other")
        defer { session.disconnect() }
        XCTAssertNil(session.state.savedCopy)
        XCTAssertTrue(session.state.bots.isEmpty)
        await SavedCopyKeeper(store: store).save(prepared)
        XCTAssertNil(store.load(for: air), "a late save cannot name the old workspace again")
    }

    // MARK: - Harness

    /// As a switch of the paired computer does, before the computer answers.
    private func show(_ session: Session, _ computer: Connection) {
        session.adoptRuntimeForTesting(connection: computer, client: client(for: computer))
    }

    /// The computer answers with its chat open, and the session's own keeper has written the copy.
    private func answer(_ session: Session, _ computer: Connection, _ id: String, _ store: SavedCopyStore) async throws {
        var state = CompanionState()
        state.openThreadId = "thread-\(id)"
        session.adoptRuntimeForTesting(connection: computer, client: client(for: computer), state: state)
        try await session.hydrateForTesting()
        XCTAssertTrue(session.state.answered)
        let deadline = Date().addingTimeInterval(10)
        while store.load(for: computer)?.chat == nil, Date() < deadline {
            try await Task.sleep(nanoseconds: 10_000_000)
        }
        XCTAssertNotNil(store.load(for: computer)?.chat, "the first answer is saved")
    }

    private func savedNames(_ session: Session) -> [String]? {
        session.state.savedCopy?.sections.flatMap { $0.rows.map(\.name) }
    }

    private func savedTexts(_ session: Session) -> [String]? {
        session.state.savedCopy?.chat?.messages.map(\.text)
    }

    private func copyFiles() -> [String] {
        let files = (try? FileManager.default.contentsOfDirectory(atPath: directory.path)) ?? []
        return files.filter { $0 != "index.json" }
    }

    private func fleet(_ id: String, _ name: String, _ text: String, names servedFor: Bool = true) -> String {
        let owner = servedFor ? #","servedFor":{"environmentId":"env-\#(id)","sessionId":null}"# : ""
        return """
        {"bots":[{"id":"bot-\(id)","threadId":"thread-\(id)","name":"\(name)","title":"","description":"",
          "notifications":true,"color":"green","unread":false,"pinned":false,"createdAt":1,
          "modelSelection":{"instanceId":"codex","model":"gpt-5"},
          "messages":[{"id":"m-\(id)","role":"bot","kind":"text","at":1,"text":"\(text)"}]}],
         "groups":[]\(owner)}
        """
    }

    private func client(for connection: Connection) -> CompanionClient {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [FleetProtocol.self]
        return CompanionClient(
            connection: connection,
            token: "test-token-\(connection.id)",
            session: URLSession(configuration: configuration)
        )
    }
}

/// Answers the fleet request of each host with its fixed reply, and every other request with 404. Only a test client
/// uses it, through its own `URLSessionConfiguration`.
private final class FleetProtocol: URLProtocol {
    final class Replies: @unchecked Sendable {
        private let lock = NSLock()
        private var bodies: [String: String] = [:]

        func set(_ next: [String: String]) { lock.withLock { bodies = next } }
        func body(for host: String) -> String? { lock.withLock { bodies[host] } }
    }

    static let replies = Replies()

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}

    override func startLoading() {
        guard let url = request.url else { return }
        let body = url.path == "/api/bots" ? Self.replies.body(for: url.host ?? "") : nil
        let response = HTTPURLResponse(
            url: url, statusCode: body == nil ? 404 : 200, httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data((body ?? "{}").utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
}
