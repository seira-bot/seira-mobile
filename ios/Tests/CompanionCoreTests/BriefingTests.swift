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

    private let runtimeOne = AccessBinding(runtime: RuntimeBinding(generation: 1, connectionID: "c1"), access: 1)
    private let runtimeTwo = AccessBinding(runtime: RuntimeBinding(generation: 2, connectionID: "c1"), access: 1)
    private let accessLost = AccessBinding(runtime: RuntimeBinding(generation: 1, connectionID: "c1"), access: 2)

    private func makeReporter(
        _ sent: SentStates,
        serving: @escaping @Sendable (AccessBinding) -> Bool = { _ in true },
        wanted: @escaping @Sendable (PresenceState) -> Bool = { _ in true }
    ) -> PresenceReporter {
        PresenceReporter(isServing: serving, isWanted: wanted, send: { state, _ in await sent.add(state) })
    }

    func testTheReporterSendsActiveThenAwayAndSwallowsFailures() async {
        let sent = SentStates()
        let reporter = makeReporter(sent)
        await reporter.deliver(reporter.ticket(.active, for: runtimeOne))
        await reporter.deliver(reporter.ticket(.away, for: runtimeOne))
        let states = await sent.states
        XCTAssertEqual(states, [.active, .away])

        struct Offline: Error {}
        let failing = PresenceReporter(isServing: { _ in true }, isWanted: { _ in true }, send: { _, _ in throw Offline() })
        await failing.deliver(failing.ticket(.active, for: runtimeOne))
    }

    func testAPingQueuedForAnOldRuntimeIsNotSent() async {
        let sent = SentStates()
        let now = runtimeTwo
        let reporter = makeReporter(sent, serving: { $0 == now })
        await reporter.deliver(reporter.ticket(.active, for: runtimeOne))
        let states = await sent.states
        XCTAssertEqual(states, [])
    }

    func testAPingAfterAccessLossIsNotSent() async {
        let sent = SentStates()
        let now = accessLost
        let reporter = makeReporter(sent, serving: { $0 == now })
        await reporter.deliver(reporter.ticket(.active, for: runtimeOne))
        let states = await sent.states
        XCTAssertEqual(states, [])
    }

    func testAPingOlderThanTheLatestLifecycleStateIsNotSent() async {
        let sent = SentStates()
        let reporter = makeReporter(sent)
        let first = reporter.ticket(.active, for: runtimeOne)
        let second = reporter.ticket(.away, for: runtimeOne)
        await reporter.deliver(first)
        await reporter.deliver(second)
        let states = await sent.states
        XCTAssertEqual(states, [.away])
    }

    func testAPingWithoutARuntimeAtTheEventIsNotSent() async {
        let sent = SentStates()
        let reporter = makeReporter(sent)
        await reporter.deliver(reporter.ticket(.active, for: nil))
        let states = await sent.states
        XCTAssertEqual(states, [])
    }

    func testAPingThatNoLongerMatchesTheSceneIsNotSent() async {
        let sent = SentStates()
        let reporter = makeReporter(sent, wanted: { $0 == .away })
        await reporter.deliver(reporter.ticket(.active, for: runtimeOne))
        let states = await sent.states
        XCTAssertEqual(states, [])
    }

    func testLifecycleEventsDecideWhichPingsGoOut() async {
        var lifecycle = PresenceLifecycle()
        XCTAssertNil(lifecycle.pingOnLive())

        let sent = SentStates()
        let reporter = makeReporter(sent)
        let active = reporter.ticket(lifecycle.sceneBecameActive(), for: runtimeOne)
        XCTAssertEqual(lifecycle.pingOnLive(), .active)
        XCTAssertTrue(lifecycle.isWanted(.active))
        let away = reporter.ticket(lifecycle.sceneLeft(), for: runtimeOne)
        XCTAssertNil(lifecycle.pingOnLive())
        XCTAssertTrue(lifecycle.isWanted(.away))
        XCTAssertFalse(lifecycle.isWanted(.active))

        await reporter.deliver(active)
        await reporter.deliver(away)
        let states = await sent.states
        XCTAssertEqual(states, [.away])
    }

    func testConcurrentDeliveriesSendOnlyTheLatest() async {
        let log = SentStates()
        let reporter = PresenceReporter(isServing: { _ in true }, isWanted: { _ in true }, send: { state, _ in
            await log.add(state)
            try await Task.sleep(nanoseconds: 5_000_000)
        })
        let first = reporter.ticket(.active, for: runtimeOne)
        let second = reporter.ticket(.away, for: runtimeOne)
        async let one: Void = reporter.deliver(first)
        async let two: Void = reporter.deliver(second)
        _ = await (one, two)
        let states = await log.states
        XCTAssertEqual(states, [.away])
    }

    private func deck(_ ids: String..., morningAt: Int64? = nil) -> BriefingView {
        BriefingView(cards: ids.map { BriefingCard(id: $0, swipe: "act", accept: "Go") }, morningAt: morningAt)
    }

    func testADeckLoadedForARuntimeThatRetiredIsNotShown() {
        var shelf = BriefingShelf()
        let taken = shelf.show(deck("a", morningAt: 5_000), for: shelf.begin(runtimeOne), current: runtimeTwo)
        XCTAssertFalse(taken)
        XCTAssertNil(shelf.view)
    }

    func testADeckLoadedWhileAccessEndedIsNotShown() {
        var shelf = BriefingShelf()
        XCTAssertFalse(shelf.show(deck("a", morningAt: 5_000), for: shelf.begin(runtimeOne), current: accessLost))
        XCTAssertFalse(shelf.show(deck("a", morningAt: 5_000), for: shelf.begin(runtimeOne), current: nil))
        XCTAssertNil(shelf.view)
        XCTAssertNil(shelf.shownFor)
    }

    func testADeckForTheCurrentRuntimeIsShown() {
        var shelf = BriefingShelf()
        XCTAssertTrue(shelf.show(deck("a"), for: shelf.begin(runtimeOne), current: runtimeOne))
        XCTAssertEqual(shelf.view?.cards.map(\.id), ["a"])
        XCTAssertEqual(shelf.shownFor?.access, runtimeOne)
    }

    func testARuntimeChangeClearsTheShownDeck() {
        var shelf = BriefingShelf()
        shelf.show(deck("a", morningAt: 5_000), for: shelf.begin(runtimeOne), current: runtimeOne)

        XCTAssertFalse(shelf.clearIfRetired(current: runtimeOne))
        XCTAssertNotNil(shelf.view)
        XCTAssertTrue(shelf.clearIfRetired(current: runtimeTwo))
        XCTAssertNil(shelf.view)
        XCTAssertNil(shelf.shownFor)
        XCTAssertNil(BriefingRules.notifyAt(shelf.view, now: Date(timeIntervalSince1970: 1)))
    }

    func testAccessLossClearsTheShownDeckEvenWhenTheRuntimeStays() {
        var shelf = BriefingShelf()
        shelf.show(deck("a", morningAt: 5_000), for: shelf.begin(runtimeOne), current: runtimeOne)

        XCTAssertTrue(shelf.clearIfRetired(current: accessLost))
        XCTAssertNil(shelf.view)

        shelf.show(deck("a"), for: shelf.begin(runtimeOne), current: runtimeOne)
        XCTAssertTrue(shelf.clearIfRetired(current: nil))
    }

    func testAnAnswerNotDoneKeepsTheCard() {
        var shelf = BriefingShelf()
        shelf.show(deck("a", "b"), for: shelf.begin(runtimeOne), current: runtimeOne)

        let outcome = shelf.settle(
            BriefingActionAnswer(ok: false, open: BriefingThread(botId: "b", threadId: "t")),
            action: .accept, cardId: "a", for: shelf.begin(runtimeOne), current: runtimeOne
        )

        XCTAssertEqual(outcome, .rejected)
        XCTAssertEqual(shelf.view?.cards.map(\.id), ["a", "b"])
    }

    func testAnAnswerFromARetiredRuntimeChangesNothing() {
        var shelf = BriefingShelf()
        shelf.show(deck("a", "b"), for: shelf.begin(runtimeOne), current: runtimeOne)

        let outcome = shelf.settle(
            BriefingActionAnswer(ok: true, view: deck("c")),
            action: .skip, cardId: "a", for: shelf.begin(runtimeOne), current: runtimeTwo
        )

        XCTAssertEqual(outcome, .rejected)
        XCTAssertEqual(shelf.view?.cards.map(\.id), ["a", "b"])
    }

    func testAnAnswerAfterAccessLossChangesNothing() {
        var shelf = BriefingShelf()
        shelf.show(deck("a", "b"), for: shelf.begin(runtimeOne), current: runtimeOne)

        let outcome = shelf.settle(
            BriefingActionAnswer(ok: true, view: deck("c")),
            action: .skip, cardId: "a", for: shelf.begin(runtimeOne), current: accessLost
        )

        XCTAssertEqual(outcome, .rejected)
        XCTAssertEqual(shelf.view?.cards.map(\.id), ["a", "b"])
    }

    func testAnUndoAfterARuntimeChangeIsRejected() {
        var shelf = BriefingShelf()
        shelf.show(deck("b"), for: shelf.begin(runtimeOne), current: runtimeOne)

        let outcome = shelf.settle(
            BriefingActionAnswer(ok: true), action: .undo, cardId: "a", for: shelf.begin(runtimeOne), current: runtimeTwo
        )

        XCTAssertEqual(outcome, .rejected)
    }

    func testAnAnswerDoneTakesTheCardOutOrReplacesTheDeck() {
        var shelf = BriefingShelf()
        shelf.show(deck("a", "b"), for: shelf.begin(runtimeOne), current: runtimeOne)

        XCTAssertEqual(
            shelf.settle(BriefingActionAnswer(ok: true), action: .skip, cardId: "a", for: shelf.begin(runtimeOne), current: runtimeOne),
            .applied
        )
        XCTAssertEqual(shelf.view?.cards.map(\.id), ["b"])

        XCTAssertEqual(
            shelf.settle(BriefingActionAnswer(ok: true, view: deck("c")), action: .accept, cardId: "b", for: shelf.begin(runtimeOne), current: runtimeOne),
            .applied
        )
        XCTAssertEqual(shelf.view?.cards.map(\.id), ["c"])
        XCTAssertEqual(
            shelf.settle(BriefingActionAnswer(ok: true), action: .undo, cardId: "c", for: shelf.begin(runtimeOne), current: runtimeOne),
            .reread
        )
    }

    func testARenderedCallbackKeepsItsBindingAfterTheBindingChanges() {
        var shelf = BriefingShelf()
        shelf.show(deck("a", "b"), for: shelf.begin(runtimeTwo), current: runtimeTwo)

        XCTAssertFalse(shelf.serves(shelf.begin(runtimeOne), current: runtimeTwo))
        XCTAssertTrue(shelf.serves(shelf.begin(runtimeTwo), current: runtimeTwo))
        XCTAssertNotEqual(runtimeOne.identity, runtimeTwo.identity)
        XCTAssertNotEqual(runtimeOne.identity, accessLost.identity)
        XCTAssertEqual(
            shelf.settle(
                BriefingActionAnswer(ok: true, view: deck("c")),
                action: .accept, cardId: "a", for: shelf.begin(runtimeOne), current: runtimeTwo
            ),
            .rejected
        )
        XCTAssertEqual(shelf.view?.cards.map(\.id), ["a", "b"])
        XCTAssertEqual(shelf.shownFor?.access, runtimeTwo)
    }

    func testARefusedActionIsABriefingRefusalNotAnUnpairing() async throws {
        BriefingStub.statusCode = 403
        BriefingStub.responseBody = Data(#"{"error":"Forbidden"}"#.utf8)
        do {
            _ = try await client.briefingAction(cardId: "card-email-1", action: .skip)
            XCTFail("a refusal must throw")
        } catch is BriefingRefused {
            XCTAssertFalse(APIError.status(code: 403, message: nil).isUnauthorized)
        }
        BriefingStub.statusCode = 401
        do {
            _ = try await client.briefingAction(cardId: "card-email-1", action: .skip)
            XCTFail("an unpaired answer must throw")
        } catch let error as APIError {
            XCTAssertTrue(error.isUnauthorized)
        }
    }

    func testABriefingRefusalClearsTheShelfAndRejectsLaterActions() {
        var shelf = BriefingShelf()
        let rendered = shelf.begin(runtimeOne)
        shelf.show(deck("a", "b", morningAt: 5_000), for: rendered, current: runtimeOne)

        XCTAssertTrue(shelf.refuse(rendered, current: runtimeOne))

        XCTAssertNil(shelf.view)
        XCTAssertNil(shelf.shownFor)
        XCTAssertNil(BriefingRules.notifyAt(shelf.view, now: Date(timeIntervalSince1970: 1)))
        XCTAssertFalse(shelf.serves(rendered, current: runtimeOne))
        XCTAssertEqual(
            shelf.settle(BriefingActionAnswer(ok: true), action: .undo, cardId: "a", for: rendered, current: runtimeOne),
            .rejected
        )
    }

    func testARefusalForARetiredBindingChangesNothing() {
        var shelf = BriefingShelf()
        let rendered = shelf.begin(runtimeTwo)
        shelf.show(deck("a"), for: rendered, current: runtimeTwo)

        XCTAssertFalse(shelf.refuse(shelf.begin(runtimeOne), current: runtimeTwo))

        XCTAssertEqual(shelf.view?.cards.map(\.id), ["a"])
        XCTAssertTrue(shelf.serves(rendered, current: runtimeTwo))
    }

    func testAReadThatFindsNoDeckEndsTheGenerationOfTheBrief() {
        var shelf = BriefingShelf()
        let rendered = shelf.begin(runtimeOne)
        shelf.show(deck("a"), for: rendered, current: runtimeOne)

        shelf.show(nil, for: rendered, current: runtimeOne)

        XCTAssertNil(shelf.view)
        XCTAssertFalse(shelf.serves(rendered, current: runtimeOne))
    }

    func testAReadThatStartedBeforeARefusalDoesNotRestoreTheDeck() {
        var shelf = BriefingShelf()
        let rendered = shelf.begin(runtimeOne)
        shelf.show(deck("a"), for: rendered, current: runtimeOne)
        let started = shelf.begin(runtimeOne)

        shelf.refuse(rendered, current: runtimeOne)
        let taken = shelf.show(deck("a", morningAt: 5_000), for: started, current: runtimeOne)

        XCTAssertFalse(taken)
        XCTAssertNil(shelf.view)
        XCTAssertNil(shelf.shownFor)
        XCTAssertNil(BriefingRules.notifyAt(shelf.view, now: Date(timeIntervalSince1970: 1)))
    }

    func testAReadStartedAfterTheRefusalRestoresTheDeckForTheNewRenderOnly() {
        var shelf = BriefingShelf()
        let old = shelf.begin(runtimeOne)
        shelf.show(deck("a", "b"), for: old, current: runtimeOne)
        shelf.refuse(old, current: runtimeOne)

        let started = shelf.begin(runtimeOne)
        XCTAssertTrue(shelf.show(deck("a", "b"), for: started, current: runtimeOne))

        XCTAssertEqual(shelf.shownFor, started)
        XCTAssertEqual(started.generation, old.generation + 1)
        XCTAssertNotEqual(started.identity, old.identity)
        XCTAssertFalse(shelf.serves(old, current: runtimeOne))
        XCTAssertTrue(shelf.serves(started, current: runtimeOne))
        XCTAssertEqual(
            shelf.settle(BriefingActionAnswer(ok: true), action: .skip, cardId: "a", for: old, current: runtimeOne),
            .rejected
        )
        XCTAssertEqual(
            shelf.settle(BriefingActionAnswer(ok: true), action: .skip, cardId: "a", for: started, current: runtimeOne),
            .applied
        )
        XCTAssertEqual(shelf.view?.cards.map(\.id), ["b"])
    }

    func testAnActionAnswerThatArrivesAfterARefusalIsDropped() {
        var shelf = BriefingShelf()
        let rendered = shelf.begin(runtimeOne)
        shelf.show(deck("a", "b"), for: rendered, current: runtimeOne)
        shelf.refuse(rendered, current: runtimeOne)

        let outcome = shelf.settle(
            BriefingActionAnswer(ok: true, view: deck("c", morningAt: 9_000)),
            action: .accept, cardId: "a", for: rendered, current: runtimeOne
        )

        XCTAssertEqual(outcome, .rejected)
        XCTAssertNil(shelf.view)
    }

    func testAClearEndsTheGenerationToo() {
        var shelf = BriefingShelf()
        let rendered = shelf.begin(runtimeOne)
        shelf.show(deck("a"), for: rendered, current: runtimeOne)

        shelf.clear()

        XCTAssertFalse(shelf.show(deck("a"), for: rendered, current: runtimeOne))
        XCTAssertNil(shelf.view)
    }

    func testACancelledReadStillDeliversTheRefusalButDropsALateDeck() {
        XCTAssertTrue(BriefingRules.appliesRead(nil, cancelled: true))
        XCTAssertFalse(BriefingRules.appliesRead(BriefingView(day: "d"), cancelled: true))
        XCTAssertTrue(BriefingRules.appliesRead(BriefingView(day: "d"), cancelled: false))
        XCTAssertTrue(BriefingRules.appliesRead(nil, cancelled: false))
    }

    func testACancelledRefusalClearsTheShelfOfTheCurrentBindingOnly() {
        var shelf = BriefingShelf()
        let started = shelf.begin(runtimeOne)
        shelf.show(deck("a"), for: started, current: runtimeOne)
        let reread = shelf.begin(runtimeOne)
        XCTAssertTrue(BriefingRules.appliesRead(nil, cancelled: true))

        XCTAssertTrue(shelf.show(nil, for: reread, current: runtimeOne))
        XCTAssertNil(shelf.view)

        let retired = shelf.begin(runtimeOne)
        XCTAssertFalse(shelf.show(nil, for: retired, current: runtimeTwo))
    }

    private let planA = MorningReminders.identifier(planId: "a")
    private let planB = MorningReminders.identifier(planId: "b")

    func testAReplacementTakesDownEveryMorningRequestExceptTheNewOne() {
        let pending = [planA, planB, "chat.thread.1"]

        XCTAssertEqual(MorningReminders.stale(pending, keep: planB), [planA])
    }

    func testNoPlanTakesDownEveryMorningRequest() {
        XCTAssertEqual(MorningReminders.stale([planA, planB, "other"], keep: nil), [planA, planB])
    }

    func testWithdrawalTakesDownOrphansAndTheLegacyRequest() {
        let found = [MorningReminders.identifierPrefix, planA, MorningReminders.identifier(planId: "orphan")]

        XCTAssertEqual(MorningReminders.stale(found, keep: nil), found)
    }

    func testANotificationOfAnotherKindIsNeverSelected() {
        let others = ["chat.1", "bot.seira.companion.morning-briefingX", "x.bot.seira.companion.morning-briefing", ""]

        XCTAssertEqual(MorningReminders.stale(others, keep: nil), [])
        XCTAssertFalse(MorningReminders.isMorning("bot.seira.companion.morning-briefingX"))
        XCTAssertTrue(MorningReminders.isMorning(planA))
        XCTAssertTrue(MorningReminders.isMorning(MorningReminders.identifierPrefix))
    }

    func testAReminderIsDeliveredOnlyForThePlanThatIsCurrent() {
        XCTAssertTrue(BriefingRules.shouldDeliver(planned: "b", carried: "b"))
        XCTAssertFalse(BriefingRules.shouldDeliver(planned: "b", carried: "a"))
        XCTAssertFalse(BriefingRules.shouldDeliver(planned: nil, carried: "b"))
        XCTAssertFalse(BriefingRules.shouldDeliver(planned: "b", carried: nil))
    }

    private final class PlanDisk {
        var id: String?
        func ledger(ids: [String] = []) -> MorningPlanLedger {
            var queue = ids
            return MorningPlanLedger(
                read: { self.id },
                write: { self.id = $0 },
                makeID: { queue.isEmpty ? UUID().uuidString : queue.removeFirst() }
            )
        }
    }

    func testAReplacementOfTheSameGenerationRefusesTheOldPlanId() {
        let ledger = PlanDisk().ledger()
        let first = ledger.begin()
        let second = ledger.begin()

        XCTAssertNil(first.retired)
        XCTAssertEqual(second.retired, first.id)
        XCTAssertNotEqual(first.id, second.id)
        XCTAssertFalse(ledger.isCurrent(first.id))
        XCTAssertTrue(ledger.isCurrent(second.id))
    }

    func testAPlanIdIsNeverReusedEvenWhenTheSourceRepeats() {
        let ledger = PlanDisk().ledger(ids: ["x", "x", "y"])

        XCTAssertEqual(ledger.begin().id, "x")
        XCTAssertEqual(ledger.begin().id, "y")
    }

    func testThePlanIdSurvivesAProcessRestart() {
        let disk = PlanDisk()
        let planned = disk.ledger().begin()

        let restarted = disk.ledger()

        XCTAssertEqual(restarted.current, planned.id)
        XCTAssertTrue(restarted.isCurrent(planned.id))
    }

    func testEndingThePlanRefusesItsReminderAndReturnsItsId() {
        let ledger = PlanDisk().ledger()
        let planned = ledger.begin()

        XCTAssertEqual(ledger.end(), planned.id)

        XCTAssertNil(ledger.current)
        XCTAssertFalse(ledger.isCurrent(planned.id))
        XCTAssertNil(ledger.end())
    }

    private final class FakeCenter: MorningNotificationCenter, @unchecked Sendable {
        var pending: [String] = []
        var delivered: [String] = []
        var holdAdds = false
        var deliverOnAdd = false
        var onPendingRead: (() -> Void)?
        private var held: [(String, () -> Void)] = []

        func pendingIdentifiers(_ completion: @escaping @Sendable ([String]) -> Void) {
            let snapshot = pending
            onPendingRead?()
            completion(snapshot)
        }

        func deliveredIdentifiers(_ completion: @escaping @Sendable ([String]) -> Void) { completion(delivered) }
        func removePending(_ identifiers: [String]) { pending.removeAll { identifiers.contains($0) } }
        func removeDelivered(_ identifiers: [String]) { delivered.removeAll { identifiers.contains($0) } }

        func add(identifier: String, planId: String, at date: Date, completion: @escaping @Sendable () -> Void) {
            if holdAdds { held.append((identifier, completion)) } else { land(identifier, completion) }
        }

        func completeAdds() {
            let waiting = held
            held = []
            for (identifier, completion) in waiting { land(identifier, completion) }
        }

        func deliverDue() {
            let due = pending.filter { $0.hasPrefix(MorningReminders.identifierPrefix) }
            removePending(due)
            delivered += due
        }

        private func land(_ identifier: String, _ completion: @escaping () -> Void) {
            pending.append(identifier)
            if deliverOnAdd { deliverDue() }
            completion()
        }
    }

    private func makePlanner(_ center: FakeCenter, ids: [String] = ["a", "b", "c"]) -> MorningReminderPlanner {
        MorningReminderPlanner(ledger: PlanDisk().ledger(ids: ids), center: center)
    }

    private let chat = "chat.thread.1"

    func testAMorningRequestThatFiresBetweenThePendingReadAndItsRemovalIsTakenDownByWithdraw() {
        let center = FakeCenter()
        let orphan = MorningReminders.identifier(planId: "orphan")
        center.pending = [orphan, chat]
        center.delivered = [chat]
        let planner = makePlanner(center)
        center.onPendingRead = { center.onPendingRead = nil; center.deliverDue() }

        planner.withdraw()

        XCTAssertEqual(center.pending, [chat])
        XCTAssertEqual(center.delivered, [chat])
    }

    func testAnAddThatCompletesAfterWithdrawIsRemovedFromBothQueues() {
        for deliver in [false, true] {
            let center = FakeCenter()
            center.holdAdds = true
            center.deliverOnAdd = deliver
            center.pending = [chat]
            let planner = makePlanner(center)
            planner.plan(at: Date())
            planner.withdraw()

            center.completeAdds()

            XCTAssertEqual(center.pending, [chat])
            XCTAssertEqual(center.delivered, [])
        }
    }

    func testAnAddThatCompletesAfterNoTimeIsLeftIsRemoved() {
        let center = FakeCenter()
        center.holdAdds = true
        let planner = makePlanner(center)
        planner.plan(at: Date())
        planner.plan(at: nil)

        center.completeAdds()

        XCTAssertEqual(center.pending, [])
    }

    func testAReplacementDropsTheOldReminderAndKeepsTheNewRequest() {
        let center = FakeCenter()
        let planner = makePlanner(center)
        planner.plan(at: Date())
        center.deliverDue()
        XCTAssertEqual(center.delivered, [planA])

        planner.plan(at: Date())

        XCTAssertEqual(center.pending, [planB])
        XCTAssertEqual(center.delivered, [])
    }

    func testNoTimeLeavesNoPendingRequestAndKeepsTheDeliveredReminderOfTheCurrentPlan() {
        let center = FakeCenter()
        center.pending = [chat, MorningReminders.identifierPrefix, MorningReminders.identifier(planId: "orphan")]
        center.delivered = [chat]
        let planner = makePlanner(center)
        planner.plan(at: Date())
        center.deliverDue()
        center.pending += [MorningReminders.identifierPrefix, MorningReminders.identifier(planId: "orphan")]

        planner.plan(at: nil)

        XCTAssertEqual(center.pending, [chat])
        XCTAssertEqual(center.delivered, [chat, planA])
        XCTAssertTrue(planner.isCurrent("a"))
    }

    func testNoTimeTakesDownTheRequestOfTheCurrentPlan() {
        let center = FakeCenter()
        let planner = makePlanner(center)
        planner.plan(at: Date())
        XCTAssertEqual(center.pending, [planA])

        planner.plan(at: nil)

        XCTAssertEqual(center.pending, [])
    }

    func testWithdrawTakesDownEveryMorningReminderAndNothingElse() {
        let center = FakeCenter()
        center.pending = [chat, MorningReminders.identifierPrefix, MorningReminders.identifier(planId: "orphan")]
        center.delivered = [chat, planB, "bot.seira.companion.morning-briefingX"]
        let planner = makePlanner(center)

        planner.withdraw()

        XCTAssertEqual(center.pending, [chat])
        XCTAssertEqual(center.delivered, [chat, "bot.seira.companion.morning-briefingX"])
    }

    func testANewPlanDuringWithdrawalKeepsItsOwnRequest() {
        let center = FakeCenter()
        let planner = makePlanner(center)
        planner.plan(at: Date())
        center.onPendingRead = { center.onPendingRead = nil; planner.plan(at: Date()) }

        planner.withdraw()

        XCTAssertEqual(center.pending, [planB])
    }

    func testOnlyTheCurrentPlanIsAcceptedForARoute() {
        let planner = makePlanner(FakeCenter())
        planner.plan(at: Date())
        planner.plan(at: Date())

        XCTAssertFalse(planner.isCurrent("a"))
        XCTAssertFalse(planner.isCurrent(nil))
        XCTAssertTrue(planner.isCurrent("b"))

        planner.withdraw()

        XCTAssertFalse(planner.isCurrent("b"))
        XCTAssertFalse(planner.isCurrent("a"))
    }
}

actor SentStates {
    private(set) var states: [PresenceState] = []
    func add(_ state: PresenceState) { states.append(state) }
}
