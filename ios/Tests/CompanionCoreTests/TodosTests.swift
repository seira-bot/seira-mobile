import Foundation
import XCTest
@testable import CompanionCore

private final class TodoStub: URLProtocol {
    static var statusCode = 200
    static var responseBody = Data()
    static var capturedRequest: URLRequest?
    static var capturedBody: Data?
    static var failure: URLError?
    /// Answers a POST with a redirect to a page that a GET gets with 200.
    static var redirects = false

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.capturedRequest = request
        Self.capturedBody = request.httpBody ?? request.httpBodyStream.map(Self.read)
        if let failure = Self.failure {
            client?.urlProtocol(self, didFailWithError: failure)
            return
        }
        if Self.redirects, request.httpMethod == "POST" {
            let page = URL(string: "http://127.0.0.1:8810/login")!
            let response = HTTPURLResponse(
                url: request.url!, statusCode: 302, httpVersion: "HTTP/1.1", headerFields: ["Location": page.absoluteString]
            )!
            client?.urlProtocol(self, wasRedirectedTo: URLRequest(url: page), redirectResponse: response)
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocolDidFinishLoading(self)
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

    private static func read(_ stream: InputStream) -> Data {
        stream.open()
        defer { stream.close() }
        var data = Data()
        var buffer = [UInt8](repeating: 0, count: 4096)
        while true {
            let count = stream.read(&buffer, maxLength: buffer.count)
            guard count > 0 else { return data }
            data.append(contentsOf: buffer.prefix(count))
        }
    }
}

/// `todo-*.json` and `board-todo-added.json` are the bodies that the server's own routes give for made-up work.
@MainActor
final class TodosTests: XCTestCase {
    private let stamps = TodoDraft(title: "Buy **stamps**", botId: "bot-scout", note: "Ten of them")
    private let air = AccessBinding(runtime: RuntimeBinding(generation: 1, connectionID: "air"), access: 0)
    private let pro = AccessBinding(runtime: RuntimeBinding(generation: 2, connectionID: "pro"), access: 0)
    private var served: AccessBinding?
    private var model: TodoModel!
    private var urlSession: URLSession!
    private var client: CompanionClient!
    private var sent: [TodoDraft] = []
    private var boardReads = 0

    override func setUp() async throws {
        served = air
        model = TodoModel()
        sent = []
        boardReads = 0
        TodoStub.statusCode = 200
        TodoStub.responseBody = Data()
        TodoStub.capturedRequest = nil
        TodoStub.capturedBody = nil
        TodoStub.failure = nil
        TodoStub.redirects = false
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [TodoStub.self]
        urlSession = URLSession(configuration: configuration)
        client = CompanionClient(
            connection: Connection(name: "Mac", host: "127.0.0.1", port: 8810), token: "paired-token", session: urlSession
        )
    }

    override func tearDown() async throws {
        urlSession.invalidateAndCancel()
        urlSession = nil
        client = nil
        model = nil
    }

    private func fixture(_ name: String) throws -> Data {
        guard let url = Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures")
            ?? Bundle.module.url(forResource: name, withExtension: "json")
        else { throw CocoaError(.fileNoSuchFile) }
        return try Data(contentsOf: url)
    }

    private func board(_ name: String) throws -> BoardView {
        try JSONDecoder().decode(BoardView.self, from: fixture(name))
    }

    private func bot(_ id: String, chief: Bool = false, access: String? = nil) -> Bot {
        var bot = Bot(
            id: id, threadId: "t-\(id)", name: id, title: "", description: "", notifications: true,
            color: "blue", unread: false, modelSelection: ModelSelection(instanceId: "i", model: "m"), createdAt: 1
        )
        bot.chiefOfStaff = chief
        bot.yourAccess = access
        return bot
    }

    private func check(_ status: Int, _ name: String) async throws {
        TodoStub.statusCode = status
        TodoStub.responseBody = try fixture(name)
        TodoStub.capturedRequest = nil
        let client = client!
        await model.check(for: served, current: { self.served }) { try await client.askTodoRoute() }
    }

    /// Adds `draft`; the request ends with `error`, and the Board that is read next is `board`.
    private func add(
        _ draft: TodoDraft? = nil, known: Set<String> = [], error: Error? = nil, board: BoardView? = nil
    ) async -> TodoAdd {
        await model.add(
            draft ?? stamps, for: air, known: known, current: { self.served },
            send: { todo in
                self.sent.append(todo)
                if let error { throw error }
            },
            readBoard: {
                self.boardReads += 1
                return board
            }
        )
        return model.add(for: air)
    }

    private func checkLost(_ board: BoardView?) async -> TodoAdd {
        await model.checkLost(for: air, current: { self.served }) { board }
        return model.add(for: air)
    }

    private func isUnclear(_ add: TodoAdd) -> Bool {
        if case .unclear = add { return true }
        return false
    }

    // MARK: - Rules

    func testTheChiefIsFirstThenTheBotUsedLastThenTheFirst() {
        let scout = bot("scout"), chief = bot("chief", chief: true), atlas = bot("atlas")
        XCTAssertEqual(Todos.defaultBot([scout, chief, atlas], lastUsed: "atlas")?.id, "chief")
        XCTAssertEqual(Todos.defaultBot([scout, atlas], lastUsed: "atlas")?.id, "atlas")
        XCTAssertEqual(Todos.defaultBot([scout, atlas], lastUsed: "gone")?.id, "scout")
        XCTAssertEqual(Todos.defaultBot([scout, atlas], lastUsed: nil)?.id, "scout")
        XCTAssertNil(Todos.defaultBot([], lastUsed: "atlas"))
        XCTAssertEqual(Todos.bots([scout, chief, atlas]).map(\.id), ["chief", "scout", "atlas"])
    }

    func testOnlyBotsThatThePersonMayChatWithAreOffered() {
        var hidden = bot("hidden"), moved = bot("moved"), stayed = bot("edit", access: "edit")
        hidden.hidden = true
        moved.movedTo = .object([:])
        stayed.movedTo = .null
        let all = [
            bot("old-server"), bot("none", access: "none"), bot("view", chief: true, access: "view"),
            bot("chat", access: "chat"), stayed, hidden, moved,
        ]
        XCTAssertEqual(Todos.bots(all).map(\.id), ["old-server", "chat", "edit"])
    }

    func testTheLimitsAreThoseOfTheServer() {
        func text(_ count: Int) -> String { String(repeating: "x", count: count) }
        XCTAssertFalse(Todos.canAdd(title: "  ", note: ""))
        XCTAssertTrue(Todos.canAdd(title: " \(text(120)) ", note: text(2_000)))
        XCTAssertFalse(Todos.canAdd(title: text(121), note: ""))
        XCTAssertFalse(Todos.canAdd(title: "x", note: text(2_001)))
        XCTAssertEqual(Todos.length("🙂"), 2, "the server counts UTF-16 units")
    }

    // MARK: - The question

    func testAComputerWithTheRouteIsAskedOnceAndNothingIsAdded() async throws {
        XCTAssertFalse(model.isOffered(for: air))
        try await check(400, "todo-empty-body")
        XCTAssertEqual(TodoStub.capturedRequest?.httpMethod, "POST")
        XCTAssertEqual(TodoStub.capturedRequest?.url?.path, "/api/todos")
        XCTAssertEqual(TodoStub.capturedBody, Data("{}".utf8))
        XCTAssertTrue(model.isOffered(for: air))
        XCTAssertFalse(model.isOffered(for: pro))
        XCTAssertFalse(model.isOffered(for: nil))

        try await check(404, "todo-no-route")
        XCTAssertNil(TodoStub.capturedRequest, "one question is enough")
        model.forgetCheck()
        XCTAssertTrue(model.isOffered(for: air), "the button stays until the new answer")
        try await check(404, "todo-no-route")
        XCTAssertFalse(model.isOffered(for: air))
    }

    func testAComputerWithoutTheRouteIsAClearAnswer() async throws {
        for (name, code) in [("todo-no-route", 404), ("board-admin-only", 403), ("board-no-permission", 403)] {
            model = TodoModel()
            try await check(code, name)
            XCTAssertFalse(model.isOffered(for: air), name)
            try await check(400, "todo-empty-body")
            XCTAssertNil(TodoStub.capturedRequest, name)
        }
    }

    func testAnUnclearAnswerToTheQuestionIsAskedAgain() async throws {
        try await check(502, "todo-empty-body")
        XCTAssertFalse(model.isOffered(for: air))
        try await check(400, "todo-empty-body")
        XCTAssertTrue(model.isOffered(for: air))
    }

    // MARK: - Adding

    func testTheRequestHoldsOneTodoAndLeavesAnEmptyNoteOut() async throws {
        TodoStub.responseBody = try fixture("todo-added")
        try await client.addTodo(stamps)
        let body = try XCTUnwrap(TodoStub.capturedBody)
        XCTAssertEqual(
            try JSONSerialization.jsonObject(with: body) as? NSDictionary,
            ["todos": [["title": "Buy **stamps**", "note": "Ten of them", "botId": "bot-scout"]]]
        )
        try await client.addTodo(TodoDraft(title: "Buy stamps", botId: "bot-scout"))
        let short = try XCTUnwrap(TodoStub.capturedBody)
        XCTAssertEqual(
            try JSONSerialization.jsonObject(with: short) as? NSDictionary,
            ["todos": [["title": "Buy stamps", "botId": "bot-scout"]]]
        )
    }

    func testAPageOfAProxyIsNotAnAddedTodo() async throws {
        func outcome() async -> TodoAdd? {
            do {
                try await client.addTodo(stamps)
                return .added
            } catch {
                return TodoAdd(error: error)
            }
        }
        TodoStub.responseBody = Data("<html>Sign in</html>".utf8)
        let page = await outcome()
        XCTAssertNil(page)
        TodoStub.responseBody = Data(#"{"todos":[]}"#.utf8)
        let empty = await outcome()
        XCTAssertNil(empty)
        TodoStub.responseBody = try fixture("todo-added")
        let added = await outcome()
        XCTAssertEqual(added, .added)
        TodoStub.redirects = true
        let redirected = await outcome()
        XCTAssertNil(redirected, "a redirect is not followed")
        TodoStub.redirects = false
        TodoStub.failure = URLError(.cannotConnectToHost)
        let offline = await outcome()
        XCTAssertEqual(offline, .offline)
    }

    func testAnAddedTodoIsSentOnceAndTheBoardIsReadAgain() async {
        let ended = await add(TodoDraft(title: "  Buy **stamps** ", botId: "bot-scout", note: " Ten of them\n"))
        XCTAssertEqual(ended, .added)
        XCTAssertEqual(sent, [stamps])
        XCTAssertEqual(boardReads, 1)
        _ = await add()
        XCTAssertEqual(sent.count, 1, "an added todo is not sent again")
        model.forgetAdd()
        XCTAssertEqual(model.add(for: air), .idle)
    }

    func testASecondTapWhileTheRequestRunsSendsNothing() async {
        await model.add(stamps, for: air, known: [], current: { self.served }, send: { todo in
            self.sent.append(todo)
            self.model.forgetAdd()
            _ = await self.add()
        }, readBoard: { nil })
        XCTAssertEqual(sent.count, 1)
        XCTAssertEqual(model.add(for: air), .added)
    }

    func testARefusedTodoSaysWhyAndCanBeSentAgain() async throws {
        TodoStub.statusCode = 403
        TodoStub.responseBody = try fixture("todo-refused")
        var refusal: Error?
        do { try await client.addTodo(stamps) } catch { refusal = error }
        let ended = await add(error: refusal)
        XCTAssertEqual(ended, .refused(reason: "You cannot give work to this bot."))
        XCTAssertEqual(boardReads, 0)
        let again = await add(TodoDraft(title: "Buy stamps", botId: "bot-atlas"))
        XCTAssertEqual(again, .added)
    }

    func testAComputerThatLostTheRouteHidesTheButton() async throws {
        try await check(400, "todo-empty-body")
        let ended = await add(error: APIError.status(code: 404, message: "no route: POST /api/todos"))
        XCTAssertEqual(ended, .noRoute)
        XCTAssertFalse(model.isOffered(for: air))
    }

    func testAComputerThatCannotBeReachedAddedNothing() async {
        for code in [URLError.Code.cannotConnectToHost, .cannotFindHost] {
            let ended = await add(error: URLError(code))
            XCTAssertEqual(ended, .offline)
            XCTAssertTrue(ended.canSend)
        }
        XCTAssertEqual(boardReads, 0)
    }

    // MARK: - A lost answer

    func testALostAnswerIsNotSentAgainWhenTheBoardHasTheTodo() async throws {
        let after = try board("board-todo-added")
        let lost: [Error] = [
            URLError(.networkConnectionLost), URLError(.timedOut), URLError(.notConnectedToInternet),
            APIError.status(code: 503, message: nil), APIError.status(code: 408, message: nil),
        ]
        for error in lost {
            model = TodoModel()
            sent = []
            let ended = await add(error: error, board: after)
            XCTAssertEqual(ended, .added, "\(error)")
            XCTAssertEqual(sent.count, 1)
        }
    }

    func testALostAnswerWithoutTheTodoOnTheBoardCanBeSentAgain() async throws {
        let same = try board("board-todo-added")
        let known = Set(same.cards.map(\.id))
        let ended = await add(known: known, error: URLError(.timedOut), board: same)
        XCTAssertEqual(ended, .notAdded, "the same todo from before does not count")
        XCTAssertTrue(ended.canSend)
        let other = await add(
            TodoDraft(title: "Buy stamps", botId: "bot-atlas"), error: URLError(.timedOut), board: same
        )
        XCTAssertEqual(other, .notAdded, "a todo of another bot does not count")
    }

    func testALostAnswerWithoutABoardIsNeverSentAgainBeforeTheBoardIsRead() async throws {
        let ended = await add(error: URLError(.timedOut))
        XCTAssertTrue(isUnclear(ended))
        _ = await add()
        XCTAssertEqual(sent.count, 1)

        let still = await checkLost(nil)
        XCTAssertTrue(isUnclear(still))
        model.forgetAdd()
        XCTAssertTrue(isUnclear(model.add(for: air)), "a new sheet does not skip the Board")
        let found = await checkLost(try board("board-todo-added"))
        XCTAssertEqual(found, .added)
        XCTAssertEqual(sent.count, 1)
    }

    func testATodoFromBeforeDoesNotCountInALaterCheckEither() async throws {
        let same = try board("board-todo-added")
        _ = await add(known: Set(same.cards.map(\.id)), error: URLError(.timedOut))
        let ended = await checkLost(same)
        XCTAssertEqual(ended, .notAdded)
    }

    func testOnlyATodoWithTheSameWordsCounts() throws {
        var card = try XCTUnwrap(board("board-todo-added").cards.first)
        XCTAssertTrue(card.isFor(stamps))
        card.title = "🎉"
        XCTAssertTrue(card.isFor(TodoDraft(title: "**🎉** ", botId: "bot-scout")))
        XCTAssertFalse(card.isFor(TodoDraft(title: "👍", botId: "bot-scout")))
        card.isTodo = false
        XCTAssertFalse(card.isFor(TodoDraft(title: "🎉", botId: "bot-scout")))
    }

    func testANewComputerIsAskedAgainAndStartsClean() async throws {
        try await check(400, "todo-empty-body")
        _ = await add(error: URLError(.timedOut))
        served = pro
        try await check(502, "todo-empty-body")
        XCTAssertNotNil(TodoStub.capturedRequest)
        XCTAssertFalse(model.isOffered(for: pro))
        XCTAssertEqual(model.add(for: pro), .idle)
        XCTAssertEqual(model.add(for: air), .idle)
    }

    func testTheAccessToABotComesFromTheServer() throws {
        let json = #"{"id":"b","threadId":"t","name":"Ada","title":"","description":"","notifications":true,"color":"blue","#
            + #""unread":false,"createdAt":1,"modelSelection":{"instanceId":"i","model":"m"},"yourAccess":"view"}"#
        XCTAssertEqual(try JSONDecoder().decode(Bot.self, from: Data(json.utf8)).yourAccess, "view")
    }

    func testARefreshGivesTheBoardThatItRead() async throws {
        let read = try board("board-todo-added")
        let boards = BoardModel()
        let newer = BoardView(cards: [])
        let older = await boards.refresh(for: air, current: { self.served }, read: {
            await boards.refresh(for: self.air, current: { self.served }, read: { newer })
            return read
        })
        XCTAssertEqual(older, read, "also when a newer read replaced it")
        XCTAssertEqual(boards.state(for: air).cards, [])
        let failed = await boards.refresh(for: air, current: { self.served }, read: { throw URLError(.timedOut) })
        XCTAssertNil(failed)
    }

    func testAnAnswerForAComputerThatThePhoneLeftIsDropped() async {
        await model.add(stamps, for: air, known: [], current: { self.served }, send: { _ in
            self.served = self.pro
            throw APIError.status(code: 403, message: "You cannot give work to this bot.")
        }, readBoard: {
            XCTFail("the Board of the new computer is not read")
            return nil
        })
        XCTAssertEqual(model.add(for: pro), .idle)
        XCTAssertFalse(model.isOffered(for: pro))

        _ = await add()
        XCTAssertEqual(sent, [], "a sheet of the old computer sends nothing to the new one")
    }
}
