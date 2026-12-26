import XCTest
@testable import CompanionCore

private final class TrashStub: URLProtocol {
    static var answer: (status: Int, body: String) = (404, "{}")
    static var requests: [URLRequest] = []

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.requests.append(request)
        let response = HTTPURLResponse(
            url: request.url!, statusCode: Self.answer.status, httpVersion: nil,
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(Self.answer.body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

final class TrashListTests: XCTestCase {
    private var client: CompanionClient!

    private let ofBot = TrashedThread(
        isGroup: false, ownerId: "12c49abf-db4f-4010-9365-801a1c40f84b", ownerName: "Scout",
        threadId: "23fc248b-76b9-4973-9b84-52cd65d2d199", title: "Trip to Bandung", purgeAt: 1_800_885_310_150
    )
    private let ofGroup = TrashedThread(
        isGroup: true, ownerId: "aa577351-6200-4cf7-9813-2425402961ea", ownerName: "Launch",
        threadId: "8b8cc94a-c6da-4c73-a1bf-6e77298b42f4", title: "Launch plan", purgeAt: 1_800_885_310_123
    )

    override func setUp() {
        TrashStub.answer = (404, "{}")
        TrashStub.requests = []
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [TrashStub.self]
        client = CompanionClient(
            connection: Connection(name: "test", host: "computer.example", port: 8788),
            token: "device-token",
            session: URLSession(configuration: configuration)
        )
    }

    private func fixture(_ name: String) throws -> Data {
        try Data(contentsOf: XCTUnwrap(
            Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures")
        ))
    }

    private func trash(_ data: Data) throws -> [TrashedThread]? {
        TrashedThread.list(try JSONDecoder().decode([String: JSONValue].self, from: data))
    }

    private func trash(_ body: String) throws -> [TrashedThread]? { try trash(Data(body.utf8)) }

    private func row(
        kind: String = #""bot""#, owner: String = #""b1""#, name: String = #""Ada""#, thread: String = #""t1""#,
        title: String = #""Trip""#, purgeAt: String = "9"
    ) -> String {
        #"{"kind":\#(kind),"ownerId":\#(owner),"ownerName":\#(name),"#
            + #""task":{"threadId":\#(thread),"title":\#(title)},"purgeAt":\#(purgeAt)}"#
    }

    func testAFullAnswerKeepsTheOrderOfTheComputer() throws {
        XCTAssertEqual(try trash(fixture("trash")), [ofBot, ofGroup])
    }

    func testAnEmptyTrashIsNotAnUnknownAnswer() throws {
        XCTAssertEqual(try trash(#"{"threads":[]}"#), [])
        for body in ["{}", #"{"threads":null}"#, #"{"threads":{}}"#, #"{"threads":[4,{}]}"#] {
            XCTAssertNil(try trash(body), body)
        }
    }

    func testAConversationWithoutATitleHasNone() throws {
        for title in ["null", #""""#, #""  ""#, "7"] {
            let threads = try XCTUnwrap(trash(#"{"threads":[\#(row(title: title))]}"#), title)
            XCTAssertEqual(threads.count, 1, title)
            XCTAssertNil(threads.first?.title, title)
        }
    }

    func testAnUnreadableConversationIsLeftOut() throws {
        let unreadable = [
            row(kind: #""cloud""#), row(kind: "null"), row(owner: #""../b1""#), row(owner: #""""#), row(name: "null"),
            row(thread: #""t/1""#), row(thread: "null"), row(purgeAt: #""9""#), row(purgeAt: "null"), "[]",
        ]
        let good = row(thread: #""t2""#)
        for bad in unreadable {
            XCTAssertEqual(try trash(#"{"threads":[\#(bad),\#(good)]}"#)?.map(\.threadId), ["t2"], bad)
        }
    }

    func testTheDaysLeftAreRoundedUpAndNeverLessThanOne() {
        let day = 86_400.0
        var thread = ofBot
        thread.purgeAt = 30 * day * 1_000
        let days: [(Double, Int)] = [
            (0, 30), (1, 30), (day - 1, 30), (day, 29), (29 * day + 1, 1), (30 * day, 1), (40 * day, 1),
        ]
        for (now, left) in days {
            XCTAssertEqual(thread.daysLeft(now: Date(timeIntervalSince1970: now)), left, "\(now)")
        }
    }

    func testTellsAnOlderComputerFromAFailure() async throws {
        TrashStub.answer = (200, #"{"threads":[]}"#)
        let empty = try await client.trash()
        XCTAssertEqual(empty, [])
        let request = try XCTUnwrap(TrashStub.requests.first)
        XCTAssertEqual(request.httpMethod, "GET")
        XCTAssertEqual(request.url?.path, "/api/trash")
        for status in [403, 404] {
            TrashStub.answer = (status, "{}")
            let answer = try await client.trash()
            XCTAssertNil(answer, "\(status)")
        }
        TrashStub.answer = (502, #"{"error":"Seira did not respond"}"#)
        do {
            _ = try await client.trash()
            XCTFail("a failed read is not an older computer")
        } catch {}
    }

    func testARestoreGoesToItsOwnBotOrGroup() async throws {
        let fleet = try JSONDecoder().decode(Fleet.self, from: fixture("bots-full"))
        let bot = try XCTUnwrap(fleet.bots.first)
        TrashStub.answer = (200, #"{"bot":\#(String(decoding: try JSONEncoder().encode(bot), as: UTF8.self))}"#)
        guard case let .bot(restored) = try await client.restore(ofBot) else { return XCTFail("not a bot") }
        XCTAssertEqual(restored.id, bot.id)
        XCTAssertEqual(TrashStub.requests.last?.httpMethod, "POST")
        XCTAssertEqual(
            TrashStub.requests.last?.url?.path, "/api/bots/\(ofBot.ownerId)/tasks/\(ofBot.threadId)/restore"
        )

        TrashStub.answer = (200, #"{"group":{"id":"g1","threadId":"t1","name":"Launch","memberIds":[],"#
            + #""defaultResponder":{"kind":"mentions"},"bulletin":"","unread":false,"createdAt":1}}"#)
        guard case let .room(room) = try await client.restore(ofGroup) else { return XCTFail("not a group") }
        XCTAssertEqual(room.id, "g1")
        XCTAssertEqual(
            TrashStub.requests.last?.url?.path, "/api/groups/\(ofGroup.ownerId)/tasks/\(ofGroup.threadId)/restore"
        )
    }
}
