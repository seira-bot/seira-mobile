import Foundation
import XCTest
@testable import CompanionCore

private final class RoomSendStub: URLProtocol {
    static var capturedRequest: URLRequest?
    static var capturedBody: Data?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.capturedRequest = request
        Self.capturedBody = Self.readBody(from: request)
        let response = HTTPURLResponse(
            url: request.url!, statusCode: 200, httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data("{}".utf8))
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
            if count <= 0 { break }
            data.append(buffer, count: count)
        }
        return data
    }
}

final class RoomThreadsTests: XCTestCase {
    private func decode(_ json: String) throws -> Message {
        try JSONDecoder().decode(Message.self, from: Data(json.utf8))
    }

    private func line(_ id: String, root: String? = nil, alsoInRoom: Bool? = nil, replies: Int? = nil) -> Message {
        var message = Message(id: id, role: .user, kind: .text, at: 1)
        message.text = "line \(id)"
        message.threadRootId = root
        message.alsoInRoom = alsoInRoom
        message.replyCount = replies
        return message
    }

    // MARK: - Decoding

    func testDecodesAThreadRootWithItsReplyCount() throws {
        let message = try decode("""
        {"id":"m_root","role":"bot","kind":"text","at":1767225600000,"text":"Plan for Friday","replyCount":3,
         "from":{"botId":"bot_a","name":"Ada","color":"#5B8DEF"}}
        """)
        XCTAssertEqual(message.replyCount, 3)
        XCTAssertNil(message.threadRootId)
        XCTAssertNil(message.alsoInRoom)
    }

    func testDecodesAThreadReplyAndItsRoomCopy() throws {
        let reply = try decode("""
        {"id":"m_reply","role":"user","kind":"text","at":1767225601000,"text":"Sounds good","threadRootId":"m_root"}
        """)
        XCTAssertEqual(reply.threadRootId, "m_root")
        XCTAssertNil(reply.replyCount)
        XCTAssertNil(reply.alsoInRoom)

        let copy = try decode("""
        {"id":"m_copy","role":"user","kind":"text","at":1767225602000,"text":"Shipping it","threadRootId":"m_root","alsoInRoom":true}
        """)
        XCTAssertEqual(copy.threadRootId, "m_root")
        XCTAssertEqual(copy.alsoInRoom, true)
    }

    func testAnOlderComputerWithoutThreadFieldsStillDecodes() throws {
        let message = try decode("""
        {"id":"m_old","role":"user","kind":"text","at":1767225600000,"text":"Hello"}
        """)
        XCTAssertNil(message.threadRootId)
        XCTAssertNil(message.replyCount)
        XCTAssertNil(message.alsoInRoom)
        XCTAssertTrue(RoomThreads.shownInRoom(message))
        XCTAssertEqual(RoomThreads.replyCount(of: message, loaded: [:]), 0)
    }

    func testDecodesThreadFieldsInARoomPage() throws {
        let page = try JSONDecoder().decode(ThreadPage.self, from: Data("""
        {"messages":[
          {"id":"m_root","role":"user","kind":"text","at":1,"text":"Who takes the release?","replyCount":2},
          {"id":"m_r1","role":"bot","kind":"text","at":2,"text":"I can.","threadRootId":"m_root"},
          {"id":"m_r2","role":"user","kind":"text","at":3,"text":"Thanks","threadRootId":"m_root","alsoInRoom":true}
        ],"hasMore":false}
        """.utf8))
        XCTAssertEqual(page.messages.map(\.threadRootId), [nil, "m_root", "m_root"])
        XCTAssertEqual(page.messages.map(\.replyCount), [2, nil, nil])
        XCTAssertEqual(RoomThreads.roomLines(page.messages).map(\.id), ["m_root", "m_r2"])
    }

    // MARK: - Rules

    func testTheRoomHidesThreadRepliesButKeepsRoomCopies() {
        let messages = [line("root", replies: 2), line("reply", root: "root"), line("copy", root: "root", alsoInRoom: true)]
        XCTAssertEqual(RoomThreads.roomLines(messages).map(\.id), ["root", "copy"])
    }

    func testRoomLinesWithoutThreadsIsTheSameArray() {
        let messages = [line("a"), line("b")]
        XCTAssertEqual(RoomThreads.roomLines(messages), messages)
    }

    func testThePillCountsTheLargerOfServerAndLoadedReplies() {
        let root = line("root", replies: 2)
        let loaded = RoomThreads.loadedReplies([root, line("r1", root: "root"), line("r2", root: "root"), line("r3", root: "root")])
        XCTAssertEqual(loaded, ["root": 3])
        XCTAssertEqual(RoomThreads.replyCount(of: root, loaded: loaded), 3)
        XCTAssertEqual(RoomThreads.replyCount(of: root, loaded: [:]), 2)
        XCTAssertEqual(RoomThreads.replyCount(of: line("plain"), loaded: loaded), 0)
    }

    func testThreadLinesAreTheRootAndItsRepliesInOrder() {
        let messages = [line("root"), line("other"), line("r1", root: "root"), line("x", root: "elsewhere"), line("r2", root: "root")]
        let thread = RoomThreads.lines(rootId: "root", in: messages)
        XCTAssertEqual(thread.root?.id, "root")
        XCTAssertEqual(thread.replies.map(\.id), ["r1", "r2"])
        XCTAssertNil(RoomThreads.lines(rootId: "gone", in: messages).root)
    }

    func testAReplyInThreadJoinsTheRootOfTheThreadItIsIn() {
        XCTAssertEqual(RoomThreads.rootId(for: line("root")), "root")
        XCTAssertEqual(RoomThreads.rootId(for: line("copy", root: "root", alsoInRoom: true)), "root")
    }

    func testOnlyLinesWithWordsCanStartAThread() {
        XCTAssertTrue(RoomThreads.canReplyInThread(line("a")))
        var blank = line("blank")
        blank.text = "  \n"
        XCTAssertFalse(RoomThreads.canReplyInThread(blank))
        var activity = line("tool")
        activity.kind = .activity
        XCTAssertFalse(RoomThreads.canReplyInThread(activity))
    }

    func testAWidgetMessageCanStartAThread() throws {
        let message = try decode("""
        {"id":"m_card","role":"bot","kind":"widget","at":1767225600000,"text":"Pick a day"}
        """)
        XCTAssertEqual(message.kind, .widget)
        XCTAssertEqual(
            RoomThreads.replyAction(for: message, hasThreads: true, hasText: true), .thread(rootId: "m_card")
        )
        XCTAssertEqual(previewText(of: message), "Pick a day")
    }

    private func room(dm: Bool? = nil) -> Chat {
        var room = Room(
            id: "r", threadId: "rt", name: "Team", memberIds: ["b1", "b2"],
            defaultResponder: GroupResponder(kind: "mentions"),
            bulletin: "", unread: false, createdAt: 0, tasks: []
        )
        room.dm = dm
        return .room(room)
    }

    func testOnlyAGroupChatHasThreads() {
        XCTAssertTrue(RoomThreads.hasThreads(room()))
        XCTAssertTrue(RoomThreads.hasThreads(room(dm: false)))
        XCTAssertFalse(RoomThreads.hasThreads(room(dm: true)))
    }

    func testAGroupChatMessageOffersOnlyReplyInThread() {
        XCTAssertEqual(
            RoomThreads.replyAction(for: line("a"), hasThreads: true, hasText: true), .thread(rootId: "a")
        )
        XCTAssertEqual(
            RoomThreads.replyAction(for: line("copy", root: "a", alsoInRoom: true), hasThreads: true, hasText: true),
            .thread(rootId: "a")
        )
        var activity = line("tool")
        activity.kind = .activity
        XCTAssertNil(RoomThreads.replyAction(for: activity, hasThreads: true, hasText: true))
    }

    func testAChatWithoutThreadsStillQuotes() {
        XCTAssertEqual(RoomThreads.replyAction(for: line("a"), hasThreads: false, hasText: true), .quote)
        XCTAssertNil(RoomThreads.replyAction(for: line("a"), hasThreads: false, hasText: false))
    }

    func testAPatchToARootKeepsItsReplyCount() {
        var state = CompanionState()
        state.apply(.message(threadId: "room-thread", message: line("root", replies: 4)))
        var patched = line("root")
        patched.reactions = [Reaction(emoji: "👍", by: "user")]
        state.apply(.messagePatch(threadId: "room-thread", message: patched))
        let root = state.transcript(forThread: "room-thread").first
        XCTAssertEqual(root?.replyCount, 4)
        XCTAssertEqual(root?.reactions?.count, 1)
    }

    // MARK: - Sending

    private func makeClient() -> (CompanionClient, URLSession) {
        RoomSendStub.capturedRequest = nil
        RoomSendStub.capturedBody = nil
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [RoomSendStub.self]
        let session = URLSession(configuration: configuration)
        let client = CompanionClient(
            connection: Connection(name: "Mac", host: "127.0.0.1", port: 8810), token: "paired-token", session: session
        )
        return (client, session)
    }

    private func sentBody() throws -> [String: Any] {
        let data = try XCTUnwrap(RoomSendStub.capturedBody)
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    func testAThreadReplyNamesItsRootAndLeavesTheRoomCopyOff() async throws {
        let (client, session) = makeClient()
        defer { session.invalidateAndCancel() }
        try await client.send(text: "On it", toRoom: "room_1", threadRootId: "m_root")
        XCTAssertEqual(RoomSendStub.capturedRequest?.url?.path, "/api/groups/room_1/messages")
        let body = try sentBody()
        XCTAssertEqual(body["text"] as? String, "On it")
        XCTAssertEqual(body["threadRootId"] as? String, "m_root")
        XCTAssertNil(body["alsoInRoom"])
    }

    func testAlsoSendToRoomGoesWithTheThreadReply() async throws {
        let (client, session) = makeClient()
        defer { session.invalidateAndCancel() }
        try await client.send(text: "Done", toRoom: "room_1", threadRootId: "m_root", alsoInRoom: true)
        let body = try sentBody()
        XCTAssertEqual(body["threadRootId"] as? String, "m_root")
        XCTAssertEqual(body["alsoInRoom"] as? Bool, true)
    }

    func testARoomLineCarriesNoThreadKeys() async throws {
        let (client, session) = makeClient()
        defer { session.invalidateAndCancel() }
        try await client.send(text: "Hello room", toRoom: "room_1")
        XCTAssertEqual(try sentBody().keys.sorted(), ["text"])
        XCTAssertEqual(RoomThreads.sendBody(text: "x", threadRootId: nil, alsoInRoom: true).keys.sorted(), ["text"])
    }
}
