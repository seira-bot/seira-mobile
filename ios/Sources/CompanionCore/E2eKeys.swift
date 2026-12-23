import CryptoKit
import Foundation

/// Every failure of the encrypted phone connection. The reason is for local use and never goes on the wire.
public enum E2eError: Error, Equatable, Sendable {
    case invalidPublicKey
    /// A credential, psk, key id, host id or app label that this protocol cannot use.
    case invalidInput
    case messageSize
    case recordSize
    /// The other side does not hold the expected keys, or the bytes changed, repeated or moved on the way.
    case authenticationFailed
    /// The computer's handshake payload is not version 1 of this protocol.
    case payloadVersion
    /// The computer answered a different handshake.
    case payloadConn
    /// This direction used all its record numbers. Close normally and connect again.
    case nonceExhausted
    /// The handshake was already used, or the session ended.
    case closed
}

/// The values that the phone derives from the computer's transport key and its own credential.
public enum E2eKeys {
    public static let keyIdBytes = 16
    public static let hostIdBytes = 16
    private static let pskLabel = "seira-e2e psk v1"
    private static let admissionLabel = "seira-relay admission v1"

    /// Exactly one 65-byte uncompressed point on P-256, with both coordinates below the field prime.
    public static func isPublicKey(_ raw: Data) -> Bool {
        (try? E2eP256.publicKey(raw)) != nil
    }

    public static func keyId(transportPublicKey: Data) throws -> Data {
        guard isPublicKey(transportPublicKey) else { throw E2eError.invalidPublicKey }
        return Data(SHA256.hash(data: transportPublicKey).prefix(keyIdBytes))
    }

    /// `credential` is the device token, or the pairing token while the pairing window is open.
    public static func psk(credential: String, keyId: Data) throws -> SymmetricKey {
        guard keyId.count == keyIdBytes else { throw E2eError.invalidInput }
        return SymmetricKey(data: try derive(credential, label: pskLabel, id: keyId))
    }

    /// What the phone shows the relay. It reveals nothing about the psk.
    public static func admission(credential: String, hostId: Data) throws -> Data {
        guard hostId.count == hostIdBytes else { throw E2eError.invalidInput }
        return Data(try derive(credential, label: admissionLabel, id: hostId))
    }

    static func credentialHash(_ credential: String) throws -> SHA256.Digest {
        // Security invariant: a missing credential must not become a key that anyone can compute.
        guard !credential.isEmpty else { throw E2eError.invalidInput }
        return SHA256.hash(data: Data(credential.utf8))
    }

    private static func derive(
        _ credential: String, label: String, id: Data
    ) throws -> HMAC<SHA256>.MAC {
        let key = SymmetricKey(data: try credentialHash(credential))
        return HMAC<SHA256>.authenticationCode(for: Data(label.utf8) + id, using: key)
    }
}

enum E2eP256 {
    static let publicKeyBytes = 65

    /// Security invariant: CryptoKit refuses a point off the curve, and also reads other encodings.
    /// Only the one uncompressed form comes back as the same bytes.
    static func publicKey(_ raw: Data) throws -> P256.KeyAgreement.PublicKey {
        guard raw.count == publicKeyBytes, raw.first == 0x04,
              let key = try? P256.KeyAgreement.PublicKey(x963Representation: raw),
              key.x963Representation == raw
        else { throw E2eError.invalidPublicKey }
        return key
    }

    /// The 32-byte X coordinate of the shared point.
    static func dh(_ privateKey: P256.KeyAgreement.PrivateKey, _ publicKey: Data) throws -> SharedSecret {
        let remote = try Self.publicKey(publicKey)
        do {
            return try privateKey.sharedSecretFromKeyAgreement(with: remote)
        } catch {
            throw E2eError.invalidPublicKey
        }
    }
}
