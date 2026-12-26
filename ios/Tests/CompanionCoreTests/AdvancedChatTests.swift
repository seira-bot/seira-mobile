import Foundation
import XCTest
@testable import CompanionCore

private final class AdvancedRequestStub: URLProtocol {
    static var capturedRequest: URLRequest?
    static var capturedBody: Data?
    static var reply = "{}"
    static var status = 202

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.capturedRequest = request
        Self.capturedBody = Self.readBody(from: request)
        let response = HTTPURLResponse(
            url: request.url!,
            statusCode: Self.status,
            httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(Self.reply.utf8))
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
}

final class AdvancedChatTests: XCTestCase {
    private var session: URLSession!
    private var client: CompanionClient!

    override func setUp() {
        super.setUp()
        AdvancedRequestStub.capturedRequest = nil
        AdvancedRequestStub.capturedBody = nil
        AdvancedRequestStub.reply = "{}"
        AdvancedRequestStub.status = 202
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [AdvancedRequestStub.self]
        session = URLSession(configuration: configuration)
        client = CompanionClient(
            connection: Connection(name: "Test", host: "127.0.0.1", port: 8810),
            token: "paired-token",
            session: session
        )
    }

    override func tearDown() {
        session?.invalidateAndCancel()
        session = nil
        client = nil
        super.tearDown()
    }

    private func sentBody() throws -> [String: Any] {
        let body = try XCTUnwrap(AdvancedRequestStub.capturedBody)
        return try XCTUnwrap(JSONSerialization.jsonObject(with: body) as? [String: Any])
    }

    private func bot() -> Bot {
        Bot(
            id: "b", threadId: "t", name: "Ada", title: "", description: "", notifications: true,
            color: "blue", unread: false, modelSelection: ModelSelection(instanceId: "i", model: "m"), createdAt: 1
        )
    }

    private func room(dm: Bool = false) -> Room {
        var room = Room(
            id: "r", threadId: "rt", name: "Channel", memberIds: [],
            defaultResponder: GroupResponder(kind: "all"), bulletin: "", unread: false, createdAt: 1,
            tasks: []
        )
        room.dm = dm
        return room
    }

    private func task(_ json: String) throws -> BotTask {
        try JSONDecoder().decode(BotTask.self, from: Data(json.utf8))
    }

    private func card(allowSession: Bool?, tool: String? = "Bash") -> OptionCard {
        var card = OptionCard(title: "Run a command?", subtitle: "git status", options: ["Allow", "Deny"])
        card.requestId = "r1"
        card.requestType = "permission"
        card.tool = tool
        card.allowSession = allowSession
        return card
    }

    // MARK: Approval

    func testAlwaysIsSentOnlyWithAllowAndOnlyWhenAsked() async throws {
        try await client.respond(threadId: "t", requestId: "r1", behavior: "allow", always: true)
        XCTAssertEqual(try sentBody()["always"] as? Bool, true)

        try await client.respond(threadId: "t", requestId: "r1", behavior: "allow")
        XCTAssertNil(try sentBody()["always"])

        try await client.respond(threadId: "t", requestId: "r1", behavior: "deny", always: true)
        XCTAssertNil(try sentBody()["always"])
    }

    func testTheSessionButtonShowsOnlyInAdvancedModeOnACardThatAllowsIt() {
        XCTAssertTrue(card(allowSession: true).offersSessionAllow(advancedMode: true))
        XCTAssertFalse(card(allowSession: true).offersSessionAllow(advancedMode: false))
        XCTAssertFalse(card(allowSession: false).offersSessionAllow(advancedMode: true))
        XCTAssertFalse(card(allowSession: nil).offersSessionAllow(advancedMode: true))
        XCTAssertFalse(card(allowSession: true, tool: nil).offersSessionAllow(advancedMode: true))
    }

    func testAnAnsweredCardNoLongerOffersTheSessionButton() {
        var answered = card(allowSession: true)
        answered.answered = "allow"
        XCTAssertFalse(answered.offersSessionAllow(advancedMode: true))
    }

    func testAllowSessionDecodesFromTheCard() throws {
        let json = #"{"title":"t","subtitle":"s","options":["Allow","Deny"],"requestId":"r","tool":"Bash","allowSession":true}"#
        let decoded = try JSONDecoder().decode(OptionCard.self, from: Data(json.utf8))
        XCTAssertEqual(decoded.allowSession, true)
    }

    // MARK: Compact

    func testCompactPostsTheThread() async throws {
        try await client.compact(botId: "b", threadId: "thread-1")
        XCTAssertEqual(AdvancedRequestStub.capturedRequest?.url?.path, "/api/bots/b/compact")
        XCTAssertEqual(AdvancedRequestStub.capturedRequest?.httpMethod, "POST")
        XCTAssertEqual(try sentBody()["threadId"] as? String, "thread-1")
    }

    func testContextAndFreshStartUseOnlyTheSelectedThread() async throws {
        AdvancedRequestStub.status = 200
        AdvancedRequestStub.reply = #"{"threadId":"t2","breakdown":{"tokens":790,"window":1000,"autoCompact":true,"categories":[{"id":"free_space","kind":"free","tokens":160},{"id":"compact_buffer","kind":"buffer","tokens":50},{"id":"messages","kind":"used","tokens":590},{"id":"skills","kind":"used","tokens":10},{"id":"system_prompt","kind":"used","tokens":40},{"id":"system_tools","kind":"used","tokens":15},{"id":"custom_agents","kind":"used","tokens":20},{"id":"mcp_tools","kind":"used","tokens":5},{"id":"mcp_instructions","kind":"used","tokens":10},{"id":"memory_files","kind":"used","tokens":10},{"id":"unknown","kind":"used","tokens":90}],"messages":{"toolCalls":3,"toolResults":99,"attachments":4,"assistant":280,"user":204}}}"#
        let report = try await client.contextReport(botId: "b", threadId: "t2")
        XCTAssertNil(report.leafId)
        let breakdown = try XCTUnwrap(report.breakdown)
        XCTAssertEqual(breakdown.percent, 79)
        XCTAssertEqual(breakdown.autoCompact, true)
        XCTAssertEqual(breakdown.rows.map(\.id), ContextRowID.allCases)
        XCTAssertEqual(breakdown.rows.map(\.tokens), [40, 10, 30, 30, 102, 488, 90, 50, 160])
        XCTAssertEqual(breakdown.rows.first { $0.id == .toolCalls }?.percent, 10.2)
        XCTAssertEqual(AdvancedRequestStub.capturedRequest?.url?.path, "/api/bots/b/context")
        XCTAssertEqual(AdvancedRequestStub.capturedRequest?.httpMethod, "POST")
        XCTAssertEqual(try sentBody() as? [String: String], ["threadId": "t2"])
        AdvancedRequestStub.reply = #"{"threadId":"t2","breakdown":null}"#
        let supported = try await client.contextReport(botId: "b", threadId: "t2")
        XCTAssertNil(supported.breakdown)
        AdvancedRequestStub.reply = #"{"ok":true,"threadId":"t2","message":null}"#
        try await client.startFresh(botId: "b", threadId: "t2", leafId: "m1")
        XCTAssertEqual(AdvancedRequestStub.capturedRequest?.url?.path, "/api/bots/b/start-fresh")
        XCTAssertEqual(AdvancedRequestStub.capturedRequest?.httpMethod, "POST")
        XCTAssertEqual(try sentBody() as? [String: String], ["threadId": "t2", "leafId": "m1"])
    }

    func testCapturedContextSuppliesTheLeafForFreshStart() async throws {
        func reply(_ name: String) throws -> String {
            let url = try XCTUnwrap(Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures"))
            return try String(contentsOf: url, encoding: .utf8)
        }
        AdvancedRequestStub.status = 200
        AdvancedRequestStub.reply = try reply("context")
        let report = try await client.contextReport(botId: "b", threadId: "fixture-thread-1")
        let leaf = try XCTUnwrap(report.leafId)
        XCTAssertEqual(leaf, "fixture-leaf-2")
        let breakdown = try XCTUnwrap(report.breakdown)
        XCTAssertEqual(breakdown.percent, 5)
        XCTAssertEqual(breakdown.autoCompact, false)
        XCTAssertEqual(breakdown.rows.map(\.tokens), [150, 350, 9500])
        AdvancedRequestStub.status = 409
        AdvancedRequestStub.reply = "{}"
        do {
            try await client.startFresh(botId: "b", threadId: report.threadId, leafId: "old-leaf")
            XCTFail("The server refused the stale confirmation.")
        } catch APIError.status(code: 409, message: _) {}
        AdvancedRequestStub.status = 200
        AdvancedRequestStub.reply = try reply("start-fresh")
        try await client.startFresh(botId: "b", threadId: report.threadId, leafId: leaf)
        XCTAssertEqual(try sentBody() as? [String: String], ["threadId": report.threadId, "leafId": leaf])
    }

    func testContextRequiresTheOriginalEndpoint() async throws {
        AdvancedRequestStub.status = 307
        AdvancedRequestStub.reply = #"{"threadId":"t2","breakdown":null}"#
        do {
            _ = try await client.contextReport(botId: "b", threadId: "t2")
            XCTFail("A redirect cannot supply the context.")
        } catch APIError.status(code: 307, message: _) {}
    }

    func testContextRejectsAnotherThreadAndOlderHosts() async {
        AdvancedRequestStub.reply = #"{"threadId":"t2","breakdown":null}"#
        do {
            _ = try await client.contextReport(botId: "b", threadId: "wrong")
            XCTFail("Another thread supplied the breakdown.")
        } catch {}
        AdvancedRequestStub.reply = #"{"ok":true,"threadId":"t2","message":null}"#
        do {
            try await client.startFresh(botId: "b", threadId: "wrong", leafId: "m1")
            XCTFail("Another thread confirmed the request.")
        } catch {}
        AdvancedRequestStub.status = 404
        do {
            _ = try await client.contextReport(botId: "b", threadId: "t2")
            XCTFail("The computer does not support this route.")
        } catch {}
        AdvancedRequestStub.status = 409
        do {
            try await client.startFresh(botId: "b", threadId: "t2", leafId: "m1")
            XCTFail("The computer refused the request.")
        } catch {}
    }

    func testContextRowsNeverEstimateOrDoubleCountTokens() throws {
        let limited = try JSONDecoder().decode(ContextBreakdown.self, from: Data(#"{"tokens":5,"window":100,"categories":[{"id":"messages","kind":"used","tokens":5}],"messages":{"toolCalls":2,"toolResults":99}}"#.utf8))
        XCTAssertEqual(limited.rows.map(\.id), [.toolCalls])
        XCTAssertEqual(limited.rows.map(\.tokens), [5])
        let empty = try JSONDecoder().decode(ContextBreakdown.self, from: Data(#"{"tokens":0,"window":100,"categories":[{"id":"free_space","kind":"free","tokens":100}]}"#.utf8))
        XCTAssertTrue(empty.rows.isEmpty)
    }

    func testContextActionsFollowTheVisibleBranch() throws {
        let message = try JSONDecoder().decode(Message.self, from: Data(#"{"id":"m","role":"bot","kind":"text","at":0}"#.utf8))
        let divider = try JSONDecoder().decode(Message.self, from: Data(#"{"id":"d","role":"bot","kind":"compaction","at":1,"compaction":{"summary":"","tokensBefore":0,"fresh":true}}"#.utf8))
        var summary = divider
        summary.compaction = Compaction(summary: "Summary", tokensBefore: 7)
        func state(_ messages: [Message], busy: Bool = false) -> ContextTarget {
            ContextTarget(botId: "bot", threadId: "selected", busy: busy, messages: messages)
        }
        XCTAssertFalse(state([]).canStartFresh)
        XCTAssertFalse(state([message], busy: true).canStartFresh)
        XCTAssertFalse(state([message, divider]).canStartFresh)
        XCTAssertFalse(state([message, summary]).canCompact)
        XCTAssertTrue(state([message, summary]).canStartFresh)
        XCTAssertTrue(state([divider, message]).canCompact)
        XCTAssertTrue(state([message]).canStartFresh)
        XCTAssertTrue(state([message]).confirmsLeaf("m"))
        XCTAssertFalse(state([message]).confirmsLeaf("other"))
        XCTAssertFalse(state([message]).confirmsLeaf(nil))
    }

    // MARK: Menu and chips

    func testAdvancedOffLeavesTheOneOneZeroMenuAndNoChips() {
        let meter = ContextMeter(percent: 42, tokens: 84_000, window: 200_000)
        for chat in [Chat.bot(bot()), Chat.room(room())] {
            XCTAssertEqual(ChatMenuRules.items(chat), ChatMenuRules.items(chat, advanced: false))
            XCTAssertEqual(
                ChatAdvanced.tools(chat, advanced: false, learnAllowed: true, goalRunning: false, context: meter),
                []
            )
        }
        let advancedOnly: Set<ChatMenuItem> = [.rename, .copyMarkdown, .downloadMarkdown, .activity]
        XCTAssertTrue(ChatMenuRules.items(.bot(bot())).allSatisfy { !advancedOnly.contains($0) })
    }

    func testAdvancedOnAddsFourRowsToABotChat() {
        let chat = Chat.bot(bot())
        XCTAssertEqual(
            ChatMenuRules.items(chat, advanced: true),
            ChatMenuRules.items(chat) + [.rename, .copyMarkdown, .downloadMarkdown, .activity]
        )
    }

    func testAGroupGetsOnlyTheRowsThatWorkForAGroup() {
        let chat = Chat.room(room())
        XCTAssertEqual(
            ChatMenuRules.items(chat, advanced: true),
            ChatMenuRules.items(chat) + [.copyMarkdown, .downloadMarkdown]
        )
    }

    func testTheChipsFollowTheGatesTheGoalAndTheContextNumbers() {
        let bot = Chat.bot(bot())
        let meter = ContextMeter(percent: 42, tokens: 84_000, window: 200_000)
        XCTAssertEqual(
            ChatAdvanced.tools(bot, advanced: true, learnAllowed: true, goalRunning: false, context: meter),
            [.teach, .goal, .context]
        )
        XCTAssertEqual(
            ChatAdvanced.tools(bot, advanced: true, learnAllowed: false, goalRunning: false, context: nil),
            [.goal]
        )
        XCTAssertEqual(
            ChatAdvanced.tools(bot, advanced: true, learnAllowed: false, goalRunning: true, context: meter),
            [.context]
        )
        XCTAssertEqual(
            ChatAdvanced.tools(.room(room()), advanced: true, learnAllowed: false, goalRunning: false, context: meter),
            [.goal]
        )
        XCTAssertEqual(
            ChatAdvanced.tools(.room(room(dm: true)), advanced: true, learnAllowed: false, goalRunning: false, context: meter),
            []
        )
    }

    // MARK: + sheet tools

    func testThePlusSheetToolsKeepTheirOrder() {
        let bot = Chat.bot(bot())
        XCTAssertEqual(
            ChatAdvanced.plusTools(bot, advanced: true, learnAllowed: true, goalRunning: false).map(\.tool),
            [.goal, .teach, .approval, .callMode]
        )
        XCTAssertEqual(ChatAdvanced.plusTools(bot, advanced: false, learnAllowed: true, goalRunning: false), [])
    }

    func testWorksOnComesBeforeTheApprovalLevelInADirectChatOfAdvancedModeOnly() {
        func tools(_ chat: Chat, advanced: Bool = true) -> [PlusTool] {
            ChatAdvanced.plusTools(
                chat, advanced: advanced, learnAllowed: true, goalRunning: false, worksOn: true
            ).map(\.tool)
        }
        XCTAssertEqual(tools(.bot(bot())), [.goal, .teach, .worksOn, .approval, .callMode])
        XCTAssertEqual(tools(.room(room())), [.goal, .teach])
        XCTAssertEqual(tools(.bot(bot()), advanced: false), [])
    }

    func testTeachWaitsForTheGateAndARunningGoalGreysOutTheGoalRow() {
        let rows = ChatAdvanced.plusTools(.bot(bot()), advanced: true, learnAllowed: false, goalRunning: true)
        XCTAssertEqual(rows, [
            PlusToolRow(tool: .goal, enabled: false), PlusToolRow(tool: .approval), PlusToolRow(tool: .callMode),
        ])
    }

    func testAGroupGetsTheGoalButNoApprovalLevelAndADirectMessageGetsNeither() {
        XCTAssertEqual(
            ChatAdvanced.plusTools(.room(room()), advanced: true, learnAllowed: false, goalRunning: false).map(\.tool),
            [.goal]
        )
        XCTAssertEqual(
            ChatAdvanced.plusTools(.room(room(dm: true)), advanced: true, learnAllowed: false, goalRunning: false),
            []
        )
    }

    func testTeachEnginesAreTheBotsOwnOrEachKnownMembersOwn() {
        let ada = bot()
        var group = room()
        group.memberIds = ["b", "gone"]
        XCTAssertEqual(ChatAdvanced.teachEngines(.bot(ada), bots: []), ["i"])
        XCTAssertEqual(ChatAdvanced.teachEngines(.room(group), bots: [ada]), ["i"])
    }

    // MARK: Context meter

    func testTheMeterNeedsBothTokensAndAWindow() throws {
        let full = try task(#"{"threadId":"t","title":"A","createdAt":1,"usage":{"input":900,"output":100,"turns":3,"context":{"tokens":84000,"window":200000}}}"#)
        XCTAssertEqual(ChatAdvanced.contextMeter(full), ContextMeter(percent: 42, tokens: 84_000, window: 200_000))

        let noWindow = try task(#"{"threadId":"t","title":"A","createdAt":1,"usage":{"input":900,"output":100,"turns":3,"context":{"tokens":84000}}}"#)
        XCTAssertNil(ChatAdvanced.contextMeter(noWindow))

        let zeroWindow = try task(#"{"threadId":"t","title":"A","createdAt":1,"usage":{"turns":3,"context":{"tokens":5,"window":0}}}"#)
        XCTAssertNil(ChatAdvanced.contextMeter(zeroWindow))

        let none = try task(#"{"threadId":"t","title":"A","createdAt":1}"#)
        XCTAssertNil(ChatAdvanced.contextMeter(none))
        XCTAssertNil(ChatAdvanced.contextMeter(nil))

        let over = try task(#"{"threadId":"t","title":"A","createdAt":1,"usage":{"turns":1,"context":{"tokens":300000,"window":200000}}}"#)
        XCTAssertEqual(ChatAdvanced.contextMeter(over)?.percent, 100)
    }

    // MARK: Small pure helpers

    func testCountsReadShort() {
        XCTAssertEqual(ChatAdvanced.compactCount(850), "850")
        XCTAssertEqual(ChatAdvanced.compactCount(1_500), "1.5k")
        XCTAssertEqual(ChatAdvanced.compactCount(2_000), "2k")
        XCTAssertEqual(ChatAdvanced.compactCount(12_400), "12k")
        XCTAssertEqual(ChatAdvanced.compactCount(200_000), "200k")
        XCTAssertEqual(ChatAdvanced.compactCount(1_200_000), "1.2M")
    }

    func testAChipWritesItsCommandFirstAndKeepsTheTypedWords() {
        XCTAssertEqual(ChatAdvanced.insertion(draft: "", command: "/learn "), "/learn ")
        XCTAssertEqual(ChatAdvanced.insertion(draft: "ship it", command: "/goal "), "/goal ship it")
        XCTAssertEqual(ChatAdvanced.insertion(draft: "/goal ship it", command: "/goal "), "/goal ship it")
    }

    func testADownloadedFileIsNamedFromTheThreadTitle() {
        XCTAssertEqual(ChatAdvanced.markdownFileName("Weekly summary"), "Weekly-summary.md")
        XCTAssertEqual(ChatAdvanced.markdownFileName("  "), "conversation.md")
        XCTAssertEqual(ChatAdvanced.markdownFileName(nil), "conversation.md")
        XCTAssertEqual(ChatAdvanced.markdownFileName("../a/b"), "a-b.md")
    }

    func testARenameIsTrimmedAndCutToEightyCharacters() {
        XCTAssertEqual(ChatAdvanced.renameTitle("  Plan "), "Plan")
        XCTAssertEqual(ChatAdvanced.renameTitle(String(repeating: "x", count: 200)).count, 80)
        XCTAssertFalse(ChatAdvanced.canSaveRename("   "))
        XCTAssertTrue(ChatAdvanced.canSaveRename("Plan"))
    }
}
