import Foundation
import XCTest
@testable import CompanionCore

private final class BotModelChangeStub: URLProtocol {
    static var status = 200
    static var responseBody = Data()
    static var capturedRequest: URLRequest?
    static var capturedBody: Data?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.capturedRequest = request
        Self.capturedBody = Self.readBody(from: request)
        let response = HTTPURLResponse(
            url: request.url!, statusCode: Self.status, httpVersion: "HTTP/1.1",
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

/// The Android port is `BotModelChangeTest.kt`; both read `bot-model-changes.json`.
final class BotModelChangeTests: XCTestCase {
    private struct Cases: Decodable {
        struct Request: Decodable {
            var backups: [ModelSelection]?
            var keepWarm: Bool?
            var body: JSONValue
        }
        struct Refusal: Decodable {
            var status: Int
            var body: [String: String]
            var reason: String
        }
        struct Offer: Decodable, Equatable {
            var instanceId: String
            var model: String
            var note: String?
        }
        struct Offers: Decodable {
            var name: String
            var main: ModelSelection
            var chain: [ModelSelection]
            var config: ConfigStatus
            var offers: [Offer]
        }
        struct Models: Decodable {
            var name: String
            var main: ModelSelection
            var chain: [ModelSelection]
            var index: Int
            var models: [String]
        }
        var requests: [Request]
        var refusals: [Refusal]
        var instances: [Instance]
        var offers: [Offers]
        var models: [Models]
    }

    private var cases: Cases!
    private var session: URLSession!
    private var client: CompanionClient!

    override func setUpWithError() throws {
        try super.setUpWithError()
        let url = try XCTUnwrap(
            Bundle.module.url(forResource: "bot-model-changes", withExtension: "json", subdirectory: "Fixtures")
        )
        cases = try JSONDecoder().decode(Cases.self, from: Data(contentsOf: url))
        BotModelChangeStub.status = 200
        BotModelChangeStub.responseBody = Data(#"""
        {"bot":{"id":"bot-1","threadId":"t1","name":"Scout","title":"","description":"",
         "notifications":true,"color":"green","unread":false,"createdAt":1,
         "modelSelection":{"instanceId":"claude","model":"sonnet"},
         "fallback":[{"instanceId":"codex","model":"gpt"}]}}
        """#.utf8)
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [BotModelChangeStub.self]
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

    func testAChangeSendsOnlyItsOwnField() async throws {
        for row in cases.requests {
            let change = row.backups.map(BotModelChange.backups) ?? .keepWarm(row.keepWarm)
            let bot = try await client.changeBotModelSettings(botId: "bot-1", change: change)
            let request = try XCTUnwrap(BotModelChangeStub.capturedRequest)
            XCTAssertEqual(request.httpMethod, "PATCH")
            XCTAssertEqual(request.url?.path, "/api/bots/bot-1/model")
            XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer paired-token")
            let sent = try JSONDecoder().decode(JSONValue.self, from: XCTUnwrap(BotModelChangeStub.capturedBody))
            XCTAssertEqual(sent, row.body)
            XCTAssertEqual(
                BotModelSettings.backups(of: bot, canAdminister: true), [ModelSelection(instanceId: "codex", model: "gpt")]
            )
        }
    }

    func testABackupNeverCarriesAReasoningLevel() throws {
        let change = BotModelChange.backups([ModelSelection(instanceId: "codex", model: "gpt", effort: "high")])
        let rows = try XCTUnwrap(change.body["fallback"] as? [[String: String]])
        XCTAssertEqual(rows, [["instanceId": "codex", "model": "gpt"]])
    }

    func testARefusalSaysWhy() async throws {
        for row in cases.refusals {
            BotModelChangeStub.status = row.status
            BotModelChangeStub.responseBody = try JSONEncoder().encode(row.body)
            let expected: BotModelRefusal
            switch row.reason {
            case "needsUpdate": expected = .needsUpdate
            case "forbidden": expected = .forbidden
            case "server": expected = .server(try XCTUnwrap(row.body["error"]))
            default: expected = .failed
            }
            do {
                _ = try await client.changeBotModelSettings(botId: "bot-1", change: .keepWarm(true))
                XCTFail("expected a refusal")
            } catch {
                XCTAssertEqual(BotModelSettings.refusal(error), expected)
            }
        }
        XCTAssertEqual(BotModelSettings.refusal(APIError.transport("offline")), .failed)
    }

    func testTheOffersMatchTheDesktop() {
        for row in cases.offers {
            let offers = BotModelSettings.offers(
                main: row.main, chain: row.chain, instances: cases.instances, config: row.config
            )
            let found = offers.map { offer -> Cases.Offer in
                let note: String?
                switch offer.note {
                case .sameAccount: note = "sameAccount"
                case .otherSignIn: note = "otherSignIn"
                case nil: note = nil
                }
                return Cases.Offer(instanceId: offer.instance.instanceId, model: offer.model, note: note)
            }
            XCTAssertEqual(found, row.offers, row.name)
        }
    }

    func testABackupOffersTheModelsThatNothingElseUses() {
        for row in cases.models {
            let models = BotModelSettings.models(
                at: row.index, main: row.main, chain: row.chain, instances: cases.instances
            )
            XCTAssertEqual(models.map(\.id), row.models, row.name)
        }
        let main = ModelSelection(instanceId: "claude", model: "sonnet")
        XCTAssertEqual(BotModelSettings.models(at: 1, main: main, chain: [], instances: cases.instances), [])
    }

    func testABackupMovesOnePlaceAndStopsAtTheEnds() {
        let chain = ["a", "b", "c"].map { ModelSelection(instanceId: $0, model: "m") }
        XCTAssertEqual(BotModelSettings.moved(chain, from: 1, by: -1).map(\.instanceId), ["b", "a", "c"])
        XCTAssertEqual(BotModelSettings.moved(chain, from: 1, by: 1).map(\.instanceId), ["a", "c", "b"])
        XCTAssertEqual(BotModelSettings.moved(chain, from: 0, by: -1), chain)
        XCTAssertEqual(BotModelSettings.moved(chain, from: 2, by: 1), chain)
        XCTAssertEqual(BotModelSettings.moved(chain, from: 3, by: -1), chain)
    }

    func testAnUnknownRotationShapeKeepsTheConfig() throws {
        let main = ModelSelection(instanceId: "claude", model: "sonnet")
        for shape in ["null", "true", "[]", #"{"enabled":"true","accepted":"1"}"#] {
            let body = #"{"phoneWorksOn":true,"accountRotation":"# + shape + "}"
            let config = try JSONDecoder().decode(ConfigStatus.self, from: Data(body.utf8))
            XCTAssertEqual(config.phoneWorksOn, true)
            let offers = BotModelSettings.offers(main: main, chain: [], instances: cases.instances, config: config)
            XCTAssertEqual(offers.first { $0.id == "claude-2" }?.note, .otherSignIn, shape)
        }
    }
}
