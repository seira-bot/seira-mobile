import Foundation
import XCTest
@testable import CompanionCore

private final class OverviewRequestStub: URLProtocol {
    static var responseBody = Data()
    static var statusCode = 200
    static var capturedRequest: URLRequest?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.capturedRequest = request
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
}

final class OverviewClientTests: XCTestCase {
    private var session: URLSession!
    private var client: CompanionClient!

    override func setUp() {
        super.setUp()
        OverviewRequestStub.responseBody = Data()
        OverviewRequestStub.statusCode = 200
        OverviewRequestStub.capturedRequest = nil
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [OverviewRequestStub.self]
        session = URLSession(configuration: configuration)
        client = CompanionClient(
            connection: Connection(name: "Test", host: "127.0.0.1", port: 8810),
            token: "paired-token",
            session: session
        )
    }

    override func tearDown() {
        session?.invalidateAndCancel()
        session = nil
        client = nil
        super.tearDown()
    }

    func testFetchesABotOverview() async throws {
        OverviewRequestStub.responseBody = Data(#"""
        {
          "who": {"name": "Kiwi", "title": "Tracker", "blurb": "Files bugs.", "soulLead": "File bugs."},
          "does": ["Every 5 minutes: Triage Discord."],
          "reaches": ["Picks a computer automatically."],
          "wont": ["Won't run commands without asking you first."],
          "recent": [{"at": 1788603055630, "summary": "soul: 0 → 29 bytes"}]
        }
        """#.utf8)

        let overview = try await client.overview(botId: "bot-1")

        XCTAssertEqual(OverviewRequestStub.capturedRequest?.url?.path, "/api/bots/bot-1/overview")
        XCTAssertEqual(OverviewRequestStub.capturedRequest?.httpMethod, "GET")
        XCTAssertEqual(
            OverviewRequestStub.capturedRequest?.value(forHTTPHeaderField: "Authorization"),
            "Bearer paired-token"
        )
        XCTAssertEqual(overview.who.name, "Kiwi")
    }

    func testReadsSetupStepsAndDropsAMalformedOne() async throws {
        OverviewRequestStub.responseBody = Data(#"""
        {"who":{"name":"Kiwi","title":"Tracker","blurb":"Files bugs.","soulLead":"File bugs."},"does":[],"reaches":[],"wont":[],"recent":[],"setup":[{"id":"identity","label":"Give it a name and a role","done":true,"section":"identity"},{"id":"folder","label":"Choose a working folder","done":false},{"id":"schedule","label":"Add a schedule","done":false,"section":"routines"},{"label":"no id"}]}
        """#.utf8)

        let overview = try await client.overview(botId: "bot-1")

        XCTAssertEqual(overview.setup.map(\.id), ["identity", "folder", "schedule"])
        XCTAssertEqual(overview.setup.map(\.done), [true, false, false])
        XCTAssertEqual(overview.setup.map(\.section), ["identity", nil, "routines"])
    }

    func testFetchesTheSystemPromptPreview() async throws {
        OverviewRequestStub.responseBody = Data(#"""
        {"sections":[{"id":"soul","label":"Standing instructions","text":"File bugs.","bytes":10},{"id":"skills","label":"Skills","text":"None."},{"label":"no id"}],"totalBytes":1234,"approxTokens":309,"note":"Tools are not shown."}
        """#.utf8)

        let preview = try await client.systemPrompt(botId: "bot-1")

        XCTAssertEqual(OverviewRequestStub.capturedRequest?.url?.path, "/api/bots/bot-1/system-prompt")
        XCTAssertEqual(OverviewRequestStub.capturedRequest?.httpMethod, "GET")
        XCTAssertEqual(preview.sections.map(\.id), ["soul", "skills"])
        XCTAssertEqual(preview.sections.map(\.bytes), [10, 0])
        XCTAssertEqual(preview.totalBytes, 1234)
        XCTAssertEqual(preview.approxTokens, 309)
        XCTAssertEqual(preview.note, "Tools are not shown.")
    }

    func testFetchesTheHistoryAndDropsAMalformedRow() async throws {
        OverviewRequestStub.responseBody = Data(#"""
        {"rows":[{"id":"h1","at":1788600000000,"actor":"you","via":"desktop","field":"soul","summary":"soul: 0 → 29 bytes","canRestore":true},{"id":"h2","at":1788600100000,"actor":"Kiwi","via":"tool","field":"title","summary":"title changed"},{"summary":"no id"}],"revision":"rev-7"}
        """#.utf8)

        let history = try await client.history(botId: "bot-1")

        XCTAssertEqual(OverviewRequestStub.capturedRequest?.url?.path, "/api/bots/bot-1/history")
        XCTAssertEqual(OverviewRequestStub.capturedRequest?.url?.query, "limit=100")
        XCTAssertEqual(history.rows.map(\.id), ["h1", "h2"])
        XCTAssertEqual(history.rows.first?.canRestore, true)
        XCTAssertEqual(history.revision, "rev-7")
    }

    func testRejectsAnUnsafeBotID() async {
        do {
            _ = try await client.overview(botId: "bad/slash")
            XCTFail("expected badURL")
        } catch APIError.badURL {
            // Expected: reject before sending a request with an unsafe path.
        } catch {
            XCTFail("unexpected error: \(error)")
        }
        XCTAssertNil(OverviewRequestStub.capturedRequest)
    }
}
