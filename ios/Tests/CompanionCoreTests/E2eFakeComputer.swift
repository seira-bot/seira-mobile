import CryptoKit
import Foundation
import Network
import XCTest
@testable import CompanionCore

extension SymmetricKey {
    var e2eBytes: Data { withUnsafeBytes { Data($0) } }
}

struct E2eTestFailure: Error {
    let message: String
}

/// The responder, written from the wire spec for tests only. A nil answer is the close with 4001.
struct E2eTestComputer {
    struct Step {
        let name: String
        let hash: Data
        let chainingKey: Data
        let key: Data?
    }

    struct Accepted {
        let message2: Data
        let session: E2eSession
        let steps: [Step]
    }

    private struct Payload1: Decodable {
        let v: Int
        let conn: String
        let app: String?
    }

    let transport: P256.KeyAgreement.PrivateKey
    let route: E2eRoute
    let psks: [SymmetricKey]
    var ephemeral = P256.KeyAgreement.PrivateKey()
    var payload2: (String) -> String = { #"{"v":1,"conn":"\#($0)"}"# }

    func accept(_ message1: Data) throws -> Accepted? {
        guard (81...593).contains(message1.count) else { return nil }
        for psk in psks {
            do {
                if let accepted = try answer(message1, psk: psk) { return accepted }
            } catch is E2eError {
                continue
            }
        }
        return nil
    }

    private func answer(_ message1: Data, psk: SymmetricKey) throws -> Accepted? {
        let remote = Data(message1.prefix(65))
        let own = ephemeral.publicKey.x963Representation
        var state = NoiseSymmetricState(route: route, responderStatic: transport.publicKey.x963Representation)
        var steps = [Self.step("s", state)]
        state.mixKeyAndHash(psk)
        steps.append(Self.step("msg1.psk", state))
        state.mixHash(remote)
        state.mixKey(remote)
        steps.append(Self.step("msg1.e", state))
        state.mixKey(try E2eP256.dh(transport, remote))
        steps.append(Self.step("msg1.es", state))
        guard let conn = Self.conn(try state.decryptAndHash(Data(message1.dropFirst(65)))) else { return nil }
        steps.append(Self.step("msg1.payload", state))
        state.mixHash(own)
        state.mixKey(own)
        steps.append(Self.step("msg2.e", state))
        state.mixKey(try E2eP256.dh(ephemeral, remote))
        steps.append(Self.step("msg2.ee", state))
        let message2 = try own + state.encryptAndHash(Data(payload2(conn).utf8))
        steps.append(Self.step("msg2.payload", state))
        let keys = state.split()
        let session = E2eSession(
            sending: NoiseCipherState(key: keys.computerToPhone),
            receiving: NoiseCipherState(key: keys.phoneToComputer),
            handshakeHash: state.handshakeHash
        )
        return Accepted(message2: message2, session: session, steps: steps)
    }

    private static func step(_ name: String, _ state: NoiseSymmetricState) -> Step {
        Step(
            name: name,
            hash: state.handshakeHash,
            chainingKey: state.chainingKey.e2eBytes,
            key: state.cipher?.key.e2eBytes
        )
    }

    private static func conn(_ payload1: Data) -> String? {
        guard let payload = try? JSONDecoder().decode(Payload1.self, from: payload1),
              payload.v == 1,
              (payload.app ?? "").utf16.count <= 40,
              PhoneSecretCrypto.decodeBase64URL(payload.conn)?.count == 16
        else { return nil }
        return payload.conn
    }
}

/// What stands between the phone and a `FakeComputer`. It can read, change and close, but it holds no key.
struct FakeRelay {
    var toPhone: (Data) -> Data = { $0 }
    var toComputer: (Data) -> Data = { $0 }
    /// What the relay does with the first message of the phone.
    var answer: (FakeComputer) -> Void = { $0.sendText(#"{"t":"ready"}"#) }
}

/// One computer that answers each request with `body`, or with what `reply` makes of it. With `relay` it is behind one.
/// A new connection starts a new session. Everything is confined to `queue`.
final class FakeComputer: @unchecked Sendable {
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
    /// Makes the whole HTTP answer of the request head and body. Nil leaves it to `reply` and `body`.
    private let respond: ((String, Data) -> Data?)?
    private var socket: NWConnection?
    private var session: E2eSession?
    private var mux = YamuxMux(role: .computer)
    private var requests: [UInt32: Data] = [:]
    private var outgoing: [UInt32: Data] = [:]
    private var requestHeads: [String] = []
    private var streamBytes = Data()
    private var openedStreams = 0
    private var code: UInt16?
    private let relay: FakeRelay?
    private var relayTexts: [String] = []
    private var relayBytes: [Data] = []

    init(
        _ responder: E2eTestComputer, subprotocol: String? = "seira-e2e.v1",
        message2: @escaping (Data) -> Data = { $0 }, status: String = "200 OK", body: Data = Data(),
        reply: ((Data, Data) -> Data)? = nil, relay: FakeRelay? = nil, respond: ((String, Data) -> Data?)? = nil
    ) throws {
        self.responder = responder
        self.message2 = message2
        self.status = status
        self.body = body
        self.reply = reply
        self.relay = relay
        self.respond = respond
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
    /// The unencrypted messages that the relay got from the phone.
    var hellos: [String] { queue.sync { relayTexts } }
    /// Every binary message that passed through the relay, before it changed any.
    var seen: [Data] { queue.sync { relayBytes } }
    /// The count of `seen`, for a block that already runs on `queue`.
    var seenOnQueue: Int { relayBytes.count }

    func endpoint(priority: Int = 0) throws -> CompanionEndpoint {
        let port = Int(try XCTUnwrap(listener.port).rawValue)
        return try XCTUnwrap(CompanionEndpoint.direct(host: "127.0.0.1", port: port, kind: .lan, priority: priority))
    }

    func relayURL() throws -> URL {
        let port = try XCTUnwrap(listener.port).rawValue
        return try XCTUnwrap(URL(string: "ws://127.0.0.1:\(port)/v1/phone"))
    }

    func start() async throws {
        let ready = XCTestExpectation(description: "the fake computer listens")
        listener.stateUpdateHandler = { if case .ready = $0 { ready.fulfill() } }
        listener.newConnectionHandler = { [weak self] connection in
            guard let self else { return }
            self.socket = connection
            self.session = nil
            self.mux = YamuxMux(role: .computer)
            self.requests = [:]
            self.outgoing = [:]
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

    func closeOutside(_ code: UInt16) {
        queue.async { self.close(code) }
    }

    func later(_ seconds: Double, _ work: @escaping (FakeComputer) -> Void) {
        queue.asyncAfter(deadline: .now() + seconds) { work(self) }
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
            if let relay = self.relay {
                if (metadata as? NWProtocolWebSocket.Metadata)?.opcode == .text {
                    self.relayTexts.append(String(decoding: data, as: UTF8.self))
                    relay.answer(self)
                } else {
                    self.relayBytes.append(data)
                    self.receive(relay.toComputer(data))
                }
            } else {
                self.receive(data)
            }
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
                sendToPhone(message2(accepted.message2))
            } else {
                close(4001)
            }
        } catch is E2eError where relay != nil {
            close(4000)
        } catch {
            XCTFail("the fake computer got \(error)")
        }
    }

    private func drain() {
        for event in mux.takeEvents() {
            switch event {
            case .send(let frame):
                if let record = try? session?.seal(frame) { sendToPhone(record) }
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
        let content = Data(bytes[end.upperBound...])
        if let whole = respond?(head, content) {
            outgoing[id] = whole
            return
        }
        var answer = body
        if let reply, let session { answer = reply(content, session.handshakeHash) }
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

    private func sendToPhone(_ bytes: Data) {
        guard let relay else { return send(bytes) }
        relayBytes.append(bytes)
        send(relay.toPhone(bytes))
    }

    func sendText(_ text: String) {
        send(Data(text.utf8), opcode: .text)
    }

    private func send(_ bytes: Data, opcode: NWProtocolWebSocket.Opcode = .binary) {
        let context = NWConnection.ContentContext(
            identifier: "message", metadata: [NWProtocolWebSocket.Metadata(opcode: opcode)]
        )
        socket?.send(content: bytes, contentContext: context, isComplete: true, completion: .idempotent)
    }

    func close(_ code: UInt16, _ reason: String? = nil) {
        let metadata = NWProtocolWebSocket.Metadata(opcode: .close)
        metadata.closeCode = .privateCode(code)
        let context = NWConnection.ContentContext(identifier: "close", metadata: [metadata])
        let content = reason.map { Data($0.utf8) }
        socket?.send(content: content, contentContext: context, isComplete: true, completion: .idempotent)
    }
}
