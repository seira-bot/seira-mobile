import XCTest
@testable import CompanionCore

private final class PairedPhonesStub: URLProtocol {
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

final class PairedPhonesTests: XCTestCase {
    private var client: CompanionClient!
    private let one = PairedPhones(phones: [PairedPhone(name: "A", lastSeenAt: 5, isThisPhone: true)], ways: nil)

    override func setUp() {
        PairedPhonesStub.answer = (404, "{}")
        PairedPhonesStub.requests = []
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [PairedPhonesStub.self]
        client = CompanionClient(
            connection: Connection(name: "test", host: "computer.example", port: 8788),
            token: "device-token",
            session: URLSession(configuration: configuration)
        )
    }

    private func phones(_ body: String) throws -> PairedPhones? {
        PairedPhones(try JSONDecoder().decode([String: JSONValue].self, from: Data(body.utf8)))
    }

    private func captured(_ name: String) throws -> PairedPhones? {
        let url = try XCTUnwrap(Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures"))
        return try phones(String(contentsOf: url, encoding: .utf8))
    }

    func testThisPhoneComesFirstAndTheWaysInAreRead() throws {
        let expected = PairedPhones(
            phones: [
                PairedPhone(name: "iPhone 17", lastSeenAt: 1_798_250_400_000, isThisPhone: true),
                PairedPhone(name: "Pixel 10", lastSeenAt: 1_798_264_800_000, isThisPhone: false),
            ],
            ways: PhoneWaysIn(sameWifi: true, anywhere: false)
        )
        XCTAssertEqual(try captured("paired-phones"), expected)
    }

    func testAServerSendsNoWaysIn() throws {
        let phone = PairedPhone(name: "Pixel 10", lastSeenAt: 1_798_264_800_000, isThisPhone: true)
        XCTAssertEqual(try captured("paired-phones-self"), PairedPhones(phones: [phone], ways: nil))
    }

    func testTheOtherPhonesAreInTheOrderThatTheyWereSeen() throws {
        let body = #"""
        {"devices":[{"name":"old","lastSeenAt":1},{"name":"never"},{"name":"new","lastSeenAt":3},
        {"name":"also new","lastSeenAt":3},{"name":"me","lastSeenAt":2,"you":true}]}
        """#
        XCTAssertEqual(try phones(body)?.phones.map(\.name), ["me", "new", "also new", "old", "never"])
    }

    func testFieldsThatThisAppDoesNotKnowAreIgnored() throws {
        let body = #"""
        {"devices":[{"id":"d1","name":"A","pairedAt":1,"lastSeenAt":5,"you":true,"address":"192.0.2.7"}],
        "ways":{"wifi":true,"anywhere":true,"cable":true},"later":7}
        """#
        let answer = try phones(body)
        XCTAssertEqual(answer, PairedPhones(phones: one.phones, ways: PhoneWaysIn(sameWifi: true, anywhere: true)))
        XCTAssertFalse(String(describing: answer).contains("192.0.2.7"))
    }

    func testAValueThatThisAppCannotReadIsNoClaim() throws {
        let unread = PairedPhones(
            phones: [PairedPhone(name: "A", lastSeenAt: nil, isThisPhone: false)],
            ways: PhoneWaysIn(sameWifi: nil, anywhere: true)
        )
        for value in ["null", #""5""#, "{}", "0", "-1", "1e300"] {
            let entry = #"{"name":"A","lastSeenAt":\#(value),"you":\#(value)}"#
            let body = #"{"devices":[\#(entry)],"ways":{"wifi":\#(value),"anywhere":true}}"#
            XCTAssertEqual(try phones(body), unread, value)
        }
        for ways in ["null", "[]", "{}", "true", #"{"wifi":"on"}"#] {
            let body = #"{"devices":[{"name":"A","lastSeenAt":5,"you":true}],"ways":\#(ways)}"#
            XCTAssertEqual(try phones(body), one, ways)
        }
    }

    func testAnEntryWithoutANameIsLeftOutAndNoPhoneIsNoAnswer() throws {
        for name in ["null", "7", #""""#, #"" ""#, "{}"] {
            let unread = #"{"name":\#(name),"lastSeenAt":9,"you":false},4"#
            let body = #"{"devices":[\#(unread),{"name":"A","lastSeenAt":5,"you":true}]}"#
            XCTAssertEqual(try phones(body), one, name)
            XCTAssertNil(try phones(#"{"devices":[\#(unread)]}"#), name)
        }
        for body in ["{}", #"{"devices":[]}"#, #"{"devices":{}}"#, #"{"devices":null}"#] {
            XCTAssertNil(try phones(body), body)
        }
    }

    func testReadsTheComputersAnswer() async throws {
        PairedPhonesStub.answer = (200, #"{"devices":[{"name":"A","lastSeenAt":5,"you":true}]}"#)
        let answer = try await client.pairedPhones()
        XCTAssertEqual(answer, one)
        let request = try XCTUnwrap(PairedPhonesStub.requests.first)
        XCTAssertEqual(request.url?.path, "/api/companion/devices")
        XCTAssertNil(request.url?.query)
        XCTAssertEqual(request.httpMethod, "GET")
    }

    func testTellsAnOlderComputerFromAFailure() async throws {
        for status in [403, 404] {
            PairedPhonesStub.answer = (status, #"{"error":"no"}"#)
            let older = try await client.pairedPhones()
            XCTAssertNil(older, "\(status)")
        }
        for status in [401, 500] {
            PairedPhonesStub.answer = (status, #"{"error":"no"}"#)
            do {
                _ = try await client.pairedPhones()
                XCTFail("\(status) is not an older computer")
            } catch {}
        }
    }
}
