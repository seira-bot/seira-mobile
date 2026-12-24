import CryptoKit
import Foundation
import Network
import XCTest
@testable import CompanionCore

private let token = "synthetic-device-token"
private let device = "device-1"
private let operation = "0123456789abcdef0123456789abcdef"
private let oldEnvironment = "env-old"
private let newEnvironment = "env-new"

/// The phone's direct route against a computer that is written from the wire spec.
final class E2eLinkTests: XCTestCase {
    private let key = P256.KeyAgreement.PrivateKey()

    private func pinnedPsk() throws -> SymmetricKey {
        let keyId = try E2eKeys.keyId(transportPublicKey: key.publicKey.x963Representation)
        return try E2eKeys.psk(credential: token, keyId: keyId)
    }

    private func computer(
        transport: P256.KeyAgreement.PrivateKey? = nil,
        subprotocol: String? = "seira-e2e.v1",
        message2: @escaping (Data) -> Data = { $0 },
        status: String = "200 OK",
        body: Data = Data(#"{"ok":true}"#.utf8),
        reply: ((Data, Data) -> Data)? = nil
    ) async throws -> FakeComputer {
        let responder = E2eTestComputer(transport: transport ?? key, route: .direct, psks: [try pinnedPsk()])
        let computer = try FakeComputer(
            responder, subprotocol: subprotocol, message2: message2, status: status, body: body, reply: reply
        )
        try await computer.start()
        addTeardownBlock { computer.stop() }
        return computer
    }

    private func connection(_ endpoints: [CompanionEndpoint], pinned: Bool = true) -> Connection {
        var connection = Connection(name: "Computer", host: "127.0.0.1", port: 8810, endpoints: endpoints)
        connection.transportPinSettled = true
        connection.companionDeviceId = device
        if pinned {
            connection.transportPublicKey = PhoneSecretCrypto.encodeBase64URL(key.publicKey.x963Representation)
        }
        return connection
    }

    private func open(_ endpoints: CompanionEndpoint..., token credential: String = token) async throws -> E2eLink {
        try await E2eLink.open(connection: connection(endpoints), token: credential, app: "test 1.0")
    }

    private func openError(_ connection: Connection, token credential: String = token) async -> Error? {
        do {
            _ = try await E2eLink.open(connection: connection, token: credential, app: "test 1.0")
            return nil
        } catch {
            return error
        }
    }

    private func get(_ link: E2eLink, body: [String: Any]? = nil) async throws -> Data {
        let request = try link.client.makeRequest(body == nil ? "GET" : "POST", "/api/health", body: body)
        return try await plainSession().data(for: request).0
    }

    private func plainSession() -> URLSession {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.connectionProxyDictionary = [:]
        return URLSession(configuration: configuration)
    }

    func testARequestTravelsOnlyInsideTheSession() async throws {
        let computer = try await self.computer()
        let link = try await open(try computer.endpoint())
        XCTAssertTrue(link.isOpen)
        let answer = try await get(link)
        XCTAssertEqual(String(decoding: answer, as: UTF8.self), #"{"ok":true}"#)

        let head = try XCTUnwrap(computer.heads.first)
        XCTAssertTrue(head.hasPrefix("GET /api/health HTTP/1.1"))
        XCTAssertTrue(head.contains("Authorization: Bearer \(token)"))
        XCTAssertEqual(computer.offered, [["seira-e2e.v1"]])
        XCTAssertFalse(computer.outerHeaders.contains { $0.lowercased().hasPrefix("authorization") })
        XCTAssertFalse(computer.outerHeaders.contains { $0.contains(token) })
        withExtendedLifetime(link) {}
    }

    func testALocalConnectionWithoutTheSecretOpensNoStream() async throws {
        let computer = try await self.computer()
        let link = try await open(try computer.endpoint())
        let good = try link.client.makeRequest("GET", "/api/health")
        XCTAssertNotNil(good.value(forHTTPHeaderField: E2eOrigin.header))
        for secret in [nil, "", "wrong"] {
            var request = good
            request.setValue(secret, forHTTPHeaderField: E2eOrigin.header)
            do {
                _ = try await plainSession().data(for: request)
                XCTFail("a request without the secret was answered")
            } catch {}
        }
        XCTAssertEqual(computer.streams, 0)
        _ = try await get(link)
        XCTAssertEqual(computer.heads.count, 1)
        withExtendedLifetime(link) {}
    }

    func testAComputerWithAnotherKeySeesNoStreamAndNoBearer() async throws {
        let other = try await self.computer(transport: P256.KeyAgreement.PrivateKey())
        let direct = try await self.computer()
        // It cannot read message 1, so the honest answer is 4001 and the next route is tried.
        let link = try await open(try other.endpoint(), try direct.endpoint(priority: 1))
        XCTAssertEqual(link.endpoint, try direct.endpoint(priority: 1))
        XCTAssertEqual(other.streams, 0)
        XCTAssertTrue(other.received.isEmpty)
        XCTAssertFalse(other.outerHeaders.contains { $0.contains(token) })
    }

    func testAForgedAnswerStopsAtOnceWithoutAnotherRoute() async throws {
        let forger = try await self.computer(message2: { message in
            var forged = message
            forged[forged.endIndex - 1] ^= 1
            return forged
        })
        let second = try await self.computer()
        let routes = [try forger.endpoint(), try second.endpoint(priority: 1)]
        let error = await openError(connection(routes))
        XCTAssertTrue(error is ComputerNotVerifiedError)
        await fulfillment(of: [forger.closed], timeout: 10)
        XCTAssertEqual(forger.closeCode, 4000)
        XCTAssertTrue(forger.received.isEmpty)
        XCTAssertTrue(second.offered.isEmpty)
    }

    func testAPairingWithoutAPinOpensNothing() async throws {
        let computer = try await self.computer()
        let error = await openError(connection([try computer.endpoint()], pinned: false))
        XCTAssertTrue(error is ComputerNotVerifiedError)
        XCTAssertTrue(computer.offered.isEmpty)
    }

    func testAHostedRouteIsNeverDialed() async throws {
        let hosted = try XCTUnwrap(
            CompanionEndpoint(url: "https://computer.example.com", kind: .hosted, priority: 0)
        )
        let error = await openError(connection([hosted]))
        XCTAssertEqual(error as? E2eLinkError, .noDirectRoute)
    }

    func testAServerWithoutTheSubprotocolIsRefused() async throws {
        let computer = try await self.computer(subprotocol: nil)
        let error = await openError(connection([try computer.endpoint()]))
        XCTAssertEqual(error as? E2eLinkError, .notSupported)
        XCTAssertEqual(computer.offered, [["seira-e2e.v1"]])
        XCTAssertTrue(computer.received.isEmpty)
        XCTAssertEqual(computer.streams, 0)
    }

    func testAServerWithAnotherSubprotocolIsRefused() async throws {
        let computer = try await self.computer(subprotocol: "chat")
        let error = await openError(connection([try computer.endpoint()]))
        // URLSession may refuse this answer before the channel sees it, so the exact case is not fixed.
        XCTAssertTrue(error is E2eLinkError)
        XCTAssertEqual(computer.offered, [["seira-e2e.v1"]])
        XCTAssertTrue(computer.received.isEmpty)
        XCTAssertEqual(computer.streams, 0)
    }

    func testARemovedPhoneIsToldToPairAgain() async throws {
        let computer = try await self.computer()
        let error = await openError(connection([try computer.endpoint()]), token: "another-token")
        XCTAssertTrue(error is PhoneRemovedError)
        XCTAssertEqual(error?.localizedDescription, "This phone was removed from your computer. Pair again.")

        let live = try await self.computer()
        let link = try await open(try live.endpoint())
        live.goAway(Yamux.GoAway.removed)
        await fulfillment(of: [live.closed], timeout: 10)
        XCTAssertTrue(link.failure is PhoneRemovedError)
        XCTAssertFalse(link.isOpen)
    }

    func testABadRecordClosesTheSessionAndTheClient() async throws {
        let computer = try await self.computer()
        let link = try await open(try computer.endpoint())
        computer.sendRaw(Data(count: 40))
        await fulfillment(of: [computer.closed], timeout: 10)
        XCTAssertEqual(computer.closeCode, 4000)
        XCTAssertFalse(link.isOpen)
        XCTAssertThrowsError(try link.client.makeRequest("GET", "/api/health")) { error in
            XCTAssertEqual(error as? E2eLinkError, .protocolViolation)
        }
    }

    func testARedirectNeverLeavesTheSession() async throws {
        let outside = try OutsideServer()
        let port = try await outside.start()
        addTeardownBlock { outside.stop() }
        let computer = try await self.computer(status: "302 Found\r\nLocation: http://127.0.0.1:\(port)/elsewhere")
        let link = try await open(try computer.endpoint())

        let request = try link.client.makeRequest("GET", "/api/health")
        await assertRedirectIsAnError { try await link.client.send(request) }
        await assertRedirectIsAnError { for try await _ in try link.client.events(since: nil) {} }
        let browser = BrowserLiveClient(client: link.client)
        await assertRedirectIsAnError { for try await _ in browser.live(botId: "bot") {} }
        try? await link.client.probeRoute()
        XCTAssertEqual(computer.heads.count, 4)
        XCTAssertEqual(outside.connections, 0)

        // A session that follows redirects does reach the other server, so the zero above means something.
        _ = try? await get(link)
        XCTAssertGreaterThan(outside.connections, 0)
        withExtendedLifetime(link) {}
    }

    private func assertRedirectIsAnError(
        _ work: () async throws -> Void, file: StaticString = #filePath, line: UInt = #line
    ) async {
        do {
            try await work()
            XCTFail("the redirect was accepted", file: file, line: line)
        } catch {
            guard case APIError.status(code: 302, message: _) = error else {
                return XCTFail("got \(error)", file: file, line: line)
            }
        }
    }

    func testLargeBodiesPassTheWindowInBothDirections() async throws {
        let answer = Data((0..<5 * 1024 * 1024).map { UInt8($0 % 251) })
        let computer = try await self.computer(body: answer)
        let link = try await open(try computer.endpoint())
        // Nothing is consumed on the fake computer, so this stays below its receive window of 2 MiB.
        let upload = String(repeating: "a", count: 1024 * 1024)
        let received = try await get(link, body: ["text": upload])
        XCTAssertTrue(received == answer)
        link.close()
        await fulfillment(of: [computer.closed], timeout: 10)
        XCTAssertEqual(computer.closeCode, 1000)
        XCTAssertGreaterThan(computer.received.count, upload.utf8.count)
    }

    // MARK: - The proof of a workspace switch

    private let finished = PhoneWorkspaceSwitch(
        id: operation, workspaceId: "work", environmentId: newEnvironment, state: "done"
    )

    /// What the computer signs for the switch it finished, with the fields that `change` makes of it.
    private func proof(
        signer: P256.KeyAgreement.PrivateKey? = nil,
        change: @escaping (inout PhoneWorkspaceSwitchProof) -> Void = { _ in }
    ) -> (Data, Data) -> Data {
        let pin = key.publicKey.x963Representation
        let signingKey = signer ?? key
        return { body, handshakeHash in
            guard let request = try? JSONDecoder().decode([String: String].self, from: body),
                  let nonce = request["nonce"].flatMap(PhoneSecretCrypto.canonicalBase64URL)
            else { return Data() }
            let challenge = E2eSwitchChallenge(
                transportPublicKey: pin, handshakeHash: handshakeHash, deviceId: device, now: { 0 }, nonce: nonce
            )
            var fields = PhoneWorkspaceSwitchProof(
                v: 1,
                operationId: operation,
                fromWorkspaceId: "local",
                fromEnvironmentId: oldEnvironment,
                workspaceId: "work",
                environmentId: newEnvironment,
                issuedAt: 1_000,
                expiresAt: 121_000,
                signature: ""
            )
            change(&fields)
            guard let signed = try? challenge.signed(fields, by: signingKey),
                  let answer = try? JSONEncoder().encode(PhoneWorkspaceSwitchProofAnswer(proof: signed))
            else { return Data() }
            return answer
        }
    }

    /// The guard of a switch that this phone started and the computer accepted.
    private func startedGuard() -> WorkspaceSwitchGuard {
        let pinGuard = WorkspaceSwitchGuard(initialPin: oldEnvironment, now: { 0 })
        _ = pinGuard.begin(pairingId: "pairing", workspaceId: "work", targetEnvironmentId: newEnvironment)
        XCTAssertTrue(pinGuard.bind(
            pairingId: "pairing", operationId: operation, workspaceId: "work", environmentId: newEnvironment
        ))
        return pinGuard
    }

    func testAProofOfThePairedComputerMovesThePinOnceAndCarriesNoBearer() async throws {
        let computer = try await self.computer(reply: proof())
        let link = try await open(try computer.endpoint())
        let pinGuard = startedGuard()
        let completion = await link.proveWorkspaceSwitch(finished)
        XCTAssertEqual(pinGuard.pin, oldEnvironment)
        XCTAssertEqual(
            pinGuard.complete(pairingId: "pairing", completion: completion), .repinned(environmentId: newEnvironment)
        )
        XCTAssertEqual(pinGuard.pin, newEnvironment)
        XCTAssertEqual(pinGuard.complete(pairingId: "pairing", completion: completion), .rejected(.noPendingSwitch))

        XCTAssertEqual(computer.heads.count, 1)
        let head = try XCTUnwrap(computer.heads.first)
        XCTAssertTrue(head.hasPrefix("POST /api/phones/self/workspaces/switch/\(operation)/proof HTTP/1.1"))
        XCTAssertFalse(head.lowercased().contains("authorization"))
        XCTAssertNil(computer.received.range(of: Data(token.utf8)))
        withExtendedLifetime(link) {}
    }

    func testAServerThatOnlyCopiesTheEnvironmentGetsNoPinChange() async throws {
        let computer = try await self.computer(reply: proof(signer: P256.KeyAgreement.PrivateKey()))
        let link = try await open(try computer.endpoint())
        let completion = await link.proveWorkspaceSwitch(finished)
        XCTAssertNil(completion)
        XCTAssertEqual(computer.heads.count, 1)
        let pinGuard = startedGuard()
        XCTAssertEqual(
            pinGuard.complete(pairingId: "pairing", completion: completion), .rejected(.verificationFailed)
        )
        XCTAssertEqual(pinGuard.pin, oldEnvironment)
        withExtendedLifetime(link) {}
    }

    func testARepeatedProofIsRefusedInTheSameSessionAndInAnother() async throws {
        let answer = proof()
        let kept = Kept<Data?>(nil)
        let replay: (Data, Data) -> Data = { body, handshakeHash in
            let first = kept.value ?? answer(body, handshakeHash)
            kept.value = first
            return first
        }
        let computer = try await self.computer(reply: replay)
        let link = try await open(try computer.endpoint())
        let first = await link.proveWorkspaceSwitch(finished)
        XCTAssertNotNil(first)
        let again = await link.proveWorkspaceSwitch(finished)
        XCTAssertNil(again)

        let other = try await self.computer(reply: replay)
        let otherLink = try await open(try other.endpoint())
        let elsewhere = await otherLink.proveWorkspaceSwitch(finished)
        XCTAssertNil(elsewhere)
        XCTAssertEqual(other.heads.count, 1)
        withExtendedLifetime((link, otherLink)) {}
    }

    func testAProofThatComesAfterItExpiredIsRefused() async throws {
        let answer = proof()
        let clock = Kept<Int64>(0)
        let computer = try await self.computer(reply: { body, handshakeHash in
            clock.value = 120_000
            return answer(body, handshakeHash)
        })
        let link = try await open(try computer.endpoint())
        let completion = await link.proveWorkspaceSwitch(finished, now: { clock.value })
        XCTAssertNil(completion)
        XCTAssertEqual(computer.heads.count, 1)
        withExtendedLifetime(link) {}
    }

    func testASignedProofOfAnotherSwitchKeepsThePin() async throws {
        let others: [(WorkspaceSwitchRejection, (inout PhoneWorkspaceSwitchProof) -> Void)] = [
            (.wrongOperation, { $0.operationId = String(repeating: "f", count: 32) }),
            (.wrongWorkspace, { $0.workspaceId = "other" }),
            (.wrongEnvironment, { $0.environmentId = "env-other" }),
        ]
        for (reason, change) in others {
            let computer = try await self.computer(reply: proof(change: change))
            let link = try await open(try computer.endpoint())
            let pinGuard = startedGuard()
            let completion = await link.proveWorkspaceSwitch(finished)
            XCTAssertEqual(pinGuard.complete(pairingId: "pairing", completion: completion), .rejected(reason))
            XCTAssertEqual(pinGuard.pin, oldEnvironment)
            withExtendedLifetime(link) {}
        }
    }

    func testAnAnswerWithoutAProofIsNoProof() async throws {
        let answers = [
            ("409 Conflict", #"{"error":"proof_used"}"#),
            ("200 OK", "{}"),
            ("200 OK", #"{"proof":{"v":1,"environmentId":"env-new"}}"#),
        ]
        for (status, body) in answers {
            let computer = try await self.computer(status: status, body: Data(body.utf8))
            let link = try await open(try computer.endpoint())
            let completion = await link.proveWorkspaceSwitch(finished)
            XCTAssertNil(completion, body)
            XCTAssertEqual(computer.heads.count, 1, body)
            withExtendedLifetime(link) {}
        }
        let computer = try await self.computer(reply: proof())
        let link = try await open(try computer.endpoint())
        link.close()
        let completion = await link.proveWorkspaceSwitch(finished)
        XCTAssertNil(completion)
    }

    func testAPairingWithoutADeviceIdAsksNothing() async throws {
        for id in [nil, ""] {
            let computer = try await self.computer(reply: proof())
            var unnamed = connection([try computer.endpoint()])
            unnamed.companionDeviceId = id
            let link = try await E2eLink.open(connection: unnamed, token: token, app: "test 1.0")
            let completion = await link.proveWorkspaceSwitch(finished)
            XCTAssertNil(completion)
            XCTAssertEqual(computer.streams, 0)
            withExtendedLifetime(link) {}
        }
    }
}

/// A value that the queue of a fake computer and a test share.
private final class Kept<Value>: @unchecked Sendable {
    private let lock = NSLock()
    private var current: Value

    init(_ value: Value) {
        current = value
    }

    var value: Value {
        get { lock.withLock { current } }
        set { lock.withLock { current = newValue } }
    }
}

/// Counts the connections that arrive outside the session, and closes them.
private final class OutsideServer: @unchecked Sendable {
    private let queue = DispatchQueue(label: "outside-server")
    private let listener: NWListener
    private var count = 0

    init() throws {
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: .ipv4(.loopback), port: .any)
        listener = try NWListener(using: parameters)
    }

    var connections: Int { queue.sync { count } }

    func start() async throws -> UInt16 {
        let ready = XCTestExpectation(description: "the outside server listens")
        listener.stateUpdateHandler = { if case .ready = $0 { ready.fulfill() } }
        listener.newConnectionHandler = { [weak self] connection in
            self?.count += 1
            connection.cancel()
        }
        listener.start(queue: queue)
        let result = await XCTWaiter().fulfillment(of: [ready], timeout: 10)
        guard result == .completed, let port = listener.port else {
            throw E2eTestFailure(message: "the outside server did not start")
        }
        return port.rawValue
    }

    func stop() {
        listener.cancel()
    }
}

/// One computer that answers each request with `body`, or with what `reply` makes of it. Everything is confined to `queue`.
private final class FakeComputer: @unchecked Sendable {
    let closed = XCTestExpectation(description: "the phone closed the session")

    private final class Upgrades: @unchecked Sendable {
        var offers: [[String]] = []
        var headerLines: [String] = []
    }

    private let queue = DispatchQueue(label: "fake-computer")
    private let upgrades = Upgrades()
    private let listener: NWListener
    private let responder: E2eTestComputer
    private let message2: (Data) -> Data
    /// The status line after the version, and any header lines below it.
    private let status: String
    private let body: Data
    /// Makes the answer of the request body and the handshake hash, in place of `body`.
    private let reply: ((Data, Data) -> Data)?
    private var socket: NWConnection?
    private var session: E2eSession?
    private var mux = YamuxMux(role: .computer)
    private var requests: [UInt32: Data] = [:]
    private var outgoing: [UInt32: Data] = [:]
    private var requestHeads: [String] = []
    private var streamBytes = Data()
    private var openedStreams = 0
    private var code: UInt16?

    init(
        _ responder: E2eTestComputer, subprotocol: String?, message2: @escaping (Data) -> Data, status: String,
        body: Data, reply: ((Data, Data) -> Data)?
    ) throws {
        self.responder = responder
        self.message2 = message2
        self.status = status
        self.body = body
        self.reply = reply
        let options = NWProtocolWebSocket.Options()
        // The listener copies the options, so the handler must be there before it exists.
        options.setClientRequestHandler(queue) { [upgrades] subprotocols, headers in
            upgrades.offers.append(subprotocols)
            upgrades.headerLines += headers.map { "\($0.name): \($0.value)" }
            return NWProtocolWebSocket.Response(status: .accept, subprotocol: subprotocol, additionalHeaders: nil)
        }
        let parameters = NWParameters.tcp
        parameters.defaultProtocolStack.applicationProtocols.insert(options, at: 0)
        parameters.requiredLocalEndpoint = .hostPort(host: .ipv4(.loopback), port: .any)
        listener = try NWListener(using: parameters)
    }

    var offered: [[String]] { queue.sync { upgrades.offers } }
    var outerHeaders: [String] { queue.sync { upgrades.headerLines } }
    var heads: [String] { queue.sync { requestHeads } }
    var received: Data { queue.sync { streamBytes } }
    var streams: Int { queue.sync { openedStreams } }
    var closeCode: UInt16? { queue.sync { code } }

    func endpoint(priority: Int = 0) throws -> CompanionEndpoint {
        let port = Int(try XCTUnwrap(listener.port).rawValue)
        return try XCTUnwrap(CompanionEndpoint.direct(host: "127.0.0.1", port: port, kind: .lan, priority: priority))
    }

    func start() async throws {
        let ready = XCTestExpectation(description: "the fake computer listens")
        listener.stateUpdateHandler = { if case .ready = $0 { ready.fulfill() } }
        listener.newConnectionHandler = { [weak self] connection in
            guard let self else { return }
            self.socket = connection
            connection.start(queue: self.queue)
            self.receiveNext(connection)
        }
        listener.start(queue: queue)
        let result = await XCTWaiter().fulfillment(of: [ready], timeout: 10)
        guard result == .completed else { throw E2eTestFailure(message: "the fake computer did not start") }
    }

    func stop() {
        queue.async {
            self.listener.cancel()
            self.socket?.cancel()
        }
    }

    func goAway(_ code: UInt32) {
        queue.async {
            self.mux.goAway(code)
            self.drain()
        }
    }

    func sendRaw(_ bytes: Data) {
        queue.async { self.send(bytes) }
    }

    private func receiveNext(_ connection: NWConnection) {
        connection.receiveMessage { [weak self] data, context, _, error in
            guard let self else { return }
            let metadata = context?.protocolMetadata(definition: NWProtocolWebSocket.definition)
            if let socket = metadata as? NWProtocolWebSocket.Metadata, socket.opcode == .close {
                self.code = Self.number(socket.closeCode)
                self.closed.fulfill()
                return
            }
            guard error == nil, let data else { return }
            self.receive(data)
            self.receiveNext(connection)
        }
    }

    private static func number(_ code: NWProtocolWebSocket.CloseCode) -> UInt16 {
        switch code {
        case .protocolCode(let defined): return defined.rawValue
        case .applicationCode(let value), .privateCode(let value): return value
        @unknown default: return 0
        }
    }

    private func receive(_ bytes: Data) {
        do {
            if let session {
                try mux.receive(session.open(bytes))
                drain()
                pump()
            } else if let accepted = try responder.accept(bytes) {
                session = accepted.session
                send(message2(accepted.message2))
            } else {
                close(4001)
            }
        } catch {
            XCTFail("the fake computer got \(error)")
        }
    }

    private func drain() {
        for event in mux.takeEvents() {
            switch event {
            case .send(let frame):
                if let record = try? session?.seal(frame) { send(record) }
            case .opened(let id):
                openedStreams += 1
                mux.accept(id)
                drain()
            case .data(let id, let data):
                streamBytes.append(data)
                request(id, data)
            default:
                break
            }
        }
    }

    private func request(_ id: UInt32, _ data: Data) {
        guard outgoing[id] == nil else { return }
        var bytes = requests[id] ?? Data()
        bytes.append(data)
        requests[id] = bytes
        guard let end = bytes.range(of: Data("\r\n\r\n".utf8)) else { return }
        let head = String(decoding: bytes[..<end.lowerBound], as: UTF8.self)
        guard bytes.count - end.upperBound >= Self.contentLength(head) else { return }
        requestHeads.append(head)
        requests[id] = nil
        var answer = body
        if let reply, let session { answer = reply(Data(bytes[end.upperBound...]), session.handshakeHash) }
        outgoing[id] = Data("HTTP/1.1 \(status)\r\nContent-Length: \(answer.count)\r\n\r\n".utf8) + answer
    }

    private static func contentLength(_ head: String) -> Int {
        for line in head.components(separatedBy: "\r\n") where line.lowercased().hasPrefix("content-length:") {
            return Int(line.dropFirst("content-length:".count).trimmingCharacters(in: .whitespaces)) ?? 0
        }
        return 0
    }

    private func pump() {
        for (id, bytes) in outgoing {
            var left = bytes
            while !left.isEmpty {
                let taken = mux.write(id, left)
                if taken == 0 { break }
                left = Data(left.dropFirst(taken))
            }
            outgoing[id] = left.isEmpty ? nil : left
        }
        drain()
    }

    private func send(_ bytes: Data) {
        let context = NWConnection.ContentContext(
            identifier: "record", metadata: [NWProtocolWebSocket.Metadata(opcode: .binary)]
        )
        socket?.send(content: bytes, contentContext: context, isComplete: true, completion: .idempotent)
    }

    private func close(_ code: UInt16) {
        let metadata = NWProtocolWebSocket.Metadata(opcode: .close)
        metadata.closeCode = .privateCode(code)
        let context = NWConnection.ContentContext(identifier: "close", metadata: [metadata])
        socket?.send(content: nil, contentContext: context, isComplete: true, completion: .idempotent)
    }
}
