import Foundation

/// Where a relay can find the computer, as the `e2e` descriptor names it.
///
/// Security invariant: this is only a hint. It grants no trust to a relay and never changes the pin.
public struct E2eRelayRoute: Codable, Hashable, Sendable {
    /// Canonical base64url of the id that the relay knows the computer by.
    public let hostId: String
    /// The relays, in the order to try them.
    public let relays: [String]
    /// The computer allows this phone on direct routes only, so no relay may be dialed.
    public let localOnly: Bool

    private static let maxRelays = 4

    public init(hostId: String, relays: [String], localOnly: Bool = false) {
        self.hostId = hostId
        self.relays = relays
        self.localOnly = localOnly
    }

    var hostIdBytes: Data? {
        PhoneSecretCrypto.canonicalBase64URL(hostId).flatMap { $0.count == E2eKeys.hostIdBytes ? $0 : nil }
    }

    /// Checked on each use too, because a saved pairing is read back without the descriptor's checks.
    var isValid: Bool {
        hostIdBytes != nil && (1...Self.maxRelays).contains(relays.count) && relays.allSatisfy(Self.isRelayHost)
    }

    private static func isRelayHost(_ host: String) -> Bool {
        host.range(of: #"^relay[1-9][0-9]?\.seira\.bot\z"#, options: .regularExpression) != nil
    }
}

/// No session through a relay. It never means that this phone was removed: whatever the relay says outside the
/// encryption can be false.
public struct RelayError: LocalizedError, Equatable, Sendable {
    public enum Reason: Equatable, Sendable {
        /// No relay knows the computer, or none admits this phone. The relay does not say which.
        case computerOffline
        /// The relay answered, but the computer behind it did not prove itself.
        case unconfirmed
        case busy
        case unreachable
    }

    public let reason: Reason
    /// The shortest wait before the next attempt, when the relay asked for one.
    public let retryInMilliseconds: Int64?
    let closeCode: Int?

    init(_ reason: Reason, retryInMilliseconds: Int64? = nil, closeCode: Int? = nil) {
        self.reason = reason
        self.retryInMilliseconds = retryInMilliseconds
        self.closeCode = closeCode
    }

    public var errorDescription: String? {
        switch reason {
        case .computerOffline: String(localized: "Your computer is asleep or offline.")
        case .unconfirmed: String(localized: "Couldn't reach your computer through Seira Relay. Trying again…")
        case .busy: String(localized: "Seira Relay is busy. Trying again…")
        case .unreachable: String(localized: "Can't reach Seira Relay right now. Trying again…")
        }
    }
}

/// What passes between the phone and a relay outside the encryption.
enum E2eRelay {
    static let path = "/v1/phone"
    static let subprotocol = "seira-relay.v1"
    static let closeMalformed = 4400
    static let closeNotConnected = 4404
    static let closeNoDataSocket = 4408
    static let closeLimited = 4429
    static let closeRestarting = 4503

    private static let maximumTextBytes = 1_024
    private static let limitedWaitMilliseconds: Int64 = 30_000
    private static let restartingWaitMilliseconds: Int64 = 5_000

    private struct Hello: Encodable {
        let t = "phone"
        let v = 1
        let hid: String
        let adm: String
    }

    private struct Answer: Decodable { let t: String }
    private struct Restart: Decodable { let retryInMs: Int64 }

    /// Security invariant: the relay learns the host id and the admission value, never the credential or its psk.
    static func hello(route: E2eRelayRoute, credential: String) throws -> String {
        guard let hostId = route.hostIdBytes else { throw E2eError.invalidInput }
        let admission = try E2eKeys.admission(credential: credential, hostId: hostId)
        let hello = Hello(hid: route.hostId, adm: PhoneSecretCrypto.encodeBase64URL(admission))
        return String(decoding: try JSONEncoder().encode(hello), as: UTF8.self)
    }

    static func isReady(_ text: String) -> Bool {
        read(Answer.self, from: Data(text.utf8))?.t == "ready"
    }

    static func closed(code: Int, reason: Data?) -> RelayError {
        switch code {
        case closeNotConnected:
            RelayError(.computerOffline, closeCode: code)
        case closeLimited:
            RelayError(.busy, retryInMilliseconds: limitedWaitMilliseconds, closeCode: code)
        case closeRestarting:
            RelayError(.busy, retryInMilliseconds: restartWait(reason), closeCode: code)
        case closeMalformed:
            RelayError(.unreachable, closeCode: code)
        default:
            RelayError(.unconfirmed, closeCode: code)
        }
    }

    private static func restartWait(_ reason: Data?) -> Int64 {
        guard let reason, let wait = read(Restart.self, from: reason)?.retryInMs, wait >= 0 else {
            return restartingWaitMilliseconds
        }
        return wait
    }

    private static func read<Value: Decodable>(_ type: Value.Type, from json: Data) -> Value? {
        guard json.count <= maximumTextBytes else { return nil }
        return try? JSONDecoder().decode(type, from: json)
    }
}
