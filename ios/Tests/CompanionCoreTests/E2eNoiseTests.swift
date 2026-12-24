import CryptoKit
import Foundation
import XCTest
@testable import CompanionCore

final class E2eNoiseTests: XCTestCase {
    private let transport = P256.KeyAgreement.PrivateKey()

    private var transportPublic: Data { transport.publicKey.x963Representation }

    private func makePsk() throws -> SymmetricKey {
        try E2eKeys.psk(credential: "seira_test", keyId: E2eKeys.keyId(transportPublicKey: transportPublic))
    }

    private func makePhone(route: E2eRoute = .direct, key: Data? = nil) throws -> E2ePhoneHandshake {
        try E2ePhoneHandshake(transportPublicKey: key ?? transportPublic, psk: makePsk(), route: route, app: "test/1")
    }

    private func makeComputer(route: E2eRoute = .direct) throws -> E2eTestComputer {
        try E2eTestComputer(transport: transport, route: route, psks: [makePsk()])
    }

    private func answer(to phone: E2ePhoneHandshake, payload2: ((String) -> String)? = nil) throws -> Data {
        var computer = try makeComputer()
        if let payload2 { computer.payload2 = payload2 }
        return try XCTUnwrap(try computer.accept(phone.message1)).message2
    }

    private func makeSessions() throws -> (phone: E2eSession, computer: E2eSession) {
        let phone = try makePhone()
        let accepted = try XCTUnwrap(try makeComputer().accept(phone.message1))
        return (try phone.finish(accepted.message2), accepted.session)
    }

    private func assertDead(
        _ session: E2eSession, peer: E2eSession, _ label: String = "", line: UInt = #line
    ) throws {
        XCTAssertFalse(session.isOpen, label, line: line)
        let good = try peer.seal(Data(count: 1))
        assertE2eRefused(.closed, label, line: line) { try session.open(good) }
        assertE2eRefused(.closed, label, line: line) { try session.seal(Data(count: 1)) }
    }

    private func flipped(_ data: Data, at index: Int) -> Data {
        var bytes = [UInt8](data)
        bytes[index] ^= 1
        return Data(bytes)
    }

    func testAFreshHandshakeCarriesRecordsBothWaysOnEachRoute() throws {
        for route in E2eRoute.allCases {
            let phone = try makePhone(route: route)
            let accepted = try XCTUnwrap(try makeComputer(route: route).accept(phone.message1))
            let session = try phone.finish(accepted.message2)
            XCTAssertEqual(accepted.session.handshakeHash, session.handshakeHash)
            for index in 0..<3 {
                let text = Data("record \(index)".utf8)
                XCTAssertEqual(try accepted.session.open(session.seal(text)), text)
                XCTAssertEqual(try session.open(accepted.session.seal(text)), text)
            }
        }
        let direct = try makePhone(route: .direct)
        XCTAssertNil(try makeComputer(route: .relay).accept(direct.message1), "the route is part of the handshake")
    }

    func testEachHandshakeHasItsOwnKeyAndConnection() throws {
        let first = try makePhone()
        let second = try makePhone()
        XCTAssertNotEqual(first.message1.prefix(65), second.message1.prefix(65))
        XCTAssertTrue(E2eKeys.isPublicKey(first.message1.prefix(65)))
        let other = try answer(to: second)
        assertE2eRefused(.authenticationFailed) { try first.finish(other) }

        var conns: [String] = []
        for _ in 0..<2 {
            _ = try answer(to: makePhone()) { conn in
                conns.append(conn)
                return "{}"
            }
        }
        XCTAssertEqual(conns.map(\.count), [22, 22])
        XCTAssertEqual(Set(conns).count, 2, "each attempt has its own random conn")
    }

    func testAHandshakeFinishesOnce() throws {
        let phone = try makePhone()
        let message2 = try answer(to: phone)
        _ = try phone.finish(message2)
        assertE2eRefused(.closed) { try phone.finish(message2) }
    }

    func testAComputerWithoutThePinnedKeyIsRefused() throws {
        let stranger = P256.KeyAgreement.PrivateKey().publicKey.x963Representation
        let phone = try makePhone(key: stranger)
        XCTAssertNil(try makeComputer().accept(phone.message1))
    }

    func testRefusesPointsThatAreNotOneUncompressedPointOnTheCurve() throws {
        let good = transportPublic
        var prime = Data([0xff, 0xff, 0xff, 0xff, 0, 0, 0, 1])
        prime.append(Data(count: 12))
        prime.append(Data(repeating: 0xff, count: 12))
        XCTAssertEqual(prime.count, 32)
        let head = Data([0x04])
        let wrongPrefix = Data([0x05]) + good.dropFirst()
        let primeX = head + prime + good.suffix(32)
        let primeY = good.prefix(33) + prime
        let allOnes = head + Data(repeating: 0xff, count: 64)
        let bad: [(String, Data)] = [
            ("empty", Data()),
            ("infinity", Data(count: 1)),
            ("infinity padded to 65 bytes", Data(count: 65)),
            ("one byte short", Data(good.prefix(64))),
            ("one byte long", good + Data(count: 1)),
            ("wrong prefix", wrongPrefix),
            ("compressed", transport.publicKey.compressedRepresentation),
            ("off the curve", flipped(good, at: 64)),
            ("x is the prime", primeX),
            ("y is the prime", primeY),
            ("all ones", allOnes),
        ]
        for (name, point) in bad {
            XCTAssertFalse(E2eKeys.isPublicKey(point), name)
            assertE2eRefused(.invalidPublicKey, name) { try makePhone(key: point) }
            guard point.count == 65 else { continue }
            let phone = try makePhone()
            let message2 = point + (try answer(to: phone)).dropFirst(65)
            assertE2eRefused(.invalidPublicKey, name) { try phone.finish(message2) }
        }
    }

    func testMessage2HasExactSizeLimits() throws {
        for size in [0, 80, 594] {
            assertE2eRefused(.messageSize, "\(size)") { try makePhone().finish(Data(count: size)) }
        }
        func answer(_ phone: E2ePhoneHandshake, payloadBytes: Int) throws -> Data {
            try self.answer(to: phone) { conn in
                #"{"v":1,"conn":"\#(conn)"}"#.padding(toLength: payloadBytes, withPad: " ", startingAt: 0)
            }
        }
        let largest = try makePhone()
        XCTAssertNoThrow(try largest.finish(answer(largest, payloadBytes: 512)))
        let tooLarge = try makePhone()
        let message2 = try answer(tooLarge, payloadBytes: 513)
        assertE2eRefused(.messageSize) { try tooLarge.finish(message2) }
    }

    func testPayload2AcceptsOnlyVersionOneAndTheSameConn() throws {
        func answer(_ phone: E2ePhoneHandshake, _ template: String) throws -> Data {
            try self.answer(to: phone) { conn in
                template.replacingOccurrences(of: "CONN", with: conn)
                    .replacingOccurrences(of: "SHORT", with: String(conn.dropLast()))
            }
        }
        let accepted = [
            #" { "conn" : "CONN" , "x" : [1] , "v" : 1 } "#,
            #"{"v":1.0,"conn":"CONN"}"#,
        ]
        for template in accepted {
            let phone = try makePhone()
            XCTAssertNoThrow(try phone.finish(answer(phone, template)), template)
        }
        let refused: [(E2eError, String)] = [
            (.payloadVersion, #"{"v":"1","conn":"CONN"}"#),
            (.payloadVersion, #"{"v":true,"conn":"CONN"}"#),
            (.payloadVersion, #"{"v":1d,"conn":"CONN"}"#),
            (.payloadVersion, #"{"v":null,"conn":"CONN"}"#),
            (.payloadVersion, #"{"v":[1],"conn":"CONN"}"#),
            (.payloadVersion, #"{"v":1.5,"conn":"CONN"}"#),
            (.payloadVersion, #"{"conn":"CONN"}"#),
            (.payloadVersion, #"[1,"CONN"]"#),
            (.payloadVersion, #"{"v":1,"conn":"CONN""#),
            (.payloadVersion, ""),
            (.payloadConn, #"{"v":1}"#),
            (.payloadConn, #"{"v":1,"conn":null}"#),
            (.payloadConn, #"{"v":1,"conn":["CONN"]}"#),
            (.payloadConn, #"{"v":1,"conn":"CONN="}"#),
            (.payloadConn, #"{"v":1,"conn":"SHORT"}"#),
        ]
        for (reason, template) in refused {
            let phone = try makePhone()
            let message2 = try answer(phone, template)
            assertE2eRefused(reason, template) { try phone.finish(message2) }
        }
    }

    func testConnIsComparedByItsBytes() throws {
        let conn = "KAAAAAAAAAAAAAAAAAAAAA"
        let lookalike = "\u{212A}" + conn.dropFirst()
        XCTAssertEqual(conn, lookalike, "Swift reads the Kelvin sign as K")
        for (echo, isSame) in [(conn, true), (lookalike, false)] {
            let phone = try E2ePhoneHandshake(
                transportPublicKey: transportPublic,
                psk: makePsk(),
                route: .direct,
                payload1: Data(#"{"v":1,"conn":"\#(conn)"}"#.utf8),
                conn: conn,
                ephemeral: P256.KeyAgreement.PrivateKey()
            )
            let message2 = try answer(to: phone) { _ in #"{"v":1,"conn":"\#(echo)"}"# }
            if isSame {
                XCTAssertNoThrow(try phone.finish(message2))
            } else {
                assertE2eRefused(.payloadConn) { try phone.finish(message2) }
            }
        }
    }

    func testRefusesInputsThatTheProtocolCannotUse() throws {
        let key = transportPublic
        let psk = try makePsk()
        let keyId = try E2eKeys.keyId(transportPublicKey: key)
        func start(_ app: String, psk: SymmetricKey) throws -> E2ePhoneHandshake {
            try E2ePhoneHandshake(transportPublicKey: key, psk: psk, route: .direct, app: app)
        }
        assertE2eRefused(.invalidInput) { try start("test/1", psk: SymmetricKey(data: Data(count: 31))) }
        assertE2eRefused(.invalidInput) { try start(String(repeating: "x", count: 41), psk: psk) }
        assertE2eRefused(.invalidInput) { try start(String(repeating: "\u{1F600}", count: 21), psk: psk) }
        for longest in [String(repeating: "\u{1}", count: 40), String(repeating: "\u{1F600}", count: 20)] {
            XCTAssertNotNil(try makeComputer().accept(start(longest, psk: psk).message1))
        }
        assertE2eRefused(.invalidInput) { try E2eKeys.psk(credential: "", keyId: keyId) }
        assertE2eRefused(.invalidInput) { try E2eKeys.psk(credential: "seira_test", keyId: Data(count: 15)) }
        assertE2eRefused(.invalidInput) { try E2eKeys.admission(credential: "", hostId: Data(count: 16)) }
        assertE2eRefused(.invalidInput) { try E2eKeys.admission(credential: "seira_test", hostId: Data(count: 17)) }
        assertE2eRefused(.messageSize) {
            try E2ePhoneHandshake(
                transportPublicKey: key,
                psk: psk,
                route: .direct,
                payload1: Data(count: 513),
                conn: "conn",
                ephemeral: P256.KeyAgreement.PrivateKey()
            )
        }
    }

    func testReadsSlicesOfALargerBuffer() throws {
        func slice(_ data: Data) -> Data { (Data(count: 7) + data).dropFirst(7) }
        let phone = try makePhone(key: slice(transportPublic))
        let accepted = try XCTUnwrap(try makeComputer().accept(phone.message1))
        let session = try phone.finish(slice(accepted.message2))
        let text = Data("record".utf8)
        XCTAssertEqual(try session.open(slice(accepted.session.seal(text))), text)
        XCTAssertEqual(try accepted.session.open(session.seal(slice(text))), text)
    }

    func testADamagedOrMisplacedRecordEndsTheSession() throws {
        let damage: [(String, ([Data]) -> Data)] = [
            ("first ciphertext byte", { self.flipped($0[0], at: 0) }),
            ("last tag byte", { self.flipped($0[0], at: $0[0].count - 1) }),
            ("one byte short", { Data($0[0].dropLast()) }),
            ("one byte long", { $0[0] + Data(count: 1) }),
            ("only a tag", { Data($0[0].prefix(16)) }),
            ("reordered", { $0[1] }),
        ]
        for (name, change) in damage {
            let (phone, computer) = try makeSessions()
            let records = try (0..<2).map { try computer.seal(Data("record \($0)".utf8)) }
            assertE2eRefused(.authenticationFailed, name) { try phone.open(change(records)) }
            try assertDead(phone, peer: computer, name)
        }
    }

    func testAReplayedOrReflectedRecordEndsTheSession() throws {
        let (phone, computer) = try makeSessions()
        let record = try computer.seal(Data(count: 4))
        XCTAssertEqual(try phone.open(record), Data(count: 4))
        assertE2eRefused(.authenticationFailed) { try phone.open(record) }
        try assertDead(phone, peer: computer)

        let (other, otherComputer) = try makeSessions()
        let own = try other.seal(Data(count: 4))
        assertE2eRefused(.authenticationFailed) { try other.open(own) }
        try assertDead(other, peer: otherComputer)
    }

    func testRecordsHaveExactSizeLimits() throws {
        let (phone, computer) = try makeSessions()
        let largest = Data((0..<65_519).map { UInt8(truncatingIfNeeded: $0) })
        let record = try phone.seal(largest)
        XCTAssertEqual(record.count, 65_535)
        XCTAssertEqual(try computer.open(record), largest)
        XCTAssertEqual(try computer.open(phone.seal(Data())), Data())

        assertE2eRefused(.recordSize) { try phone.seal(Data(count: 65_520)) }
        try assertDead(phone, peer: computer)
        for size in [0, 15, 65_536] {
            let (receiver, sender) = try makeSessions()
            assertE2eRefused(.recordSize, "\(size)") { try receiver.open(Data(count: size)) }
            try assertDead(receiver, peer: sender, "\(size)")
        }
    }

    func testADirectionStopsBeforeItsRecordNumberReachesTheLimit() throws {
        let key = SymmetricKey(size: .bits256)
        let last = NoiseCipherState.nonceLimit - 1
        XCTAssertEqual(last, 4_294_967_295)
        func session() -> E2eSession {
            E2eSession(
                sending: NoiseCipherState(key: key, nonce: last),
                receiving: NoiseCipherState(key: key, nonce: last),
                handshakeHash: Data(count: 32)
            )
        }
        let sender = session()
        let receiver = session()
        let record = try sender.seal(Data(count: 1))
        XCTAssertEqual(try receiver.open(record), Data(count: 1))
        assertE2eRefused(.nonceExhausted) { try sender.seal(Data(count: 1)) }
        XCTAssertFalse(sender.isOpen)
        assertE2eRefused(.nonceExhausted) { try receiver.open(record) }
        XCTAssertFalse(receiver.isOpen)
    }

    func testAClosedSessionStaysClosed() throws {
        let (phone, computer) = try makeSessions()
        XCTAssertTrue(phone.isOpen)
        phone.close()
        try assertDead(phone, peer: computer)
    }

    func testConcurrentSealsNeverShareARecordNumber() throws {
        let (phone, _) = try makeSessions()
        let lock = NSLock()
        var records: Set<Data> = []
        DispatchQueue.concurrentPerform(iterations: 2_000) { _ in
            let record = try? phone.seal(Data(count: 8))
            lock.lock()
            defer { lock.unlock() }
            if let record { records.insert(record) }
        }
        XCTAssertEqual(records.count, 2_000)
    }
}
