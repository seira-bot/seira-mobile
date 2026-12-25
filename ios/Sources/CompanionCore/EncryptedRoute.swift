import Foundation

public enum EncryptedTransport {
    /// Off until the widgets and the share extension also use the encrypted session. From the first session on, the
    /// computer refuses the token of this phone on the plain routes, so they would stop working.
    public static let isOn = false
}

extension Connection {
    /// Whether this pairing pins the key of its computer. A server pairing never does.
    public var needsEncryptedSession: Bool { transportPublicKey != nil && !pairedWithServer }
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
    private var attempt = 0
    private var isRefused = false
    private var isRetired = false

    /// `app` is a platform and version label of at most 40 characters.
    public convenience init(connection: Connection, token: String, app: String) {
        self.init(connection: connection, token: token) { connection, token in
            try await E2eLink.open(connection: connection, token: token, app: app)
        }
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

    /// Returns the client of the session, and opens a new session if the last one ended.
    ///
    /// Security invariant: after `ComputerNotVerifiedError` it never dials again. Only a new pairing, or an address
    /// that the person types, makes a new route.
    public func open() async throws -> CompanionClient {
        if isRefused { throw ComputerNotVerifiedError() }
        if isRetired { throw CancellationError() }
        if let link, link.isOpen { return link.client }
        close()
        let mine = attempt
        let opened: E2eLink
        do {
            opened = try await opener(connection, token)
        } catch {
            if error is ComputerNotVerifiedError { isRefused = true }
            throw error
        }
        guard mine == attempt, !Task.isCancelled else {
            opened.close()
            throw CancellationError()
        }
        link = opened
        return opened.client
    }

    /// Waits a short time for a session that is being opened, for a request that a person just made.
    public func ready(within seconds: Double = 10) async -> CompanionClient {
        let deadline = Date().addingTimeInterval(seconds)
        while link?.isOpen != true, !isRefused, !isRetired, !Task.isCancelled, Date() < deadline {
            try? await Task.sleep(nanoseconds: 100_000_000)
        }
        return client
    }

    /// Ends the session, and any attempt to open one. The next `open` dials again.
    public func close() {
        attempt += 1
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
            let milliseconds = min(max(relay.retryInMilliseconds ?? 0, 0), Self.maximumWaitSeconds * 1_000)
            return .retry(message: relay.localizedDescription, waitSeconds: UInt64((milliseconds + 999) / 1_000))
        }
        if link == nil, cause is E2eLinkError, connection.relayRoute?.localOnly == true {
            return retry(String(localized: "This phone is set to Wi-Fi and Tailscale only."))
        }
        return retry(cause.localizedDescription)
    }

    private func retry(_ message: String) -> EncryptedRouteFailure {
        .retry(message: message, waitSeconds: 0)
    }
}
