import XCTest
@testable import CompanionCore

private final class PeopleStub: URLProtocol {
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

final class PeopleSummaryTests: XCTestCase {
    private var client: CompanionClient!
    private let ada = #"{"entry":"ada@example.com","role":"admin","lastSeenAt":5,"devices":1}"#
    private let one = PeopleSummary(
        state: .listed, people: [PersonEntry(entry: "ada@example.com", role: .admin, lastSeenAt: 5, devices: 1)],
        places: nil
    )

    override func setUp() {
        PeopleStub.answer = (404, "{}")
        PeopleStub.requests = []
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [PeopleStub.self]
        client = CompanionClient(
            connection: Connection(name: "test", host: "computer.example", port: 8788),
            token: "device-token",
            session: URLSession(configuration: configuration)
        )
    }

    private func people(_ body: String) throws -> PeopleSummary? {
        PeopleSummary(try JSONDecoder().decode([String: JSONValue].self, from: Data(body.utf8)))
    }

    private func listed(_ entries: String, rest: String = "") throws -> PeopleSummary? {
        try people(#"{"state":"listed","people":[\#(entries)]\#(rest)}"#)
    }

    func testAFullAnswerKeepsTheOrderOfTheComputer() throws {
        let expected = PeopleSummary(
            state: .listed,
            people: [
                PersonEntry(entry: "ada@example.com", role: .admin, lastSeenAt: 1_798_264_800_000, devices: 2),
                PersonEntry(entry: "@example.org", role: .member, lastSeenAt: nil, devices: 0),
                PersonEntry(entry: "bo@example.com", role: .member, lastSeenAt: nil, devices: 0),
                PersonEntry(
                    entry: "cy@example.org", role: .member, lastSeenAt: 1_798_250_400_000, devices: 1,
                    via: "@example.org"
                ),
            ],
            places: PeoplePlaces(used: 3, limit: 5)
        )
        let url = try XCTUnwrap(Bundle.module.url(forResource: "people", withExtension: "json", subdirectory: "Fixtures"))
        let answer = try people(String(contentsOf: url, encoding: .utf8))
        XCTAssertEqual(answer, expected)
        XCTAssertEqual(answer?.people.map(\.domain), [nil, "example.org", nil, nil])
    }

    func testEveryStateIsReadAndAnotherIsNoAnswer() throws {
        let states: [(String, PeopleState, Bool)] = [
            ("listed", .listed, false), ("managedElsewhere", .managedElsewhere, false), ("notShared", .notShared, true),
            ("myCloud", .myCloud, true), ("teamCloud", .teamCloud, false),
        ]
        for (sent, state, isForOnePerson) in states {
            let answer = try people(#"{"state":"\#(sent)","people":[]}"#)
            XCTAssertEqual(answer, PeopleSummary(state: state, people: [], places: nil), sent)
            XCTAssertEqual(state.isForOnePerson, isForOnePerson, sent)
        }
        for state in [#""later""#, #""Listed""#, "null", "7", "{}"] {
            XCTAssertNil(try people(#"{"state":\#(state),"people":[\#(ada)]}"#), state)
        }
        XCTAssertNil(try people(#"{"people":[\#(ada)]}"#))
    }

    func testFieldsThatThisAppDoesNotKnowAreIgnored() throws {
        let entry = #"{"entry":"ada@example.com","role":"admin","lastSeenAt":5,"devices":1,"sessionId":"s-secret","costUsd":7}"#
        let answer = try listed(entry, rest: #","places":{"used":1,"limit":2,"key":"s-secret"},"later":7"#)
        XCTAssertEqual(answer, PeopleSummary(state: .listed, people: one.people, places: PeoplePlaces(used: 1, limit: 2)))
        XCTAssertFalse(String(describing: answer).contains("s-secret"))
    }

    func testAValueThatThisAppCannotReadIsNoClaim() throws {
        let unread = PeopleSummary(
            state: .listed, people: [PersonEntry(entry: "ada@example.com", role: nil, lastSeenAt: nil, devices: nil)],
            places: nil
        )
        for value in ["null", #""5""#, "{}", "-1", "1e300", "true"] {
            let entry = #"{"entry":"ada@example.com","role":\#(value),"lastSeenAt":\#(value),"devices":\#(value)}"#
            XCTAssertEqual(try listed(entry), unread, value)
        }
        XCTAssertEqual(try listed(#"{"entry":"ada@example.com","role":"owner","devices":1.5}"#), unread)
    }

    func testOnlyNullIsNoLimit() throws {
        let unlimited = try listed(ada, rest: #","places":{"used":1,"limit":null}"#)
        XCTAssertEqual(unlimited?.places, PeoplePlaces(used: 1, limit: nil))
        let none = try listed(ada, rest: #","places":{"used":0,"limit":0}"#)
        XCTAssertEqual(none?.places, PeoplePlaces(used: 0, limit: 0))
        let unread = [
            "null", "[]", "{}", #"{"used":1}"#, #"{"limit":5}"#, #"{"used":null,"limit":5}"#,
            #"{"used":1,"limit":"5"}"#, #"{"used":1,"limit":-1}"#, #"{"used":1.5,"limit":5}"#,
        ]
        for places in unread {
            XCTAssertEqual(try listed(ada, rest: #","places":\#(places)"#), one, places)
        }
    }

    func testAnEntryWithoutAnAddressIsLeftOutAndIsNoEmptyList() throws {
        for entry in ["null", "7", #""""#, #"" ""#, "{}"] {
            let unread = #"{"entry":\#(entry),"role":"admin"},4"#
            XCTAssertEqual(try listed("\(unread),\(ada)"), one, entry)
            XCTAssertNil(try listed(unread), entry)
        }
        for sent in ["null", "{}", #""all""#] {
            XCTAssertNil(try people(#"{"state":"listed","people":\#(sent)}"#), sent)
        }
        XCTAssertNil(try people(#"{"state":"listed"}"#))
    }

    func testReadsTheComputersAnswer() async throws {
        PeopleStub.answer = (200, #"{"state":"listed","people":[\#(ada)]}"#)
        let answer = try await client.peopleSummary()
        XCTAssertEqual(answer, one)
        let request = try XCTUnwrap(PeopleStub.requests.first)
        XCTAssertEqual(request.url?.path, "/api/people/summary")
        XCTAssertNil(request.url?.query)
        XCTAssertEqual(request.httpMethod, "GET")
    }

    func testTellsAnOlderComputerFromAFailure() async throws {
        PeopleStub.answer = (404, "{}")
        let older = try await client.peopleSummary()
        XCTAssertNil(older)
        for status in [401, 403, 500] {
            PeopleStub.answer = (status, #"{"error":"no"}"#)
            do {
                _ = try await client.peopleSummary()
                XCTFail("\(status) is not an older computer")
            } catch {}
        }
    }
}
