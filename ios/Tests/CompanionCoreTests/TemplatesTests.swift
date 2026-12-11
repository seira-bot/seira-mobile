import Foundation
import XCTest
@testable import CompanionCore

private final class TemplatesStub: URLProtocol {
    static var responseBody = Data()
    static var capturedRequest: URLRequest?
    static var capturedBody: Data?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.capturedRequest = request
        Self.capturedBody = request.httpBody ?? request.httpBodyStream.map { stream in
            stream.open()
            defer { stream.close() }
            var data = Data()
            var buffer = [UInt8](repeating: 0, count: 4096)
            while stream.hasBytesAvailable {
                let read = stream.read(&buffer, maxLength: buffer.count)
                if read <= 0 { break }
                data.append(buffer, count: read)
            }
            return data
        }
        let response = HTTPURLResponse(
            url: request.url!, statusCode: 200, httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Self.responseBody)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

final class TemplatesTests: XCTestCase {
    private var session: URLSession!
    private var client: CompanionClient!

    override func setUp() {
        super.setUp()
        TemplatesStub.responseBody = Data()
        TemplatesStub.capturedRequest = nil
        TemplatesStub.capturedBody = nil
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [TemplatesStub.self]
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

    func testReadsTheCatalog() async throws {
        TemplatesStub.responseBody = Data(#"""
        {"repositoryUrl":"https://example.test/repo","teams":[
         {"slug":"seo","name":"SEO Growth Team","summary":"Grow","members":3,"skills":["a"],"requires":{"apps":["Search Console"]}},
         {"name":"No slug"}]}
        """#.utf8)

        let catalog = try await client.teamCatalog()

        XCTAssertEqual(TemplatesStub.capturedRequest?.url?.path, "/api/team-library/catalog")
        XCTAssertEqual(catalog.teams.map(\.slug), ["seo"])
        XCTAssertEqual(catalog.teams.first?.requires, ["Search Console"])
    }

    func testAddsATeamAlongsideTheRest() async throws {
        TemplatesStub.responseBody = Data(#"{"bots":[],"connections":[{"id":"c"}],"presets":[]}"#.utf8)

        let result = try await client.importTeam(manifest: .object(["format": .string("seira.package")]))

        XCTAssertEqual(TemplatesStub.capturedRequest?.httpMethod, "POST")
        XCTAssertEqual(TemplatesStub.capturedRequest?.url?.path, "/api/teams/import")
        XCTAssertEqual(TemplatesStub.capturedRequest?.url?.query, "mode=add")
        XCTAssertEqual(TemplatesStub.capturedBody.flatMap { String(data: $0, encoding: .utf8) }, #"{"format":"seira.package"}"#)
        XCTAssertEqual(result.connections, 1)
    }

    func testPreviewsAPackageLikeDesktop() throws {
        let manifest = try JSONDecoder().decode(JSONValue.self, from: Data(#"""
        {"format":"seira.package","version":2,"package":{"name":"SEO",
         "agents":[{"key":"lead","name":"Ana","skills":["audit"],"appearance":{"color":"cyan"}},{"key":"w","name":"Wes","appearance":{"color":"red"}}],
         "skills":{"entries":[{"name":"audit","description":"Audit"},{"name":"unused"}]},
         "routines":[{"name":"Daily check","agent":"w","prompt":"Check rankings"}],
         "requirements":{"apps":[{"label":"Search Console","reason":"Read rankings"}]},
         "rooms":[{"name":"SEO room","members":["lead","w"]}],
         "team":{"name":"SEO","leader":"lead","brief":"Grow"}}}
        """#.utf8))

        let preview = try XCTUnwrap(TemplatePreview(manifest: manifest))

        XCTAssertEqual(preview.bots.map(\.lead), [true, false])
        XCTAssertEqual(preview.skills.map(\.name), ["audit"])
        XCTAssertEqual(preview.routines.first?.bot, "Wes")
        XCTAssertEqual(preview.apps.map(\.name), ["Search Console"])
        XCTAssertEqual(preview.groupChats.first?.members, ["Ana", "Wes"])
        XCTAssertEqual(preview.brief, "Grow")
        XCTAssertNil(TemplatePreview(manifest: .object(["format": .string("other")])))
    }

    func testSearchMatchesShownAndCatalogFields() throws {
        let entry = try JSONDecoder().decode(TeamCatalogEntry.self, from: Data(#"""
        {"slug":"seo","name":"SEO Growth Team","summary":"Grow","category":"Marketing",
         "skills":["keyword-audit"],"requires":{"apps":["Search Console"]}}
        """#.utf8))

        XCTAssertTrue(TemplatesRules.matches(entry, shownName: "Equipe SEO", shownSummary: "Cresça", search: "  "))
        XCTAssertTrue(TemplatesRules.matches(entry, shownName: "Equipe SEO", shownSummary: "Cresça", search: "equipe"))
        XCTAssertTrue(TemplatesRules.matches(entry, shownName: "", shownSummary: "", search: "SEARCH console"))
        XCTAssertTrue(TemplatesRules.matches(entry, shownName: "", shownSummary: "", search: "Keyword"))
        XCTAssertTrue(TemplatesRules.matches(entry, shownName: "", shownSummary: "", search: "marketing"))
        XCTAssertFalse(TemplatesRules.matches(entry, shownName: "", shownSummary: "", search: "reddit"))
    }

    func testAddedLineAndFirstChatFollowDesktop() throws {
        func result(_ json: String) throws -> TeamImportResult {
            try JSONDecoder().decode(TeamImportResult.self, from: Data(json.utf8))
        }
        let hidden = #"{"id":"h","threadId":"t1","name":"Hidden","title":"","description":"","notifications":true,"color":"green","unread":false,"modelSelection":{"instanceId":"engine","model":"default"},"createdAt":1,"hidden":true}"#
        let shown = #"{"id":"s","threadId":"t2","name":"Shown","title":"","description":"","notifications":true,"color":"green","unread":false,"modelSelection":{"instanceId":"engine","model":"default"},"createdAt":1}"#

        let two = try result(#"{"bots":["# + hidden + "," + shown + #"]}"#)
        XCTAssertEqual(TemplatesRules.added(two), .many(2))
        XCTAssertEqual(TemplatesRules.firstBot(two)?.id, "s")

        let one = try result(#"{"bots":["# + shown + #"],"presets":[{}]}"#)
        XCTAssertEqual(TemplatesRules.added(one), .one)

        let presets = try result(#"{"bots":[],"presets":[{},{}]}"#)
        XCTAssertEqual(TemplatesRules.added(presets), .presets(2))
        XCTAssertNil(TemplatesRules.firstBot(presets))

        XCTAssertEqual(TemplatesRules.added(try result("{}")), .many(0))
    }
}
