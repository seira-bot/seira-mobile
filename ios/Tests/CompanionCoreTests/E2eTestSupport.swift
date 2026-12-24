import CryptoKit
import Foundation
import XCTest
@testable import CompanionCore

struct E2eHex: Decodable, Equatable, CustomStringConvertible {
    let data: Data

    init(_ data: Data) {
        self.data = data
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        let digits = Array(try container.decode(String.self).utf8)
        var bytes = Data()
        for start in stride(from: 0, to: digits.count, by: 2) {
            let pair = String(decoding: digits[start..<min(start + 2, digits.count)], as: UTF8.self)
            guard pair.utf8.count == 2, let byte = UInt8(pair, radix: 16) else {
                throw DecodingError.dataCorruptedError(in: container, debugDescription: "not hex")
            }
            bytes.append(byte)
        }
        data = bytes
    }

    var description: String { data.map { String(format: "%02x", $0) }.joined() }
}

extension SymmetricKey {
    var e2eBytes: Data { withUnsafeBytes { Data($0) } }
}

/// The parts of the shared vectors that belong to the direct route.
struct E2eVectors: Decodable {
    struct Inputs: Decodable {
        let transportPrivate: E2eHex
        let phoneEphemeralPrivate: E2eHex
        let computerEphemeralPrivate: E2eHex
        let deviceToken: String
        let pairingToken: String
        let otherDeviceToken: String
        let hostId: E2eHex
        let connB64u: String
    }

    struct Credential: Decodable {
        let name: String
        let token: String
        let credHash: E2eHex
        let psk: E2eHex
        let adm: E2eHex
        let admB64u: String
        let admHash: String
    }

    struct Point: Decodable {
        let name: String
        let hex: E2eHex
        let valid: Bool
    }

    struct Keys: Decodable {
        let transportPublic: E2eHex
        let transportPublicB64u: String
        let keyId: E2eHex
        let hostIdB64u: String
        let phoneEphemeralPublic: E2eHex
        let computerEphemeralPublic: E2eHex
        let credentials: [Credential]
        let dh: [String: E2eHex]
        let points: [Point]
    }

    struct Step: Decodable {
        let step: String
        let h: E2eHex
        let ck: E2eHex
        let k: E2eHex?
    }

    struct Handshake: Decodable {
        let transport: UInt8
        let psk: String
        let prologue: E2eHex
        let payload1: E2eHex
        let payload2: E2eHex
        let trace: [Step]
        let message1: E2eHex
        let message2: E2eHex
        let kPc: E2eHex
        let kCp: E2eHex
        let handshakeHash: E2eHex
    }

    struct Record: Decodable {
        let direction: String
        let n: UInt64
        let nonce: E2eHex
        let frame: E2eHex
        let record: E2eHex
    }

    struct Records: Decodable {
        let session: String
        let kPc: E2eHex
        let kCp: E2eHex
        let records: [Record]
    }

    struct BadHandshake: Decodable {
        let name: String
        let side: String
        let transport: UInt8
        let expect: String
        let candidates: [String]?
        let message1: E2eHex?
        let session: String?
        let message2: E2eHex?
    }

    struct BadRecords: Decodable {
        let name: String
        let receiver: String
        let session: String
        let records: [E2eHex]
        let failsAt: Int
    }

    struct MuxFrame: Decodable {
        let name: String
        let type: UInt8
        let flags: UInt16
        let streamId: UInt32
        let length: UInt32
        let hex: E2eHex
    }

    struct BadFrame: Decodable {
        let name: String
        let hex: E2eHex
        let reason: String
    }

    struct MuxSession: Decodable {
        struct Input: Decodable {
            let header: E2eHex
            let payload: E2eHex?
            let fill: UInt8?
        }

        struct Consume: Decodable {
            let stream: UInt32
            let bytes: Int
        }

        struct Step: Decodable {
            let open: Bool?
            let `in`: Input?
            let consume: Consume?
        }

        struct Expect: Decodable {
            let errorAt: Int?
            let sent: [E2eHex]?
        }

        let name: String
        let role: String
        let accept: String?
        let steps: [Step]
        let expect: Expect
    }

    struct Failures: Decodable {
        let handshake: [BadHandshake]
        let records: [BadRecords]
        let frames: [BadFrame]
        let sessions: [MuxSession]
    }

    let version: Int
    let inputs: Inputs
    let V1: Keys
    let V2: Handshake
    let V3: Handshake
    let V4: Records
    let V5: [MuxFrame]
    let V6: Failures

    static func file() throws -> Data {
        let url = try XCTUnwrap(
            Bundle.module.url(forResource: "e2e-vectors-v1", withExtension: "json", subdirectory: "Fixtures")
        )
        return try Data(contentsOf: url)
    }

    static func load() throws -> E2eVectors {
        try JSONDecoder().decode(E2eVectors.self, from: file())
    }

    func transportKey() throws -> P256.KeyAgreement.PrivateKey {
        try P256.KeyAgreement.PrivateKey(rawRepresentation: inputs.transportPrivate.data)
    }

    func phoneEphemeral() throws -> P256.KeyAgreement.PrivateKey {
        try P256.KeyAgreement.PrivateKey(rawRepresentation: inputs.phoneEphemeralPrivate.data)
    }

    func computerEphemeral() throws -> P256.KeyAgreement.PrivateKey {
        try P256.KeyAgreement.PrivateKey(rawRepresentation: inputs.computerEphemeralPrivate.data)
    }

    func psk(_ name: String) throws -> SymmetricKey {
        let tokens = [
            "device": inputs.deviceToken, "pairing": inputs.pairingToken, "other": inputs.otherDeviceToken,
        ]
        let token = try XCTUnwrap(tokens[name], "unknown psk \(name)")
        return try E2eKeys.psk(credential: token, keyId: E2eKeys.keyId(transportPublicKey: V1.transportPublic.data))
    }

    func phone(_ vector: Handshake) throws -> E2ePhoneHandshake {
        try E2ePhoneHandshake(
            transportPublicKey: V1.transportPublic.data,
            psk: psk(vector.psk),
            route: XCTUnwrap(E2eRoute(rawValue: vector.transport)),
            payload1: vector.payload1.data,
            conn: inputs.connB64u,
            ephemeral: phoneEphemeral()
        )
    }

    func computer(transport: UInt8, psks: [String]) throws -> E2eTestComputer {
        try E2eTestComputer(
            transport: transportKey(),
            route: XCTUnwrap(E2eRoute(rawValue: transport)),
            psks: psks.map { try psk($0) },
            ephemeral: computerEphemeral()
        )
    }

    func session(_ name: String) throws -> Handshake {
        guard name == "V2" else { throw E2eTestFailure(message: "unknown session \(name)") }
        return V2
    }

    func phoneSession() throws -> E2eSession {
        try phone(V2).finish(V2.message2.data)
    }

    func computerSession() throws -> E2eSession {
        try XCTUnwrap(try computer(transport: V2.transport, psks: [V2.psk]).accept(V2.message1.data)).session
    }
}

struct E2eTestFailure: Error {
    let message: String
}

/// The responder, written from the wire spec for tests only. A nil answer is the close with 4001.
struct E2eTestComputer {
    struct Step {
        let name: String
        let hash: Data
        let chainingKey: Data
        let key: Data?
    }

    struct Accepted {
        let message2: Data
        let session: E2eSession
        let steps: [Step]
    }

    private struct Payload1: Decodable {
        let v: Int
        let conn: String
        let app: String?
    }

    let transport: P256.KeyAgreement.PrivateKey
    let route: E2eRoute
    let psks: [SymmetricKey]
    var ephemeral = P256.KeyAgreement.PrivateKey()
    var payload2: (String) -> String = { #"{"v":1,"conn":"\#($0)"}"# }

    func accept(_ message1: Data) throws -> Accepted? {
        guard (81...593).contains(message1.count) else { return nil }
        for psk in psks {
            do {
                if let accepted = try answer(message1, psk: psk) { return accepted }
            } catch is E2eError {
                continue
            }
        }
        return nil
    }

    private func answer(_ message1: Data, psk: SymmetricKey) throws -> Accepted? {
        let remote = Data(message1.prefix(65))
        let own = ephemeral.publicKey.x963Representation
        var state = NoiseSymmetricState(route: route, responderStatic: transport.publicKey.x963Representation)
        var steps = [Self.step("s", state)]
        state.mixKeyAndHash(psk)
        steps.append(Self.step("msg1.psk", state))
        state.mixHash(remote)
        state.mixKey(remote)
        steps.append(Self.step("msg1.e", state))
        state.mixKey(try E2eP256.dh(transport, remote))
        steps.append(Self.step("msg1.es", state))
        guard let conn = Self.conn(try state.decryptAndHash(Data(message1.dropFirst(65)))) else { return nil }
        steps.append(Self.step("msg1.payload", state))
        state.mixHash(own)
        state.mixKey(own)
        steps.append(Self.step("msg2.e", state))
        state.mixKey(try E2eP256.dh(ephemeral, remote))
        steps.append(Self.step("msg2.ee", state))
        let message2 = try own + state.encryptAndHash(Data(payload2(conn).utf8))
        steps.append(Self.step("msg2.payload", state))
        let keys = state.split()
        let session = E2eSession(
            sending: NoiseCipherState(key: keys.computerToPhone),
            receiving: NoiseCipherState(key: keys.phoneToComputer),
            handshakeHash: state.handshakeHash
        )
        return Accepted(message2: message2, session: session, steps: steps)
    }

    private static func step(_ name: String, _ state: NoiseSymmetricState) -> Step {
        Step(
            name: name,
            hash: state.handshakeHash,
            chainingKey: state.chainingKey.e2eBytes,
            key: state.cipher?.key.e2eBytes
        )
    }

    private static func conn(_ payload1: Data) -> String? {
        guard let payload = try? JSONDecoder().decode(Payload1.self, from: payload1),
              payload.v == 1,
              (payload.app ?? "").utf16.count <= 40,
              PhoneSecretCrypto.decodeBase64URL(payload.conn)?.count == 16
        else { return nil }
        return payload.conn
    }
}

func assertE2eRefused<T>(
    _ reason: E2eError,
    _ label: String = "",
    file: StaticString = #filePath,
    line: UInt = #line,
    _ operation: () throws -> T
) {
    XCTAssertThrowsError(try operation(), label, file: file, line: line) { error in
        XCTAssertEqual(error as? E2eError, reason, label, file: file, line: line)
    }
}
