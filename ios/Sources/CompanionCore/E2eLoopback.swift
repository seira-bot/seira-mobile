import CryptoKit
import Foundation
import Network

/// How a `CompanionClient` reaches the computer through the loopback listener of a session. Without a listener there is
/// no session yet, and no request can leave.
struct E2eOrigin: Sendable {
    static let header = "X-SEIRA-Loopback"

    let loopback: E2eLoopback?
    let port: UInt16
    /// For event streams: the tuning of the shared one, but never through a proxy.
    let streaming: URLSession

    static func withoutSession(streaming: URLSession) -> E2eOrigin {
        E2eOrigin(loopback: nil, port: 0, streaming: streaming)
    }

    /// Security invariant: no address without a session, so that nothing goes to a port that is not ours any more.
    func url() throws -> URL {
        guard let loopback else { throw E2eLinkError.closed }
        guard loopback.isUsable else { throw loopback.failure ?? E2eLinkError.closed }
        guard let url = URL(string: "http://127.0.0.1:\(port)") else { throw APIError.badURL }
        return url
    }
}

/// Turns each TCP connection on a random port of 127.0.0.1 into one stream of the session.
///
/// Security invariant: every app on the phone can connect to this port. A connection opens a stream only when its first
/// request carries the secret, which never leaves this process. The port stays taken after the session, and refuses
/// everything, until the last client is gone: another app could otherwise take it and receive a late request.
///
/// Confined to the queue of the channel, except for `init`, `isUsable` and `failure`.
final class E2eLoopback: @unchecked Sendable {
    let secret: String
    private let channel: E2eChannel
    private let listener: NWListener
    private var connections: [ObjectIdentifier: E2eLoopbackConnection] = [:]
    private var ready: CheckedContinuation<UInt16, Error>?
    private var isStopped = false

    init(channel: E2eChannel) throws {
        self.channel = channel
        secret = PhoneSecretCrypto.encodeBase64URL(SymmetricKey(size: .bits256).withUnsafeBytes { Data($0) })
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: .ipv4(.loopback), port: .any)
        listener = try NWListener(using: parameters)
    }

    deinit {
        listener.cancel()
    }

    var isUsable: Bool { channel.isOpen }

    var failure: Error? { channel.failure }

    /// Returns the port. Call it once. The session ends when the listener fails.
    func start() async throws -> UInt16 {
        try await withCheckedThrowingContinuation { continuation in
            channel.queue.async {
                self.ready = continuation
                self.listener.stateUpdateHandler = { [weak self] in self?.changed($0) }
                self.listener.newConnectionHandler = { [weak self] in self?.accept($0) }
                self.listener.start(queue: self.channel.queue)
                self.channel.whenEnded { self.stop() }
            }
        }
    }

    private func changed(_ state: NWListener.State) {
        switch state {
        case .ready:
            guard let port = listener.port?.rawValue else { return }
            ready?.resume(returning: port)
            ready = nil
        case .failed(let error), .waiting(let error):
            channel.end(code: E2eChannel.closeNormal, cause: error)
        default:
            break
        }
    }

    private func stop() {
        isStopped = true
        ready?.resume(throwing: E2eLinkError.closed)
        ready = nil
        let open = connections.values
        connections = [:]
        open.forEach { $0.stop() }
    }

    private func accept(_ connection: NWConnection) {
        guard !isStopped else {
            connection.cancel()
            return
        }
        let accepted = E2eLoopbackConnection(connection, channel: channel, secret: secret)
        let id = ObjectIdentifier(accepted)
        connections[id] = accepted
        accepted.start { [weak self] in self?.connections[id] = nil }
    }
}

/// One local TCP connection and its stream. Confined to the queue of the channel.
private final class E2eLoopbackConnection: E2eStreamHandler, @unchecked Sendable {
    private static let maximumHeadBytes = 16 * 1024
    private static let headSeconds = 2.0

    private let connection: NWConnection
    private let channel: E2eChannel
    private let secret: String
    private var onStop: (() -> Void)?
    private var streamId: UInt32?
    /// Bytes from the app that are not in the session yet.
    private var outgoing = Data()
    private var isReading = false
    private var localEnded = false
    private var remoteEnded = false
    private var isStopped = false

    init(_ connection: NWConnection, channel: E2eChannel, secret: String) {
        self.connection = connection
        self.channel = channel
        self.secret = secret
    }

    func start(onStop: @escaping () -> Void) {
        self.onStop = onStop
        connection.stateUpdateHandler = { [weak self] state in
            if case .failed = state { self?.stop() }
        }
        connection.start(queue: channel.queue)
        channel.queue.asyncAfter(deadline: .now() + Self.headSeconds) { [weak self] in
            guard let self, self.streamId == nil else { return }
            self.stop()
        }
        read()
    }

    /// Drops both sides at once, so that the app sees a broken connection and not a short answer.
    func stop() {
        guard !isStopped else { return }
        isStopped = true
        if let streamId { channel.reset(streamId) }
        connection.forceCancel()
        onStop?()
        onStop = nil
    }

    private func read() {
        guard !isReading, !isStopped, !localEnded else { return }
        isReading = true
        let limit = streamId == nil ? Self.maximumHeadBytes - outgoing.count : Yamux.maximumDataPayload
        connection.receive(minimumIncompleteLength: 1, maximumLength: limit) { [weak self] data, _, isLast, error in
            self?.received(data, isLast: isLast, failed: error != nil)
        }
    }

    private func received(_ data: Data?, isLast: Bool, failed: Bool) {
        isReading = false
        guard !isStopped else { return }
        if let data { outgoing.append(data) }
        if failed {
            stop()
            return
        }
        if isLast { localEnded = true }
        if streamId == nil {
            openStream()
        } else {
            forward()
        }
    }

    private func openStream() {
        guard let end = outgoing.range(of: Data("\r\n\r\n".utf8)) else {
            if localEnded || outgoing.count >= Self.maximumHeadBytes {
                stop()
            } else {
                read()
            }
            return
        }
        guard Self.carries(secret, head: outgoing[..<end.lowerBound]),
              let id = try? channel.openStream(self)
        else {
            stop()
            return
        }
        streamId = id
        forward()
    }

    static func carries(_ secret: String, head: Data) -> Bool {
        let lines = String(decoding: head, as: UTF8.self).components(separatedBy: "\r\n").dropFirst()
        let values = lines.compactMap { line -> String? in
            guard let colon = line.firstIndex(of: ":"),
                  line[..<colon].lowercased() == E2eOrigin.header.lowercased()
            else { return nil }
            return line[line.index(after: colon)...].trimmingCharacters(in: .whitespaces)
        }
        guard values.count == 1 else { return false }
        // Compares digests, so the time does not depend on where the first difference is.
        return SHA256.hash(data: Data(values[0].utf8)) == SHA256.hash(data: Data(secret.utf8))
    }

    /// Reads on only when the session took everything, so a slow session slows the app down.
    private func forward() {
        guard let streamId else { return }
        while !outgoing.isEmpty {
            let taken = channel.write(streamId, outgoing)
            guard taken > 0, !isStopped else { return }
            outgoing = Data(outgoing.dropFirst(taken))
        }
        if localEnded {
            channel.finish(streamId)
            closeIfDone()
        } else {
            read()
        }
    }

    private func closeIfDone() {
        guard localEnded, outgoing.isEmpty, remoteEnded, !isStopped else { return }
        isStopped = true
        // Both sides ended the stream, so this only lets go of the handler.
        if let streamId { channel.reset(streamId) }
        connection.cancel()
        onStop?()
        onStop = nil
    }

    // MARK: - From the session

    func streamReceived(_ data: Data) {
        guard let streamId, !isStopped else { return }
        connection.send(content: data, completion: .contentProcessed { [weak self] error in
            guard let self, !self.isStopped else { return }
            if error == nil {
                self.channel.consumed(streamId, data.count)
            } else {
                self.stop()
            }
        })
    }

    func streamEnded() {
        connection.send(
            content: nil, contentContext: .finalMessage, isComplete: true,
            completion: .contentProcessed { [weak self] _ in
                self?.remoteEnded = true
                self?.closeIfDone()
            }
        )
    }

    func streamLost() {
        streamId = nil
        stop()
    }

    func streamWritable() {
        if !outgoing.isEmpty || localEnded { forward() }
    }
}
