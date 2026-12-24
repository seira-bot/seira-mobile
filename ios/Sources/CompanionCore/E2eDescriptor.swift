import Foundation

/// The `e2e` pairing descriptor, version 1, from the pairing QR or from the computer's endpoint list. The whole
/// descriptor is checked, but only the transport key is read: a descriptor grants no trust to the relays that it names.
public enum E2eDescriptor: Equatable, Sendable {
    /// The canonical base64url of the uncompressed P-256 point.
    case valid(transportPublicKey: String)
    /// A newer version of the protocol. It never means plain pairing.
    case updateApp
    case malformed

    private static let version = 1.0
    private static let maxSafeInteger = 9_007_199_254_740_991.0
    private static let maxEncodedCharacters = 1_024
    private static let maxRelays = 4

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

    private static func isRelayHost(_ host: String) -> Bool {
        host.range(of: #"^relay[1-9][0-9]?\.seira\.bot\z"#, options: .regularExpression) != nil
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
              Self.relaysAreValid(fields),
              Self.routesAreValid(fields)
        else {
            self = .malformed
            return
        }
        self = .valid(transportPublicKey: key)
    }

    private static func relaysAreValid(_ fields: KeyedDecodingContainer<Field>) -> Bool {
        if !fields.contains(.h), !fields.contains(.r) { return true }
        guard let encodedHost = try? fields.decode(String.self, forKey: .h),
              let host = PhoneSecretCrypto.canonicalBase64URL(encodedHost),
              host.count == E2eKeys.hostIdBytes,
              let relays = try? fields.decode([String].self, forKey: .r)
        else { return false }
        return (1...maxRelays).contains(relays.count) && relays.allSatisfy(isRelayHost)
    }

    private static func routesAreValid(_ fields: KeyedDecodingContainer<Field>) -> Bool {
        guard fields.contains(.routes) else { return true }
        guard let routes = try? fields.decode(String.self, forKey: .routes) else { return false }
        return routes == "any" || routes == "local"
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

    /// Close trust on first use for a new pairing: its pin is the key of its own QR, or the pin of the pairing it
    /// replaces (`saved`), or none. A pairing by code or with an older computer stays without a pin until a QR
    /// brings one.
    mutating func settleTransportPin(replacing saved: Connection?) {
        transportPublicKey = pairedWithServer ? nil : transportPublicKey ?? saved?.transportPublicKey
        transportPinSettled = true
    }
}
