import Foundation
import XCTest
@testable import CompanionCore

private final class PublishedAppsStub: URLProtocol {
    static var status = 200
    static var responseBody = Data()
    static var capturedRequest: URLRequest?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.capturedRequest = request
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

final class PublishedAppsTests: XCTestCase {
    private var session: URLSession!
    private var client: CompanionClient!

    override func setUp() {
        super.setUp()
        PublishedAppsStub.status = 200
        PublishedAppsStub.responseBody = Data()
        PublishedAppsStub.capturedRequest = nil
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [PublishedAppsStub.self]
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

    func testReadsTheAppsAndDropsAMalformedOne() async throws {
        PublishedAppsStub.responseBody = Data(#"""
        {"apps":[
         {"id":"page-1","source":"page","title":"Menu","url":"https://abc.seira.page/","bot":{"id":"b1","name":"Mira"},
          "threadId":"t1","publishedAt":1700000000000,"access":"link","canDelete":true},
         {"source":"netlify","title":"No id"},
         {"id":"inc-1","source":"included","title":"Shop","url":"","publishedAt":5,"status":"not_live","canDelete":false}
        ],"included":{"used":1,"max":3}}
        """#.utf8)

        let list = try await client.publishedApps()

        XCTAssertEqual(PublishedAppsStub.capturedRequest?.url?.path, "/api/published-apps")
        XCTAssertEqual(list.apps.map(\.id), ["page-1", "inc-1"])
        XCTAssertEqual(list.apps.first?.bot?.name, "Mira")
        XCTAssertEqual(list.apps.last?.status, "not_live")
        XCTAssertEqual(list.included?.max, 3)
    }

    func testDeleteReadsGoneAsDeletedAndKeepsARefusal() async throws {
        PublishedAppsStub.status = 404
        PublishedAppsStub.responseBody = Data(#"{"error":"No such published app.","code":"gone"}"#.utf8)
        let gone = try await client.deletePublishedApp(id: "page-1")
        XCTAssertEqual(gone, .deleted)
        XCTAssertEqual(PublishedAppsStub.capturedRequest?.httpMethod, "POST")
        XCTAssertEqual(PublishedAppsStub.capturedRequest?.url?.path, "/api/published-apps/delete")

        PublishedAppsStub.status = 409
        PublishedAppsStub.responseBody = Data(#"{"error":"No token.","code":"no_token","manageUrl":"https://app.netlify.com/projects/x"}"#.utf8)
        let refused = try await client.deletePublishedApp(id: "netlify-1")
        XCTAssertEqual(refused, .refused(reason: "no_token", manageUrl: "https://app.netlify.com/projects/x"))
    }
}
