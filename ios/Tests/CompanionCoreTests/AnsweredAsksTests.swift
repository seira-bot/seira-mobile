import Foundation
import XCTest
@testable import CompanionCore

/// Shapes follow the server's answered asks contract; they are written by hand, not captured.
private final class NoRouteStub: URLProtocol {
    static var body = Data()
    static var requestedPath: String?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.requestedPath = request.url?.path
        let response = HTTPURLResponse(
            url: request.url!,
            statusCode: 404,
            httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Self.body)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

final class AnsweredAsksTests: XCTestCase {
    private func fixture(_ name: String) throws -> Data {
        let url = try XCTUnwrap(Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures")
            ?? Bundle.module.url(forResource: name, withExtension: "json"))
        return try Data(contentsOf: url)
    }

    private func items(_ name: String) throws -> [AnsweredAsk] {
        try JSONDecoder().decode(AnsweredAsksResponse.self, from: fixture(name)).items
    }

    func testReadsAnswersInTheServersOrder() throws {
        let items = try items("needs-you-answered")

        XCTAssertEqual(items.map(\.id), ["m_3", "m_2", "m_1"])
        XCTAssertEqual(items[0].tool, "Bash")
        XCTAssertEqual(items[0].answer, "deny")
        XCTAssertNil(items[0].answeredBy?.name)
        XCTAssertEqual(items[1].text, "CSV")
        XCTAssertEqual(items[1].answeredBy?.name, "Atlas")
        XCTAssertNil(items[2].tool)
    }

    func testReadsAnEmptyList() throws {
        XCTAssertEqual(try items("needs-you-answered-empty"), [])
    }

    func testAComputerWithoutTheRouteKeepsItsStatus() async throws {
        NoRouteStub.body = try fixture("needs-you-answered-no-route")
        NoRouteStub.requestedPath = nil
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [NoRouteStub.self]
        let session = URLSession(configuration: configuration)
        defer { session.invalidateAndCancel() }
        let client = CompanionClient(
            connection: Connection(name: "Test", host: "127.0.0.1", port: 8810),
            token: "paired-token",
            session: session
        )

        do {
            _ = try await client.answeredAsks()
            XCTFail("A 404 must not read as a list")
        } catch APIError.status(let code, _) {
            XCTAssertEqual(code, 404)
        }
        XCTAssertEqual(NoRouteStub.requestedPath, "/api/needs-you/answered")
    }
}
