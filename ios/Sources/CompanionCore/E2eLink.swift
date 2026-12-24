import Foundation

/// A verified, encrypted session with the computer on a direct route, and the `client` that lives inside it.
///
/// Security invariant: `client` exists only after the computer proved that it holds the key pinned in the pairing.
/// Nothing before that carries the bearer, and `client` cannot send anything outside the session.
///
/// Keep the link as long as `client` is in use, because the session ends with it. The session does not come back by
/// itself. When `isOpen` is false, requests fail and the owner opens a new link.
public final class E2eLink: Sendable {
    static let path = "/v1/e2e"

    /// The route that carries the session.
    public let endpoint: CompanionEndpoint
    public let client: CompanionClient
    private let withoutBearer: CompanionClient
    private let channel: E2eChannel
    private let transportPublicKey: Data

    private init(
        channel: E2eChannel,
        origin: E2eOrigin,
        connection: Connection,
        token: String,
        endpoint: CompanionEndpoint,
        transportPublicKey: Data
    ) {
        self.channel = channel
        self.endpoint = endpoint
        self.transportPublicKey = transportPublicKey
        let dialed = connection.dialing(endpoint)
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

    /// Tries the direct routes of `connection` in their order. A hosted route is never one of them.
    ///
    /// `ComputerNotVerifiedError` is a hard stop: no other route is tried, and the caller must not fall back to a plain
    /// one. A pairing without a pinned key is refused in the same way. `PhoneRemovedError` means that a computer
    /// refused this phone and no other route opened.
    ///
    /// `app` is a platform and version label of at most 40 characters.
    public static func open(connection: Connection, token: String, app: String) async throws -> E2eLink {
        guard !connection.pairedWithServer,
              let pin = connection.transportPublicKey.flatMap(PhoneSecretCrypto.canonicalBase64URL),
              E2eKeys.isPublicKey(pin)
        else { throw ComputerNotVerifiedError() }
        let psk = try E2eKeys.psk(credential: token, keyId: E2eKeys.keyId(transportPublicKey: pin))
        var failure: Error?
        for endpoint in connection.orderedEndpoints where endpoint.kind != .hosted {
            guard let url = webSocketURL(endpoint) else { continue }
            let channel = E2eChannel(
                handshake: try E2ePhoneHandshake(transportPublicKey: pin, psk: psk, route: .direct, app: app)
            )
            do {
                try await channel.connect(to: url)
            } catch let error where error is ComputerNotVerifiedError || error is CancellationError {
                throw error
            } catch {
                if !(failure is PhoneRemovedError) { failure = error }
                continue
            }
            return try await link(channel, connection: connection, token: token, endpoint: endpoint, pin: pin)
        }
        throw failure ?? E2eLinkError.noDirectRoute
    }

    private static func webSocketURL(_ endpoint: CompanionEndpoint) -> URL? {
        guard var components = URLComponents(string: endpoint.url) else { return nil }
        components.scheme = endpoint.isSecure ? "wss" : "ws"
        components.path = path
        return components.url
    }

    private static func link(
        _ channel: E2eChannel, connection: Connection, token: String, endpoint: CompanionEndpoint, pin: Data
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
