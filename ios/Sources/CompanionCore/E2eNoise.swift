import CryptoKit
import Foundation

/// The route, bound into the handshake: a message made for one route fails on the other.
public enum E2eRoute: UInt8, CaseIterable, Sendable {
    case relay = 0x01
    case direct = 0x02
}

/// The phone's side of `Noise_NKpsk0_P256_AESGCM_SHA256`, for one connection attempt.
///
/// Send `message1` as one binary message, then give the computer's answer to `finish`. Every
/// `E2eError` from `finish` is a hard stop: the computer is not verified. Do not retry by
/// itself, use another key, or fall back to a plain route.
///
/// It proves only that the other side holds the private half of the given transport key and the
/// psk. The caller owns the pin; nothing here reads, stores or changes it.
public final class E2ePhoneHandshake: @unchecked Sendable {
    public static let maximumAppCharacters = 40
    static let maximumPayloadBytes = 512
    static let messageBytes = minimumMessageBytes...(minimumMessageBytes + maximumPayloadBytes)
    private static let minimumMessageBytes = E2eP256.publicKeyBytes + NoiseCipherState.tagBytes
    private static let connBytes = 16

    private struct Pending {
        var state: NoiseSymmetricState
        let ephemeral: P256.KeyAgreement.PrivateKey
    }

    public let message1: Data
    private let conn: String
    private let lock = NSLock()
    private var pending: Pending?

    /// `transportPublicKey` is the pinned key and `psk` comes from `E2eKeys.psk`. `app` is a
    /// platform and version label of at most `maximumAppCharacters` UTF-16 units.
    public convenience init(
        transportPublicKey: Data, psk: SymmetricKey, route: E2eRoute, app: String
    ) throws {
        let random = (0..<E2ePhoneHandshake.connBytes).map { _ in UInt8.random(in: 0...255) }
        let conn = PhoneSecretCrypto.encodeBase64URL(Data(random))
        try self.init(
            transportPublicKey: transportPublicKey,
            psk: psk,
            route: route,
            payload1: try E2ePhoneHandshake.encodePayload1(conn: conn, app: app),
            conn: conn,
            ephemeral: P256.KeyAgreement.PrivateKey()
        )
    }

    /// For the published vectors only. The app must never choose the ephemeral key or the `conn`.
    init(
        transportPublicKey: Data,
        psk: SymmetricKey,
        route: E2eRoute,
        payload1: Data,
        conn: String,
        ephemeral: P256.KeyAgreement.PrivateKey
    ) throws {
        guard E2eKeys.isPublicKey(transportPublicKey) else { throw E2eError.invalidPublicKey }
        guard psk.bitCount == NoiseSymmetricState.keyBytes * 8 else { throw E2eError.invalidInput }
        guard payload1.count <= E2ePhoneHandshake.maximumPayloadBytes else { throw E2eError.messageSize }
        let ephemeralPublic = ephemeral.publicKey.x963Representation
        var state = NoiseSymmetricState(route: route, responderStatic: transportPublicKey)
        state.mixKeyAndHash(psk)
        state.mixHash(ephemeralPublic)
        state.mixKey(ephemeralPublic)
        state.mixKey(try E2eP256.dh(ephemeral, transportPublicKey))
        self.message1 = try ephemeralPublic + state.encryptAndHash(payload1)
        self.conn = conn
        self.pending = Pending(state: state, ephemeral: ephemeral)
    }

    /// Works once, whatever the result.
    public func finish(_ message2: Data) throws -> E2eSession {
        lock.lock()
        defer { lock.unlock() }
        guard let current = pending else { throw E2eError.closed }
        pending = nil
        guard Self.messageBytes.contains(message2.count) else { throw E2eError.messageSize }
        let remoteEphemeral = Data(message2.prefix(E2eP256.publicKeyBytes))
        let sealed = Data(message2.dropFirst(E2eP256.publicKeyBytes))
        let shared = try E2eP256.dh(current.ephemeral, remoteEphemeral)
        var state = current.state
        state.mixHash(remoteEphemeral)
        state.mixKey(remoteEphemeral)
        state.mixKey(shared)
        try checkPayload2(try state.decryptAndHash(sealed))
        let keys = state.split()
        return E2eSession(
            sending: NoiseCipherState(key: keys.phoneToComputer),
            receiving: NoiseCipherState(key: keys.computerToPhone),
            handshakeHash: state.handshakeHash
        )
    }

    private struct Payload1: Encodable {
        let v: Int
        let conn: String
        let app: String
    }

    private struct Payload2: Decodable {
        let v: Double?
        let conn: String?

        private enum CodingKeys: String, CodingKey {
            case v, conn
        }

        init(from decoder: Decoder) throws {
            let fields = try decoder.container(keyedBy: CodingKeys.self)
            v = try? fields.decode(Double.self, forKey: .v)
            conn = try? fields.decode(String.self, forKey: .conn)
        }
    }

    private static func encodePayload1(conn: String, app: String) throws -> Data {
        guard app.utf16.count <= maximumAppCharacters else { throw E2eError.invalidInput }
        return try JSONEncoder().encode(Payload1(v: 1, conn: conn, app: app))
    }

    private func checkPayload2(_ bytes: Data) throws {
        guard let payload = try? JSONDecoder().decode(Payload2.self, from: bytes), payload.v == 1 else {
            throw E2eError.payloadVersion
        }
        // Compares bytes: Swift strings are also equal when only their Unicode normal forms are.
        guard let echo = payload.conn, echo.utf8.elementsEqual(conn.utf8) else {
            throw E2eError.payloadConn
        }
    }
}

/// The records of one verified connection. Each binary message after the handshake is exactly one.
///
/// Send records in the order that `seal` returned them, and give received ones to `open` in the
/// order they came. After any failure, in either direction, the session stays closed.
public final class E2eSession: @unchecked Sendable {
    public static let maximumRecordBytes = 65_535
    public static let maximumPlaintextBytes = maximumRecordBytes - NoiseCipherState.tagBytes

    private struct Ciphers {
        var sending: NoiseCipherState
        var receiving: NoiseCipherState
    }

    /// What binds a proof to this one connection.
    public let handshakeHash: Data
    private let lock = NSLock()
    private var ciphers: Ciphers?

    init(sending: NoiseCipherState, receiving: NoiseCipherState, handshakeHash: Data) {
        self.handshakeHash = handshakeHash
        ciphers = Ciphers(sending: sending, receiving: receiving)
    }

    public var isOpen: Bool {
        lock.lock()
        defer { lock.unlock() }
        return ciphers != nil
    }

    public func seal(_ plaintext: Data) throws -> Data {
        try orClose { ciphers in
            guard plaintext.count <= Self.maximumPlaintextBytes else { throw E2eError.recordSize }
            return try ciphers.sending.encrypt(plaintext, authenticating: Data())
        }
    }

    public func open(_ record: Data) throws -> Data {
        try orClose { ciphers in
            guard (NoiseCipherState.tagBytes...Self.maximumRecordBytes).contains(record.count) else {
                throw E2eError.recordSize
            }
            return try ciphers.receiving.decrypt(record, authenticating: Data())
        }
    }

    public func close() {
        lock.lock()
        defer { lock.unlock() }
        ciphers = nil
    }

    /// Security invariant: the keys come back only after success, so every failure drops both for good.
    private func orClose(_ operation: (inout Ciphers) throws -> Data) throws -> Data {
        lock.lock()
        defer { lock.unlock() }
        guard var current = ciphers else { throw E2eError.closed }
        ciphers = nil
        let output = try operation(&current)
        ciphers = current
        return output
    }
}

/// Noise rev 34, section 5.2, always with a key: in this pattern the psk comes before the first encryption.
struct NoiseSymmetricState {
    static let protocolName = "Noise_NKpsk0_P256_AESGCM_SHA256"
    static let keyBytes = 32
    private static let hashBytes = 32

    private(set) var chainingKey: SymmetricKey
    private(set) var handshakeHash: Data
    private(set) var cipher: NoiseCipherState?

    init(route: E2eRoute, responderStatic: Data) {
        let name = Data(Self.protocolName.utf8)
        let initial = name + Data(count: Self.hashBytes - name.count)
        chainingKey = SymmetricKey(data: initial)
        handshakeHash = initial
        mixHash(Self.prologue(route))
        mixHash(responderStatic)
    }

    static func prologue(_ route: E2eRoute) -> Data {
        Data("seira-e2e/1".utf8) + Data([0x00, route.rawValue])
    }

    mutating func mixHash(_ data: Data) {
        handshakeHash = Data(SHA256.hash(data: handshakeHash + data))
    }

    mutating func mixKey(_ input: some ContiguousBytes) {
        let outputs = hkdf(input, outputs: 2)
        chainingKey = outputs[0]
        cipher = NoiseCipherState(key: outputs[1])
    }

    mutating func mixKeyAndHash(_ input: some ContiguousBytes) {
        let outputs = hkdf(input, outputs: 3)
        chainingKey = outputs[0]
        mixHash(outputs[1].withUnsafeBytes { Data($0) })
        cipher = NoiseCipherState(key: outputs[2])
    }

    mutating func encryptAndHash(_ plaintext: Data) throws -> Data {
        guard let sealed = try cipher?.encrypt(plaintext, authenticating: handshakeHash) else {
            throw E2eError.closed
        }
        mixHash(sealed)
        return sealed
    }

    mutating func decryptAndHash(_ sealed: Data) throws -> Data {
        guard let plaintext = try cipher?.decrypt(sealed, authenticating: handshakeHash) else {
            throw E2eError.closed
        }
        mixHash(sealed)
        return plaintext
    }

    func split() -> (phoneToComputer: SymmetricKey, computerToPhone: SymmetricKey) {
        let outputs = hkdf(Data(), outputs: 2)
        return (outputs[0], outputs[1])
    }

    /// Noise's HKDF is RFC 5869 with the chaining key as salt and an empty info.
    private func hkdf(_ input: some ContiguousBytes, outputs: Int) -> [SymmetricKey] {
        let material = SymmetricKey(data: input)
        let block = chainingKey.withUnsafeBytes { salt in
            HKDF<SHA256>.deriveKey(
                inputKeyMaterial: material,
                salt: salt,
                info: Data(),
                outputByteCount: outputs * Self.keyBytes
            )
        }
        return block.withUnsafeBytes { bytes in
            (0..<outputs).map { index -> SymmetricKey in
                let start = index * Self.keyBytes
                return SymmetricKey(data: UnsafeRawBufferPointer(rebasing: bytes[start..<(start + Self.keyBytes)]))
            }
        }
    }
}

/// One direction's key and record number. A `nonce` other than 0 at the start is for tests of the limit.
struct NoiseCipherState {
    static let tagBytes = 16
    static let nonceLimit: UInt64 = 1 << 32

    let key: SymmetricKey
    private var nonce: UInt64

    init(key: SymmetricKey, nonce: UInt64 = 0) {
        self.key = key
        self.nonce = nonce
    }

    static func nonceBytes(_ nonce: UInt64) -> Data {
        Data(count: 4) + Swift.withUnsafeBytes(of: nonce.bigEndian) { Data($0) }
    }

    mutating func encrypt(_ plaintext: Data, authenticating associatedData: Data) throws -> Data {
        try next { key, nonce in
            let box = try AES.GCM.seal(plaintext, using: key, nonce: nonce, authenticating: associatedData)
            var sealed = Data(capacity: plaintext.count + Self.tagBytes)
            sealed.append(box.ciphertext)
            sealed.append(box.tag)
            return sealed
        }
    }

    mutating func decrypt(_ sealed: Data, authenticating associatedData: Data) throws -> Data {
        try next { key, nonce in
            let box = try AES.GCM.SealedBox(
                nonce: nonce,
                ciphertext: sealed.dropLast(Self.tagBytes),
                tag: sealed.suffix(Self.tagBytes)
            )
            return try AES.GCM.open(box, using: key, authenticating: associatedData)
        }
    }

    private mutating func next(_ operation: (SymmetricKey, AES.GCM.Nonce) throws -> Data) throws -> Data {
        guard nonce < Self.nonceLimit else { throw E2eError.nonceExhausted }
        let output: Data
        do {
            output = try operation(key, AES.GCM.Nonce(data: Self.nonceBytes(nonce)))
        } catch {
            throw E2eError.authenticationFailed
        }
        nonce += 1
        return output
    }
}
