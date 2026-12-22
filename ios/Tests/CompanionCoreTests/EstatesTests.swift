import Foundation
import XCTest
@testable import CompanionCore

private final class EstatesStub: URLProtocol {
    static var status = 200
    static var responseBody = Data()

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let response = HTTPURLResponse(
            url: request.url!, statusCode: Self.status, httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Self.responseBody)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

final class EstatesTests: XCTestCase {
    private var session: URLSession!
    private var client: CompanionClient!

    override func setUp() {
        super.setUp()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [EstatesStub.self]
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

    private func answer(_ status: Int, _ body: String) {
        EstatesStub.status = status
        EstatesStub.responseBody = Data(body.utf8)
    }

    private let twoApps = #"""
    {"apps":[
     {"id":"page-1","source":"page","title":"Menu","url":"https://abc.example/","access":"link","canDelete":true},
     {"id":"inc-1","source":"included","title":"Shop","url":"","status":"not_live","canDelete":false}
    ],"included":{"used":1,"max":3}}
    """#

    private func app(_ fields: String) throws -> PublishedApp {
        try JSONDecoder().decode(PublishedApp.self, from: Data(#"{"id":"a",\#(fields)}"#.utf8))
    }

    private func bot(tasks: String = "[]") throws -> Bot {
        try JSONDecoder().decode(Bot.self, from: Data("""
        {"id":"b1","threadId":"t1","name":"Mira","title":"","description":"","notifications":true,"color":"green",
         "unread":false,"pinned":false,"createdAt":1,"modelSelection":{"instanceId":"codex","model":"m"},"tasks":\(tasks)}
        """.utf8))
    }

    private func room(threadId: String) throws -> Room {
        try JSONDecoder().decode(Room.self, from: Data("""
        {"id":"r1","threadId":"\(threadId)","name":"Ops","memberIds":["b1"],"defaultResponder":{"kind":"auto"},
         "bulletin":"","unread":false,"createdAt":1}
        """.utf8))
    }

    // MARK: - The list

    func testTheListKeepsTheOrderOfTheComputer() async throws {
        var estates = EstatesState()
        XCTAssertTrue(estates.isLoading)

        answer(200, twoApps)
        estates.take(try await client.publishedApps())

        XCTAssertEqual(estates.list?.apps.map(\.id), ["page-1", "inc-1"])
        XCTAssertEqual(estates.list?.included?.used, 1)
        XCTAssertFalse(estates.failed)
        XCTAssertFalse(estates.isLoading)
    }

    func testAnEmptyListIsAnAnswerAndNotAFailure() async throws {
        var estates = EstatesState()
        answer(200, #"{"apps":[]}"#)
        estates.take(try await client.publishedApps())
        XCTAssertEqual(estates.list?.apps, [])
        XCTAssertFalse(estates.failed)
    }

    func testAComputerWithoutTheRouteShowsThePageLineUntilARetry() async throws {
        var estates = EstatesState()
        answer(404, #"{"error":"no route: GET /api/published-apps"}"#)
        estates.take(try? await client.publishedApps())
        XCTAssertNil(estates.list)
        XCTAssertTrue(estates.failed)
        XCTAssertFalse(estates.isLoading)

        estates.startLoading()
        XCTAssertTrue(estates.isLoading)
    }

    func testAFailedReadKeepsTheLastList() async throws {
        var estates = EstatesState()
        answer(200, twoApps)
        estates.take(try await client.publishedApps())
        answer(500, "{}")
        estates.take(try? await client.publishedApps())
        XCTAssertEqual(estates.list?.apps.count, 2)
        XCTAssertFalse(estates.failed)
    }

    // MARK: - Delete

    func testARefusedDeleteKeepsTheAppAndItsReason() async throws {
        var estates = EstatesState()
        answer(200, twoApps)
        estates.take(try await client.publishedApps())

        answer(403, #"{"error":"This app isn't yours to delete.","code":"forbidden"}"#)
        estates.take(try await client.deletePublishedApp(id: "page-1"), for: "page-1")
        XCTAssertEqual(estates.list?.apps.map(\.id), ["page-1", "inc-1"])
        XCTAssertEqual(estates.refusals, ["page-1": "forbidden"])

        answer(502, #"{"error":"Something new.","code":"new_reason"}"#)
        estates.take(try await client.deletePublishedApp(id: "page-1"), for: "page-1")
        XCTAssertEqual(estates.refusals, ["page-1": "failed"])

        estates.clearRefusal(of: "page-1")
        XCTAssertTrue(estates.refusals.isEmpty)
    }

    func testADeletedAppLeavesTheList() async throws {
        var estates = EstatesState()
        answer(200, twoApps)
        estates.take(try await client.publishedApps())
        estates.take(.refused(reason: "failed", manageUrl: nil), for: "page-1")

        answer(200, #"{"ok":true}"#)
        estates.take(try await client.deletePublishedApp(id: "page-1"), for: "page-1")
        XCTAssertEqual(estates.list?.apps.map(\.id), ["inc-1"])
        XCTAssertTrue(estates.refusals.isEmpty)
    }

    // MARK: - Where an app opens

    func testOnlyAPlainHttpsAddressOfAnOnlineAppOpens() throws {
        XCTAssertEqual(
            EstatesRules.openURL(try app(#""url":"https://abc.example/""#)), URL(string: "https://abc.example/")
        )
        for url in ["", "http://abc.example/", "javascript:alert(1)", "https://user:pw@abc.example/", "https://"] {
            XCTAssertNil(EstatesRules.openURL(try app(#""url":"\#(url)""#)), url)
            XCTAssertNil(EstatesRules.manageURL(try app(#""manageUrl":"\#(url)""#)), url)
        }
        XCTAssertNil(EstatesRules.openURL(try app(#""url":"https://abc.example/","status":"taken_down""#)))
        XCTAssertNil(EstatesRules.manageURL(try app(#""url":"https://abc.example/""#)))
        XCTAssertNotNil(EstatesRules.manageURL(try app(#""manageUrl":"https://app.netlify.com/projects/x""#)))
    }

    func testAskingOpensTheConversationOfTheApp() throws {
        let owner = #""bot":{"id":"b1","name":"Mira"}"#
        var state = CompanionState()
        XCTAssertNil(EstatesRules.chat(for: try app(owner), in: state), "the bot is gone")

        state.bots = [try bot(tasks: #"[{"threadId":"t2","title":"Site","createdAt":1}]"#)]
        state.rooms = [try room(threadId: "rt")]
        XCTAssertEqual(EstatesRules.chat(for: try app(owner), in: state)?.threadId, "t1")
        XCTAssertEqual(EstatesRules.chat(for: try app(owner + #","threadId":"t2""#), in: state)?.threadId, "t2")
        XCTAssertEqual(EstatesRules.chat(for: try app(owner + #","threadId":"rt""#), in: state)?.threadId, "rt")
        XCTAssertEqual(EstatesRules.chat(for: try app(owner + #","threadId":"gone""#), in: state)?.threadId, "t1")
    }
}
