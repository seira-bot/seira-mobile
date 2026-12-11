import Foundation
import XCTest
@testable import CompanionCore

private final class TaskSuggestionStub: URLProtocol {
    static var status = 200
    static var body = Data("{}".utf8)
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
        client?.urlProtocol(self, didLoad: Self.body)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

/// `task-suggestions.json` is a capture from the computer (seira `capture-companion-fixtures.mjs`).
final class TaskSuggestionClientTests: XCTestCase {
    private var session: URLSession!
    private var client: CompanionClient!

    override func setUp() {
        super.setUp()
        TaskSuggestionStub.status = 200
        TaskSuggestionStub.body = Data("{}".utf8)
        TaskSuggestionStub.capturedRequest = nil
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [TaskSuggestionStub.self]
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

    private func capture(_ name: String) throws -> (status: Int, body: Data) {
        guard let url = Bundle.module.url(forResource: "task-suggestions", withExtension: "json", subdirectory: "Fixtures")
            ?? Bundle.module.url(forResource: "task-suggestions", withExtension: "json")
        else { throw CocoaError(.fileNoSuchFile) }
        let fixture = try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any] ?? [:]
        let entry = try XCTUnwrap(fixture[name] as? [String: Any], name)
        let status = try XCTUnwrap(entry["status"] as? Int, name)
        return (status, try JSONSerialization.data(withJSONObject: try XCTUnwrap(entry["body"])))
    }

    private func answer(_ name: String) throws {
        let captured = try capture(name)
        TaskSuggestionStub.status = captured.status
        TaskSuggestionStub.body = captured.body
    }

    private func ask(_ action: TaskSuggestionAction) async throws -> Message {
        try await client.taskSuggestion(
            botId: "scout", threadId: "thread-1", messageId: "fixture-id-1", suggestionId: "s1", action: action
        )
    }

    func testAnAnswerIsTheChangedLine() async throws {
        try answer("hide")
        let line = try await ask(.hide)
        XCTAssertEqual(TaskSuggestions.card(line)?.suggestions.first?.state, .hidden)

        let request = try XCTUnwrap(TaskSuggestionStub.capturedRequest)
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.path, "/api/bots/scout/task-suggestions")
    }

    func testAConflictCarriesTheCardAsTheComputerHasIt() async throws {
        try answer("startAgain")
        XCTAssertEqual(TaskSuggestionStub.status, 409)
        do {
            _ = try await ask(.start)
            XCTFail("A conflict must throw")
        } catch let conflict as TaskSuggestionConflict {
            XCTAssertEqual(conflict.current.id, "fixture-id-1")
            XCTAssertEqual(TaskSuggestions.card(conflict.current)?.suggestions.first?.state, .started)
        }
    }

    func testAConflictWithoutALineIsAnOrdinaryError() async throws {
        TaskSuggestionStub.status = 409
        TaskSuggestionStub.body = Data(#"{"error": "This suggestion changed."}"#.utf8)
        do {
            _ = try await ask(.start)
            XCTFail("A 409 must throw")
        } catch let APIError.status(code, message) {
            XCTAssertEqual(code, 409)
            XCTAssertEqual(message, "This suggestion changed.")
        }
    }

    func testAMissingSuggestionIsTheComputersError() async throws {
        try answer("unknown")
        do {
            _ = try await ask(.hide)
            XCTFail("A 404 must throw")
        } catch let APIError.status(code, message) {
            XCTAssertEqual(code, 404)
            XCTAssertEqual(message, "This suggestion is no longer here.")
        }
    }

    func testABotIdThatIsNotARouteIsRefused() async throws {
        do {
            _ = try await client.taskSuggestion(
                botId: "../x", threadId: "thread-1", messageId: "m", suggestionId: "s1", action: .hide
            )
            XCTFail("A bad bot id must throw")
        } catch APIError.badURL {
        }
        XCTAssertNil(TaskSuggestionStub.capturedRequest)
    }
}

final class TaskSuggestionDeckRulesTests: XCTestCase {
    private func entry(_ id: String, _ state: TaskSuggestionState) -> TaskSuggestion {
        TaskSuggestion(id: id, title: "Task \(id)", description: nil, icon: TaskSuggestions.defaultIcon, state: state)
    }

    private var card: TaskSuggestionsCard {
        TaskSuggestionsCard(intro: nil, suggestions: [
            entry("a", .open), entry("b", .hidden), entry("c", .open), entry("d", .started), entry("e", .hidden),
        ])
    }

    func testTheDeckIsTheOpenEntriesNotBeingChanged() {
        XCTAssertEqual(TaskSuggestionDeckRules.deck(card, busy: []).map(\.id), ["a", "c"])
        XCTAssertEqual(TaskSuggestionDeckRules.deck(card, busy: ["a"]).map(\.id), ["c"])
    }

    func testOnlyEntriesHiddenInThisViewOfferUndo() {
        XCTAssertEqual(TaskSuggestionDeckRules.undoable(card, hiddenHere: ["b"], busy: []).map(\.id), ["b"])
        XCTAssertEqual(TaskSuggestionDeckRules.undoable(card, hiddenHere: ["b"], busy: ["b"]).map(\.id), [])
        XCTAssertEqual(TaskSuggestionDeckRules.undoable(card, hiddenHere: ["a"], busy: []).map(\.id), [])
    }

    func testStartedEntriesAreListed() {
        XCTAssertEqual(TaskSuggestionDeckRules.started(card).map(\.id), ["d"])
    }

    func testASwipeRightStartsAndASwipeLeftHides() {
        XCTAssertEqual(TaskSuggestionDeckRules.action(swipedRight: true), .start)
        XCTAssertEqual(TaskSuggestionDeckRules.action(swipedRight: false), .hide)
    }

    func testACardWithOnlyEntriesHiddenElsewhereDrawsNothing() {
        let hidden = TaskSuggestionsCard(intro: nil, suggestions: [entry("a", .hidden)])
        XCTAssertFalse(TaskSuggestionDeckRules.drawsAnything(hidden, hiddenHere: []))
        XCTAssertTrue(TaskSuggestionDeckRules.drawsAnything(hidden, hiddenHere: ["a"]))
        XCTAssertTrue(TaskSuggestionDeckRules.drawsAnything(card, hiddenHere: []))
    }

    func testHideAddsShowRemovesAndStartKeepsTheUndoRows() {
        XCTAssertEqual(TaskSuggestionDeckRules.hiddenHere([], after: .hide, on: "a"), ["a"])
        XCTAssertEqual(TaskSuggestionDeckRules.hiddenHere(["a"], after: .show, on: "a"), [])
        XCTAssertEqual(TaskSuggestionDeckRules.hiddenHere(["b"], after: .start, on: "a"), ["b"])
    }
}
