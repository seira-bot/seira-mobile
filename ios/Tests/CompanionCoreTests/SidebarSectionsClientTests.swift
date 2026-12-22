import Foundation
import XCTest
@testable import CompanionCore

private final class SidebarSectionRequestStub: URLProtocol {
    static var capturedRequest: URLRequest?
    static var capturedBody: Data?
    static var statusCode = 200
    static var response = defaultResponse

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.capturedRequest = request
        Self.capturedBody = Self.readBody(from: request)
        let response = HTTPURLResponse(
            url: request.url!, statusCode: Self.statusCode, httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        let body = Data(Self.response.utf8)
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: body)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}

    private static func readBody(from request: URLRequest) -> Data? {
        if let body = request.httpBody { return body }
        guard let stream = request.httpBodyStream else { return nil }
        stream.open()
        defer { stream.close() }
        var data = Data()
        var buffer = [UInt8](repeating: 0, count: 1_024)
        while stream.hasBytesAvailable {
            let count = stream.read(&buffer, maxLength: buffer.count)
            guard count >= 0 else { return nil }
            if count == 0 { break }
            data.append(buffer, count: count)
        }
        return data
    }

    static let defaultResponse = #"""
    {
      "section":"Research",
      "bots":[{
        "id":"b1","threadId":"t1","name":"Scout","title":"Researcher","description":"",
        "notifications":true,"color":"green","unread":false,"section":"Research",
        "modelSelection":{"instanceId":"i1","model":"m1"},"createdAt":1
      }]
    }
    """#
}

final class SidebarSectionsClientTests: XCTestCase {
    private var session: URLSession!
    private var client: CompanionClient!

    override func setUp() {
        super.setUp()
        SidebarSectionRequestStub.capturedRequest = nil
        SidebarSectionRequestStub.capturedBody = nil
        SidebarSectionRequestStub.statusCode = 200
        SidebarSectionRequestStub.response = SidebarSectionRequestStub.defaultResponse
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [SidebarSectionRequestStub.self]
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

    func testAssignSectionUsesTheNarrowAtomicRoute() async throws {
        let assignment = try await client.assignSection(name: "Research", botIds: ["b2", "b1"])
        let bots = assignment.bots

        let request = try XCTUnwrap(SidebarSectionRequestStub.capturedRequest)
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.path, "/api/sidebar-sections")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer paired-token")

        let data = try XCTUnwrap(SidebarSectionRequestStub.capturedBody)
        let body = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        XCTAssertEqual(body["name"] as? String, "Research")
        XCTAssertEqual(body["botIds"] as? [String], ["b2", "b1"], "gesture order reaches the server unchanged")
        XCTAssertEqual(bots.map(\.id), ["b1"])
        XCTAssertEqual(bots.first?.section, "Research")
    }

    func testDeleteSectionSendsTheNameInTheQueryWithoutABody() async throws {
        SidebarSectionRequestStub.response = #"{"sections":["Work"]}"#

        let left = try await client.deleteSection(name: "Re search")

        let request = try XCTUnwrap(SidebarSectionRequestStub.capturedRequest)
        XCTAssertEqual(request.httpMethod, "DELETE")
        XCTAssertEqual(request.url?.path, "/api/sidebar-sections")
        XCTAssertEqual(request.url?.query, "section=Re%20search")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer paired-token")
        XCTAssertEqual(request.value(forHTTPHeaderField: "x-seira-companion"), "1")
        XCTAssertNil(SidebarSectionRequestStub.capturedBody)
        XCTAssertEqual(left, ["Work"])
    }

    func testDeleteSectionEncodesAPlusInTheNameAsPercentTwoB() async throws {
        SidebarSectionRequestStub.response = #"{"sections":["Work"]}"#

        _ = try await client.deleteSection(name: "R+D")

        let request = try XCTUnwrap(SidebarSectionRequestStub.capturedRequest)
        XCTAssertEqual(request.url?.query, "section=R%2BD")
    }

    func testDeleteSectionKeepsAPlusAndASpaceApart() async throws {
        SidebarSectionRequestStub.response = #"{"sections":[]}"#

        _ = try await client.deleteSection(name: "R+D & Ops 100%")

        let request = try XCTUnwrap(SidebarSectionRequestStub.capturedRequest)
        XCTAssertEqual(request.url?.query, "section=R%2BD%20%26%20Ops%20100%25")
    }

    func testDeleteSectionShowsTheComputersRefusal() async throws {
        SidebarSectionRequestStub.statusCode = 409
        SidebarSectionRequestStub.response = #"{"error":"Move the bots out first"}"#

        do {
            _ = try await client.deleteSection(name: "Work")
            XCTFail("a refused delete must throw")
        } catch let error as APIError {
            guard case let .status(code, message) = error else { return XCTFail("unexpected \(error)") }
            XCTAssertEqual(code, 409)
            XCTAssertEqual(message, "Move the bots out first")
        }
    }

    func testRenameSectionSendsPatchWithPairedHeaderAndTrimmedName() async throws {
        SidebarSectionRequestStub.response = #"{"sections":["Work","Growth"]}"#

        let updated = try await client.renameSection(name: "R+D & Ops", to: "  Growth  ")

        let request = try XCTUnwrap(SidebarSectionRequestStub.capturedRequest)
        XCTAssertEqual(request.httpMethod, "PATCH")
        XCTAssertEqual(request.url?.path, "/api/sidebar-sections")
        XCTAssertEqual(request.url?.query, "section=R%2BD%20%26%20Ops")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer paired-token")
        XCTAssertEqual(request.value(forHTTPHeaderField: "x-seira-companion"), "1")
        let body = try XCTUnwrap(JSONSerialization.jsonObject(with: XCTUnwrap(SidebarSectionRequestStub.capturedBody)) as? [String: Any])
        XCTAssertEqual(body["name"] as? String, "Growth")
        XCTAssertEqual(updated, ["Work", "Growth"])
    }

    func testRenameSectionShowsTheComputersRefusal() async throws {
        SidebarSectionRequestStub.statusCode = 403
        SidebarSectionRequestStub.response = #"{"error":"Renaming this department would change folder access."}"#

        do {
            _ = try await client.renameSection(name: "Sales", to: "Revenue")
            XCTFail("a refused rename must throw")
        } catch let error as APIError {
            guard case let .status(code, message) = error else { return XCTFail("unexpected \(error)") }
            XCTAssertEqual(code, 403)
            XCTAssertEqual(message, "Renaming this department would change folder access.")
        }
    }
}
