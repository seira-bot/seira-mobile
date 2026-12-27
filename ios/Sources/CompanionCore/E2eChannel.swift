import Foundation

/// The computer no longer knows this phone. Only a new pairing helps.
public struct PhoneRemovedError: LocalizedError, Equatable, Sendable {
    public init() {}

    public var errorDescription: String? {
        String(localized: "This phone was removed from your computer. Pair again.")
    }
}

/// Why an encrypted session did not start or did not last. Another attempt can work.
public enum E2eLinkError: LocalizedError, Equatable, Sendable {
    case noDirectRoute
    /// The other side is not a computer that supports encrypted sessions.
    case notSupported
    case timedOut
    /// The connection ended, with the WebSocket close code when there was one.
    case disconnected(code: Int)
    /// The computer sent something that the protocol does not allow.
    case protocolViolation
    /// The session used all its records.
    case usedUp
    /// This phone closed the session.
    case closed

    public var errorDescription: String? {
        switch self {
        case .noDirectRoute:
            String(localized: "This phone has no encrypted route to your computer. Pair it again with a new QR code from your computer.")
        default:
            String(localized: "Can't reach your computer.")
        }
    }
}

/// What one stream reports. Every call comes on the queue of the channel.
protocol E2eStreamHandler: AnyObject {
    func streamReceived(_ data: Data)
    func streamEnded()
    func streamLost()
    func streamWritable()
}

/// One encrypted session over one WebSocket: the handshake, then one yamux frame in each binary message.
/// With `relayHello` the WebSocket goes to a relay, which must first connect the computer.
///
/// Everything below `queue` is confined to that serial queue, and so is every method that does not say otherwise.
/// Sealing and sending are one step on it, because the computer opens records in the order of their nonces.
final class E2eChannel: NSObject, URLSessionWebSocketDelegate, @unchecked Sendable {
    static let subprotocol = "seira-e2e.v1"
    static let closeNormal = 1000
    static let closeGoingAway = 1001
    static let closeProtocol = 4000
    static let closeRejected = 4001
    static let closeDeadline = 4002

    private static let connectSeconds = 5.0
    private static let relayConnectSeconds = 10.0
    /// A relay waits 10 seconds for the computer, then closes with a code that asks for a second try.
    private static let relayReadySeconds = 15.0
    private static let handshakeSeconds = 10.0
    private static let pingSeconds = 20.0
    private static let pongSeconds = 10.0
    private static let lastSendSeconds = 2.0
    private static let closeCodeSeconds = 0.5
    private static let silentSeconds = 35.0
    /// A ping waits behind these bytes, so a slow network must carry them well within `pongSeconds`.
    private static let maximumUnsentBytes = 128 * 1024
    private static let recordLimit = NoiseCipherState.nonceLimit - 1024

    private enum State {
        case idle, connecting, relay, handshake, open, closed
    }

    let queue = DispatchQueue(label: "bot.seira.companion.e2e")

    private let handshake: E2ePhoneHandshake
    private let relayHello: String?
    private let subprotocol: String
    private var state = State.idle
    private var ready: CheckedContinuation<Void, Error>?
    private var urlSession: URLSession?
    private var task: URLSessionWebSocketTask?
    private var session: E2eSession?
    private var mux = YamuxMux(role: .phone)
    private var handlers: [UInt32: E2eStreamHandler] = [:]
    private var endCause: Error?
    private var sentHandshake = false
    private var closeCode: Int?
    private var peerIsLeaving = false
    private var unsentBytes = 0
    private var records: UInt64 = 0
    private var pingValue: UInt32 = 0
    private var awaitedPong: UInt32?
    private var endWatchers: [() -> Void] = []
    private let now: @Sendable () -> Date
    private let transmit: Transmit
    private var lastHeard = Date.distantPast

    /// Hands one message to the WebSocket and reports when it left.
    typealias Transmit = @Sendable (
        URLSessionWebSocketTask, URLSessionWebSocketTask.Message, @escaping @Sendable (Error?) -> Void
    ) -> Void

    init(
        handshake: E2ePhoneHandshake, relayHello: String? = nil, now: @escaping @Sendable () -> Date = { Date() },
        transmit: @escaping Transmit = { task, message, done in task.send(message, completionHandler: done) }
    ) {
        self.handshake = handshake
        self.relayHello = relayHello
        self.now = now
        self.transmit = transmit
        subprotocol = relayHello == nil ? Self.subprotocol : E2eRelay.subprotocol
    }

    // MARK: - From any thread

    /// Returns when message 2 proved that the computer holds the pinned key. `limit` is in seconds and ends the whole
    /// attempt, also when each of its steps is still in time.
    func connect(to url: URL, within limit: Double? = nil) async throws {
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                queue.async { self.start(url, within: limit, continuation) }
            }
        } onCancel: {
            queue.async { self.end(code: Self.closeDeadline, cause: CancellationError()) }
        }
    }

    /// False as soon as no new stream can open. The timers stop while iOS suspends the app, so a long silence by the
    /// clock also counts as the end.
    var isOpen: Bool {
        queue.sync { state == .open && !peerIsLeaving && now().timeIntervalSince(lastHeard) < Self.silentSeconds }
    }

    /// Why the session ended, or nil while it lasts.
    var failure: Error? { queue.sync { endCause } }

    /// Whether the other side took the connection as far as message 1, which a relay does only with a computer.
    var reachedComputer: Bool { queue.sync { sentHandshake } }

    /// What binds a proof to this session, or nil before the computer is verified.
    var handshakeHash: Data? { queue.sync { session?.handshakeHash } }

    /// Ends the session in order.
    func shutdown() {
        queue.async {
            if self.state == .open {
                self.mux.goAway(Yamux.GoAway.normal)
                self.drain()
            }
            self.end(code: Self.closeNormal, cause: E2eLinkError.closed)
        }
    }

    // MARK: - Streams

    func openStream(_ handler: E2eStreamHandler) throws -> UInt32 {
        guard state == .open else { throw endCause ?? E2eLinkError.closed }
        let id = try mux.open()
        handlers[id] = handler
        drain()
        return id
    }

    /// Returns how many bytes it took. 0 means: wait for `streamWritable`.
    func write(_ id: UInt32, _ data: Data) -> Int {
        guard state == .open, unsentBytes <= Self.maximumUnsentBytes else { return 0 }
        let taken = mux.write(id, data)
        drain()
        return taken
    }

    func finish(_ id: UInt32) {
        mux.finish(id)
        drain()
    }

    /// The handler hears nothing more.
    func reset(_ id: UInt32) {
        handlers[id] = nil
        mux.reset(id)
        drain()
    }

    func consumed(_ id: UInt32, _ bytes: Int) {
        mux.consumed(id, bytes)
        drain()
    }

    /// Runs `watcher` once when the session ends, or now if it has ended.
    func whenEnded(_ watcher: @escaping () -> Void) {
        if state == .closed {
            watcher()
        } else {
            endWatchers.append(watcher)
        }
    }

    func end(code: Int, cause: Error) {
        guard state != .closed else { return }
        state = .closed
        endCause = cause
        session?.close()
        let lost = handlers.values
        handlers = [:]
        lost.forEach { $0.streamLost() }
        let watchers = endWatchers
        endWatchers = []
        watchers.forEach { $0() }
        ready?.resume(throwing: cause)
        ready = nil
        closeCode = code
        // A close frame can overtake messages that still wait, and the last GoAway is one of them.
        if unsentBytes == 0 {
            closeSocket()
        } else {
            after(Self.lastSendSeconds) { $0.closeSocket() }
        }
    }

    private func closeSocket() {
        guard let code = closeCode else { return }
        closeCode = nil
        if let reason = URLSessionWebSocketTask.CloseCode(rawValue: code) {
            task?.cancel(with: reason, reason: nil)
        } else {
            task?.cancel()
        }
        // The session keeps its delegate alive until it is invalidated.
        urlSession?.finishTasksAndInvalidate()
        urlSession = nil
    }

    // MARK: - The handshake

    private func start(_ url: URL, within limit: Double?, _ continuation: CheckedContinuation<Void, Error>) {
        guard state == .idle else {
            continuation.resume(throwing: endCause ?? E2eLinkError.closed)
            return
        }
        ready = continuation
        state = .connecting
        let configuration = URLSessionConfiguration.ephemeral
        configuration.connectionProxyDictionary = [:]
        configuration.httpCookieStorage = nil
        configuration.urlCredentialStorage = nil
        configuration.urlCache = nil
        configuration.waitsForConnectivity = false
        let urlSession = URLSession(configuration: configuration, delegate: self, delegateQueue: nil)
        let task = urlSession.webSocketTask(with: url, protocols: [subprotocol])
        // One more byte than a record may have, so that a longer one reaches the check that refuses it.
        task.maximumMessageSize = E2eSession.maximumRecordBytes + 1
        self.urlSession = urlSession
        self.task = task
        task.resume()
        after(relayHello == nil ? Self.connectSeconds : Self.relayConnectSeconds) { channel in
            if channel.state == .connecting { channel.end(code: Self.closeDeadline, cause: E2eLinkError.timedOut) }
        }
        if let limit {
            after(limit) { channel in
                guard channel.state != .open else { return }
                channel.end(code: Self.closeDeadline, cause: E2eLinkError.timedOut)
            }
        }
    }

    private func opened(_ accepted: String?) {
        guard state == .connecting else { return }
        guard accepted == subprotocol else {
            end(code: Self.closeProtocol, cause: E2eLinkError.notSupported)
            return
        }
        if let relayHello {
            state = .relay
            sendMessage(.string(relayHello), relayHello.utf8.count)
            after(Self.relayReadySeconds) { channel in
                if channel.state == .relay { channel.end(code: Self.closeDeadline, cause: E2eLinkError.timedOut) }
            }
        } else {
            startHandshake()
        }
        receiveNext()
    }

    private func startHandshake() {
        state = .handshake
        sentHandshake = true
        sendMessage(.data(handshake.message1), handshake.message1.count)
        after(Self.handshakeSeconds) { channel in
            if channel.state == .handshake { channel.end(code: Self.closeDeadline, cause: E2eLinkError.timedOut) }
        }
    }

    private func verify(_ message2: Data) {
        do {
            session = try handshake.finish(message2)
        } catch {
            end(code: Self.closeProtocol, cause: ComputerNotVerifiedError())
            return
        }
        state = .open
        lastHeard = now()
        after(Self.pingSeconds) { $0.ping() }
        ready?.resume()
        ready = nil
    }

    // MARK: - Messages

    private func receiveNext() {
        task?.receive { [weak self] result in
            guard let self else { return }
            self.queue.async { self.received(result) }
        }
    }

    private func received(_ result: Result<URLSessionWebSocketTask.Message, Error>) {
        guard state == .relay || state == .handshake || state == .open else { return }
        switch result {
        case .success(.data(let bytes)) where state == .handshake:
            verify(bytes)
        case .success(.data(let bytes)) where state == .open:
            receive(bytes)
        case .success(.string(let text)) where state == .relay && E2eRelay.isReady(text):
            startHandshake()
        case .success:
            end(code: Self.closeProtocol, cause: E2eLinkError.protocolViolation)
        case .failure:
            // The close code can arrive a moment after the read fails.
            after(Self.closeCodeSeconds) { $0.disconnected(code: nil) }
            return
        }
        if state != .closed { receiveNext() }
    }

    private func receive(_ record: Data) {
        guard let frame = try? session?.open(record) else {
            end(code: Self.closeProtocol, cause: E2eLinkError.protocolViolation)
            return
        }
        countRecord()
        lastHeard = now()
        do {
            try mux.receive(frame)
            drain()
        } catch {
            mux.goAway(Yamux.GoAway.protocolError)
            drain()
            end(code: Self.closeProtocol, cause: E2eLinkError.protocolViolation)
        }
    }

    private func disconnected(code: Int?, reason: Data? = nil) {
        let known = code ?? task?.closeCode.rawValue ?? 0
        let cause = Self.cause(ofClose: known, reason: reason ?? task?.closeReason, throughRelay: relayHello != nil)
        end(code: Self.closeNormal, cause: cause)
    }

    /// Security invariant: a relay can write any close code, so none of them means "removed".
    static func cause(ofClose code: Int, reason: Data?, throughRelay: Bool) -> Error {
        if throughRelay, code != 0 { return E2eRelay.closed(code: code, reason: reason) }
        if !throughRelay, code == closeRejected { return PhoneRemovedError() }
        return E2eLinkError.disconnected(code: code)
    }

    /// Does what the mux asked for, in its order. Handlers can call back into the channel, which drains again.
    private func drain() {
        for event in mux.takeEvents() {
            switch event {
            case .send(let frame): send(frame)
            case .data(let id, let data): handlers[id]?.streamReceived(data)
            case .ended(let id): handlers[id]?.streamEnded()
            case .reset(let id): handlers.removeValue(forKey: id)?.streamLost()
            case .writable(let id): handlers[id]?.streamWritable()
            case .goAway(let code): goneAway(code)
            case .pong(let value): if awaitedPong == value { awaitedPong = nil }
            case .opened: break
            }
        }
    }

    private func send(_ frame: Data) {
        guard state == .open, let session else { return }
        guard let record = try? session.seal(frame) else {
            end(code: Self.closeNormal, cause: E2eLinkError.usedUp)
            return
        }
        sendMessage(.data(record), record.count)
        countRecord()
    }

    private func sendMessage(_ message: URLSessionWebSocketTask.Message, _ count: Int) {
        unsentBytes += count
        guard let task else { return }
        transmit(task, message) { [weak self] error in
            guard let self else { return }
            self.queue.async { self.sent(count, error) }
        }
    }

    private func sent(_ count: Int, _ error: Error?) {
        let wasFull = unsentBytes > Self.maximumUnsentBytes
        unsentBytes -= count
        if state == .closed {
            if unsentBytes == 0 { closeSocket() }
        } else if error != nil {
            after(Self.closeCodeSeconds) { $0.disconnected(code: nil) }
        } else if wasFull, unsentBytes <= Self.maximumUnsentBytes {
            Array(handlers.values).forEach { $0.streamWritable() }
        }
    }

    /// Security invariant: a session ends well before a nonce could repeat.
    private func countRecord() {
        records += 1
        if records >= Self.recordLimit { end(code: Self.closeNormal, cause: E2eLinkError.usedUp) }
    }

    private func goneAway(_ code: UInt32) {
        peerIsLeaving = true
        switch code {
        case Yamux.GoAway.normal: break
        case Yamux.GoAway.removed: end(code: Self.closeNormal, cause: PhoneRemovedError())
        default: end(code: Self.closeProtocol, cause: E2eLinkError.disconnected(code: 0))
        }
    }

    func ping() {
        guard state == .open else { return }
        pingValue &+= 1
        let value = pingValue
        awaitedPong = value
        mux.ping(value)
        drain()
        after(Self.pongSeconds) { channel in
            if channel.awaitedPong == value {
                channel.end(code: Self.closeGoingAway, cause: E2eLinkError.timedOut)
            }
        }
        after(Self.pingSeconds) { $0.ping() }
    }

    private func after(_ seconds: Double, _ action: @escaping (E2eChannel) -> Void) {
        queue.asyncAfter(deadline: .now() + seconds) { [weak self] in
            guard let self else { return }
            action(self)
        }
    }

    // MARK: - URLSession, on its own queue

    func urlSession(
        _ session: URLSession, webSocketTask: URLSessionWebSocketTask, didOpenWithProtocol accepted: String?
    ) {
        queue.async { self.opened(accepted) }
    }

    func urlSession(
        _ session: URLSession,
        webSocketTask: URLSessionWebSocketTask,
        didCloseWith closeCode: URLSessionWebSocketTask.CloseCode,
        reason: Data?
    ) {
        let code = closeCode.rawValue
        queue.async { self.disconnected(code: code, reason: reason) }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        queue.async { self.disconnected(code: nil) }
    }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        completionHandler(nil)
    }
}
