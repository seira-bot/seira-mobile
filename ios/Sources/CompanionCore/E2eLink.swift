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
    private let channel: E2eChannel

    private init(
        channel: E2eChannel, origin: E2eOrigin, connection: Connection, token: String, endpoint: CompanionEndpoint
    ) {
        self.channel = channel
        self.endpoint = endpoint
        client = CompanionClient(
            connection: connection.dialing(endpoint),
            token: token,
            session: URLSession(configuration: Self.withoutProxy(.ephemeral)),
            origin: origin
        )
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
            return try await link(channel, connection: connection, token: token, endpoint: endpoint)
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
        _ channel: E2eChannel, connection: Connection, token: String, endpoint: CompanionEndpoint
    ) async throws -> E2eLink {
        do {
            let loopback = try E2eLoopback(channel: channel)
            let port = try await loopback.start()
            try Task.checkCancellation()
            let streaming = URLSession(configuration: withoutProxy(CompanionClient.streaming.configuration))
            let origin = E2eOrigin(loopback: loopback, port: port, streaming: streaming)
            return E2eLink(
                channel: channel, origin: origin, connection: connection, token: token, endpoint: endpoint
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
