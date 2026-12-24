import Foundation

/// The `e2e` pairing descriptor, version 1, from the pairing QR or from the computer's endpoint list. A descriptor
/// grants no trust to the relays that it names.
public enum E2eDescriptor: Equatable, Sendable {
    /// The canonical base64url of the uncompressed P-256 point, and the relays when the descriptor names any.
    case valid(transportPublicKey: String, relayRoute: E2eRelayRoute? = nil)
    /// A newer version of the protocol. It never means plain pairing.
    case updateApp
    case malformed

    private static let version = 1.0
    private static let maxSafeInteger = 9_007_199_254_740_991.0
    private static let maxEncodedCharacters = 1_024

    /// The base64url text of the QR parameter.
    public static func parse(_ encoded: String) -> E2eDescriptor {
        guard encoded.utf8.count <= maxEncodedCharacters,
              let json = PhoneSecretCrypto.canonicalBase64URL(encoded),
              String(data: json, encoding: .utf8) != nil,
              let descriptor = try? JSONDecoder().decode(E2eDescriptor.self, from: json)
        else { return .malformed }
        return descriptor
    }

    private static func isTransportKey(_ encoded: String) -> Bool {
        guard let raw = PhoneSecretCrypto.canonicalBase64URL(encoded) else { return false }
        return E2eKeys.isPublicKey(raw)
    }
}

extension E2eDescriptor: Decodable {
    private enum Field: String, CodingKey { case v, k, h, r, routes }

    /// The object of a JSON answer. A descriptor that does not read is `.malformed`, never an error, so it cannot
    /// discard the answer around it.
    public init(from decoder: Decoder) {
        // JSON has one number type: 1.0 is the integer 1, as in the reference parser.
        guard let fields = try? decoder.container(keyedBy: Field.self),
              let version = try? fields.decode(Double.self, forKey: .v),
              version.rounded() == version,
              version >= Self.version, version <= Self.maxSafeInteger
        else {
            self = .malformed
            return
        }
        guard version == Self.version else {
            self = .updateApp
            return
        }
        guard let key = try? fields.decode(String.self, forKey: .k),
              Self.isTransportKey(key),
              let localOnly = Self.localOnly(fields)
        else {
            self = .malformed
            return
        }
        guard fields.contains(.h) || fields.contains(.r) else {
            self = .valid(transportPublicKey: key)
            return
        }
        guard let hostId = try? fields.decode(String.self, forKey: .h),
              let relays = try? fields.decode([String].self, forKey: .r)
        else {
            self = .malformed
            return
        }
        let route = E2eRelayRoute(hostId: hostId, relays: relays, localOnly: localOnly)
        self = route.isValid ? .valid(transportPublicKey: key, relayRoute: route) : .malformed
    }

    /// Nil means that the field does not read.
    private static func localOnly(_ fields: KeyedDecodingContainer<Field>) -> Bool? {
        guard fields.contains(.routes) else { return false }
        switch try? fields.decode(String.self, forKey: .routes) {
        case "any"?: return false
        case "local"?: return true
        default: return nil
        }
    }
}

/// The computer is not the one that the pairing or its QR names.
public struct ComputerNotVerifiedError: LocalizedError, Equatable, Sendable {
    public init() {}

    public var errorDescription: String? {
        String(localized: "Couldn't verify your computer. Pair again from your computer's Settings.")
    }
}

extension Connection {
    /// Whether the computer announced another transport key than the pinned one. An answer without a readable key
    /// says nothing about the pin and leaves it as it is.
    public func refusesTransportKey(_ announced: String?) -> Bool {
        guard let pinned = transportPublicKey, let announced else { return false }
        return pinned != announced
    }

    /// Security invariant: trust on first use is only for a pairing saved before pairings recorded where their pin
    /// comes from. A pinned key is never replaced here.
    mutating func pinTransportKeyOnFirstUse(from metadata: CompanionConnectionMetadata) {
        guard transportPublicKey == nil, transportPinSettled != true, !pairedWithServer else { return }
        transportPublicKey = metadata.transportPublicKey
    }

    /// Takes the relays from a descriptor of the pinned computer. A descriptor that is missing or unreadable says
    /// nothing about them.
    mutating func takeRelayRoute(from metadata: CompanionConnectionMetadata) {
        guard let pin = transportPublicKey, pin == metadata.transportPublicKey else { return }
        relayRoute = metadata.relayRoute
    }

    /// Close trust on first use for a new pairing: its pin is the key of its own QR, or the pin of the pairing it
    /// replaces (`saved`), or none. A pairing by code or with an older computer stays without a pin until a QR
    /// brings one.
    mutating func settleTransportPin(replacing saved: Connection?) {
        transportPublicKey = pairedWithServer ? nil : transportPublicKey ?? saved?.transportPublicKey
        transportPinSettled = true
    }
}
