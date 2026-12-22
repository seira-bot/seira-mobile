import XCTest
@testable import CompanionCore

private final class BurstStub: URLProtocol {
    static var requests: [URLRequest] = []
    static var bodies: [Data] = []
    static var statusCode = 200
    static var responseBody = Data("{}".utf8)

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.requests.append(request)
        Self.bodies.append(Self.readBody(from: request))
        let response = HTTPURLResponse(
            url: request.url!,
            statusCode: Self.statusCode,
            httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Self.responseBody)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}

    private static func readBody(from request: URLRequest) -> Data {
        if let body = request.httpBody { return body }
        guard let stream = request.httpBodyStream else { return Data() }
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

final class BurstClientTests: XCTestCase {
    private var session: URLSession!
    private var client: CompanionClient!

    override func setUp() {
        super.setUp()
        BurstStub.requests = []
        BurstStub.bodies = []
        reply("{}")
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [BurstStub.self]
        session = URLSession(configuration: configuration)
        client = CompanionClient(
            connection: Connection(name: "Test", host: "127.0.0.1", port: 8810),
            token: "device-token",
            session: session
        )
    }

    override func tearDown() {
        session?.invalidateAndCancel()
        session = nil
        client = nil
        super.tearDown()
    }

    private func reply(_ body: String, _ status: Int = 200) {
        BurstStub.statusCode = status
        BurstStub.responseBody = Data(body.utf8)
    }

    private var sent: [String] {
        BurstStub.requests.map { "\($0.httpMethod ?? "") \($0.url?.path ?? "")" }
    }

    private func failure(_ call: () async throws -> Void) async -> APIError? {
        do {
            try await call()
            return nil
        } catch {
            return error as? APIError
        }
    }

    func testReadsTheTaskList() async throws {
        reply(#"""
        {"burstId":"bu-1","phase":"running","instructions":"Be brief","items":["a","b"],
         "children":[{"seq":1,"title":"a","status":"running","threadId":"t-1"}]}
        """#)
        let view = try await client.burst("bu-1")
        XCTAssertEqual(sent, ["GET /api/bursts/bu-1"])
        XCTAssertEqual(view.children.map(\.threadId), ["t-1"])
    }

    func testRunCancelAndRetryPostWithoutAPlan() async throws {
        for action in [BurstAction.run, .cancel, .retry] {
            try await client.burstAction("bu-1", action: action)
        }
        XCTAssertEqual(sent, [
            "POST /api/bursts/bu-1/run", "POST /api/bursts/bu-1/cancel", "POST /api/bursts/bu-1/retry",
        ])
        XCTAssertEqual(BurstStub.bodies, [Data(), Data(), Data()])
        for request in BurstStub.requests {
            XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer device-token")
        }
    }

    func testEditPostsTheInstructionsAndTheItems() async throws {
        let plan = BurstEdit(instructions: "Be brief", items: ["one", "two"])
        try await client.burstAction("bu-1", action: .edit(plan))
        XCTAssertEqual(sent, ["POST /api/bursts/bu-1/edit"])
        let data = try XCTUnwrap(BurstStub.bodies.first)
        let body = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        XCTAssertEqual(Set(body.keys), ["instructions", "items"])
        XCTAssertEqual(body["instructions"] as? String, "Be brief")
        XCTAssertEqual(body["items"] as? [String], ["one", "two"])
    }

    func testAnUnsafeBurstIdNeverReachesThePath() async {
        for id in ["", "../x", "a/b", "a b", "a?b", "a%2Fb"] {
            let read = await failure { _ = try await self.client.burst(id) }
            let press = await failure { try await self.client.burstAction(id, action: .run) }
            for error in [read, press] {
                guard case .badURL? = error else { return XCTFail("\(id) gave \(String(describing: error))") }
            }
        }
        XCTAssertTrue(BurstStub.requests.isEmpty)
    }

    func testAFailureCarriesOnlyTheComputersWords() async {
        reply(#"{"error":"Already running"}"#, 409)
        let refused = await failure { try await self.client.burstAction("bu-1", action: .run) }
        XCTAssertEqual(refused.map { BurstOutcome(error: $0) }, .failed("Already running"))
        XCTAssertEqual(BurstOutcome(error: APIError.transport("The request timed out.")), .failed(nil))
    }

    func testOnlyAComputerWithoutTheRouteLacksIt() async {
        let answers: [(String, Int, Bool)] = [
            (#"{"error":"no route: GET /api/bursts/bu-1"}"#, 404, true),
            (#"{"error":"forbidden: this session lacks the admin scope"}"#, 403, true),
            (#"{"error":"That burst is gone."}"#, 404, false),
            (#"{"error":"Only the owner can answer this."}"#, 403, false),
            (#"{"error":"no route"}"#, 500, false),
            ("", 404, false),
        ]
        for (body, status, lacks) in answers {
            reply(body, status)
            let error = await failure { _ = try await self.client.burst("bu-1") }
            XCTAssertEqual(error?.lacksBurstRoute, lacks, "\(status) \(body)")
        }
    }
}
