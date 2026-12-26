import XCTest
@testable import CompanionCore

/// Answers each push request by host, and keeps what arrived. Status 0 is a lost answer. Only the clients of this file use it.
private final class PushStub: URLProtocol {
    struct Body: Decodable, Equatable {
        let platform: String
        let token: String
        let environment: String
        let pairing: String
        let kinds: [String]
    }

    struct Seen: Equatable {
        let host: String
        let method: String
        let authorization: String?
        let fields: [String]
        let body: Body?
    }

    final class State: @unchecked Sendable {
        private let lock = NSLock()
        private var requests: [Seen] = []
        private var answers: [(Seen) -> (Int, String)?] = []

        func reset() { lock.withLock { requests = []; answers = [] } }
        func answer(_ next: @escaping (Seen) -> (Int, String)?) { lock.withLock { answers.append(next) } }
        var seen: [Seen] { lock.withLock { requests } }

        func take(_ request: Seen) -> (Int, String) {
            let all = lock.withLock { () -> [(Seen) -> (Int, String)?] in
                requests.append(request)
                return answers
            }
            for answer in all.reversed() { if let found = answer(request) { return found } }
            return (200, request.method == "PUT"
                ? #"{"push":"on","device":{"platform":"apns","environment":"production","kinds":[],"updatedAt":1},"relay":"registered"}"#
                : #"{"push":"on","device":null}"#)
        }
    }

    static let state = State()

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}

    override func startLoading() {
        let data = Self.body(of: request) ?? Data()
        let json = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        let seen = Seen(
            host: request.url?.host ?? "", method: request.httpMethod ?? "",
            authorization: request.value(forHTTPHeaderField: "Authorization"),
            fields: (json ?? [:]).keys.sorted(), body: try? JSONDecoder().decode(Body.self, from: data)
        )
        let (status, text) = request.url?.path == "/api/push/device" ? Self.state.take(seen) : (404, "{}")
        if status == 0 {
            client?.urlProtocol(self, didFailWithError: URLError(.timedOut))
            return
        }
        let response = HTTPURLResponse(
            url: request.url!, statusCode: status, httpVersion: nil, headerFields: ["Content-Type": "application/json"]
        )!
        if status == 307 {
            var moved = request
            moved.url = URL(string: "http://other.example/api/push/device")
            client?.urlProtocol(self, wasRedirectedTo: moved, redirectResponse: response)
        }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(text.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    private static func body(of request: URLRequest) -> Data? {
        if let body = request.httpBody { return body }
        guard let stream = request.httpBodyStream else { return nil }
        stream.open()
        defer { stream.close() }
        var data = Data()
        var buffer = [UInt8](repeating: 0, count: 1_024)
        while stream.hasBytesAvailable {
            let count = stream.read(&buffer, maxLength: buffer.count)
            guard count > 0 else { break }
            data.append(buffer, count: count)
        }
        return data
    }
}

/// The registration of this phone for push alerts. The Kotlin twin is `PushRegistrationTest`.
@MainActor
final class PushRegistrationTests: XCTestCase {
    private let suite = "push-registration-\(UUID().uuidString)"
    private var defaults: UserDefaults!
    private var switches = PushSwitches(approvals: true, updates: true)
    private let one = PushToken(Data([0xAB, 0x01] + [UInt8](repeating: 0xCD, count: 30)))!
    private let two = PushToken(Data(repeating: 0x22, count: 32))!
    private let everyKind = ["approval", "question", "sign-in", "done", "thread-reply"]

    override func setUp() async throws {
        PushStub.state.reset()
        defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
    }

    override func tearDown() async throws {
        defaults.removePersistentDomain(forName: suite)
    }

    private func registrar(isOn: Bool = true, environment: PushEnvironment = .production) -> PushRegistrar {
        PushRegistrar(isOn: isOn, environment: environment, defaults: defaults) { [unowned self] in self.switches }
    }

    private func client(_ computer: String) -> CompanionClient {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [PushStub.self]
        return CompanionClient(
            connection: Connection(id: "pairing-\(computer)", name: computer, host: "\(computer).example", port: 8788),
            token: "\(computer)-credential", session: URLSession(configuration: configuration)
        )
    }

    private func live(_ registrar: PushRegistrar, _ computer: String) async {
        let client = self.client(computer)
        registrar.register(pairing: "pairing-\(computer)") { client }
        await registrar.settle()
    }

    private var seen: [PushStub.Seen] { PushStub.state.seen }

    private var accepted: PushRegistrationStore { PushRegistrationStore(defaults: defaults) }

    func testALiveComputerGetsExactlyTheseFieldsOnce() async {
        let registrar = self.registrar(environment: .sandbox)
        registrar.hold(one)
        await live(registrar, "air")
        await live(registrar, "air")

        XCTAssertEqual(seen, [PushStub.Seen(
            host: "air.example", method: "PUT", authorization: "Bearer air-credential",
            fields: ["environment", "kinds", "pairing", "platform", "token"],
            body: PushStub.Body(
                platform: "apns", token: "ab01" + String(repeating: "cd", count: 30), environment: "sandbox",
                pairing: "pairing-air", kinds: everyKind
            )
        )])
    }

    func testARelaunchDoesNotRegisterAgain() async {
        let first = self.registrar()
        first.hold(one)
        await live(first, "air")
        let second = self.registrar()
        second.hold(one)
        await live(second, "air")
        XCTAssertEqual(seen.count, 1)
    }

    func testWithoutATokenNothingIsSent() async {
        let registrar = self.registrar()
        await live(registrar, "air")
        registrar.unregister(pairing: "pairing-air") { [client = self.client("air")] in client }
        await registrar.settle()
        XCTAssertEqual(seen, [])
    }

    func testANewTokenGoesToEachComputerAtItsNextLiveConnection() async {
        let registrar = self.registrar()
        registrar.hold(one)
        await live(registrar, "air")
        await live(registrar, "pro")
        registrar.hold(two)
        await live(registrar, "air")
        await live(registrar, "pro")
        await live(registrar, "air")

        XCTAssertEqual(seen.map(\.host), ["air.example", "pro.example", "air.example", "pro.example"])
        XCTAssertEqual(seen.map { $0.body?.token }, [one.hex, one.hex, two.hex, two.hex])
        XCTAssertEqual(seen.map { $0.body?.pairing }, ["pairing-air", "pairing-pro", "pairing-air", "pairing-pro"])
    }

    func testChangedSwitchesRegisterAgain() async {
        let registrar = self.registrar()
        registrar.hold(one)
        await live(registrar, "air")
        for (approvals, updates) in [(true, false), (false, true), (false, false)] {
            switches = PushSwitches(approvals: approvals, updates: updates)
            await live(registrar, "air")
        }
        XCTAssertEqual(seen.map { $0.body?.kinds }, [
            everyKind, ["approval", "question"], ["sign-in", "done", "thread-reply"], [],
        ])
    }

    func testAComputerThatKeepsNothingIsAskedAgain() async {
        for answer in [(200, #"{"push":"off","device":null,"relay":"off"}"#), (404, "{}"), (500, "{}")] {
            PushStub.state.reset()
            PushStub.state.answer { _ in answer }
            let registrar = self.registrar()
            registrar.hold(one)
            await live(registrar, "air")
            await live(registrar, "air")
            XCTAssertEqual(seen.map(\.method), ["PUT", "PUT"], "\(answer)")
        }
    }

    func testAfterALostAnswerTheOldSwitchesAreSentAgain() async {
        let registrar = self.registrar()
        registrar.hold(one)
        await live(registrar, "air")
        PushStub.state.answer { $0.body?.kinds == ["approval", "question"] ? (0, "") : nil }
        switches.updates = false
        await live(registrar, "air")
        switches.updates = true
        await live(registrar, "air")
        XCTAssertEqual(seen.map { $0.body?.kinds }, [everyKind, ["approval", "question"], everyKind])
    }

    func testARemovalAfterALostAnswerAndARelaunchIsSent() async {
        PushStub.state.answer { $0.method == "PUT" ? (0, "") : nil }
        let first = self.registrar()
        first.hold(one)
        await live(first, "air")
        let second = self.registrar()
        let air = self.client("air")
        second.unregister(pairing: "pairing-air") { air }
        await second.settle()
        XCTAssertEqual(seen.map(\.method), ["PUT", "DELETE"])
    }

    func testARedirectDoesNotTakeTheTokenToAnotherHost() async {
        PushStub.state.answer { $0.host == "air.example" ? (307, "{}") : nil }
        let registrar = self.registrar()
        registrar.hold(one)
        await live(registrar, "air")
        XCTAssertEqual(seen.map(\.host), ["air.example"])
    }

    func testASwitchThatChangesDuringTheWaitCounts() async {
        let registrar = self.registrar()
        registrar.hold(one)
        let air = self.client("air")
        registrar.register(pairing: "pairing-air") {
            self.switches.approvals = false
            return air
        }
        await registrar.settle()
        XCTAssertEqual(seen.map { $0.body?.kinds }, [["sign-in", "done", "thread-reply"]])
    }

    func testAnOlderComputerGetsOnlyTheKindsItKnows() async {
        PushStub.state.answer { request in
            let kinds = request.body?.kinds ?? []
            return kinds.contains("thread-reply") ? (400, #"{"error":"Invalid push registration"}"#) : nil
        }
        let registrar = self.registrar()
        registrar.hold(one)
        await live(registrar, "air")
        XCTAssertEqual(seen.map { $0.body?.kinds }, [
            everyKind, ["approval", "question", "sign-in", "done"],
        ])
        XCTAssertNotNil(accepted.accepted("pairing-air"))

        // After an update of the computer, the next live connection gives it every kind.
        PushStub.state.reset()
        await live(registrar, "air")
        XCTAssertEqual(seen.map { $0.body?.kinds }, [everyKind])
    }

    func testARemovalUsesTheCredentialOfThatComputerAndForgetsOnlyIt() async {
        let registrar = self.registrar()
        registrar.hold(one)
        await live(registrar, "air")
        await live(registrar, "pro")
        let pro = self.client("pro")
        registrar.unregister(pairing: "pairing-pro") { pro }
        await registrar.settle()

        XCTAssertEqual(seen.last, PushStub.Seen(
            host: "pro.example", method: "DELETE", authorization: "Bearer pro-credential", fields: [], body: nil
        ))
        XCTAssertNil(accepted.accepted("pairing-pro"))
        XCTAssertNotNil(accepted.accepted("pairing-air"))
    }

    func testARemovalAfterARelaunchNeedsNoToken() async {
        let first = self.registrar()
        first.hold(one)
        await live(first, "air")
        let second = self.registrar()
        let air = self.client("air")
        second.unregister(pairing: "pairing-air") { air }
        await second.settle()
        XCTAssertEqual(seen.map(\.method), ["PUT", "DELETE"])
    }

    func testARemovalWaitsForARegistrationThatIsStillOnItsWay() async {
        let registrar = self.registrar()
        registrar.hold(one)
        let air = self.client("air")
        registrar.register(pairing: "pairing-air") {
            try? await Task.sleep(nanoseconds: 100_000_000)
            return air
        }
        registrar.unregister(pairing: "pairing-air") { air }
        registrar.hold(nil)
        registrar.hold(one)
        await registrar.settle()
        XCTAssertEqual(seen.map(\.method), ["PUT", "DELETE"])
        XCTAssertNil(accepted.accepted("pairing-air"))
    }

    func testTheTokenGivenBackRightAfterARemovalDoesNotStopIt() async {
        let registrar = self.registrar()
        registrar.hold(one)
        let air = self.client("air")
        registrar.unregister(pairing: "pairing-air") { air }
        registrar.hold(nil)
        await registrar.settle()
        XCTAssertEqual(seen.map(\.method), ["DELETE"])
    }

    func testANewCredentialRegistersAgain() async {
        let registrar = self.registrar()
        registrar.hold(one)
        await live(registrar, "air")
        registrar.forget(pairing: "pairing-air")
        await live(registrar, "air")
        XCTAssertEqual(seen.map(\.method), ["PUT", "PUT"])
    }

    func testAComputerThatIsNoLongerLiveGetsNothing() async {
        let registrar = self.registrar()
        registrar.hold(one)
        registrar.register(pairing: "pairing-air") { nil }
        await registrar.settle()
        XCTAssertEqual(seen, [])
        XCTAssertNil(accepted.accepted("pairing-air"))
    }

    func testSwitchedOffNothingIsSentAndNothingIsKept() async {
        let on = self.registrar()
        on.hold(one)
        await live(on, "air")
        PushStub.state.reset()

        let off = self.registrar(isOn: false)
        off.hold(two)
        await live(off, "air")
        await live(off, "pro")
        let air = self.client("air")
        off.unregister(pairing: "pairing-air") { air }
        await off.settle()
        XCTAssertEqual(seen, [])
        XCTAssertNil(accepted.accepted("pairing-pro"))

        // A new pairing made while the setting is off counts when it is on again.
        XCTAssertNotNil(accepted.accepted("pairing-air"))
        off.forget(pairing: "pairing-air")
        XCTAssertNil(accepted.accepted("pairing-air"))
    }

    func testTheTokenIsInNoTextAndNoSavedValue() async {
        let registrar = self.registrar()
        registrar.hold(one)
        await live(registrar, "air")
        var dumped = ""
        dump(registrar, to: &dumped)
        dump(one, to: &dumped)
        let saved = "\(defaults.persistentDomain(forName: suite) ?? [:])"
        XCTAssertTrue(saved.contains("pairing-air"))
        for text in ["\(one)", String(reflecting: one), "\([one])", dumped, saved] {
            XCTAssertFalse(text.contains(one.hex), text)
        }
    }

    func testATokenOfAnotherLengthIsNoToken() {
        XCTAssertNil(PushToken(Data()))
        XCTAssertNil(PushToken(Data(repeating: 1, count: 31)))
        XCTAssertNil(PushToken(Data(repeating: 1, count: 101)))
        XCTAssertNotNil(PushToken(Data(repeating: 1, count: 100)))
    }

    func testTheAnswerDecodesWithNewFieldsAndNewKinds() async throws {
        PushStub.state.answer { _ in
            (200, #"{"push":"no-account","device":{"platform":"apns","environment":"sandbox","pairing":"p","kinds":["done","later"],"updatedAt":5},"relay":"pending"}"#)
        }
        let answer = try await self.client("air").pushDevice()
        XCTAssertEqual(answer.push, "no-account")
        XCTAssertEqual(answer.device?.environment, "sandbox")
        XCTAssertEqual(answer.device?.kinds, ["done", "later"])
        XCTAssertEqual(seen.map(\.method), ["GET"])
    }
}
