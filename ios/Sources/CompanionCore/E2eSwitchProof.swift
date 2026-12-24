import CryptoKit
import Foundation

/// `PhoneWorkspaceSwitchProof` of the phone protocol, as it came. It proves nothing before `E2eSwitchChallenge.verify`.
struct PhoneWorkspaceSwitchProof: Codable, Equatable, Sendable {
    var v: Int
    var operationId: String
    var fromWorkspaceId: String
    var fromEnvironmentId: String?
    var workspaceId: String
    var environmentId: String
    /// Milliseconds since the epoch, by the clock of the computer.
    var issuedAt: Int64
    var expiresAt: Int64
    var signature: String
}

struct PhoneWorkspaceSwitchProofAnswer: Codable, Sendable {
    var proof: PhoneWorkspaceSwitchProof
}

/// One question to the paired computer inside one encrypted session: did the switch finish? Make a new one for each
/// request, just before it leaves.
///
/// `transportPublicKey` is the pinned key, `handshakeHash` belongs to the session that carries the request, and
/// `deviceId` is the id that this phone got when it paired. Nothing here reads, stores or changes a pin.
struct E2eSwitchChallenge: Sendable {
    static let nonceBytes = 32
    private static let label = "seira-switch-proof v1"
    private static let version = 1
    private static let maximumIdCharacters = 128
    private static let maximumLifetimeMillis: Int64 = 2 * 60_000

    private let transportPublicKey: Data
    private let handshakeHash: Data
    private let deviceId: String
    private let now: @Sendable () -> Int64
    private let nonceData: Data
    private let askedAt: Int64

    init(
        transportPublicKey: Data,
        handshakeHash: Data,
        deviceId: String,
        now: @escaping @Sendable () -> Int64,
        nonce: Data = E2eSwitchChallenge.newNonce()
    ) {
        self.transportPublicKey = transportPublicKey
        self.handshakeHash = handshakeHash
        self.deviceId = deviceId
        self.now = now
        self.nonceData = nonce
        self.askedAt = now()
    }

    static func newNonce() -> Data {
        SymmetricKey(size: SymmetricKeySize(bitCount: nonceBytes * 8)).withUnsafeBytes { Data($0) }
    }

    var nonce: String { PhoneSecretCrypto.encodeBase64URL(nonceData) }

    /// What the computer signed, or nil when the proof is not valid. The ids come from the signed bytes and can name
    /// another switch than the one that was asked about: `WorkspaceSwitchGuard` compares them with the pending switch.
    func verify(_ proof: PhoneWorkspaceSwitchProof) -> WorkspaceSwitchCompletion? {
        guard proof.v == Self.version, hasValidIds(proof), isFresh(proof),
              let raw = PhoneSecretCrypto.canonicalBase64URL(proof.signature),
              let signature = try? P256.Signing.ECDSASignature(rawRepresentation: raw),
              let key = try? P256.Signing.PublicKey(x963Representation: transportPublicKey),
              let signed = try? message(proof),
              key.isValidSignature(signature, for: signed)
        else { return nil }
        return WorkspaceSwitchCompletion(
            operationId: proof.operationId,
            workspaceId: proof.workspaceId,
            environmentId: proof.environmentId,
            authenticatedByPairing: true
        )
    }

    private func hasValidIds(_ proof: PhoneWorkspaceSwitchProof) -> Bool {
        let required = [proof.operationId, proof.fromWorkspaceId, proof.workspaceId, proof.environmentId]
        return required.allSatisfy { !$0.isEmpty && $0.utf16.count <= Self.maximumIdCharacters }
            && (proof.fromEnvironmentId ?? "").utf16.count <= Self.maximumIdCharacters
    }

    /// The clocks of the phone and the computer can differ, so their times are not compared. The proof is younger than
    /// the question, because it signs the nonce: it has expired at the latest when its lifetime passed since the question.
    private func isFresh(_ proof: PhoneWorkspaceSwitchProof) -> Bool {
        guard proof.issuedAt >= 0, proof.expiresAt >= 0 else { return false }
        let lifetime = proof.expiresAt - proof.issuedAt
        let elapsed = now() - askedAt
        return lifetime <= Self.maximumLifetimeMillis && elapsed >= 0 && elapsed < lifetime
    }

    /// The bytes that the computer signs: `phoneWorkspaceSwitchProofMessage` of the phone protocol.
    func message(_ proof: PhoneWorkspaceSwitchProof) throws -> Data {
        var bytes = Data(Self.label.utf8)
        bytes.append(0)
        bytes.append(try E2eKeys.keyId(transportPublicKey: transportPublicKey))
        bytes.append(handshakeHash)
        let ids = [
            deviceId, proof.operationId, proof.fromWorkspaceId, proof.fromEnvironmentId ?? "",
            proof.workspaceId, proof.environmentId,
        ]
        for id in ids {
            let text = Data(id.utf8)
            bytes.append(Self.bigEndian(UInt16(truncatingIfNeeded: text.count)))
            bytes.append(text)
        }
        bytes.append(nonceData)
        bytes.append(Self.bigEndian(proof.issuedAt))
        bytes.append(Self.bigEndian(proof.expiresAt))
        return bytes
    }

    private static func bigEndian<Number: FixedWidthInteger>(_ number: Number) -> Data {
        Swift.withUnsafeBytes(of: number.bigEndian) { Data($0) }
    }
}
