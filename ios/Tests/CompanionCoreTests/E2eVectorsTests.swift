import CryptoKit
import Foundation
import XCTest
@testable import CompanionCore

/// Every case of the shared vectors that belongs to the handshake, the records and the derived keys.
/// `E2eYamuxTests` has the multiplexing. `testEveryGroupIsKnown` names the group that no phone uses, and fails when a
/// group appears that no part owns.
final class E2eVectorsTests: XCTestCase {
    /// `companion/src/e2e/vectors/v1.sha256` in seira-bot/seira.
    private let publishedHash = "cb8e4458de4f19b5666f871cc7f880e870830f6f249dc55891b8b4b2790c75b1"

    func testTheCopyIsThePublishedFile() throws {
        let hash = Data(SHA256.hash(data: try E2eVectors.file()))
        XCTAssertEqual(E2eHex(hash).description, publishedHash)
    }

    func testEveryGroupIsKnown() throws {
        let root = try XCTUnwrap(try JSONSerialization.jsonObject(with: E2eVectors.file()) as? [String: Any])
        let tested: Set<String> = ["V1", "V2", "V3", "V4", "V5", "V6", "V7", "V9"]
        // The relay token passes only between the computer and the relay.
        let relay: Set<String> = ["V8"]
        let groups = tested.union(relay)
        XCTAssertEqual(Set(root.keys), groups.union(["about", "version", "inputs"]))
        XCTAssertEqual(try E2eVectors.load().version, 1)

        let failures = try XCTUnwrap(root["V6"] as? [String: Any])
        XCTAssertEqual(Set(failures.keys), ["handshake", "records", "frames", "sessions"])
        let keys = try XCTUnwrap(root["V1"] as? [String: Any])
        XCTAssertEqual(Set(keys.keys), [
            "transportPublic", "transportPublicB64u", "keyId", "hostIdB64u", "phoneEphemeralPublic",
            "computerEphemeralPublic", "credentials", "dh", "points",
        ])
    }

    func testV9RelayMessagesOfThePhone() throws {
        let root = try XCTUnwrap(try JSONSerialization.jsonObject(with: E2eVectors.file()) as? [String: Any])
        let v9 = try XCTUnwrap(root["V9"] as? [String: Any])
        let inputs = try E2eVectors.load().inputs
        let route = E2eRelayRoute(
            hostId: PhoneSecretCrypto.encodeBase64URL(inputs.hostId.data), relays: ["relay1.seira.bot"]
        )
        let hello = try E2eRelay.hello(route: route, credential: inputs.deviceToken)
        let sent = try JSONSerialization.jsonObject(with: Data(hello.utf8)) as? NSDictionary
        let expected = try XCTUnwrap(v9["phone"] as? [NSDictionary])
        XCTAssertEqual([try XCTUnwrap(sent)], expected)

        let messages = try XCTUnwrap(v9["relay"] as? [[String: Any]])
        let accepted = try messages.filter {
            E2eRelay.isReady(String(decoding: try JSONSerialization.data(withJSONObject: $0), as: UTF8.self))
        }
        XCTAssertEqual(accepted.map { $0["t"] as? String }, ["ready"])
    }

    func testV1DerivedKeys() throws {
        let vectors = try E2eVectors.load()
        let v1 = vectors.V1
        let hostId = vectors.inputs.hostId.data
        XCTAssertEqual(E2eHex(try vectors.transportKey().publicKey.x963Representation), v1.transportPublic)
        XCTAssertEqual(E2eHex(try vectors.phoneEphemeral().publicKey.x963Representation), v1.phoneEphemeralPublic)
        XCTAssertEqual(
            E2eHex(try vectors.computerEphemeral().publicKey.x963Representation), v1.computerEphemeralPublic
        )
        let keyId = try E2eKeys.keyId(transportPublicKey: v1.transportPublic.data)
        XCTAssertEqual(E2eHex(keyId), v1.keyId)
        XCTAssertEqual(PhoneSecretCrypto.encodeBase64URL(v1.transportPublic.data), v1.transportPublicB64u)
        XCTAssertEqual(PhoneSecretCrypto.encodeBase64URL(hostId), v1.hostIdB64u)

        let tokens = ["device": vectors.inputs.deviceToken, "pairing": vectors.inputs.pairingToken]
        XCTAssertEqual(Set(v1.credentials.map(\.name)), Set(tokens.keys))
        for credential in v1.credentials {
            let name = credential.name
            XCTAssertEqual(tokens[name], credential.token, name)
            let hash = Data(try E2eKeys.credentialHash(credential.token))
            XCTAssertEqual(E2eHex(hash), credential.credHash, name)
            let psk = try E2eKeys.psk(credential: credential.token, keyId: keyId)
            XCTAssertEqual(E2eHex(psk.e2eBytes), credential.psk, name)
            let admission = try E2eKeys.admission(credential: credential.token, hostId: hostId)
            XCTAssertEqual(E2eHex(admission), credential.adm, name)
            XCTAssertEqual(PhoneSecretCrypto.encodeBase64URL(admission), credential.admB64u, name)
            let admissionHash = Data(SHA256.hash(data: admission))
            XCTAssertEqual(PhoneSecretCrypto.encodeBase64URL(admissionHash), credential.admHash, name)
        }
    }

    func testV1SharedSecrets() throws {
        let vectors = try E2eVectors.load()
        let transport = try vectors.transportKey()
        let phone = try vectors.phoneEphemeral()
        let computer = try vectors.computerEphemeral()
        XCTAssertEqual(Set(vectors.V1.dh.keys), ["es", "ee"])
        for (name, other) in [("es", transport), ("ee", computer)] {
            let phoneSide = try E2eP256.dh(phone, other.publicKey.x963Representation)
            let computerSide = try E2eP256.dh(other, phone.publicKey.x963Representation)
            XCTAssertEqual(E2eHex(phoneSide.withUnsafeBytes { Data($0) }), vectors.V1.dh[name], name)
            XCTAssertEqual(E2eHex(computerSide.withUnsafeBytes { Data($0) }), vectors.V1.dh[name], name)
        }
    }

    func testV1Points() throws {
        let vectors = try E2eVectors.load()
        let phone = try vectors.phoneEphemeral()
        let psk = SymmetricKey(size: .bits256)
        XCTAssertFalse(vectors.V1.points.isEmpty)
        for point in vectors.V1.points {
            let raw = point.hex.data
            XCTAssertEqual(E2eKeys.isPublicKey(raw), point.valid, point.name)
            if point.valid {
                XCTAssertNoThrow(try E2eKeys.keyId(transportPublicKey: raw), point.name)
                XCTAssertNoThrow(try E2eP256.dh(phone, raw), point.name)
                continue
            }
            assertE2eRefused(.invalidPublicKey, point.name) { try E2eKeys.keyId(transportPublicKey: raw) }
            assertE2eRefused(.invalidPublicKey, point.name) { try E2eP256.dh(phone, raw) }
            assertE2eRefused(.invalidPublicKey, point.name) {
                try E2ePhoneHandshake(transportPublicKey: raw, psk: psk, route: .direct, app: "vector/1")
            }
        }
    }

    func testV2AndV3Handshakes() throws {
        let vectors = try E2eVectors.load()
        for (name, vector) in [("V2", vectors.V2), ("V3", vectors.V3)] {
            let route = try XCTUnwrap(E2eRoute(rawValue: vector.transport), name)
            XCTAssertEqual(E2eHex(NoiseSymmetricState.prologue(route)), vector.prologue, name)

            let phone = try vectors.phone(vector)
            XCTAssertEqual(E2eHex(phone.message1), vector.message1, name)
            let computer = try vectors.computer(transport: vector.transport, psks: [vector.psk])
            XCTAssertEqual(Data(computer.payload2(vectors.inputs.connB64u).utf8), vector.payload2.data, name)
            let accepted = try XCTUnwrap(try computer.accept(phone.message1), name)
            XCTAssertEqual(E2eHex(accepted.message2), vector.message2, name)
            checkTrace(name, vector, accepted.steps)

            let session = try phone.finish(vector.message2.data)
            XCTAssertTrue(session.isOpen, name)
            XCTAssertEqual(E2eHex(session.handshakeHash), vector.handshakeHash, name)
            XCTAssertEqual(E2eHex(accepted.session.handshakeHash), vector.handshakeHash, name)
            // The phone's keys are visible only through what they seal and open.
            var phoneToComputer = NoiseCipherState(key: SymmetricKey(data: vector.kPc.data))
            var computerToPhone = NoiseCipherState(key: SymmetricKey(data: vector.kCp.data))
            let expected = try phoneToComputer.encrypt(Data(), authenticating: Data())
            XCTAssertEqual(try session.seal(Data()), expected, name)
            let received = try computerToPhone.encrypt(Data(), authenticating: Data())
            XCTAssertEqual(try session.open(received), Data(), name)
        }
    }

    private func checkTrace(_ name: String, _ vector: E2eVectors.Handshake, _ steps: [E2eTestComputer.Step]) {
        let protocolName = Data(NoiseSymmetricState.protocolName.utf8) + Data([0])
        let afterPrologue = Data(SHA256.hash(data: protocolName + vector.prologue.data))
        XCTAssertEqual(vector.trace.map(\.step), ["init", "prologue"] + steps.map(\.name), name)
        for (step, hash) in zip(vector.trace, [protocolName, afterPrologue]) {
            XCTAssertEqual(step.h, E2eHex(hash), "\(name) \(step.step)")
            XCTAssertEqual(step.ck, E2eHex(protocolName), "\(name) \(step.step)")
            XCTAssertNil(step.k, "\(name) \(step.step)")
        }
        for (step, actual) in zip(vector.trace.dropFirst(2), steps) {
            let label = "\(name) \(actual.name)"
            XCTAssertEqual(step.h, E2eHex(actual.hash), label)
            XCTAssertEqual(step.ck, E2eHex(actual.chainingKey), label)
            XCTAssertEqual(step.k, actual.key.map { E2eHex($0) }, label)
        }
    }

    func testV4Records() throws {
        let vectors = try E2eVectors.load()
        let v4 = vectors.V4
        let vector = try vectors.session(v4.session)
        XCTAssertEqual(vector.kPc, v4.kPc)
        XCTAssertEqual(vector.kCp, v4.kCp)
        let phone = try vectors.phoneSession()
        let computer = try vectors.computerSession()
        XCTAssertEqual(Set(v4.records.map(\.direction)), ["pc", "cp"])
        for record in v4.records {
            let label = "\(record.direction) \(record.n)"
            let fromPhone = record.direction == "pc"
            let sender = fromPhone ? phone : computer
            let receiver = fromPhone ? computer : phone
            XCTAssertEqual(E2eHex(NoiseCipherState.nonceBytes(record.n)), record.nonce, label)
            XCTAssertEqual(E2eHex(try sender.seal(record.frame.data)), record.record, label)
            XCTAssertEqual(E2eHex(try receiver.open(record.record.data)), record.frame, label)
        }
    }

    func testV6HandshakesThatMustFail() throws {
        let vectors = try E2eVectors.load()
        XCTAssertFalse(vectors.V6.handshake.isEmpty)
        for failure in vectors.V6.handshake {
            let name = failure.name
            switch failure.side {
            case "computer":
                XCTAssertEqual(failure.expect, "close_4001", name)
                let candidates = try XCTUnwrap(failure.candidates, name)
                XCTAssertFalse(candidates.isEmpty, name)
                let computer = try vectors.computer(transport: failure.transport, psks: candidates)
                XCTAssertNil(try computer.accept(XCTUnwrap(failure.message1, name).data), name)
            case "phone":
                XCTAssertEqual(failure.expect, "hard_stop", name)
                let vector = try vectors.session(XCTUnwrap(failure.session, name))
                XCTAssertEqual(vector.transport, failure.transport, name)
                let phone = try vectors.phone(vector)
                let message2 = try XCTUnwrap(failure.message2, name).data
                assertE2eRefused(try phoneReason(name), name) { try phone.finish(message2) }
                assertE2eRefused(.closed, "\(name): the good answer comes too late") {
                    try phone.finish(vector.message2.data)
                }
            default:
                XCTFail("unknown side in \(name)")
            }
        }
    }

    private func phoneReason(_ name: String) throws -> E2eError {
        switch name {
        case "message2_other_key", "message2_ciphertext_bit", "message2_tag_bit": return .authenticationFailed
        case "message2_key_bit": return .invalidPublicKey
        case "payload2_wrong_conn": return .payloadConn
        case "payload2_v2": return .payloadVersion
        default: throw E2eTestFailure(message: "unknown case \(name)")
        }
    }

    func testV6RecordsThatMustFail() throws {
        let vectors = try E2eVectors.load()
        XCTAssertFalse(vectors.V6.records.isEmpty)
        for failure in vectors.V6.records {
            let name = failure.name
            _ = try vectors.session(failure.session)
            let receiver: E2eSession
            switch failure.receiver {
            case "computer": receiver = try vectors.computerSession()
            case "phone": receiver = try vectors.phoneSession()
            default: throw E2eTestFailure(message: "unknown receiver in \(name)")
            }
            for record in failure.records.prefix(failure.failsAt) {
                XCTAssertNoThrow(try receiver.open(record.data), name)
            }
            let bad = failure.records[failure.failsAt].data
            assertE2eRefused(name == "empty" ? .recordSize : .authenticationFailed, name) { try receiver.open(bad) }
            XCTAssertFalse(receiver.isOpen, name)
            for record in failure.records.dropFirst(failure.failsAt) {
                assertE2eRefused(.closed, name) { try receiver.open(record.data) }
            }
        }
    }
}
