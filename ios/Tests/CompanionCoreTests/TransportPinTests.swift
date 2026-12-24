import Foundation
import XCTest
@testable import CompanionCore

private struct DescriptorVectors: Decodable {
    struct Valid: Decodable {
        struct Parsed: Decodable { let k: String }
        let name: String
        let value: String
        let parsed: Parsed
    }

    struct Invalid: Decodable {
        let name: String
        let value: String
        let outcome: String
    }

    struct Group: Decodable {
        let valid: [Valid]
        let invalid: [Invalid]
    }

    let V7: Group
}

/// The pin of the computer's transport key: from the pairing QR, or once for a pairing older than the pin.
final class TransportPinTests: XCTestCase {
    private var key = ""
    private var otherKey = ""
    private let old = Connection(id: "c1", name: "Mac", host: "192.168.1.42", port: 8810)

    override func setUpWithError() throws {
        let vectors = try E2eVectors.load()
        key = vectors.V1.transportPublicB64u
        otherKey = PhoneSecretCrypto.encodeBase64URL(vectors.V1.phoneEphemeralPublic.data)
    }

    private func descriptor(_ key: String) -> String {
        PhoneSecretCrypto.encodeBase64URL(Data(#"{"v":1,"k":"\#(key)"}"#.utf8))
    }

    private func invite(e2e: String?) throws -> PairingInvite? {
        let token = "seira_pair_" + String(repeating: "a", count: 43)
        let suffix = e2e.map { "&e2e=\($0)" } ?? ""
        let link = "seira://pair?address=192.168.1.42%3A8810&token=\(token)\(suffix)"
        return PairingInvite.parse(try XCTUnwrap(URL(string: link)))
    }

    private func metadata(e2e: String?, url: String = "http://192.168.1.42:8810") throws -> CompanionConnectionMetadata {
        let suffix = e2e.map { #","e2e":\#($0)"# } ?? ""
        let body = #"{"serverName":"Mac","endpoints":[{"url":"\#(url)","kind":"lan","priority":0}]\#(suffix)}"#
        return try JSONDecoder().decode(CompanionConnectionMetadata.self, from: Data(body.utf8))
    }

    private func announcing(_ key: String) throws -> CompanionConnectionMetadata {
        try metadata(e2e: #"{"v":1,"k":"\#(key)"}"#)
    }

    private func restored(_ connection: Connection) throws -> Connection {
        var registry = CompanionConnectionRegistry()
        registry.upsert(connection)
        let data = try JSONEncoder().encode(registry)
        let decoded = try JSONDecoder().decode(CompanionConnectionRegistry.self, from: data)
        return try XCTUnwrap(decoded.activeConnection)
    }

    func testV7DescriptorsOfTheSharedVectors() throws {
        let vectors = try JSONDecoder().decode(DescriptorVectors.self, from: E2eVectors.file()).V7
        XCTAssertFalse(vectors.valid.isEmpty)
        XCTAssertFalse(vectors.invalid.isEmpty)
        for vector in vectors.valid {
            let expected = E2eDescriptor.valid(transportPublicKey: vector.parsed.k)
            XCTAssertEqual(E2eDescriptor.parse(vector.value), expected, vector.name)
            XCTAssertEqual(try invite(e2e: vector.value)?.connection.transportPublicKey, key, vector.name)
        }
        for vector in vectors.invalid {
            let expected: E2eDescriptor = vector.outcome == "update" ? .updateApp : .malformed
            XCTAssertTrue(["update", "reject"].contains(vector.outcome), vector.name)
            XCTAssertEqual(E2eDescriptor.parse(vector.value), expected, vector.name)
            let escaped = vector.value.replacingOccurrences(of: "+", with: "%2B")
                .replacingOccurrences(of: "/", with: "%2F")
                .replacingOccurrences(of: "=", with: "%3D")
            XCTAssertNil(try invite(e2e: escaped), "\(vector.name) refuses the whole invite")
        }
        XCTAssertNil(try invite(e2e: ""), "an empty value is not a missing one")
        XCTAssertNil(try invite(e2e: descriptor(key) + "&e2e=" + descriptor(otherKey)))
    }

    func testADescriptorWithNullOrMistypedFieldsIsMalformed() throws {
        let bodies = [
            #"{"v":true,"k":"\#(key)"}"#,
            #"{"v":1.5,"k":"\#(key)"}"#,
            #"{"v":1,"k":null}"#,
            #"{"v":1,"k":"\#(key)","h":null,"r":null}"#,
            #"{"v":1,"k":"\#(key)","routes":null}"#,
            #"{"v":1,"k":"\#(key)","h":"nTiyIIOLgw_EhVI7ABlfQQ","r":[7]}"#,
        ]
        for body in bodies {
            XCTAssertEqual(try JSONDecoder().decode(E2eDescriptor.self, from: Data(body.utf8)), .malformed, body)
        }
    }

    func testANewPairingStoresThePinOfItsQRAndRefusesAnotherKey() throws {
        var paired = try XCTUnwrap(try invite(e2e: descriptor(key))).connection
        paired.settleTransportPin(replacing: nil)
        var saved = try restored(paired)
        XCTAssertEqual(saved.transportPublicKey, key)

        let other = try announcing(otherKey)
        XCTAssertTrue(saved.refusesTransportKey(of: other))
        saved.reconcile(other)
        XCTAssertEqual(saved.transportPublicKey, key)
        XCTAssertFalse(saved.refusesTransportKey(of: try announcing(key)))
    }

    func testAnOldPairingPinsOnceAndNeverAgain() throws {
        let data = Data(#"{"id":"c1","name":"Mac","host":"192.168.1.42","port":8810}"#.utf8)
        var saved = try JSONDecoder().decode(Connection.self, from: data)
        saved.reconcile(try metadata(e2e: nil))
        saved.reconcile(try metadata(e2e: #"{"v":2,"k":"\#(key)"}"#))
        saved.reconcile(try metadata(e2e: #""\#(key)""#))
        saved.reconcile(try metadata(e2e: "null"))
        XCTAssertNil(saved.transportPublicKey)

        saved.reconcile(try announcing(key))
        XCTAssertEqual(saved.transportPublicKey, key)
        saved = try restored(saved)
        XCTAssertEqual(saved.transportPublicKey, key)

        let before = saved
        let other = try metadata(e2e: #"{"v":1,"k":"\#(otherKey)"}"#, url: "http://10.0.0.9:8810")
        XCTAssertTrue(saved.refusesTransportKey(of: other))
        saved.reconcile(other)
        XCTAssertEqual(saved, before, "no route, name or key of the other computer is taken")
        saved.reconcile(try metadata(e2e: nil))
        XCTAssertEqual(saved.transportPublicKey, key)
    }

    func testANewPairingWithoutAKeyInItsQRNeverTrustsOnFirstUse() throws {
        var paired = try XCTUnwrap(try invite(e2e: nil)).connection
        paired.settleTransportPin(replacing: nil)
        var saved = try restored(paired)
        saved.reconcile(try announcing(key))
        XCTAssertNil(saved.transportPublicKey)
    }

    func testAServerPairingHasNoPin() throws {
        var server = old
        server.serverEnvironmentId = "env"
        server.reconcile(try announcing(key))
        XCTAssertNil(server.transportPublicKey)
        var pinned = old
        pinned.transportPublicKey = key
        server.settleTransportPin(replacing: pinned)
        XCTAssertNil(server.transportPublicKey)
    }

    func testPairingTheSameComputerAgain() throws {
        var saved = old
        saved.transportPublicKey = key
        let registry = CompanionConnectionRegistry(connections: [saved], activeConnectionID: saved.id)

        var again = try XCTUnwrap(try invite(e2e: nil)).connection
        XCTAssertEqual(registry.matchingConnection(for: again)?.id, saved.id)
        again.settleTransportPin(replacing: saved)
        XCTAssertEqual(again.transportPublicKey, key, "a pairing without a key keeps the pin")

        let sameKey = try XCTUnwrap(try invite(e2e: descriptor(key))).connection
        XCTAssertEqual(registry.matchingConnection(for: sameKey)?.id, saved.id)
        let another = try XCTUnwrap(try invite(e2e: descriptor(otherKey))).connection
        XCTAssertNil(registry.matchingConnection(for: another), "another key is another computer")
    }
}
