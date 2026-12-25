import Foundation

/// The way to the computer of one pairing for one action of a widget, which runs in its own process without a
/// `Session`. Call `close` after the last request.
public struct ShortLivedComputer: Sendable {
    /// When a failed attempt may move to the next plain route.
    public enum Replay: Sendable {
        /// Reads: any route-level failure is worth another address.
        case freely
        /// Writes the server consumes on first delivery (an answer): only a failure proving the request never left the
        /// phone replays.
        case onlyWhenUndelivered

        func allowsRouteChange(after error: Error) -> Bool {
            switch self {
            case .freely:
                return ConnectionAdvice.shouldTryAnotherRoute(after: error)
            case .onlyWhenUndelivered:
                return ConnectionAdvice.provablyUndeliveredRequest(error)
            }
        }
    }

    private static let requestTimeout: TimeInterval = 7
    /// The time that iOS gives a widget action is short, and the route of a relay comes after all direct ones.
    private static let sessionLimit = Duration.seconds(20)

    private let connection: Connection
    private let token: String
    private let encrypted: EncryptedRoute?
    private let isOn: Bool

    public init(connection: Connection, token: String, refusals: RefusedComputers) async {
        self.init(
            connection: connection, token: token,
            encrypted: await EncryptedRoute.ifUsed(by: connection, token: token, refusals: refusals),
            isOn: EncryptedTransport.isOn
        )
    }

    init(connection: Connection, token: String, encrypted: EncryptedRoute?, isOn: Bool) {
        self.connection = connection
        self.token = token
        self.encrypted = encrypted
        self.isOn = isOn
    }

    /// Inside an encrypted session the request is sent once. Otherwise it is tried across the automatic routes in
    /// order, never in parallel, because the same write must not arrive twice.
    public func perform<T: Sendable>(
        replay: Replay = .freely,
        operation: @escaping @Sendable (CompanionClient) async throws -> T
    ) async throws -> T {
        if let encrypted {
            return try await encrypted.perform(
                within: Self.sessionLimit, requestTimeout: Self.requestTimeout, operation
            )
        }
        var lastError: Error?
        for endpoint in connection.automaticEndpoints {
            try Task.checkCancellation()
            let client = try connection.plainClient(
                dialing: endpoint, token: token, requestTimeout: Self.requestTimeout, isOn: isOn
            )
            do {
                return try await operation(client)
            } catch {
                if Task.isCancelled { throw CancellationError() }
                lastError = error
                guard replay.allowsRouteChange(after: error) else { throw error }
            }
        }
        throw lastError ?? APIError.transport("This computer is offline.")
    }

    public func close() async {
        await encrypted?.close()
    }
}
