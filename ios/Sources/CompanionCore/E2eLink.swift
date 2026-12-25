import Foundation

/// A verified, encrypted session with the computer, direct or through a relay, and the `client` that lives
/// inside it.
///
/// Security invariant: `client` exists only after the computer proved that it holds the key pinned in the pairing.
/// Nothing before that carries the bearer, and `client` cannot send anything outside the session.
///
/// Keep the link as long as `client` is in use, because the session ends with it. The session does not come back by
/// itself. When `isOpen` is false, requests fail and the owner opens a new link.
public final class E2eLink: Sendable {
    static let path = "/v1/e2e"

    private static let maximumRestartWaitMilliseconds: Int64 = 15_000
    /// For all direct routes together when a relay can follow. It leaves the relay more than half of the time that a
    /// widget action or a share has.
    static let directSeconds = 8.0

    /// The direct route that carries the session, or nil when a relay carries it.
    public let endpoint: CompanionEndpoint?
    public let client: CompanionClient
    private let withoutBearer: CompanionClient
    private let channel: E2eChannel
    private let transportPublicKey: Data

    private init(
        channel: E2eChannel,
        origin: E2eOrigin,
        connection: Connection,
        token: String,
        endpoint: CompanionEndpoint?,
        transportPublicKey: Data
    ) {
        self.channel = channel
        self.endpoint = endpoint
        self.transportPublicKey = transportPublicKey
        let dialed = endpoint.map { connection.dialing($0) } ?? connection
        let session = URLSession(configuration: Self.withoutProxy(.ephemeral))
        client = CompanionClient(connection: dialed, token: token, session: session, origin: origin)
        withoutBearer = CompanionClient(connection: dialed, token: nil, session: session, origin: origin)
    }

    deinit {
        close()
    }

    public var isOpen: Bool { channel.isOpen }

    /// Why the session ended, or nil while it lasts. `PhoneRemovedError` asks for a new pairing.
    public var failure: Error? { channel.failure }

    public func close() {
        channel.shutdown()
    }

    /// Asks the computer to prove that it finished `finished`, and returns what it signed for
    /// `WorkspaceSwitchGuard.complete`. Nil means no valid proof. The computer answers once for each switch, so ask
    /// only when the switch is done.
    ///
    /// Security invariant: this moves no pin and allows no switch. A server that is not the paired computer cannot make
    /// the proof, whatever environment id it shows. The computer can sign another switch than `finished`, so only the
    /// guard says whether the completion fits. No bearer leaves the phone, because the address can already show
    /// another workspace.
    public func proveWorkspaceSwitch(
        _ finished: PhoneWorkspaceSwitch,
        now: @escaping @Sendable () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000) }
    ) async -> WorkspaceSwitchCompletion? {
        guard let deviceId = client.connection.companionDeviceId, !deviceId.isEmpty,
              let handshakeHash = channel.handshakeHash
        else { return nil }
        let challenge = E2eSwitchChallenge(
            transportPublicKey: transportPublicKey, handshakeHash: handshakeHash, deviceId: deviceId, now: now
        )
        guard let proof = try? await withoutBearer.workspaceSwitchProof(finished.id, nonce: challenge.nonce)
        else { return nil }
        return challenge.verify(proof)
    }

    /// Tries the direct routes of `connection` in their order, then its relays unless the computer allows this phone on
    /// direct routes only. A hosted route is never one of them. Before a relay, the direct routes share a time limit.
    ///
    /// `ComputerNotVerifiedError` is a hard stop: no other route is tried, and the caller must not fall back to a plain
    /// one. A pairing without a pinned key is refused in the same way. `PhoneRemovedError` means that a computer
    /// refused this phone on a direct route and no other route opened. `RelayError` says why the relays failed, after
    /// the direct routes failed too.
    ///
    /// `app` is a platform and version label of at most 40 characters.
    public static func open(connection: Connection, token: String, app: String) async throws -> E2eLink {
        try await open(connection: connection, token: token, app: app, relayURL: relayURL)
    }

    /// `relayURL` is the address of a relay by its name, which only tests change.
    static func open(
        connection: Connection, token: String, app: String, directSeconds: Double = E2eLink.directSeconds,
        relayURL: @Sendable (String) -> URL?
    ) async throws -> E2eLink {
        guard !connection.pairedWithServer,
              let pin = connection.transportPublicKey.flatMap(PhoneSecretCrypto.canonicalBase64URL),
              E2eKeys.isPublicKey(pin)
        else { throw ComputerNotVerifiedError() }
        let psk = try E2eKeys.psk(credential: token, keyId: E2eKeys.keyId(transportPublicKey: pin))
        var failure: Error?
        let relayRoute = connection.relayRoute.flatMap { $0.isValid && !$0.localOnly ? $0 : nil }
        let directRoutes = connection.orderedEndpoints.filter { $0.kind != .hosted }
        let directEnd = ProcessInfo.processInfo.systemUptime + directSeconds
        for (index, endpoint) in directRoutes.enumerated() {
            guard let url = webSocketURL(endpoint) else { continue }
            let left = max(directEnd - ProcessInfo.processInfo.systemUptime, 0)
            let limit: Double? = relayRoute == nil ? nil : left / Double(directRoutes.count - index)
            let channel = E2eChannel(
                handshake: try E2ePhoneHandshake(transportPublicKey: pin, psk: psk, route: .direct, app: app)
            )
            do {
                try await channel.connect(to: url, within: limit)
            } catch let error where error is ComputerNotVerifiedError || error is CancellationError {
                throw error
            } catch {
                if !(failure is PhoneRemovedError) { failure = error }
                continue
            }
            return try await link(channel, connection: connection, token: token, endpoint: endpoint, pin: pin)
        }
        guard let route = relayRoute else { throw failure ?? E2eLinkError.noDirectRoute }
        let channel: E2eChannel
        do {
            let hello = try E2eRelay.hello(route: route, credential: token)
            channel = try await dialRelays(route, relayURL: relayURL) {
                let handshake = try E2ePhoneHandshake(transportPublicKey: pin, psk: psk, route: .relay, app: app)
                return E2eChannel(handshake: handshake, relayHello: hello)
            }
        } catch let error as RelayError {
            if let failure, failure is PhoneRemovedError { throw failure }
            throw error
        }
        return try await link(channel, connection: connection, token: token, endpoint: nil, pin: pin)
    }

    private static func relayURL(_ relay: String) -> URL? {
        URL(string: "wss://\(relay)\(E2eRelay.path)")
    }

    /// The computer is offline only when every relay said so.
    private static func dialRelays(
        _ route: E2eRelayRoute,
        relayURL: @Sendable (String) -> URL?,
        makeChannel: () throws -> E2eChannel
    ) async throws -> E2eChannel {
        var failure = RelayError(.unreachable)
        for (index, relay) in route.relays.enumerated() {
            guard let url = relayURL(relay) else { throw RelayError(.unreachable) }
            var channel = try makeChannel()
            var result = try await relayFailure(channel, url)
            if result?.closeCode == E2eRelay.closeNoDataSocket {
                channel = try makeChannel()
                result = try await relayFailure(channel, url)
            }
            guard let error = result else { return channel }
            if index == 0 || error.reason != .computerOffline { failure = error }
            switch error.closeCode {
            case E2eRelay.closeMalformed, E2eRelay.closeNoDataSocket, E2eRelay.closeLimited:
                throw error
            case E2eRelay.closeRestarting:
                let wait = error.retryInMilliseconds ?? 0
                if wait > maximumRestartWaitMilliseconds { throw error }
                // The phones of a restarting relay must not all reach the next one at once.
                if index < route.relays.count - 1 {
                    try await Task.sleep(for: .milliseconds(wait + Int64.random(in: 0...(wait / 5))))
                }
            default:
                break
            }
        }
        throw failure
    }

    /// Nil means that `channel` is verified. A computer that is not the pinned one ends the whole attempt.
    private static func relayFailure(_ channel: E2eChannel, _ url: URL) async throws -> RelayError? {
        do {
            try await channel.connect(to: url)
            return nil
        } catch let error where error is ComputerNotVerifiedError || error is CancellationError {
            throw error
        } catch let error as RelayError {
            return error
        } catch {
            return RelayError(channel.reachedComputer ? .unconfirmed : .unreachable)
        }
    }

    private static func webSocketURL(_ endpoint: CompanionEndpoint) -> URL? {
        guard var components = URLComponents(string: endpoint.url) else { return nil }
        components.scheme = endpoint.isSecure ? "wss" : "ws"
        components.path = path
        return components.url
    }

    private static func link(
        _ channel: E2eChannel, connection: Connection, token: String, endpoint: CompanionEndpoint?, pin: Data
    ) async throws -> E2eLink {
        do {
            let loopback = try E2eLoopback(channel: channel)
            let port = try await loopback.start()
            try Task.checkCancellation()
            let streaming = URLSession(configuration: withoutProxy(CompanionClient.streaming.configuration))
            let origin = E2eOrigin(loopback: loopback, port: port, streaming: streaming)
            return E2eLink(
                channel: channel,
                origin: origin,
                connection: connection,
                token: token,
                endpoint: endpoint,
                transportPublicKey: pin
            )
        } catch {
            channel.shutdown()
            throw error
        }
    }

    /// Security invariant: a proxy would get the bearer and the loopback secret.
    private static func withoutProxy(_ configuration: URLSessionConfiguration) -> URLSessionConfiguration {
        configuration.connectionProxyDictionary = [:]
        return configuration
    }
}
