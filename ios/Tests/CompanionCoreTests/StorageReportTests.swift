import XCTest
@testable import CompanionCore

private final class StorageStub: URLProtocol {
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

final class StorageReportTests: XCTestCase {
    private var client: CompanionClient!

    override func setUp() {
        StorageStub.answer = (404, "{}")
        StorageStub.requests = []
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [StorageStub.self]
        client = CompanionClient(
            connection: Connection(name: "test", host: "computer.example", port: 8788),
            token: "device-token",
            session: URLSession(configuration: configuration)
        )
    }

    private func report(_ body: String) throws -> StorageReport? {
        StorageReport(try JSONDecoder().decode([String: JSONValue].self, from: Data(body.utf8)))
    }

    private func size(_ bytes: Int, _ locale: String = "en_US") -> String {
        StorageReport.size(bytes, locale: Locale(identifier: locale))
    }

    func testAFullAnswerKeepsTheOrderOfTheComputer() throws {
        let url = try XCTUnwrap(
            Bundle.module.url(forResource: "storage", withExtension: "json", subdirectory: "Fixtures")
        )
        let expected = StorageReport(
            bots: [
                BotSpace(name: "Builder", bytes: 3_327_341_363), BotSpace(name: "Seira", bytes: 1_069_056),
                BotSpace(name: "Scout", bytes: 0),
            ],
            updates: 241_172_480,
            temporary: 0
        )
        XCTAssertEqual(try report(String(contentsOf: url, encoding: .utf8)), expected)
    }

    func testAComputerWithNoBotsStillHasTheOtherSizes() throws {
        XCTAssertEqual(
            try report(#"{"bots":[],"updaterBytes":0,"tmpBytes":5}"#),
            StorageReport(bots: [], updates: 0, temporary: 5)
        )
    }

    func testAnUnknownShapeHidesOnlyItsOwnRow() throws {
        let bob = StorageReport(bots: [BotSpace(name: "Bob", bytes: 7)], updates: nil, temporary: 9)
        for shape in ["null", "true", #""7""#, "[7]", "{}", "-1", "1.5", "1e300"] {
            let bots = #"[{"name":"Ada","totalBytes":\#(shape)},{"name":"Bob","totalBytes":7}]"#
            XCTAssertEqual(try report(#"{"bots":\#(bots),"updaterBytes":\#(shape),"tmpBytes":9}"#), bob, shape)
        }
        let noBots = StorageReport(bots: [], updates: nil, temporary: 9)
        for name in ["null", "7", #""""#, #"" ""#, "{}"] {
            let body = #"{"bots":[{"name":\#(name),"totalBytes":7},4],"tmpBytes":9}"#
            XCTAssertEqual(try report(body), noBots, name)
        }
    }

    func testAnAnswerWithNothingToShowIsNoReport() throws {
        let bodies = [
            "{}", #"{"bots":[]}"#, #"{"bots":{},"tmpBytes":9}"#, #"{"bots":null,"tmpBytes":9}"#, #"{"bots":["x"]}"#,
        ]
        for body in bodies {
            XCTAssertNil(try report(body), body)
        }
    }

    func testTheSizeHasTheTextOfTheDesktop() {
        let sizes = [
            (0, "0 B"), (1, "1 B"), (1023, "1,023 B"), (1024, "1 KB"), (1536, "1.5 KB"), (10_188, "9.9 KB"),
            (10_240, "10 KB"), (10_752, "11 KB"), (1_069_056, "1 MB"), (241_172_480, "230 MB"),
            (3_327_341_363, "3.1 GB"), (1_099_511_627_776, "1 TB"), (1_125_899_906_842_624, "1,024 TB"),
        ]
        for (bytes, text) in sizes {
            XCTAssertEqual(size(bytes), text)
        }
        XCTAssertEqual(size(1536, "de_DE"), "1,5 KB")
    }

    func testReadsTheComputersAnswer() async throws {
        StorageStub.answer = (200, #"{"bots":[],"updaterBytes":1,"tmpBytes":2}"#)
        let answer = try await client.storageReport()
        XCTAssertEqual(answer, StorageReport(bots: [], updates: 1, temporary: 2))
        let request = try XCTUnwrap(StorageStub.requests.first)
        XCTAssertEqual(request.url?.path, "/api/storage")
        XCTAssertEqual(request.httpMethod, "GET")
        XCTAssertEqual(request.timeoutInterval, 35)
    }

    func testTellsAnOlderComputerFromAFailure() async throws {
        for status in [403, 404] {
            StorageStub.answer = (status, "{}")
            let answer = try await client.storageReport()
            XCTAssertNil(answer, "\(status)")
        }
        StorageStub.answer = (504, #"{"error":"Seira did not respond"}"#)
        do {
            _ = try await client.storageReport()
            XCTFail("a failed read is not an older computer")
        } catch {}
    }
}
