import CryptoKit
import Foundation
import XCTest
@testable import CompanionCore

extension E2eSwitchChallenge {
    func signed(
        _ proof: PhoneWorkspaceSwitchProof, by key: P256.KeyAgreement.PrivateKey
    ) throws -> PhoneWorkspaceSwitchProof {
        let signer = try P256.Signing.PrivateKey(rawRepresentation: key.rawRepresentation)
        var signed = proof
        signed.signature = PhoneSecretCrypto.encodeBase64URL(
            try signer.signature(for: try message(proof)).rawRepresentation
        )
        return signed
    }
}

/// The proof of a finished switch. The Kotlin twin is `E2eSwitchProofTest.kt`.
final class E2eSwitchProofTests: XCTestCase {
    private struct Published: Decodable {
        struct Case: Decodable {
            let name: String
            let message: E2eHex
            let answer: PhoneWorkspaceSwitchProofAnswer
        }

        let deviceId: String
        let nonce: String
        let cases: [Case]
    }

    private final class Clock: @unchecked Sendable {
        var now: Int64 = 5_000
    }

    private let clock = Clock()

    private func published() throws -> Published {
        let url = try XCTUnwrap(
            Bundle.module.url(forResource: "e2e-switch-proof", withExtension: "json", subdirectory: "Fixtures")
        )
        return try JSONDecoder().decode(Published.self, from: Data(contentsOf: url))
    }

    private func firstProof() throws -> PhoneWorkspaceSwitchProof {
        try XCTUnwrap(try published().cases.first).answer.proof
    }

    private func transportKey() throws -> P256.KeyAgreement.PrivateKey {
        try E2eVectors.load().transportKey()
    }

    private func challenge(
        pin: Data? = nil, handshakeHash: Data? = nil, deviceId: String? = nil, nonce: Data? = nil
    ) throws -> E2eSwitchChallenge {
        let vectors = try E2eVectors.load()
        let published = try self.published()
        let publishedNonce = try XCTUnwrap(PhoneSecretCrypto.canonicalBase64URL(published.nonce))
        let clock = self.clock
        return E2eSwitchChallenge(
            transportPublicKey: pin ?? vectors.V1.transportPublic.data,
            handshakeHash: handshakeHash ?? vectors.V2.handshakeHash.data,
            deviceId: deviceId ?? published.deviceId,
            now: { clock.now },
            nonce: nonce ?? publishedNonce
        )
    }

    private func changed(
        _ proof: PhoneWorkspaceSwitchProof, _ change: (inout PhoneWorkspaceSwitchProof) -> Void
    ) -> PhoneWorkspaceSwitchProof {
        var copy = proof
        change(&copy)
        return copy
    }

    func testTheAnswersOfTheComputerAreRead() throws {
        let published = try self.published()
        XCTAssertEqual(published.cases.count, 2)
        for item in published.cases {
            let challenge = try self.challenge()
            let proof = item.answer.proof
            XCTAssertEqual(challenge.nonce, published.nonce)
            XCTAssertEqual(E2eHex(try challenge.message(proof)), item.message, item.name)
            let expected = WorkspaceSwitchCompletion(
                operationId: proof.operationId,
                workspaceId: proof.workspaceId,
                environmentId: proof.environmentId,
                authenticatedByPairing: true
            )
            XCTAssertEqual(challenge.verify(proof), expected, item.name)
        }
    }

    func testAProofForAnythingElseIsRefused() throws {
        let proof = try firstProof()
        let others: [(String, PhoneWorkspaceSwitchProof)] = [
            ("operation", changed(proof) { $0.operationId = String(repeating: "0", count: 32) }),
            ("old workspace", changed(proof) { $0.fromWorkspaceId = "other" }),
            ("old environment", changed(proof) { $0.fromEnvironmentId = nil }),
            ("workspace", changed(proof) { $0.workspaceId = "other" }),
            ("environment", changed(proof) { $0.environmentId = "11111111-2222-4333-8444-555555555555" }),
            ("issue time", changed(proof) { $0.issuedAt += 1 }),
            ("expiry time", changed(proof) { $0.expiresAt -= 1 }),
            ("version", changed(proof) { $0.v = 2 }),
        ]
        for (name, other) in others { XCTAssertNil(try challenge().verify(other), name) }

        XCTAssertNil(try challenge(handshakeHash: Data(count: 32)).verify(proof), "another session")
        XCTAssertNil(try challenge(nonce: Data(count: 32)).verify(proof), "a replay for another request")
        XCTAssertNil(try challenge(deviceId: "another-phone").verify(proof), "another phone")
        let otherPin = P256.KeyAgreement.PrivateKey().publicKey.x963Representation
        XCTAssertNil(try challenge(pin: otherPin).verify(proof), "another pin")
        XCTAssertNotNil(try challenge().verify(proof))
    }

    func testASignatureOfAnotherKeyIsRefused() throws {
        // Only the signer differs here: the message names the pinned key.
        let challenge = try self.challenge()
        let proof = try firstProof()
        XCTAssertNil(challenge.verify(try challenge.signed(proof, by: P256.KeyAgreement.PrivateKey())))
        XCTAssertNotNil(challenge.verify(try challenge.signed(proof, by: try transportKey())))
    }

    func testASignatureInAnotherFormIsRefused() throws {
        let proof = try firstProof()
        let raw = try XCTUnwrap(PhoneSecretCrypto.canonicalBase64URL(proof.signature))
        XCTAssertEqual(proof.signature.last, "g")
        let forms = [
            "", "short", PhoneSecretCrypto.encodeBase64URL(Data(raw.dropLast())),
            PhoneSecretCrypto.encodeBase64URL(raw + Data([0])), PhoneSecretCrypto.encodeBase64URL(Data(count: 64)),
            proof.signature + "==", String(proof.signature.dropLast()) + "h",
        ]
        for form in forms {
            XCTAssertNil(try challenge().verify(changed(proof) { $0.signature = form }), form)
        }
    }

    func testAProofExpiresWhenItsLifetimePassedSinceTheQuestion() throws {
        let proof = try firstProof()
        let asked = try challenge()
        clock.now += proof.expiresAt - proof.issuedAt - 1
        XCTAssertNotNil(asked.verify(proof))
        clock.now += 1
        XCTAssertNil(asked.verify(proof))

        let beforeTheClockMovedBack = try challenge()
        clock.now -= 1
        XCTAssertNil(beforeTheClockMovedBack.verify(proof))
    }

    func testASignedProofWithTimesOrIdsOutsideTheContractIsRefused() throws {
        let challenge = try self.challenge()
        let key = try transportKey()
        let proof = try firstProof()
        let issuedAt = proof.issuedAt
        let bad: [(String, PhoneWorkspaceSwitchProof)] = [
            ("too long a life", changed(proof) { $0.expiresAt = issuedAt + 120_001 }),
            ("no life", changed(proof) { $0.expiresAt = issuedAt }),
            ("expired before it was made", changed(proof) { $0.expiresAt = issuedAt - 1 }),
            ("times before the epoch", changed(proof) { $0.issuedAt = -2_000; $0.expiresAt = -1_000 }),
            ("an issue time before the epoch", changed(proof) { $0.issuedAt = Int64.min; $0.expiresAt = 1_000 }),
            ("no operation", changed(proof) { $0.operationId = "" }),
            ("no old workspace", changed(proof) { $0.fromWorkspaceId = "" }),
            ("no workspace", changed(proof) { $0.workspaceId = "" }),
            ("no environment", changed(proof) { $0.environmentId = "" }),
            ("a long operation", changed(proof) { $0.operationId = String(repeating: "a", count: 129) }),
            ("a long old environment", changed(proof) { $0.fromEnvironmentId = String(repeating: "a", count: 129) }),
        ]
        for (name, other) in bad { XCTAssertNil(challenge.verify(try challenge.signed(other, by: key)), name) }
        let longest = changed(proof) { $0.operationId = String(repeating: "a", count: 128) }
        XCTAssertNotNil(challenge.verify(try challenge.signed(longest, by: key)))
    }

    func testEveryQuestionHasItsOwnNonce() throws {
        let nonces = (0..<2).map { _ in E2eSwitchChallenge.newNonce() }
        XCTAssertNotEqual(nonces[0], nonces[1])
        XCTAssertEqual(nonces[0].count, E2eSwitchChallenge.nonceBytes)
        let challenge = E2eSwitchChallenge(
            transportPublicKey: Data(), handshakeHash: Data(), deviceId: "", now: { 0 }
        )
        XCTAssertEqual(PhoneSecretCrypto.canonicalBase64URL(challenge.nonce)?.count, E2eSwitchChallenge.nonceBytes)
    }
}
