import XCTest
@testable import CompanionCore

private final class AnnouncementsStub: URLProtocol {
    static var answers: [String: (status: Int, body: Data)] = [:]

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let answer = Self.answers[request.url!.path] ?? (404, Data("{}".utf8))
        let response = HTTPURLResponse(
            url: request.url!, statusCode: answer.status, httpVersion: nil,
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: answer.body)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

final class AnnouncementsTests: XCTestCase {
    private var client: CompanionClient!
    private var sent: Data!
    private let shownToAnyone = ["newest", "everyone", "ios-only", "english", "oldest"]

    override func setUpWithError() throws {
        AnnouncementsStub.answers = [:]
        sent = try fixture("announcements")
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [AnnouncementsStub.self]
        client = CompanionClient(
            connection: Connection(name: "test", host: "computer.example", port: 8788),
            token: "device-token",
            session: URLSession(configuration: configuration)
        )
    }

    private func fixture(_ name: String) throws -> Data {
        let url = Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures")
            ?? Bundle.module.url(forResource: name, withExtension: "json")
        return try Data(contentsOf: try XCTUnwrap(url))
    }

    private func date(_ text: String) -> Date { ISO8601DateFormatter().date(from: text)! }

    private func facts(_ change: (inout AnnouncementFacts) -> Void = { _ in }) -> AnnouncementFacts {
        var facts = AnnouncementFacts(now: date("2026-12-25T00:00:00Z"), language: "en")
        change(&facts)
        return facts
    }

    private func json(_ body: String) throws -> [String: JSONValue] {
        try JSONDecoder().decode([String: JSONValue].self, from: Data(body.utf8))
    }

    private func cards(_ facts: AnnouncementFacts) throws -> [Announcement] {
        AnnouncementRules.cards(try JSONDecoder().decode([String: JSONValue].self, from: sent), facts: facts)
    }

    private func ids(_ change: (inout AnnouncementFacts) -> Void = { _ in }) throws -> [String] {
        try cards(facts(change)).map(\.id)
    }

    private func answer(_ path: String, _ body: String, status: Int = 200) {
        AnnouncementsStub.answers[path] = (status, Data(body.utf8))
    }

    func testListsOnlyWhatThePhoneCanTellIsForThePersonNewestFirst() throws {
        XCTAssertEqual(try ids(), shownToAnyone)
        XCTAssertEqual(try ids { $0.platform = "android" }, ["newest", "everyone", "android-only", "english", "oldest"])
    }

    func testReadsACard() throws {
        let all = try cards(facts())
        XCTAssertEqual(all[0].at, date("2026-12-20T02:00:00Z"))
        XCTAssertEqual(all[0].links.map(\.label), ["Open", "More"])
        XCTAssertEqual(all[0].links.map(\.url.absoluteString), ["https://example.com/newest", "https://example.com/more"])
        XCTAssertNil(all[0].label)
        XCTAssertEqual(all[1].body, "First line.\nSecond line.")
        XCTAssertEqual(all[1].label, "New")
        XCTAssertEqual(all[1].at, date("2026-12-01T09:00:00Z"), "the date of the list")
    }

    func testUsesTheLanguageOfTheReader() throws {
        func title(_ tag: String) throws -> String? {
            try cards(facts { $0.language = tag }).first { $0.id == "everyone" }?.title
        }
        XCTAssertEqual(try title("de-AT"), "Hallo")
        XCTAssertEqual(try title("pt-BR-u-fw-mon"), "Olá")
        XCTAssertEqual(try title("pt-PT"), "Olá")
        XCTAssertEqual(try title("zh-Hans-TW"), "你好")
        XCTAssertEqual(try title("zh-Hant"), "您好")
        XCTAssertEqual(try title("zh-TW"), "您好")
        XCTAssertEqual(try title("id"), "Hello")
        XCTAssertTrue(try ids { $0.language = "de-AT" }.contains("german"))
        XCTAssertTrue(try ids { $0.language = "id" }.contains("english"), "the desktop is in English for this person")
        XCTAssertFalse(try ids { $0.language = "de" }.contains("english"))
        XCTAssertTrue(try ids { $0.language = "pt" }.contains("portuguese"))
    }

    func testNeedsTheVersionOfTheComputerForACardOfAVersion() throws {
        XCTAssertTrue(try ids { $0.computerVersion = "0.1.240" }.contains("new-version"))
        XCTAssertFalse(try ids { $0.computerVersion = "0.1.240" }.contains("old-version"))
        XCTAssertTrue(try ids { $0.computerVersion = "0.1.239" }.contains("old-version"))
        XCTAssertFalse(try ids { $0.computerVersion = "0.1.99" }.contains("new-version"))
        XCTAssertFalse(try ids { $0.computerVersion = "unknown" }.contains { $0.hasSuffix("-version") })
    }

    func testShowsASponsorOnlyToWhoeverChoosesTheProviders() throws {
        func shows(team: Bool?, limited: Bool?, admin: Bool = false) throws -> Bool {
            try ids {
                $0.isTeam = team
                $0.providersLimited = limited
                $0.canAdminister = admin
            }.contains("sponsor")
        }
        XCTAssertTrue(try shows(team: false, limited: false))
        XCTAssertFalse(try shows(team: false, limited: true))
        XCTAssertFalse(try shows(team: false, limited: nil, admin: true))
        XCTAssertFalse(try shows(team: true, limited: false))
        XCTAssertFalse(try shows(team: nil, limited: false))
        XCTAssertTrue(try shows(team: true, limited: false, admin: true))
        XCTAssertTrue(try ids { $0.isTeam = true }.contains("team-plan"))
    }

    func testReadsThePolicyOfAnOrganization() throws {
        func limited(_ policy: String) throws -> Bool? {
            AnnouncementRules.providersLimited(try json(#"{"managedPolicy":\#(policy)}"#))
        }
        XCTAssertEqual(try limited("null"), false)
        XCTAssertEqual(try limited(#"{"companyModelsOnly":false,"allowedEngines":"all"}"#), false)
        XCTAssertEqual(try limited(#"{"companyModelsOnly":true,"allowedEngines":"all"}"#), true)
        XCTAssertEqual(try limited(#"{"companyModelsOnly":false,"allowedEngines":["codex"]}"#), true)
        XCTAssertEqual(try limited(#"{"team":true,"companyModelsOnly":true,"allowedEngines":"all"}"#), false)
        XCTAssertNil(AnnouncementRules.providersLimited(try json("{}")))
    }

    func testACardIsUnreadUntilThePersonLooks() throws {
        let all = try cards(facts())
        XCTAssertTrue(AnnouncementRules.hasUnread(all, readAt: nil))
        XCTAssertFalse(AnnouncementRules.hasUnread(all.filter { $0.id == "oldest" }, readAt: nil), "older than the page itself")
        let slowClock = all[0].at.addingTimeInterval(-60)
        XCTAssertTrue(AnnouncementRules.hasUnread(all, readAt: slowClock))
        XCTAssertFalse(AnnouncementRules.hasUnread(all, readAt: AnnouncementRules.readMark(all, now: slowClock)))
        XCTAssertEqual(AnnouncementRules.readMark([], now: slowClock), slowClock)
    }

    func testKeepsAMarkForEachComputer() {
        let first = date("2026-12-20T02:00:00Z")
        let second = date("2026-12-25T00:00:00Z")
        var stored = AnnouncementReadMarks.setting(first, for: "studio", in: "")
        stored = AnnouncementReadMarks.setting(second, for: "laptop", in: stored)
        XCTAssertEqual(AnnouncementReadMarks.mark(for: "studio", in: stored), first)
        XCTAssertEqual(AnnouncementReadMarks.mark(for: "laptop", in: stored), second)
        XCTAssertNil(AnnouncementReadMarks.mark(for: "other", in: stored))
        XCTAssertNil(AnnouncementReadMarks.mark(for: "studio", in: "not json"))
    }

    func testOpensOnlyAPlainHttpsAddress() {
        XCTAssertEqual(
            AnnouncementRules.webAddress("https://discord.gg/a?b=c#d")?.absoluteString, "https://discord.gg/a?b=c#d"
        )
        for address in [
            "http://example.com/", "javascript:alert(1)", "https://user:pass@example.com/", "https://localhost/",
            "https://example.com./", "https:///path", "https://example.com/a b", "https://example.com\\@evil.example/",
            "https://example.com/" + String(repeating: "a", count: 500), "", "https://example.com/\u{202E}gpj", "https://example.com/a\u{200B}b",
        ] {
            XCTAssertNil(AnnouncementRules.webAddress(address), address)
        }
    }

    func testAsksTheComputerForWhatItNeeds() async throws {
        AnnouncementsStub.answers["/api/announcements"] = (200, sent)
        answer("/api/config", #"{"managedPolicy":null}"#)
        answer("/api/health", #"{"version":"0.1.240"}"#)
        let shown = try await client.announcements(facts())?.map(\.id) ?? []
        XCTAssertTrue(shown.contains("sponsor"))
        XCTAssertTrue(shown.contains("new-version"))

        answer("/api/config", "{}", status: 500)
        answer("/api/health", "{}", status: 500)
        let fewer = try await client.announcements(facts())?.map(\.id)
        XCTAssertEqual(fewer, shownToAnyone)
    }

    func testHasNoPageWhereTheComputerOffersNone() async throws {
        let older = try await client.announcements(facts())
        XCTAssertNil(older, "an older computer answers 404")
        for body in [
            #"{"cards":[],"disabled":true}"#,
            #"{"cards":[],"disabled":true,"branded":false}"#,
            #"{"cards":[],"branded":true}"#,
            #"{"cards":[],"updatedAt":"2026-12-01T09:00:00Z"}"#,
        ] {
            answer("/api/announcements", body)
            let cards = try await client.announcements(facts())
            XCTAssertNil(cards, body)
        }
    }

    func testTellsAnEmptyListFromAFailure() async throws {
        answer("/api/announcements", #"{"cards":[],"updatedAt":"2026-12-01T09:00:00Z","branded":false}"#)
        let empty = try await client.announcements(facts())
        XCTAssertEqual(empty, [])
        answer("/api/announcements", "{}", status: 500)
        do {
            _ = try await client.announcements(facts())
            XCTFail("a failed read is not an empty list")
        } catch {}
    }
}
