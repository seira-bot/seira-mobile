// The website sign-in card (a message of kind `signin`), its two answers, and
// "Continue at …" for a turn that stopped at a usage limit.
import XCTest
@testable import CompanionCore

private final class SignInStub: URLProtocol {
    static var capturedRequest: URLRequest?
    static var capturedBody: Data?
    static var statusCode = 200
    static var responseBody = Data("{}".utf8)

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.capturedRequest = request
        Self.capturedBody = Self.readBody(from: request)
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

final class SignInCardTests: XCTestCase {
    private var session: URLSession!
    private var client: CompanionClient!

    override func setUp() {
        super.setUp()
        SignInStub.capturedRequest = nil
        SignInStub.capturedBody = nil
        SignInStub.statusCode = 200
        SignInStub.responseBody = Data("{}".utf8)
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [SignInStub.self]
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

    private func signInMessage(_ card: String) throws -> Message {
        let json = #"{"id":"m2","role":"bot","kind":"signin","at":1,"text":"fallback","signIn":\#(card)}"#
        return try JSONDecoder().decode(Message.self, from: Data(json.utf8))
    }

    private func body() throws -> [String: String] {
        let data = try XCTUnwrap(SignInStub.capturedBody)
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: String])
    }

    // MARK: Decoding

    func testASignInMessageDecodesItsCard() throws {
        let message = try signInMessage(
            #"{"url":"https://example.com/login","site":"example.com","reason":"Needs your account","place":"cloud","done":true,"savedLogin":"example.com","resumed":true,"error":"x","stopped":false,"answeredInChat":false}"#
        )
        XCTAssertEqual(message.kind, .signin)
        let card = try XCTUnwrap(message.signIn)
        XCTAssertTrue(card.isReadable)
        XCTAssertEqual(card.site, "example.com")
        XCTAssertEqual(card.reason, "Needs your account")
        XCTAssertEqual(card.signInPlace, .cloud)
        XCTAssertEqual(card.outcome, .done)
        XCTAssertEqual(card.savedLogin, "example.com")
        XCTAssertEqual(card.resumed, true)
        XCTAssertEqual(card.error, "x")
        XCTAssertFalse(card.waits)
    }

    func testAnUnknownOrMissingPlaceIsTheLocalComputer() throws {
        let future = try XCTUnwrap(
            signInMessage(#"{"url":"https://example.com","site":"example.com","place":"hologram"}"#).signIn
        )
        XCTAssertEqual(future.signInPlace, .local)
        let missing = try XCTUnwrap(signInMessage(#"{"url":"https://example.com","site":"example.com"}"#).signIn)
        XCTAssertEqual(missing.signInPlace, .local)
        let places: [(String, SignInRequestCardData.Place)] = [("browser", .browser), ("vm", .vm), ("cloud", .cloud)]
        for (raw, place) in places {
            let card = try XCTUnwrap(
                signInMessage(#"{"url":"https://example.com","site":"example.com","place":"\#(raw)"}"#).signIn
            )
            XCTAssertEqual(card.signInPlace, place)
        }
    }

    func testAnUnreadableCardKeepsTheTextAndTheKind() throws {
        let noUrl = try signInMessage(#"{"site":"example.com"}"#)
        XCTAssertEqual(noUrl.kind, .signin)
        XCTAssertEqual(noUrl.text, "fallback")
        XCTAssertEqual(noUrl.signIn?.isReadable, false)
        let notAnObject = try signInMessage(#""nonsense""#)
        XCTAssertEqual(notAnObject.signIn?.isReadable, false)
        let wrongTypes = try signInMessage(#"{"url":"https://example.com","site":17,"done":"yes"}"#)
        XCTAssertEqual(wrongTypes.signIn?.isReadable, false)
        let bare = try JSONDecoder().decode(
            Message.self, from: Data(#"{"id":"m3","role":"bot","kind":"signin","at":1,"text":"t"}"#.utf8)
        )
        XCTAssertNil(bare.signIn)
        XCTAssertEqual(previewText(of: bare), "t")
    }

    func testAWaitingCardWaitsUntilItIsAnsweredReplacedOrAnsweredInChat() throws {
        let open = try XCTUnwrap(signInMessage(#"{"url":"https://example.com","site":"example.com"}"#).signIn)
        XCTAssertTrue(open.waits)
        XCTAssertNil(open.outcome)
        for flag in ["done", "cancelled", "superseded", "answeredInChat"] {
            let card = try XCTUnwrap(
                signInMessage(#"{"url":"https://example.com","site":"example.com","\#(flag)":true}"#).signIn
            )
            XCTAssertFalse(card.waits, flag)
        }
        let declined = try XCTUnwrap(
            signInMessage(#"{"url":"https://example.com","site":"example.com","cancelled":true}"#).signIn
        )
        XCTAssertEqual(declined.outcome, .cancelled)
    }

    func testARepeatedAnswerSendsTheSameChoiceAgain() {
        XCTAssertEqual(SignInChoice(repeating: .done), .done)
        XCTAssertEqual(SignInChoice(repeating: .cancelled), .cancel)
    }

    // MARK: Answering

    func testDonePostsTheThreadToTheDoneRoute() async throws {
        try await client.answerSignIn(botId: "bot-1", messageId: "msg-2", threadId: "thread-9", choice: .done)

        let request = try XCTUnwrap(SignInStub.capturedRequest)
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.path, "/api/bots/bot-1/sign-in-cards/msg-2/done")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer paired-token")
        XCTAssertEqual(try body(), ["threadId": "thread-9"])
    }

    func testCancelPostsToTheCancelRoute() async throws {
        try await client.answerSignIn(botId: "bot-1", messageId: "msg-2", threadId: "thread-9", choice: .cancel)

        let request = try XCTUnwrap(SignInStub.capturedRequest)
        XCTAssertEqual(request.url?.path, "/api/bots/bot-1/sign-in-cards/msg-2/cancel")
        XCTAssertEqual(try body(), ["threadId": "thread-9"])
    }

    func testARefusedAnswerThrowsTheComputersMessage() async {
        SignInStub.statusCode = 409
        SignInStub.responseBody = Data(#"{"error":"this sign-in was already answered"}"#.utf8)
        do {
            try await client.answerSignIn(botId: "bot-1", messageId: "msg-2", threadId: "t", choice: .done)
            XCTFail("expected the refusal to throw")
        } catch {
            XCTAssertEqual(error.localizedDescription, "this sign-in was already answered")
        }
    }

    func testAnAnswerWithAnIdThatWouldLeaveItsRouteSegmentSendsNothing() async {
        for (bot, message) in [("bot/../x", "m1"), ("bot-1", "m 1"), ("", "m1"), ("bot-1", "")] {
            do {
                try await client.answerSignIn(botId: bot, messageId: message, threadId: "t", choice: .done)
                XCTFail("expected \(bot) and \(message) to be refused")
            } catch APIError.badURL {
            } catch {
                XCTFail("unexpected error: \(error)")
            }
        }
        XCTAssertNil(SignInStub.capturedRequest)
    }

    // MARK: Continue at the limit reset

    func testContinuePostsTheBotAndThread() async throws {
        try await client.limitResetContinue(botId: "b1", threadId: "task-a")

        let request = try XCTUnwrap(SignInStub.capturedRequest)
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.path, "/api/limit-resets/continue")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer paired-token")
        XCTAssertEqual(try body(), ["botId": "b1", "threadId": "task-a"])
    }

    func testAPairingThatMayNotContinueGetsA403() async {
        SignInStub.statusCode = 403
        SignInStub.responseBody = Data(#"{"error":"forbidden"}"#.utf8)
        do {
            try await client.limitResetContinue(botId: "b1", threadId: "task-a")
            XCTFail("expected the refusal to throw")
        } catch let APIError.status(code, _) {
            XCTAssertEqual(code, 403)
        } catch {
            XCTFail("unexpected error: \(error)")
        }
    }

    func testContinueWithAnUnsafeIdSendsNothing() async {
        for (bot, thread) in [("b/1", "t"), ("b1", "t t"), ("", "t"), ("b1", "")] {
            do {
                try await client.limitResetContinue(botId: bot, threadId: thread)
                XCTFail("expected \(bot) and \(thread) to be refused")
            } catch APIError.badURL {
            } catch {
                XCTFail("unexpected error: \(error)")
            }
        }
        XCTAssertNil(SignInStub.capturedRequest)
    }

    // MARK: The offer

    private func activity(_ tool: String) throws -> Message {
        let json = #"{"id":"m1","role":"bot","kind":"activity","at":1,"tool":\#(tool)}"#
        return try JSONDecoder().decode(Message.self, from: Data(json.utf8))
    }

    func testAFailedTurnWithAResetTimeOffersToContinueThen() throws {
        let failed = try activity(#"{"name":"error: limit","ok":false,"limitResetsAt":1795284000000}"#)
        let date = try XCTUnwrap(LimitResetOffer.resetDate(of: failed))
        XCTAssertEqual(date.timeIntervalSince1970, 1_795_284_000, accuracy: 0.001)
    }

    func testNoOfferWithoutAFailureOrAUsableResetTime() throws {
        let noTime = try activity(#"{"name":"error: limit","ok":false}"#)
        XCTAssertNil(LimitResetOffer.resetDate(of: noTime))
        let zero = try activity(#"{"name":"error: limit","ok":false,"limitResetsAt":0}"#)
        XCTAssertNil(LimitResetOffer.resetDate(of: zero))
        let notFailed = try activity(#"{"name":"Read","ok":true,"limitResetsAt":1795284000000}"#)
        XCTAssertNil(LimitResetOffer.resetDate(of: notFailed))
        let text = try JSONDecoder().decode(
            Message.self, from: Data(#"{"id":"m4","role":"bot","kind":"text","at":1,"text":"hi"}"#.utf8)
        )
        XCTAssertNil(LimitResetOffer.resetDate(of: text))
    }
}
