import CompanionCore
import XCTest
@testable import SeiraCompanion

@MainActor
final class SessionDuplicateBotTests: XCTestCase {
    private let air = Connection(id: "air", name: "MacBook Air", host: "air.local", port: 8810)
    private let copyReply = #"""
    {"bot":{"id":"copy","threadId":"copy-thread","name":"Scout 2","title":"","description":"",
     "notifications":true,"color":"green","unread":false,"createdAt":1,
     "modelSelection":{"instanceId":"codex","model":"gpt-5"}}}
    """#

    override func setUp() {
        super.setUp()
        DuplicateProtocol.reset()
    }

    func testNotOfferedSendsNothing() async {
        let session = session(botDuplicate: false)
        XCTAssertFalse(session.canDuplicateBots)
        let result = await session.duplicateBot(botId: "bot-1")
        XCTAssertEqual(result, .failed)
        XCTAssertTrue(DuplicateProtocol.bodies.isEmpty)
    }

    func testARetryUsesTheSameKeyUntilACopyArrives() async {
        DuplicateProtocol.replies = [(502, "{}"), (201, copyReply), (201, copyReply)]
        let session = session(botDuplicate: true)

        let first = await session.duplicateBot(botId: "bot-1")
        let second = await session.duplicateBot(botId: "bot-1")
        _ = await session.duplicateBot(botId: "bot-1")

        XCTAssertEqual(first, .failed)
        guard case let .made(copy) = second else { return XCTFail("expected a copy") }
        XCTAssertEqual(copy.id, "copy")
        let keys = DuplicateProtocol.bodies
        XCTAssertEqual(keys.count, 3)
        XCTAssertEqual(keys[0], keys[1])
        XCTAssertNotEqual(keys[1], keys[2])
    }

    func testARefusalCarriesTheComputersWords() async {
        DuplicateProtocol.replies = [(409, #"{"error":"This bot is paused. Resume it first."}"#)]
        let session = session(botDuplicate: true)

        let result = await session.duplicateBot(botId: "bot-1")

        XCTAssertEqual(result, .refused("This bot is paused. Resume it first."))
    }

    private func session(botDuplicate: Bool) -> Session {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [DuplicateProtocol.self]
        let client = CompanionClient(connection: air, token: "test-token", session: URLSession(configuration: configuration))
        let session = Session()
        session.adoptRuntimeForTesting(connection: air, client: client, botDuplicate: botDuplicate)
        return session
    }
}

/// Answers each request with the next scripted reply and keeps what was sent.
private final class DuplicateProtocol: URLProtocol {
    private static let lock = NSLock()
    private static var queued: [(Int, String)] = []
    private static var sent: [String] = []

    static var replies: [(Int, String)] {
        get { lock.lock(); defer { lock.unlock() }; return queued }
        set { lock.lock(); defer { lock.unlock() }; queued = newValue }
    }

    static var bodies: [String] {
        lock.lock(); defer { lock.unlock() }
        return sent
    }

    static func reset() {
        lock.lock(); defer { lock.unlock() }
        queued = []
        sent = []
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        var body = request.httpBody ?? Data()
        if body.isEmpty, let stream = request.httpBodyStream {
            stream.open()
            defer { stream.close() }
            var buffer = [UInt8](repeating: 0, count: 1024)
            while stream.hasBytesAvailable {
                let count = stream.read(&buffer, maxLength: buffer.count)
                if count <= 0 { break }
                body.append(buffer, count: count)
            }
        }
        Self.lock.lock()
        Self.sent.append(String(decoding: body, as: UTF8.self))
        let reply = Self.queued.isEmpty ? (500, "{}") : Self.queued.removeFirst()
        Self.lock.unlock()
        guard let url = request.url,
              let response = HTTPURLResponse(
                  url: url, statusCode: reply.0, httpVersion: "HTTP/1.1",
                  headerFields: ["Content-Type": "application/json"]
              )
        else { return }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(reply.1.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}
