@testable import CompanionCore
import CryptoKit
import XCTest
@testable import SeiraCompanion

/// `Session` with the encrypted transport on, against a computer that is written from the wire spec.
@MainActor
final class SessionEncryptedTransportTests: XCTestCase {
    private let token = "synthetic-device-token"
    private let key = P256.KeyAgreement.PrivateKey()
    private let suite = "session-encrypted-\(UUID().uuidString)"
    private let directory = FileManager.default.temporaryDirectory
        .appendingPathComponent("saved-chats-\(UUID().uuidString)", isDirectory: true)
    private var sessions: [Session] = []

    private var scout: Bot {
        let json = #"""
        {"id":"bot-1","threadId":"thread-1","name":"Scout","title":"","description":"",
         "notifications":true,"color":"green","unread":false,"pinned":false,"createdAt":1,
         "modelSelection":{"instanceId":"codex","model":"gpt-5"}}
        """#
        return try! JSONDecoder().decode(Bot.self, from: Data(json.utf8))
    }

    override func tearDown() async throws {
        sessions.forEach { $0.disconnect() }
        sessions = []
        UserDefaults.standard.removePersistentDomain(forName: suite)
        try? FileManager.default.removeItem(at: directory)
    }

    /// An event stream that stays open, an upload, and an empty answer to every other write.
    private nonisolated static func respond(head: String, body: Data) -> Data? {
        if head.hasPrefix("GET /api/events") {
            return Data((
                "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n\r\n"
                    + #"data: {"kind":"hello","cursor":"synthetic:1","resumed":true}"# + "\n\n"
            ).utf8)
        }
        guard head.hasPrefix("POST ") else {
            return Data("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n".utf8)
        }
        let answer = head.hasPrefix("POST /api/files")
            ? #"{"path":"/uploads/note.txt","name":"note.txt","mime":"text/plain","bytes":5}"# : "{}"
        return Data("HTTP/1.1 200 OK\r\nContent-Length: \(answer.utf8.count)\r\n\r\n\(answer)".utf8)
    }

    private func computer(forged: Bool = false) async throws -> FakeComputer {
        let keyId = try E2eKeys.keyId(transportPublicKey: key.publicKey.x963Representation)
        let responder = E2eTestComputer(
            transport: key, route: .direct, psks: [try E2eKeys.psk(credential: token, keyId: keyId)]
        )
        let computer = try FakeComputer(
            responder, message2: forged ? Self.withLastByteChanged : Self.unchanged, respond: Self.respond
        )
        try await computer.start()
        addTeardownBlock { computer.stop() }
        return computer
    }

    private nonisolated static func withLastByteChanged(_ bytes: Data) -> Data {
        var changed = bytes
        changed[changed.endIndex - 1] ^= 1
        return changed
    }

    private nonisolated static func unchanged(_ bytes: Data) -> Data { bytes }

    private func pairing(_ computer: FakeComputer) throws -> Connection {
        let endpoint = try computer.endpoint()
        var pairing = Connection(
            id: "encrypted-test", name: "Computer", host: "127.0.0.1", port: endpoint.port, activeEndpoint: endpoint,
            endpoints: [endpoint], companionDeviceId: "device-1"
        )
        pairing.transportPinSettled = true
        pairing.transportPublicKey = PhoneSecretCrypto.encodeBase64URL(key.publicKey.x963Representation)
        return pairing
    }

    private func launch(_ pairing: Connection, push: RemotePush? = nil) throws -> Session {
        let refused = RefusedComputers(defaults: try XCTUnwrap(UserDefaults(suiteName: suite)))
        let session = Session(
            arguments: [], savedCopies: SavedCopyStore(directory: directory), encryptedTransport: true,
            refusedComputers: refused, push: push
        )
        sessions.append(session)
        session.startRuntimeForTesting(connection: pairing, token: token)
        return session
    }

    private func wait(for what: String, _ isDone: () -> Bool) async throws {
        let deadline = Date().addingTimeInterval(30)
        while !isDone() {
            guard Date() < deadline else { throw E2eTestFailure(message: "timed out: \(what)") }
            try await Task.sleep(nanoseconds: 50_000_000)
        }
    }

    func testTheStreamRequestsAndUploadsRunInTheSessionAndComeBackAfterALoss() async throws {
        let computer = try await self.computer()
        let session = try launch(pairing(computer))
        try await wait(for: "the event stream") { session.status == .live }

        let compacted = await session.compact(bot: scout)
        XCTAssertTrue(compacted, session.actionError ?? "")
        let note = PendingMessageAttachment(data: Data("hello".utf8), name: "note.txt", mime: "text/plain", kind: .file)
        let sent = await session.send(text: "Read this", attachments: [note], to: .bot(scout))
        XCTAssertTrue(sent, session.actionError ?? "")

        computer.closeOutside(4002)
        try await wait(for: "the loss of the session") { session.status != .live }
        let compactedAgain = await session.compact(bot: scout)
        XCTAssertTrue(compactedAgain, session.actionError ?? "")
        try await wait(for: "the new event stream") { session.status == .live }

        let heads = computer.heads
        func count(_ start: String) -> Int { heads.filter { $0.hasPrefix(start) }.count }
        XCTAssertGreaterThanOrEqual(count("GET /api/events"), 2)
        XCTAssertEqual(count("POST /api/bots/bot-1/compact"), 2)
        XCTAssertEqual(count("POST /api/files"), 1)
        XCTAssertEqual(count("POST /api/bots/bot-1/messages"), 1)
        XCTAssertTrue(heads.allSatisfy { $0.contains("Authorization: Bearer \(token)") })
        XCTAssertGreaterThanOrEqual(computer.offered.count, 2)
        XCTAssertFalse(computer.outerHeaders.contains { $0.contains(token) })
    }

    func testThePinEndsThePlainClientsOfThePairing() async throws {
        let pinned = try pairing(await computer())
        var before = pinned
        before.transportPublicKey = nil
        let session = try launch(before)
        let plain = try XCTUnwrap(session.startRuntimeForTesting(connection: before, token: token))
        XCTAssertNoThrow(try plain.makeRequest("GET", "/api/health"))

        session.startRuntimeForTesting(connection: pinned, token: token)
        XCTAssertThrowsError(try plain.makeRequest("GET", "/api/health"))
        let late = try XCTUnwrap(session.startRuntimeForTesting(connection: before, token: token))
        XCTAssertThrowsError(try late.makeRequest("GET", "/api/health"))
    }

    private func push(isOn: Bool, asks: Counter, givenBack: Counter) throws -> RemotePush {
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        return RemotePush(
            registrar: PushRegistrar(isOn: isOn, environment: .sandbox, defaults: defaults) {
                PushSwitches(approvals: true, updates: true)
            },
            ask: { asks.count += 1 }, giveBack: { givenBack.count += 1 }
        )
    }

    func testThisBuildHasPushOff() {
        XCTAssertFalse(RemotePush.isOn)
        XCTAssertFalse(RemotePush.ofThisBuild().registrar.isOn)
    }

    func testWithPushOffTheAppAsksForNoTokenAndSendsNone() async throws {
        let computer = try await self.computer()
        let asks = Counter(), givenBack = Counter()
        let push = try self.push(isOn: false, asks: asks, givenBack: givenBack)
        let session = try launch(pairing(computer), push: push)
        session.usePushToken(try XCTUnwrap(PushToken(Data(repeating: 7, count: 32))))
        try await wait(for: "the event stream") { session.status == .live }
        session.registerForPush()
        let compacted = await session.compact(bot: scout)
        XCTAssertTrue(compacted, session.actionError ?? "")

        XCTAssertFalse(computer.heads.contains { $0.contains("/api/push/") })
        XCTAssertEqual(asks.count, 0)
        push.giveTokenBack()
        XCTAssertEqual(givenBack.count, 0)
    }

    func testWithPushOnALiveComputerGetsTheTokenAndARemovedOneIsAskedToForgetIt() async throws {
        let computer = try await self.computer()
        let asks = Counter(), givenBack = Counter()
        // Without a last route, the first live stream saves the pairing, so it can be removed below.
        var pairing = try self.pairing(computer)
        pairing.activeEndpoint = nil
        let session = try launch(pairing, push: self.push(isOn: true, asks: asks, givenBack: givenBack))
        addTeardownBlock { await session.forgetConnection(id: "encrypted-test") }
        func count(_ method: String) -> Int {
            computer.heads.filter { $0.hasPrefix("\(method) /api/push/device ") }.count
        }
        session.usePushToken(try XCTUnwrap(PushToken(Data(repeating: 7, count: 32))))
        try await wait(for: "the registration") { count("PUT") == 1 }
        XCTAssertGreaterThan(asks.count, 0)
        XCTAssertEqual(givenBack.count, 0)
        try await wait(for: "the saved pairing") { session.connections.contains { $0.id == "encrypted-test" } }

        session.forgetConnection(id: "encrypted-test")
        try await wait(for: "the removal") { count("DELETE") == 1 }
        XCTAssertFalse(session.connections.contains { $0.id == "encrypted-test" })
        XCTAssertEqual(givenBack.count, session.connections.isEmpty ? 1 : 0)
        XCTAssertFalse(computer.outerHeaders.contains { $0.contains("/api/push") })
    }

    func testARefusedComputerStaysRefusedAfterARelaunch() async throws {
        let forger = try await computer(forged: true)
        let first = try launch(pairing(forger))
        try await wait(for: "the refusal") { first.status == .unauthorized }
        XCTAssertTrue(first.computerNotVerified)
        XCTAssertTrue(forger.heads.isEmpty)
        first.disconnect()

        let honest = try await computer()
        let second = try launch(pairing(honest))
        try await wait(for: "the refusal after a relaunch") { second.status == .unauthorized }
        XCTAssertTrue(second.computerNotVerified)
        let compacted = await second.compact(bot: scout)
        XCTAssertFalse(compacted)
        XCTAssertTrue(honest.offered.isEmpty)
    }
}

@MainActor
private final class Counter {
    var count = 0
}
