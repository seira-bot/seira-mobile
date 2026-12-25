import Foundation

public enum EncryptedTransport {
    /// Off until every request of this phone uses the encrypted session, also those of the widgets and the share
    /// extension. From the first session on, the computer refuses the token of this phone on the plain routes.
    public static let isOn = false
}

extension Connection {
    /// Whether this pairing pins the key of its computer. A server pairing never does.
    public var needsEncryptedSession: Bool { transportPublicKey != nil && !pairedWithServer }

    /// Whether requests of this pairing go through the encrypted session now.
    public var usesEncryptedSession: Bool { usesEncryptedSession(when: EncryptedTransport.isOn) }

    func usesEncryptedSession(when isOn: Bool) -> Bool { isOn && needsEncryptedSession }

    /// The client of one plain route, for a process that has no `Session`: a widget or the share extension.
    ///
    /// Security invariant: a pairing that uses the encrypted session gets none, so its bearer cannot leave outside it.
    public func plainClient(
        dialing endpoint: CompanionEndpoint, token: String, requestTimeout: TimeInterval
    ) throws -> CompanionClient {
        try plainClient(dialing: endpoint, token: token, requestTimeout: requestTimeout, isOn: EncryptedTransport.isOn)
    }

    func plainClient(
        dialing endpoint: CompanionEndpoint, token: String, requestTimeout: TimeInterval, isOn: Bool
    ) throws -> CompanionClient {
        guard !usesEncryptedSession(when: isOn) else { throw E2eLinkError.closed }
        return CompanionClient(connection: dialing(endpoint), token: token, requestTimeout: requestTimeout)
    }
}

/// What to do after the event stream of an `EncryptedRoute` failed.
public enum EncryptedRouteFailure: Equatable, Sendable {
    /// The computer is not the pinned one. The person must pair again.
    case notVerified
    /// The computer removed this phone. The person must pair again.
    case removed
    /// Another attempt can work, but not before `waitSeconds`.
    case retry(message: String, waitSeconds: UInt64)
}

/// The only way to the computer of one pairing with a pinned key: one encrypted session at a time, which `open`
/// replaces when it ended.
///
/// Security invariant: `client` never reaches a plain or a hosted route. Without a session its requests fail before
/// they leave the phone.
@MainActor
public final class EncryptedRoute {
    typealias Opener = @Sendable (Connection, String) async throws -> E2eLink

    private static let maximumWaitSeconds: Int64 = 60
    private static let lastRequestSeconds: UInt64 = 5

    private var connection: Connection
    private let token: String
    private let opener: Opener
    private let waiting: CompanionClient
    private var link: E2eLink?
    private var opening: Task<E2eLink, Error>?
    private var attempt = 0
    private var failedAttempts = 0
    private var isRefused = false
    private var isRetired = false
    private var relayBackoffEnds = Date.distantPast

    /// `app` is a platform and version label of at most 40 characters.
    public convenience init(connection: Connection, token: String, app: String) {
        self.init(connection: connection, token: token) { connection, token in
            try await E2eLink.open(connection: connection, token: token, app: app)
        }
    }

    /// The route of a pairing that uses the encrypted session, or nil when plain routes carry it.
    public static func ifUsed(by connection: Connection, token: String) -> EncryptedRoute? {
        guard connection.usesEncryptedSession else { return nil }
        return EncryptedRoute(connection: connection, token: token, app: appLabel)
    }

    /// The label of the running app or extension.
    public nonisolated static var appLabel: String {
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
        return String("ios \(version)".prefix(40))
    }

    init(connection: Connection, token: String, opener: @escaping Opener) {
        self.connection = connection
        self.token = token
        self.opener = opener
        waiting = CompanionClient(
            connection: connection, token: nil, session: .shared,
            origin: E2eOrigin.withoutSession(streaming: CompanionClient.streaming)
        )
    }

    /// The client of the present session. Take it again for each request, because a new session has a new one.
    public var client: CompanionClient { link?.client ?? waiting }

    /// The direct route of the present session, or nil when a relay carries it or there is none.
    public var endpoint: CompanionEndpoint? { link?.endpoint }

    /// Returns the client of the session, and opens a new session if the last one ended. Calls at the same time share
    /// one attempt, and only `close` cancels it.
    ///
    /// Security invariant: after `ComputerNotVerifiedError` this route never dials again.
    public func open() async throws -> CompanionClient {
        if isRefused { throw ComputerNotVerifiedError() }
        if isRetired { throw CancellationError() }
        if let link {
            if link.isOpen { return link.client }
            if let failure = link.failure, failure is PhoneRemovedError {
                failedAttempts += 1
                throw failure
            }
        }
        let dial: Task<E2eLink, Error>
        if let opening {
            dial = opening
        } else {
            close()
            dial = Task { [opener, connection, token] in try await opener(connection, token) }
            opening = dial
        }
        let mine = attempt
        let opened: E2eLink
        do {
            opened = try await dial.value
        } catch {
            if error is ComputerNotVerifiedError { isRefused = true }
            if mine == attempt {
                opening = nil
                failedAttempts += 1
            }
            if let wait = (error as? RelayError)?.retryInMilliseconds {
                relayBackoffEnds = Date().addingTimeInterval(Double(Self.seconds(wait)))
            }
            throw error
        }
        guard mine == attempt else {
            opened.close()
            throw CancellationError()
        }
        opening = nil
        link = opened
        try Task.checkCancellation()
        return opened.client
    }

    /// Opens the session for a request that a person just made, and waits a short time for it. A failed attempt ends
    /// the wait and is not reported here: the request then fails without leaving the phone.
    public func ready(within seconds: Double = 10) async -> CompanionClient {
        if link?.isOpen == true { return client }
        let deadline = Date().addingTimeInterval(seconds)
        let failedBefore = failedAttempts
        if opening == nil {
            if deadline < relayBackoffEnds { return client }
            if Date() >= relayBackoffEnds { Task { _ = try? await open() } }
        }
        while link?.isOpen != true, failedAttempts == failedBefore, !isRefused, !isRetired, !Task.isCancelled,
              Date() < deadline {
            try? await Task.sleep(nanoseconds: 100_000_000)
        }
        return client
    }

    /// Runs `operation` once in the session, and opens one first if there is none. After `limit` the session closes, so
    /// that nothing of the request goes on, and this throws `E2eLinkError.timedOut`. The computer can still have done
    /// what the request asked. Use it only when nothing else uses this route.
    public func perform<T: Sendable>(
        within limit: Duration,
        requestTimeout: TimeInterval,
        _ operation: @Sendable (CompanionClient) async throws -> T
    ) async throws -> T {
        let deadline = ContinuousClock.now.advanced(by: limit)
        let watchdog = Task {
            try? await Task.sleep(until: deadline, clock: .continuous)
            if !Task.isCancelled { close() }
        }
        defer { watchdog.cancel() }
        do {
            return try await operation(try await open().limited(to: requestTimeout))
        } catch {
            throw ContinuousClock.now >= deadline ? E2eLinkError.timedOut : error
        }
    }

    /// Ends the session, and any attempt to open one. The next `open` dials again.
    public func close() {
        attempt += 1
        opening?.cancel()
        opening = nil
        link?.close()
        link = nil
    }

    /// Ends the use of this pairing. Requests that already left get a few seconds to finish, such as the end of a call.
    public func retire() {
        isRetired = true
        let last = link
        link = nil
        close()
        guard let last else { return }
        Task {
            try? await Task.sleep(nanoseconds: Self.lastRequestSeconds * 1_000_000_000)
            last.close()
        }
    }

    /// Takes the routes that the computer named, for the next session. The pin cannot change here.
    public func update(_ updated: Connection) {
        guard updated.id == connection.id, updated.transportPublicKey == connection.transportPublicKey else { return }
        connection = updated
    }

    /// Reads why the session ended before `error`, which is often only the broken local connection.
    public func failure(after error: Error, isOffline: Bool) -> EncryptedRouteFailure {
        let cause = link?.failure ?? error
        if cause is ComputerNotVerifiedError { return .notVerified }
        if cause is PhoneRemovedError { return .removed }
        if case let APIError.status(code, _) = cause, code == 426 {
            return retry(String(localized: "Update the Seira app to connect to this computer."))
        }
        if isOffline { return retry(String(localized: "You're offline.")) }
        if let relay = cause as? RelayError {
            return .retry(
                message: relay.localizedDescription, waitSeconds: Self.seconds(relay.retryInMilliseconds ?? 0)
            )
        }
        if link == nil, cause is E2eLinkError, connection.relayRoute?.localOnly == true {
            return retry(String(localized: "This phone is set to Wi-Fi and Tailscale only."))
        }
        // A stream that runs on although its attempt was cancelled lost the session to a newer attempt.
        if cause is E2eLinkError || cause is CancellationError {
            return retry(String(localized: "Can't reach your computer. Trying again…"))
        }
        return retry(cause.localizedDescription)
    }

    private static func seconds(_ milliseconds: Int64) -> UInt64 {
        UInt64((min(max(milliseconds, 0), maximumWaitSeconds * 1_000) + 999) / 1_000)
    }

    private func retry(_ message: String) -> EncryptedRouteFailure {
        .retry(message: message, waitSeconds: 0)
    }
}
