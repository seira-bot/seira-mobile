import Foundation
import XCTest
@testable import CompanionCore

private final class PauseRequestStub: URLProtocol {
    static var responseBody = Data()
    static var capturedRequest: URLRequest?
    static var capturedBody: Data?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.capturedRequest = request
        Self.capturedBody = request.httpBody ?? Self.readStream(request.httpBodyStream)
        let response = HTTPURLResponse(
            url: request.url!, statusCode: 200, httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Self.responseBody)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}

    private static func readStream(_ stream: InputStream?) -> Data? {
        guard let stream else { return nil }
        stream.open()
        defer { stream.close() }
        var data = Data()
        var buffer = [UInt8](repeating: 0, count: 1_024)
        while stream.hasBytesAvailable {
            let count = stream.read(&buffer, maxLength: buffer.count)
            guard count > 0 else { break }
            data.append(buffer, count: count)
        }
        return data
    }
}

final class PauseStateTests: XCTestCase {
    private var session: URLSession!
    private var client: CompanionClient!

    override func setUp() {
        super.setUp()
        PauseRequestStub.responseBody = Data()
        PauseRequestStub.capturedRequest = nil
        PauseRequestStub.capturedBody = nil
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [PauseRequestStub.self]
        session = URLSession(configuration: configuration)
        client = CompanionClient(
            connection: Connection(name: "Mac", host: "127.0.0.1", port: 8810),
            token: "paired-token",
            session: session
        )
    }

    override func tearDown() {
        session.invalidateAndCancel()
        session = nil
        client = nil
        super.tearDown()
    }

    private func sentBody() throws -> [String: Any] {
        let data = try XCTUnwrap(PauseRequestStub.capturedBody)
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    func testReadsWhoIsPaused() async throws {
        PauseRequestStub.responseBody = Data(#"{"bots":["b1"],"departments":["Sales"],"heldBots":["b1","b2"]}"#.utf8)

        let state = try await client.pauseState()

        XCTAssertEqual(PauseRequestStub.capturedRequest?.url?.path, "/api/paused")
        XCTAssertEqual(PauseRequestStub.capturedRequest?.httpMethod, "GET")
        XCTAssertTrue(state.pausedHere("b1"))
        XCTAssertFalse(state.pausedHere("b2"))
        XCTAssertTrue(state.held("b2"))
        XCTAssertFalse(state.everyBotPaused)
    }

    func testPausesOneBot() async throws {
        PauseRequestStub.responseBody = Data(#"{"bots":["b1"],"departments":[],"heldBots":["b1"],"stopped":1}"#.utf8)

        let state = try await client.setPaused(id: "b1", paused: true)

        XCTAssertEqual(PauseRequestStub.capturedRequest?.httpMethod, "POST")
        let body = try sentBody()
        XCTAssertEqual(body["kind"] as? String, "bot")
        XCTAssertEqual(body["id"] as? String, "b1")
        XCTAssertEqual(body["paused"] as? Bool, true)
        XCTAssertTrue(state.pausedHere("b1"))
    }

    func testResumesEveryBot() async throws {
        PauseRequestStub.responseBody = Data(#"{"bots":[],"departments":[],"heldBots":[],"stopped":0}"#.utf8)

        let state = try await client.setPaused(id: nil, paused: false)

        let body = try sentBody()
        XCTAssertEqual(body["kind"] as? String, "all")
        XCTAssertNil(body["id"])
        XCTAssertEqual(body["paused"] as? Bool, false)
        XCTAssertFalse(state.everyBotPaused)
    }

    func testDeletesThreadsAndReadsWhatWasKept() async throws {
        PauseRequestStub.responseBody = Data(#"{"deleted":["t1","t2"],"refused":[{"threadId":"t3","reason":"busy"}]}"#.utf8)

        let answer = try await client.deleteTasks(botId: "b1", threadIds: ["t1", "t2", "t3"])

        XCTAssertEqual(PauseRequestStub.capturedRequest?.httpMethod, "POST")
        XCTAssertEqual(PauseRequestStub.capturedRequest?.url?.path, "/api/bots/b1/tasks/delete")
        XCTAssertEqual(try sentBody()["threadIds"] as? [String], ["t1", "t2", "t3"])
        XCTAssertEqual(answer.deleted, ["t1", "t2"])
        XCTAssertEqual(answer.refused.map(\.reason), ["busy"])
        XCTAssertNil(answer.bot)
    }
}
