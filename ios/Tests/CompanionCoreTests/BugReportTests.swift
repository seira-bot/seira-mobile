import Foundation
import XCTest
@testable import CompanionCore

private final class ReportStub: URLProtocol {
    static var replies: [(Int, Data)] = []
    static var requests: [URLRequest] = []
    static var payload: Data?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.requests.append(request)
        Self.payload = request.httpBody
        if Self.payload == nil, let stream = request.httpBodyStream {
            stream.open()
            defer { stream.close() }
            var buffer = [UInt8](repeating: 0, count: 1024)
            let length = stream.read(&buffer, maxLength: 1024)
            Self.payload = Data(buffer.prefix(max(0, length)))
        }
        let (status, bytes) = Self.replies.isEmpty ? (500, Data()) : Self.replies.removeFirst()
        let response = HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: nil, headerFields: nil)!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: bytes)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

final class BugReportTests: XCTestCase {
    private let id = "draft_01"
    private let digest = String(repeating: "b", count: 64)
    private let address = "https://github.com/seira-bot/seira/issues/new"
    private let reader = Data(#"{"reader":"person-a"}"#.utf8)

    override func setUp() {
        super.setUp()
        ReportStub.requests = []
        ReportStub.payload = nil
        ReportStub.replies = []
    }

    private func message(_ state: String = "offer", id: String = "draft_01") throws -> Message {
        let json = #"{"id":"m1","role":"user","kind":"text","at":1,"bugOffer":{"id":"\#(id)","for":"person-a","state":"\#(state)","from":"devs"}}"#
        return try JSONDecoder().decode(Message.self, from: Data(json.utf8))
    }

    private func view(_ state: String = "offer", form: String? = nil, hash: String? = nil) throws -> Data {
        let draft: [String: Any] = [
            "id": id, "from": "devs", "state": state, "title": "Example",
            "description": String(repeating: "x", count: 12000), "diagnostics": "synthetic-marker",
            "direct": form == nil, "formUrl": form ?? "", "digest": hash ?? digest,
            "included": ["activity": 2, "version": "1", "platform": "fixture"] as [String: Any],
        ]
        return try JSONSerialization.data(withJSONObject: draft)
    }

    @MainActor
    private func flow(
        current: @escaping @MainActor () -> Bool = { true },
        refused: @escaping @MainActor () -> Void = {}
    ) throws -> BugReportFlow {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [ReportStub.self]
        let client = CompanionClient(
            connection: Connection(name: "Fixture", host: "example.invalid", port: 8810),
            token: "fixture", session: URLSession(configuration: configuration)
        )
        return BugReportFlow(client: client, offer: try XCTUnwrap(message().bugOffer), mutations: BugReportMutations(), refused: refused, current: current)
    }

    @MainActor
    func testOnlyUnauthorizedEndsTheCurrentAccess() async throws {
        var refusals = 0
        let flow = try flow(refused: { refusals += 1 })
        ReportStub.replies = [(403, Data()), (401, Data())]
        let forbidden = await flow.visible()
        XCTAssertFalse(forbidden)
        XCTAssertEqual(refusals, 0)
        let unauthorized = await flow.visible()
        XCTAssertFalse(unauthorized)
        XCTAssertEqual(refusals, 1)
    }

    func testOnlyTheIntendedReaderSeesKnownOffers() throws {
        let offer = try XCTUnwrap(message().bugOffer)
        XCTAssertTrue(offer.visible(to: "person-a"))
        XCTAssertFalse(offer.visible(to: nil))
        XCTAssertFalse(offer.visible(to: "user"))
        XCTAssertFalse(try XCTUnwrap(message("unknown").bugOffer).visible(to: "person-a"))
        XCTAssertFalse(try XCTUnwrap(message(id: "../bad-id").bugOffer).visible(to: "person-a"))
        let old = Data(#"{"id":"m1","role":"user","kind":"text","at":1}"#.utf8)
        XCTAssertNil(try JSONDecoder().decode(Message.self, from: old).bugOffer)
        for state in ["saved", "sent", "joined", "opened"] {
            let settled = try XCTUnwrap(message(state).bugOffer)
            XCTAssertTrue(settled.visible(to: "person-a"))
            XCTAssertFalse(settled.canReview)
        }
    }

    @MainActor
    func testMissingReaderAndDifferentReaderStopBeforeReview() async throws {
        let flow = try flow()
        for data in [Data("{}".utf8), Data(#"{"reader":"person-b"}"#.utf8)] {
            ReportStub.replies = [(200, data)]
            let result = try? await flow.review()
            XCTAssertNil(result)
        }
        XCTAssertEqual(ReportStub.requests.map { $0.url?.path }, ["/api/config", "/api/config"])
    }

    @MainActor
    func testReviewRecoversAReceiptWithoutSendingAgain() async throws {
        let flow = try flow()
        ReportStub.replies = [(200, reader), (200, try view("sent")), (200, reader)]
        do {
            _ = try await flow.review()
            XCTFail("A sent report must not open a preview.")
        } catch let receipt as BugReportReceipt {
            XCTAssertEqual(receipt.outcome, .sent)
        }
        XCTAssertTrue(ReportStub.requests.allSatisfy { $0.httpMethod == "GET" })
    }

    @MainActor
    func testReadOnlyReviewThenExplicitSendUsesOnlyTheDigest() async throws {
        let flow = try flow()
        let draft = try view()
        ReportStub.replies = [(200, reader), (200, draft), (200, reader)]
        let review = try await flow.review()
        XCTAssertEqual(review.description.count, 12000)
        XCTAssertTrue(ReportStub.requests.allSatisfy { $0.httpMethod == "GET" })
        ReportStub.replies = [(200, reader), (200, draft), (200, reader), (200, try view("saved"))]
        let state = try await flow.confirm(.send, reviewed: review) { _ in XCTFail(); return false }
        XCTAssertEqual(state, .saved)
        let request = try XCTUnwrap(ReportStub.requests.last)
        XCTAssertEqual(request.url?.path, "/api/bug-reports/drafts/draft_01/send")
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer fixture")
        XCTAssertFalse(request.httpShouldHandleCookies)
        XCTAssertEqual(request.cachePolicy, .reloadIgnoringLocalCacheData)
        let json = try JSONDecoder().decode([String: String].self, from: XCTUnwrap(ReportStub.payload))
        XCTAssertEqual(json, ["digest": digest])
    }

    @MainActor
    func testStaleReviewAndChangedContentNeverSend() async throws {
        var current = true
        let flow = try flow(current: { current })
        let draft = try view()
        ReportStub.replies = [(200, reader), (200, draft), (200, reader)]
        let review = try await flow.review()
        ReportStub.replies = [(200, reader), (200, try view(hash: String(repeating: "c", count: 64))), (200, reader)]
        let changed = try? await flow.confirm(.send, reviewed: review) { _ in XCTFail(); return false }
        XCTAssertNil(changed)
        current = false
        let stale = try? await flow.confirm(.send, reviewed: review) { _ in XCTFail(); return false }
        XCTAssertNil(stale)
        XCTAssertFalse(ReportStub.requests.contains { $0.httpMethod == "POST" })
    }

    @MainActor
    func testDismissAndRefusalsNeverReplay() async throws {
        let flow = try flow()
        let draft = try view()
        for status in [403, 404, 409, 503, 204] {
            ReportStub.replies = [(200, reader), (200, draft), (200, reader)]
            let review = try await flow.review()
            ReportStub.replies = [(200, reader), (200, draft), (200, reader), (status, Data())]
            let outcome = try? await flow.confirm(.dismiss, reviewed: review) { _ in XCTFail(); return false }
            XCTAssertEqual(outcome, status == 204 ? .dismissed : nil)
        }
        XCTAssertEqual(ReportStub.requests.filter { $0.httpMethod == "POST" }.count, 5)
        XCTAssertEqual(ReportStub.requests.last?.url?.path, "/api/bug-reports/drafts/draft_01/dismiss")
    }

    @MainActor
    func testFormNeedsExplicitSuccessfulHandoffAndOneActionAtATime() async throws {
        let flow = try flow()
        let url = address + "?template=bug_report.yml&title=Example&what-happened=C%2B%2B+%E2%80%A6&version=1"
        let draft = try view(form: url)
        ReportStub.replies = [(200, reader), (200, draft), (200, reader)]
        let review = try await flow.review()
        XCTAssertEqual(review.form?.fields["what-happened"], "C++ …")
        ReportStub.replies = [(200, reader), (200, draft), (200, reader)]
        let failure = try? await flow.confirm(.openForm, reviewed: review) { _ in
            let second = try? await flow.confirm(.dismiss, reviewed: review) { _ in XCTFail(); return false }
            XCTAssertNil(second)
            return false
        }
        XCTAssertNil(failure)
        XCTAssertFalse(ReportStub.requests.contains { $0.httpMethod == "POST" })
        ReportStub.replies = [(200, reader), (200, draft), (200, reader), (200, reader), (200, try view("opened", form: url))]
        let opened = try await flow.confirm(.openForm, reviewed: review) { target in
            XCTAssertEqual(target.absoluteString, url)
            return true
        }
        XCTAssertEqual(opened, .opened)
        XCTAssertEqual(ReportStub.requests.filter { $0.httpMethod == "POST" }.count, 1)
    }

    @MainActor
    func testMissingOrInvalidDigestDoesNotPermitSending() async throws {
        let flow = try flow()
        for hash in ["", "short", String(repeating: "F", count: 64)] {
            ReportStub.replies = [(200, reader), (200, try view(hash: hash)), (200, reader)]
            let review = try? await flow.review()
            XCTAssertNil(review)
        }
        XCTAssertFalse(ReportStub.requests.contains { $0.httpMethod == "POST" })
    }

    @MainActor
    func testSendUsesOnlyTheReturnedStateAndDoesNotReplayAConflict() async throws {
        let flow = try flow()
        let draft = try view()
        let states: [(Int, String, BugReportOutcome?)] = [
            (200, "sent", .sent), (200, "joined", .joined), (200, "unknown", nil), (409, "offer", nil),
        ]
        for (status, state, expected) in states {
            ReportStub.replies = [(200, reader), (200, draft), (200, reader)]
            let review = try await flow.review()
            ReportStub.replies = [(200, reader), (200, draft), (200, reader), (status, try view(state))]
            let outcome = try? await flow.confirm(.send, reviewed: review) { _ in XCTFail(); return false }
            XCTAssertEqual(outcome, expected)
        }
        XCTAssertEqual(ReportStub.requests.filter { $0.httpMethod == "POST" }.count, states.count)
    }

    @MainActor
    func testLossOfAccessDuringHandoffDoesNotChangeTheReport() async throws {
        var serving = true
        let flow = try flow(current: { serving })
        let draft = try view(form: address + "?template=feature_request.yml&title=Example&problem=x")
        ReportStub.replies = [(200, reader), (200, draft), (200, reader)]
        let review = try await flow.review()
        ReportStub.replies = [(200, reader), (200, draft), (200, reader)]
        let result = try? await flow.confirm(.openForm, reviewed: review) { _ in
            serving = false
            return true
        }
        XCTAssertNil(result)
        XCTAssertFalse(ReportStub.requests.contains { $0.httpMethod == "POST" })
    }

    func testFormRejectsUntrustedDestinationsAndUnexpectedFields() {
        let fields = "?template=feature_request.yml&title=Example&problem=Problem"
        XCTAssertNotNil(BugReportForm(address + fields))
        for text in [
            "", "http://github.com/seira-bot/seira/issues/new" + fields,
            address + "/more" + fields, address + "?template=other.yml",
            "https://evil.example@github.com/seira-bot/seira/issues/new" + fields,
            "https://github.com.example/seira-bot/seira/issues/new" + fields,
            address + fields + "&title=Second", address + fields + "&labels=private",
            address + fields + String(repeating: "a", count: 8001),
        ] {
            XCTAssertNil(BugReportForm(text))
        }
    }
}
