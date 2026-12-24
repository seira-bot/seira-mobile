import Foundation
import XCTest
@testable import CompanionCore

private struct DescriptorVectors: Decodable {
    struct Valid: Decodable {
        struct Parsed: Decodable {
            let k: String
            let h: String?
            let r: [String]?
            let routes: String?

            var relayRoute: E2eRelayRoute? {
                guard let h, let r else { return nil }
                return E2eRelayRoute(hostId: h, relays: r, localOnly: routes == "local")
            }
        }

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
            let route = vector.parsed.relayRoute
            let expected = E2eDescriptor.valid(transportPublicKey: vector.parsed.k, relayRoute: route)
            XCTAssertEqual(E2eDescriptor.parse(vector.value), expected, vector.name)
            let connection = try XCTUnwrap(try invite(e2e: vector.value)).connection
            XCTAssertEqual(connection.transportPublicKey, key, vector.name)
            XCTAssertEqual(connection.relayRoute, route, vector.name)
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
            #"{"v":0.0,"k":"\#(key)"}"#,
            #"{"v":1e300,"k":"\#(key)"}"#,
            #"{"v":1,"k":null}"#,
            #"{"v":1,"k":"\#(key)","h":null,"r":null}"#,
            #"{"v":1,"k":"\#(key)","routes":null}"#,
            #"{"v":1,"k":"\#(key)","h":"nTiyIIOLgw_EhVI7ABlfQQ","r":[7]}"#,
        ]
        for body in bodies {
            XCTAssertEqual(try JSONDecoder().decode(E2eDescriptor.self, from: Data(body.utf8)), .malformed, body)
        }
    }

    func testAWholeNumberWrittenWithAFractionIsTheSameVersion() throws {
        func read(_ version: String) throws -> E2eDescriptor {
            try JSONDecoder().decode(E2eDescriptor.self, from: Data(#"{"v":\#(version),"k":"\#(key)"}"#.utf8))
        }
        XCTAssertEqual(try read("1.0"), .valid(transportPublicKey: key))
        XCTAssertEqual(try read("2.0"), .updateApp)
    }

    func testADescriptorThatIsNotUTF8IsMalformed() {
        func encoded(_ byte: UInt8) -> String {
            var json = Data(#"{"v":1,"k":"\#(key)","x":""#.utf8)
            json.append(byte)
            json.append(contentsOf: #""}"#.utf8)
            return PhoneSecretCrypto.encodeBase64URL(json)
        }
        XCTAssertEqual(E2eDescriptor.parse(encoded(0x79)), .valid(transportPublicKey: key))
        XCTAssertEqual(E2eDescriptor.parse(encoded(0xFF)), .malformed)
    }

    func testANewPairingStoresThePinOfItsQRAndRefusesAnotherKey() throws {
        let invited = try XCTUnwrap(try invite(e2e: descriptor(key))).connection
        let paired = try CompanionConnectionRegistry().placing(invited, announcedKey: key)
        var saved = try restored(paired)
        XCTAssertEqual(saved.transportPublicKey, key)

        let other = try announcing(otherKey)
        XCTAssertTrue(saved.refusesTransportKey(other.transportPublicKey))
        saved.reconcile(other)
        XCTAssertEqual(saved.transportPublicKey, key)
        XCTAssertFalse(saved.refusesTransportKey(key))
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
        XCTAssertTrue(saved.refusesTransportKey(other.transportPublicKey))
        saved.reconcile(other)
        XCTAssertEqual(saved, before, "no route, name or key of the other computer is taken")
        saved.reconcile(try metadata(e2e: nil))
        XCTAssertEqual(saved.transportPublicKey, key)
    }

    func testOnlyThePinnedComputerChangesItsRelays() throws {
        let hostId = "nTiyIIOLgw_EhVI7ABlfQQ"
        func naming(_ relay: String, key: String, routes: String = "any") throws -> CompanionConnectionMetadata {
            try metadata(e2e: #"{"v":1,"k":"\#(key)","h":"\#(hostId)","r":["\#(relay)"],"routes":"\#(routes)"}"#)
        }
        var saved = old
        saved.reconcile(try naming("relay1.seira.bot", key: key))
        let route = E2eRelayRoute(hostId: hostId, relays: ["relay1.seira.bot"])
        XCTAssertEqual(saved.relayRoute, route)
        saved = try restored(saved)
        XCTAssertEqual(saved.relayRoute, route)

        saved.reconcile(try naming("relay2.seira.bot", key: otherKey))
        saved.reconcile(try metadata(e2e: nil))
        saved.reconcile(try metadata(e2e: #"{"v":1,"k":"\#(key)","r":[]}"#))
        XCTAssertEqual(saved.relayRoute, route, "another key or a descriptor that does not read changes nothing")

        saved.reconcile(try naming("relay2.seira.bot", key: key, routes: "local"))
        let local = E2eRelayRoute(hostId: hostId, relays: ["relay2.seira.bot"], localOnly: true)
        XCTAssertEqual(saved.relayRoute, local)
        saved.reconcile(try announcing(key))
        XCTAssertNil(saved.relayRoute)
        XCTAssertEqual(saved.transportPublicKey, key)
    }

    func testANewPairingWithoutAKeyInItsQRNeverTrustsOnFirstUse() throws {
        let invited = try XCTUnwrap(try invite(e2e: nil)).connection
        let paired = try CompanionConnectionRegistry().placing(invited, announcedKey: key)
        XCTAssertNil(paired.transportPublicKey, "the key of a pairing answer is never a pin")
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

        let byCode = try XCTUnwrap(try invite(e2e: nil)).connection
        XCTAssertNotEqual(byCode.id, saved.id)
        for announced in [nil, key] {
            let again = try registry.placing(byCode, announcedKey: announced)
            XCTAssertEqual(again.id, saved.id)
            XCTAssertEqual(again.transportPublicKey, key, "a pairing without a key keeps the pin")
        }
        let changed = try registry.placing(byCode, announcedKey: otherKey)
        XCTAssertEqual(changed.id, byCode.id, "another key is another computer")
        XCTAssertNil(changed.transportPublicKey, "the key of a pairing answer is never a pin")

        let sameKey = try XCTUnwrap(try invite(e2e: descriptor(key))).connection
        XCTAssertEqual(try registry.placing(sameKey, announcedKey: nil).id, saved.id)
        let another = try XCTUnwrap(try invite(e2e: descriptor(otherKey))).connection
        let placed = try registry.placing(another, announcedKey: otherKey)
        XCTAssertEqual(placed.id, another.id, "another key is another computer")
        XCTAssertEqual(placed.transportPublicKey, otherKey)
    }

    func testAPairingAnswerWithAnotherKeyThanTheQRIsRefused() throws {
        let invited = try XCTUnwrap(try invite(e2e: descriptor(key))).connection
        XCTAssertThrowsError(try CompanionConnectionRegistry().placing(invited, announcedKey: otherKey)) { error in
            XCTAssertEqual(error as? ComputerNotVerifiedError, ComputerNotVerifiedError())
        }
    }

    func testThePairingAnswerCarriesTheKeyAndSurvivesADescriptorThatDoesNotRead() throws {
        func answer(_ e2e: String) throws -> PairResponse {
            let device = #"{"id":"d","name":"iPhone","createdAt":1,"lastSeenAt":1}"#
            let body = #"{"token":"t","device":\#(device),"serverName":"Mac","e2e":\#(e2e)}"#
            return try JSONDecoder().decode(PairResponse.self, from: Data(body.utf8))
        }
        let read = try answer(#"{"v":1,"k":"\#(key)"}"#)
        XCTAssertEqual(read.transportPublicKey, key)
        let again = try JSONDecoder().decode(PairResponse.self, from: JSONEncoder().encode(read))
        XCTAssertEqual(again.transportPublicKey, key)
        XCTAssertNil(try answer("null").transportPublicKey)
        XCTAssertNil(try answer(#"{"v":1}"#).transportPublicKey)
    }
}
