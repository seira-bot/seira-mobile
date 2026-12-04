import Foundation
import XCTest
@testable import CompanionCore

private final class BriefingStub: URLProtocol {
    static var statusCode = 200
    static var responseBody = Data()
    static var capturedRequest: URLRequest?
    static var capturedBody: Data?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.capturedRequest = request
        if let stream = request.httpBodyStream {
            stream.open()
            var data = Data()
            var buffer = [UInt8](repeating: 0, count: 1024)
            while stream.hasBytesAvailable {
                let count = stream.read(&buffer, maxLength: buffer.count)
                if count <= 0 { break }
                data.append(buffer, count: count)
            }
            stream.close()
            Self.capturedBody = data
        } else {
            Self.capturedBody = request.httpBody
        }
        let response = HTTPURLResponse(
            url: request.url!,
            statusCode: Self.statusCode,
            httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Self.responseBody)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

final class BriefingTests: XCTestCase {
    private var session: URLSession!
    private var client: CompanionClient!

    override func setUp() {
        super.setUp()
        BriefingStub.statusCode = 200
        BriefingStub.responseBody = Data()
        BriefingStub.capturedRequest = nil
        BriefingStub.capturedBody = nil
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [BriefingStub.self]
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

    private func fixture(_ name: String) throws -> Data {
        guard let url = Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures")
            ?? Bundle.module.url(forResource: name, withExtension: "json")
        else { throw CocoaError(.fileNoSuchFile) }
        return try Data(contentsOf: url)
    }

    private func body() throws -> [String: Any] {
        let data = try XCTUnwrap(BriefingStub.capturedBody)
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    func testReadsTheDeckTheServerSends() async throws {
        BriefingStub.responseBody = try fixture("briefing")
        let loaded = try await client.briefing()
        let view = try XCTUnwrap(loaded)

        let request = try XCTUnwrap(BriefingStub.capturedRequest)
        XCTAssertEqual(request.httpMethod, "GET")
        XCTAssertEqual(request.url?.path, "/api/briefing")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer paired-token")
        XCTAssertEqual(view.day, "2026-12-04")
        XCTAssertEqual(view.summary.count, 2)
        XCTAssertEqual(view.cards.map(\.id), ["card-email-1", "card-question-1", "card-suggestion-1", "card-future-1"])
        XCTAssertEqual(view.morningAt, 1_764_813_600_000)
        XCTAssertEqual(view.rhythmDaysLeft, 3)
        XCTAssertEqual(view.home, BriefingThread(botId: "bot-a", threadId: "thread-home"))
        XCTAssertTrue(view.cards[2].skipForgets)
        XCTAssertEqual(view.cards[0].accept, "Draft a reply")
    }

    func testAComputerWithoutTheDeckGivesNil() async throws {
        BriefingStub.statusCode = 404
        BriefingStub.responseBody = Data(#"{"error":"Not found"}"#.utf8)
        let missing = try await client.briefing()
        XCTAssertNil(missing)
        BriefingStub.statusCode = 403
        let forbidden = try await client.briefing()
        XCTAssertNil(forbidden)
    }

    func testAServerErrorIsNotReadAsNoDeck() async throws {
        BriefingStub.statusCode = 500
        BriefingStub.responseBody = Data(#"{"error":"boom"}"#.utf8)
        do {
            _ = try await client.briefing()
            XCTFail("a server error must throw")
        } catch let APIError.status(code, _) {
            XCTAssertEqual(code, 500)
        }
    }

    func testPostsTheNamedActionForTheCard() async throws {
        BriefingStub.responseBody = Data(#"{"ok":true,"open":{"botId":"b","threadId":"t"},"view":{"day":"2026-12-04","cards":[]}}"#.utf8)
        let answer = try await client.briefingAction(cardId: "card-email-1", action: .accept)

        let request = try XCTUnwrap(BriefingStub.capturedRequest)
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.path, "/api/briefing/cards/card-email-1")
        XCTAssertEqual(try body()["action"] as? String, "accept")
        XCTAssertTrue(answer.ok)
        XCTAssertEqual(answer.open, BriefingThread(botId: "b", threadId: "t"))
        XCTAssertEqual(answer.view?.cards, [])
    }

    func testEachActionGoesByItsWireName() async throws {
        for (action, wire) in [(BriefingAction.skip, "skip"), (.later, "later"), (.undo, "undo")] {
            BriefingStub.responseBody = Data(#"{"ok":true}"#.utf8)
            _ = try await client.briefingAction(cardId: "c1", action: action)
            XCTAssertEqual(try body()["action"] as? String, wire)
        }
    }

    func testACardIdThatIsNotAPathSegmentIsRefused() async throws {
        for id in ["", "..", "a/b", "a b"] {
            do {
                _ = try await client.briefingAction(cardId: id, action: .skip)
                XCTFail("\(id) must be refused")
            } catch APIError.badURL {
            }
        }
    }

    func testPresencePingCarriesTheStateAndThePhoneSource() async throws {
        BriefingStub.responseBody = Data(#"{"ok":true}"#.utf8)
        try await client.presence(.away, timeZone: "Asia/Jakarta", language: "id-ID")

        let request = try XCTUnwrap(BriefingStub.capturedRequest)
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.path, "/api/presence/active")
        let sent = try body()
        XCTAssertEqual(sent["source"] as? String, "phone")
        XCTAssertEqual(sent["state"] as? String, "away")
        XCTAssertEqual(sent["timeZone"] as? String, "Asia/Jakarta")
        XCTAssertEqual(sent["language"] as? String, "id-ID")
    }

    func testOnlyAnActCardWithALabelRunsAnAction() throws {
        let view = try JSONDecoder().decode(BriefingView.self, from: try fixture("briefing"))
        XCTAssertEqual(BriefingRules.primary(view.cards[0]), .accept(cardId: "card-email-1"))
        XCTAssertEqual(
            BriefingRules.primary(view.cards[1]),
            .openChat(BriefingThread(botId: "bot-a", threadId: "thread-1"))
        )
        XCTAssertEqual(BriefingRules.primary(view.cards[2]), .accept(cardId: "card-suggestion-1"))
        XCTAssertEqual(BriefingRules.primary(view.cards[3]), .nothing, "an unknown swipe kind never runs an action")
    }

    func testAQuestionCardNeverAccepts() {
        let card = BriefingCard(
            id: "q", kind: "question", swipe: "open", accept: "Yes",
            open: BriefingOpen(botId: "b", threadId: "t")
        )
        XCTAssertFalse(card.runsAction)
        XCTAssertEqual(BriefingRules.primary(card), .openChat(BriefingThread(botId: "b", threadId: "t")))
    }

    func testOnlyHttpsPagesOpen() {
        XCTAssertEqual(BriefingOpen(url: "https://example.com/a").webURL?.absoluteString, "https://example.com/a")
        XCTAssertNil(BriefingOpen(url: "http://example.com").webURL)
        XCTAssertNil(BriefingOpen(url: "javascript:alert(1)").webURL)
        XCTAssertNil(BriefingOpen(url: "tel:123").webURL)
        XCTAssertNil(BriefingOpen(url: "https://").webURL)
    }

    func testTheEntryShowsOnlyWithCards() {
        XCTAssertFalse(BriefingRules.showsEntry(nil))
        XCTAssertFalse(BriefingRules.showsEntry(BriefingView()))
        XCTAssertTrue(BriefingRules.showsEntry(BriefingView(cards: [BriefingCard(id: "a")])))
    }

    func testTheNotificationFiresOnlyForAFutureMorning() {
        let now = Date(timeIntervalSince1970: 1)
        XCTAssertEqual(
            BriefingRules.notifyAt(BriefingView(morningAt: 2_000), now: now),
            Date(timeIntervalSince1970: 2)
        )
        XCTAssertNil(BriefingRules.notifyAt(BriefingView(morningAt: 1_000), now: now))
        XCTAssertNil(BriefingRules.notifyAt(BriefingView(morningAt: 500), now: now))
        XCTAssertNil(BriefingRules.notifyAt(BriefingView(), now: now))
        XCTAssertNil(BriefingRules.notifyAt(nil, now: now))
    }

    func testRemovingACardKeepsTheRest() {
        let view = BriefingView(cards: [BriefingCard(id: "a"), BriefingCard(id: "b")])
        XCTAssertEqual(view.without("a").cards.map(\.id), ["b"])
    }

    private let runtimeOne = RuntimeBinding(generation: 1, connectionID: "c1")
    private let runtimeTwo = RuntimeBinding(generation: 2, connectionID: "c1")

    func testTheReporterSendsActiveThenAwayAndSwallowsFailures() async {
        let sent = SentStates()
        let reporter = PresenceReporter(isCurrent: { _ in true }, send: { state, _ in await sent.add(state) })
        await reporter.deliver(reporter.ticket(.active, for: runtimeOne))
        await reporter.deliver(reporter.ticket(.away, for: runtimeOne))
        let states = await sent.states
        XCTAssertEqual(states, [.active, .away])

        struct Offline: Error {}
        let failing = PresenceReporter(isCurrent: { _ in true }, send: { _, _ in throw Offline() })
        await failing.deliver(failing.ticket(.active, for: runtimeOne))
    }

    func testAPingQueuedForAnOldRuntimeIsNotSent() async {
        let sent = SentStates()
        let reporter = PresenceReporter(isCurrent: { $0 == RuntimeBinding(generation: 2, connectionID: "c1") }, send: { state, _ in
            await sent.add(state)
        })
        await reporter.deliver(reporter.ticket(.active, for: runtimeOne))
        let states = await sent.states
        XCTAssertEqual(states, [])
    }

    func testAPingOlderThanTheLatestLifecycleStateIsNotSent() async {
        let sent = SentStates()
        let reporter = PresenceReporter(isCurrent: { _ in true }, send: { state, _ in await sent.add(state) })
        let first = reporter.ticket(.active, for: runtimeOne)
        let second = reporter.ticket(.away, for: runtimeOne)
        await reporter.deliver(first)
        await reporter.deliver(second)
        let states = await sent.states
        XCTAssertEqual(states, [.away])
    }

    private func deck(_ ids: String..., morningAt: Int64? = nil) -> BriefingView {
        BriefingView(cards: ids.map { BriefingCard(id: $0, swipe: "act", accept: "Go") }, morningAt: morningAt)
    }

    func testADeckLoadedForARuntimeThatRetiredIsNotShown() {
        var shelf = BriefingShelf()
        let taken = shelf.show(deck("a", morningAt: 5_000), for: runtimeOne, current: runtimeTwo)
        XCTAssertFalse(taken)
        XCTAssertNil(shelf.view)
    }

    func testADeckForTheCurrentRuntimeIsShown() {
        var shelf = BriefingShelf()
        XCTAssertTrue(shelf.show(deck("a"), for: runtimeOne, current: runtimeOne))
        XCTAssertEqual(shelf.view?.cards.map(\.id), ["a"])
    }

    func testARuntimeChangeClearsTheShownDeck() {
        var shelf = BriefingShelf()
        shelf.show(deck("a", morningAt: 5_000), for: runtimeOne, current: runtimeOne)

        XCTAssertFalse(shelf.clearIfRetired(current: runtimeOne))
        XCTAssertNotNil(shelf.view)
        XCTAssertTrue(shelf.clearIfRetired(current: runtimeTwo))
        XCTAssertNil(shelf.view)
        XCTAssertNil(BriefingRules.notifyAt(shelf.view, now: Date(timeIntervalSince1970: 1)))
    }

    func testAnAnswerNotDoneKeepsTheCard() {
        var shelf = BriefingShelf()
        shelf.show(deck("a", "b"), for: runtimeOne, current: runtimeOne)

        let outcome = shelf.settle(
            BriefingActionAnswer(ok: false, open: BriefingThread(botId: "b", threadId: "t")),
            action: .accept, cardId: "a", for: runtimeOne, current: runtimeOne
        )

        XCTAssertEqual(outcome, .rejected)
        XCTAssertEqual(shelf.view?.cards.map(\.id), ["a", "b"])
    }

    func testAnAnswerFromARetiredRuntimeChangesNothing() {
        var shelf = BriefingShelf()
        shelf.show(deck("a", "b"), for: runtimeOne, current: runtimeOne)

        let outcome = shelf.settle(
            BriefingActionAnswer(ok: true, view: deck("c")),
            action: .skip, cardId: "a", for: runtimeOne, current: runtimeTwo
        )

        XCTAssertEqual(outcome, .rejected)
        XCTAssertEqual(shelf.view?.cards.map(\.id), ["a", "b"])
    }

    func testAnAnswerDoneTakesTheCardOutOrReplacesTheDeck() {
        var shelf = BriefingShelf()
        shelf.show(deck("a", "b"), for: runtimeOne, current: runtimeOne)

        XCTAssertEqual(
            shelf.settle(BriefingActionAnswer(ok: true), action: .skip, cardId: "a", for: runtimeOne, current: runtimeOne),
            .applied
        )
        XCTAssertEqual(shelf.view?.cards.map(\.id), ["b"])

        XCTAssertEqual(
            shelf.settle(BriefingActionAnswer(ok: true, view: deck("c")), action: .accept, cardId: "b", for: runtimeOne, current: runtimeOne),
            .applied
        )
        XCTAssertEqual(shelf.view?.cards.map(\.id), ["c"])
        XCTAssertEqual(
            shelf.settle(BriefingActionAnswer(ok: true), action: .undo, cardId: "c", for: runtimeOne, current: runtimeOne),
            .reread
        )
    }
}

private actor SentStates {
    private(set) var states: [PresenceState] = []
    func add(_ state: PresenceState) { states.append(state) }
}
