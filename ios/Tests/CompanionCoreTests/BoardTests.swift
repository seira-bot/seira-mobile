import Foundation
import XCTest
@testable import CompanionCore

private final class BoardStub: URLProtocol {
    static var statusCode = 200
    static var responseBody = Data()
    static var failure: URLError?
    static var capturedRequest: URLRequest?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.capturedRequest = request
        if let failure = Self.failure {
            client?.urlProtocol(self, didFailWithError: failure)
            return
        }
        let response = HTTPURLResponse(
            url: request.url!, statusCode: Self.statusCode, httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Self.responseBody)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

/// `board.json` and `board-empty.json` are the bodies that the server's own Board route gives for made-up work. The
/// refusals hold the words of the server's request check and of the companion's route list.
@MainActor
final class BoardTests: XCTestCase {
    private var session: URLSession!
    private var client: CompanionClient!
    private let binding = AccessBinding(runtime: RuntimeBinding(generation: 1, connectionID: "mac"), access: 0)

    override func setUp() async throws {
        BoardStub.statusCode = 200
        BoardStub.responseBody = Data()
        BoardStub.failure = nil
        BoardStub.capturedRequest = nil
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [BoardStub.self]
        session = URLSession(configuration: configuration)
        client = CompanionClient(
            connection: Connection(name: "Mac", host: "127.0.0.1", port: 8810),
            token: "paired-token",
            session: session
        )
    }

    override func tearDown() async throws {
        session.invalidateAndCancel()
        session = nil
        client = nil
    }

    private func fixture(_ name: String) throws -> Data {
        guard let url = Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures")
            ?? Bundle.module.url(forResource: name, withExtension: "json")
        else { throw CocoaError(.fileNoSuchFile) }
        return try Data(contentsOf: url)
    }

    private func answer(_ status: Int, _ name: String) throws {
        BoardStub.statusCode = status
        BoardStub.responseBody = try fixture(name)
        BoardStub.failure = nil
    }

    private func refresh(_ model: BoardModel, byPerson: Bool = false) async {
        let client = client!
        await model.refresh(for: binding, byPerson: byPerson, current: { self.binding }, read: { try await client.board() })
    }

    // MARK: - Decoding

    func testReadsTheBoardTheServerSends() async throws {
        try answer(200, "board")
        let view = try await client.board()

        let request = try XCTUnwrap(BoardStub.capturedRequest)
        XCTAssertEqual(request.httpMethod, "GET")
        XCTAssertEqual(request.url?.path, "/api/board")
        XCTAssertEqual(request.url?.query, "goals=1")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer paired-token")
        XCTAssertEqual(view.cards.count, 14)
        XCTAssertTrue(view.cards.allSatisfy { $0.state != nil }, "every state of the contract is known")

        let asked = try XCTUnwrap(view.cards.first { $0.id == "handoff:h4" })
        XCTAssertEqual(asked.column, .needsYou)
        XCTAssertEqual(asked.state, .needsInput)
        XCTAssertEqual(asked.title, "Book the meeting room")
        XCTAssertEqual(asked.botId, "bot-scout")
        XCTAssertEqual(asked.threadId, "thread-h4")
        XCTAssertEqual(asked.detail, "Morning or afternoon?")
        XCTAssertEqual(asked.updatedAt, 1_767_225_120_000)
    }

    func testEveryColumnKeepsTheOrderOfTheServer() throws {
        var state = BoardState()
        state.take(.view(try JSONDecoder().decode(BoardView.self, from: try fixture("board"))))

        XCTAssertEqual(BoardColumn.allCases, [.todo, .working, .needsYou, .done])
        XCTAssertEqual(state.cards(in: .todo).map(\.id), ["handoff:h1", "todo:td1", "todo:td3"])
        XCTAssertEqual(state.cards(in: .working).map(\.id), ["thread:thread-t1", "handoff:h2", "handoff:h3"])
        XCTAssertEqual(state.cards(in: .needsYou).map(\.id), ["handoff:h4", "thread:thread-t2", "handoff:h7", "todo:td2"])
        XCTAssertEqual(state.cards(in: .done).map(\.id), ["handoff:h5", "handoff:h6", "thread:thread-t3", "routine:r1"])
    }

    func testOnlyACardThatNeedsThePersonShowsItsDetail() throws {
        let cards = try JSONDecoder().decode(BoardView.self, from: try fixture("board")).cards
        let details = cards.filter { $0.detail != nil }.map(\.id)
        XCTAssertEqual(details, ["handoff:h4", "handoff:h7"], "a closed card keeps its old error on the wire")
        XCTAssertEqual(cards.first { $0.id == "handoff:h7" }?.detail, "The printer is offline.")
    }

    func testACardInAnUnknownColumnIsLeftOutAndAnUnknownStateStays() throws {
        let json = """
        {"cards":[
          {"id":"a","column":"later","state":"queued","title":"New column","botId":"b","updatedAt":2},
          {"id":"b","column":"working","state":"dreaming","title":"New state","botId":"b","updatedAt":1}
        ]}
        """
        let cards = try JSONDecoder().decode(BoardView.self, from: Data(json.utf8)).cards
        XCTAssertEqual(cards.map(\.id), ["b"])
        XCTAssertNil(cards[0].state)
    }

    func testABodyWithoutCardsIsNotReadAsAnEmptyBoard() async {
        BoardStub.responseBody = Data("{}".utf8)
        let model = BoardModel()
        await refresh(model)
        XCTAssertEqual(model.state(for: binding).problem, .failed)
        XCTAssertFalse(model.state(for: binding).isEmpty)
    }

    // MARK: - Goals

    private func goals(without id: String? = nil) throws -> BoardState {
        let view = try JSONDecoder().decode(BoardView.self, from: try fixture("board-goals"))
        return board(view.cards.filter { $0.id != id })
    }

    private func board(_ cards: [BoardCard]) -> BoardState {
        var state = BoardState()
        state.take(.view(BoardView(cards: cards)))
        return state
    }

    func testAGoalIsOneCardAndItsPartsAreNot() throws {
        let state = try goals()
        XCTAssertEqual(state.cards(in: .todo), [])
        XCTAssertEqual(state.cards(in: .needsYou).map(\.id), ["goal:t1", "goal:t2"])
        XCTAssertEqual(state.cards(in: .done).map(\.id), ["goal:t3"])
        XCTAssertEqual(state.count(in: .todo), 0)
        XCTAssertEqual(state.count(in: .done), 1)

        let trip = try XCTUnwrap(state.goal("goal:t1"))
        XCTAssertEqual(trip.title, "Plan the summer trip")
        XCTAssertEqual(state.progress(of: trip), BoardProgress(done: 1, total: 4))
        XCTAssertNil(state.goal("handoff:h1"))
    }

    func testEveryQuestionOfAGoalCountsInNeedsYou() throws {
        let state = try goals()
        XCTAssertEqual(state.needsYou(in: "goal:t1"), 2)
        XCTAssertEqual(state.needsYou(in: "goal:t2"), 1)
        XCTAssertEqual(state.needsYou(in: "goal:t3"), 0)
        XCTAssertEqual(state.count(in: .needsYou), 3)

        let alone = board([BoardCard(id: "g", column: .needsYou, isGoal: true)])
        XCTAssertEqual(alone.count(in: .needsYou), 1, "a goal that is shown counts, also without its parts")
    }

    func testThePartsThatNeedThePersonComeFirst() throws {
        XCTAssertEqual(try goals().parts(of: "goal:t1").map(\.id), ["handoff:h4", "handoff:h2", "handoff:h3", "handoff:h1"])

        func part(_ id: String, _ column: BoardColumn, at: Double, idle: Bool = false) -> BoardCard {
            BoardCard(id: id, column: column, updatedAt: at, parentCardId: "g", isIdle: idle)
        }
        let mixed = board([
            part("idle", .working, at: 9, idle: true), part("done", .done, at: 8),
            part("old", .working, at: 1), part("new", .working, at: 2),
            BoardCard(id: "g", column: .working, isGoal: true, parentCardId: "g")
        ])
        XCTAssertEqual(mixed.parts(of: "g").map(\.id), ["new", "old", "done", "idle"])
        XCTAssertEqual(mixed.cards(in: .working).map(\.id), ["g"], "a goal is never hidden as a part")
        XCTAssertEqual(mixed.progress(of: try XCTUnwrap(mixed.goal("g"))), BoardProgress(done: 1, total: 4))
    }

    func testAPartSaysItsQuestionElseTheNewestWords() throws {
        let state = try goals()
        let parts = state.parts(of: "goal:t1") + state.parts(of: "goal:t2")
        XCTAssertEqual(parts.map(\.words), [
            "Which week?", "Sea view or garden view?", nil, nil, "I will look at the albums next.", nil
        ])
    }

    func testOnlyAConversationWithoutProgressIsStuck() throws {
        XCTAssertEqual(try goals().cards?.filter(\.isStuck).map(\.id), ["thread:thread-t2"])
    }

    func testOnlyThePartsOfAGoalOfferAMove() throws {
        XCTAssertEqual(try offered("board-goals"), [
            "handoff:h4": .done, "handoff:h2": .done, "thread:thread-t2": .done
        ])
    }

    func testAComputerWithoutGoalsShowsEveryHandOff() throws {
        let cards = try JSONDecoder().decode(BoardView.self, from: try fixture("board")).cards
        let state = board(cards)
        for column in BoardColumn.allCases {
            let expected = cards.filter { $0.column == column }
            XCTAssertEqual(state.cards(in: column), expected)
            XCTAssertEqual(state.count(in: column), expected.count)
        }
    }

    func testAPartWhoseGoalIsMissingShowsAsItsOwnCard() throws {
        let state = try goals(without: "goal:t1")
        XCTAssertEqual(state.cards(in: .todo).map(\.id), ["handoff:h3"])
        XCTAssertEqual(state.cards(in: .needsYou).map(\.id), ["handoff:h4", "handoff:h2", "goal:t2"])
        XCTAssertEqual(state.count(in: .needsYou), 3)
        XCTAssertEqual(state.cards(in: .done).map(\.id), ["goal:t3", "handoff:h1"])
    }

    func testOddGoalFieldsDoNotDropTheCard() throws {
        let json = """
        {"cards":[{"id":"g","kind":"goal","column":"working","children":"many","stuck":"yes","idle":[],
          "statusLine":{},"parentCardId":7}]}
        """
        let cards = try JSONDecoder().decode(BoardView.self, from: Data(json.utf8)).cards
        XCTAssertEqual(cards, [BoardCard(id: "g", column: .working, isGoal: true)])
    }

    // MARK: - What the Inbox shows

    func testTheBoardIsHiddenUntilTheFirstAnswer() {
        XCTAssertFalse(BoardState().isOffered)
    }

    func testAnEmptyBoardStaysVisible() async throws {
        try answer(200, "board-empty")
        let model = BoardModel()
        await refresh(model)
        XCTAssertTrue(model.state(for: binding).isOffered)
        XCTAssertTrue(model.state(for: binding).isEmpty)
        XCTAssertNil(model.state(for: binding).problem)
    }

    func testAComputerWithoutTheRouteHidesTheBoard() async throws {
        let model = BoardModel()
        try answer(200, "board")
        await refresh(model)
        try answer(404, "board-no-route")
        await refresh(model)
        XCTAssertFalse(model.state(for: binding).isOffered)

        BoardStub.failure = URLError(.cannotConnectToHost)
        await refresh(model)
        XCTAssertFalse(model.state(for: binding).isOffered, "a lost connection does not bring the Board back")
    }

    func testAnOlderServerThatAsksAClientForTheAdminScopeHidesTheBoard() async throws {
        try answer(403, "board-admin-only")
        let model = BoardModel()
        await refresh(model)
        XCTAssertFalse(model.state(for: binding).isOffered)
    }

    func testNoPermissionShowsInPlaceAndDropsTheCards() async throws {
        let model = BoardModel()
        try answer(200, "board")
        await refresh(model)
        try answer(403, "board-no-permission")
        await refresh(model)
        XCTAssertTrue(model.state(for: binding).isOffered)
        XCTAssertEqual(model.state(for: binding).problem, .refused)
        XCTAssertNil(model.state(for: binding).cards)
    }

    func testANetworkErrorShowsInPlaceAndKeepsTheCards() async throws {
        let model = BoardModel()
        BoardStub.failure = URLError(.cannotConnectToHost)
        await refresh(model)
        XCTAssertTrue(model.state(for: binding).isOffered)
        XCTAssertEqual(model.state(for: binding).problem, .failed)

        try answer(200, "board")
        await refresh(model)
        XCTAssertNil(model.state(for: binding).problem)

        BoardStub.failure = URLError(.networkConnectionLost)
        await refresh(model)
        XCTAssertEqual(model.state(for: binding).problem, .failed)
        XCTAssertEqual(model.state(for: binding).cards?.count, 14)
    }

    // MARK: - One computer at a time

    func testAnotherComputerNeverShowsTheCardsOfTheLastOne() async throws {
        let model = BoardModel()
        try answer(200, "board")
        await refresh(model)
        let other = AccessBinding(runtime: RuntimeBinding(generation: 2, connectionID: "pro"), access: 0)
        XCTAssertFalse(model.state(for: other).isOffered)
        XCTAssertFalse(model.state(for: nil).isOffered)
    }

    func testAnAnswerThatArrivesAfterTheComputerChangedIsDropped() async {
        let model = BoardModel()
        await model.refresh(for: binding, current: { nil }, read: { BoardView(cards: []) })
        XCTAssertFalse(model.state(for: binding).isOffered)
    }

    // MARK: - What a tap opens

    func testATapOpensOnlyAThreadThePhoneLists() throws {
        let bot = try JSONDecoder().decode(Bot.self, from: Data(#"""
        {"id":"bot-scout","threadId":"thread-h4","name":"Scout","title":"","description":"",
         "notifications":true,"color":"green","unread":false,"pinned":false,"createdAt":1,
         "modelSelection":{"instanceId":"codex","model":"gpt-5"},
         "tasks":[{"threadId":"thread-h4","title":"Book the meeting room","createdAt":1}]}
        """#.utf8))
        var state = CompanionState()
        state.bots = [bot]
        let cards = try JSONDecoder().decode(BoardView.self, from: try fixture("board")).cards
        let opens = cards.compactMap { card in card.target(in: state).map { (card.id, $0) } }

        XCTAssertEqual(opens.map(\.0), ["handoff:h4"])
        XCTAssertEqual(opens.first?.1, NotificationTarget(botId: "bot-scout", threadId: "thread-h4"))
    }

    func testAClosedCardNamesWhoClosedIt() throws {
        let cards = try JSONDecoder().decode(BoardView.self, from: try fixture("board")).cards
        let state = CompanionState()
        XCTAssertEqual(cards.first { $0.id == "handoff:h5" }?.closerName(in: state), "Ada")
        XCTAssertNil(cards.first { $0.id == "thread:thread-t3" }?.closerName(in: state))
        let byBot = BoardCard(id: "x", column: .done, state: .closed, closedBy: BoardCloser(kind: "bot", botId: "gone"))
        XCTAssertNil(byBot.closerName(in: state))
    }

    // MARK: - Moves

    private func offered(_ name: String) throws -> [String: BoardColumn] {
        let cards = try JSONDecoder().decode(BoardView.self, from: fixture(name)).cards
        return Dictionary(uniqueKeysWithValues: cards.compactMap { card in card.move.map { (card.id, $0) } })
    }

    private func checkMoves(_ model: BoardModel) async {
        let client = client!
        await model.checkMoves(for: binding, current: { binding }) { try await client.askBoardMoveRoute() }
    }

    /// A model with the full Board of `board.json`, on a computer that lets a phone move cards.
    private func movableBoard() async throws -> BoardModel {
        let model = BoardModel()
        try answer(200, "board")
        await refresh(model)
        try answer(400, "board-move-empty-body")
        await checkMoves(model)
        return model
    }

    /// Moves the card and returns how often the Board was read again.
    private func move(_ id: String, in model: BoardModel) async throws -> Int {
        let client = client!
        let card = try XCTUnwrap(model.state(for: binding).cards?.first { $0.id == id })
        var reads = 0
        await model.move(
            card, for: binding, current: { binding },
            send: { try await client.moveBoardCard($0, to: $1) },
            reread: { reads += 1 }
        )
        return reads
    }

    private func sentBody() throws -> [String: String] {
        let request = try XCTUnwrap(BoardStub.capturedRequest)
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.path, "/api/board/move")
        var data = request.httpBody ?? Data()
        if let stream = request.httpBodyStream {
            stream.open()
            defer { stream.close() }
            var buffer = [UInt8](repeating: 0, count: 1_024)
            while case let count = stream.read(&buffer, maxLength: buffer.count), count > 0 {
                data.append(contentsOf: buffer.prefix(count))
            }
        }
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: String])
    }

    func testEachCardOffersOnlyTheMoveTheServerAccepts() throws {
        XCTAssertEqual(try offered("board"), [
            "todo:td3": .working, "handoff:h4": .done, "thread:thread-t2": .done, "handoff:h7": .done, "todo:td2": .done
        ])
        XCTAssertEqual(try offered("board-todos"), ["todo:td3": .working, "todo:td4": .todo])
    }

    func testATodoOfAnAutomationOnlyMovesToDone() {
        func move(from column: BoardColumn) -> BoardColumn? {
            BoardCard(
                id: "todo:1", column: column, state: .open, title: "Digest", botId: "bot", isTodo: true, routineId: "r1"
            ).move
        }
        XCTAssertNil(move(from: .todo))
        XCTAssertNil(move(from: .working))
        XCTAssertNil(move(from: .done))
        XCTAssertEqual(move(from: .needsYou), .done)
    }

    func testMovesAreOfferedOnceTheComputerKnowsTheRoute() async throws {
        let model = BoardModel()
        try answer(200, "board")
        await refresh(model)
        let card = try XCTUnwrap(model.state(for: binding).cards?.first { $0.id == "todo:td3" })
        XCTAssertNil(model.moves(for: binding).target(of: card))

        try answer(400, "board-move-empty-body")
        await checkMoves(model)
        XCTAssertEqual(try sentBody(), [:])
        XCTAssertEqual(model.moves(for: binding).target(of: card), .working)

        BoardStub.capturedRequest = nil
        await checkMoves(model)
        XCTAssertNil(BoardStub.capturedRequest, "the route is asked about once")
    }

    func testAComputerWithoutTheMoveRouteKeepsTheBoardReadable() async throws {
        let adminOnly = Data(#"{"error":"forbidden: this session lacks the admin scope"}"#.utf8)
        for (status, body) in [(404, try fixture("board-move-no-route")), (403, adminOnly)] {
            let model = try await movableBoard()
            model.forgetMoveCheck()
            BoardStub.statusCode = status
            BoardStub.responseBody = body
            await checkMoves(model)
            XCTAssertFalse(model.moves(for: binding).isOffered)
            XCTAssertEqual(model.state(for: binding).cards?.count, 14)
            XCTAssertNil(model.state(for: binding).problem)
        }
    }

    func testAnUnclearAnswerIsAskedAboutAgain() async throws {
        let model = BoardModel()
        try answer(200, "board")
        await refresh(model)
        BoardStub.statusCode = 502
        BoardStub.responseBody = Data()
        await checkMoves(model)
        XCTAssertFalse(model.moves(for: binding).isOffered)

        try answer(400, "board-move-empty-body")
        await checkMoves(model)
        XCTAssertTrue(model.moves(for: binding).isOffered)
    }

    func testAMoveSendsTheCardAndReadsTheBoardAgain() async throws {
        let model = try await movableBoard()
        BoardStub.statusCode = 200
        BoardStub.responseBody = Data(#"{"ok":true}"#.utf8)
        let reads = try await move("todo:td3", in: model)
        XCTAssertEqual(try sentBody(), ["cardId": "todo:td3", "column": "working"])
        XCTAssertEqual(reads, 1)
    }

    func testARefusedMoveKeepsTheCardAndShowsTheReason() async throws {
        let model = try await movableBoard()
        try answer(409, "board-move-refused")
        let reads = try await move("todo:td3", in: model)
        XCTAssertEqual(reads, 0)
        var card = try XCTUnwrap(model.state(for: binding).cards?.first { $0.id == "todo:td3" })
        let moves = model.moves(for: binding)
        XCTAssertEqual(moves.failure(of: card)?.reason, "only a todo in To do can start")
        XCTAssertFalse(moves.isMoving(card))
        card.column = .working
        XCTAssertNil(moves.failure(of: card), "a card that moved since then shows no old failure")
    }

    /// The reason of the failed move that the card shows.
    private func shownReason(_ model: BoardModel, _ id: String = "todo:td3") throws -> String? {
        let card = try XCTUnwrap(model.state(for: binding).cards?.first { $0.id == id })
        return model.moves(for: binding).failure(of: card)?.reason
    }

    private func boardWithARefusedMove() async throws -> BoardModel {
        let model = try await movableBoard()
        try answer(409, "board-move-refused")
        _ = try await move("todo:td3", in: model)
        XCTAssertNotNil(try shownReason(model))
        return model
    }

    func testAReadThatThePersonAskedForRemovesOldFailures() async throws {
        let model = try await boardWithARefusedMove()
        try answer(200, "board")
        await refresh(model, byPerson: true)
        XCTAssertNil(try shownReason(model))
        XCTAssertTrue(model.moves(for: binding).isOffered)
    }

    func testAReadThatTheAppStartsKeepsAFailure() async throws {
        let model = try await boardWithARefusedMove()
        try answer(200, "board")
        await refresh(model)
        XCTAssertNotNil(try shownReason(model))
    }

    func testAReadThatFailsKeepsAFailure() async throws {
        let model = try await boardWithARefusedMove()
        BoardStub.failure = URLError(.notConnectedToInternet)
        await refresh(model, byPerson: true)
        XCTAssertEqual(model.state(for: binding).problem, .failed)
        XCTAssertNotNil(try shownReason(model))
    }

    func testAMoveThatFailsDuringTheReadKeepsItsMessage() async throws {
        // Another card, and the same card again: only the message from before the read goes.
        for id in ["handoff:h4", "todo:td3"] {
            let model = try await boardWithARefusedMove()
            try answer(200, "board")
            let view = try await client.board()
            try answer(409, "board-move-refused")
            await model.refresh(for: binding, byPerson: true, current: { self.binding }) {
                _ = try await self.move(id, in: model)
                return view
            }
            XCTAssertNotNil(try shownReason(model, id), id)
            if id != "todo:td3" { XCTAssertNil(try shownReason(model)) }
        }
    }

    func testALostConnectionShowsAFailureWithoutAReason() async throws {
        let model = try await movableBoard()
        BoardStub.failure = URLError(.notConnectedToInternet)
        _ = try await move("todo:td3", in: model)
        let card = try XCTUnwrap(model.state(for: binding).cards?.first { $0.id == "todo:td3" })
        let failure = try XCTUnwrap(model.moves(for: binding).failure(of: card))
        XCTAssertNil(failure.reason)
    }

    func testAMoveOfACardThatIsGoneReadsTheBoardAgain() async throws {
        let model = try await movableBoard()
        try answer(404, "board-move-card-gone")
        let reads = try await move("todo:td3", in: model)
        XCTAssertEqual(reads, 1)
        let card = try XCTUnwrap(model.state(for: binding).cards?.first { $0.id == "todo:td3" })
        XCTAssertNil(model.moves(for: binding).failure(of: card))
        XCTAssertTrue(model.moves(for: binding).isOffered)
    }

    func testAMoveThatFindsNoRouteTakesTheMenusAway() async throws {
        let model = try await movableBoard()
        try answer(404, "board-move-no-route")
        let reads = try await move("todo:td3", in: model)
        XCTAssertEqual(reads, 0)
        XCTAssertFalse(model.moves(for: binding).isOffered)
        XCTAssertEqual(model.state(for: binding).cards?.count, 14)
    }

    func testAnotherComputerOffersNoMovesAndGetsNone() async throws {
        let model = try await movableBoard()
        let other = AccessBinding(runtime: RuntimeBinding(generation: 2, connectionID: "other"), access: 0)
        XCTAssertFalse(model.moves(for: other).isOffered)

        let card = try XCTUnwrap(model.state(for: binding).cards?.first { $0.id == "todo:td3" })
        var sent = false
        await model.move(card, for: binding, current: { other }, send: { _, _ in sent = true }, reread: {})
        XCTAssertFalse(sent)
    }
}
