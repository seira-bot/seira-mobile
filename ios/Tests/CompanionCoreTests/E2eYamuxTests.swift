import Foundation
import XCTest
@testable import CompanionCore

/// The frames and the session rules of the shared vectors, and the limits that they do not reach.
final class E2eYamuxTests: XCTestCase {
    func testV5FramesInBothDirections() throws {
        let cases = try E2eVectors.load().V5
        XCTAssertFalse(cases.isEmpty)
        for vector in cases {
            let frame = try Yamux.decode(vector.hex.data)
            XCTAssertEqual(frame.kind.rawValue, vector.type, vector.name)
            XCTAssertEqual(frame.flags.rawValue, vector.flags, vector.name)
            XCTAssertEqual(frame.streamId, vector.streamId, vector.name)
            XCTAssertEqual(frame.length, vector.length, vector.name)
            XCTAssertEqual(E2eHex(Yamux.encode(frame)), vector.hex, vector.name)
        }
    }

    func testV6FramesAreRefusedForTheirReason() throws {
        let cases = try E2eVectors.load().V6.frames
        XCTAssertFalse(cases.isEmpty)
        for vector in cases {
            assertRefused(vector.reason, vector.name) { _ = try Yamux.decode(vector.hex.data) }
        }
    }

    func testV6Sessions() throws {
        let cases = try E2eVectors.load().V6.sessions
        XCTAssertFalse(cases.isEmpty)
        for vector in cases {
            var mux = YamuxMux(role: vector.role == "phone" ? .phone : .computer)
            var sent: [E2eHex] = []
            var errorAt: Int?
            for (index, step) in vector.steps.enumerated() {
                do {
                    try run(step, &mux, vector.name)
                } catch is YamuxError {
                    errorAt = index
                    break
                }
                for event in mux.takeEvents() {
                    if case .send(let frame) = event { sent.append(E2eHex(frame)) }
                    if case .opened(let id) = event, vector.accept == "immediate" { mux.accept(id) }
                }
                sent += Self.frames(mux.takeEvents())
            }
            XCTAssertEqual(errorAt, vector.expect.errorAt, vector.name)
            if let expected = vector.expect.sent { XCTAssertEqual(sent, expected, vector.name) }
        }
    }

    private func run(_ step: E2eVectors.MuxSession.Step, _ mux: inout YamuxMux, _ name: String) throws {
        if let input = step.in {
            var bytes = input.header.data
            if let fill = input.fill {
                let length = bytes.suffix(4).reduce(0) { $0 << 8 | Int($1) }
                bytes.append(Data(repeating: fill, count: length))
            } else if let payload = input.payload {
                bytes.append(payload.data)
            }
            try mux.receive(bytes)
        } else if let consume = step.consume {
            mux.consumed(consume.stream, consume.bytes)
        } else if step.open == true {
            _ = try mux.open()
        } else {
            XCTFail("unknown step in \(name)")
        }
    }

    private static func frames(_ events: [YamuxMux.Event]) -> [E2eHex] {
        events.compactMap { event in
            guard case .send(let frame) = event else { return nil }
            return E2eHex(frame)
        }
    }

    func testAWriterStopsAtTheWindowAndGoesOnAfterAnUpdate() throws {
        var mux = YamuxMux(role: .phone)
        let id = try mux.open()
        var left = Data(count: 300_000)
        while true {
            let taken = mux.write(id, left)
            if taken == 0 { break }
            left = Data(left.dropFirst(taken))
        }
        XCTAssertEqual(300_000 - left.count, Yamux.initialWindow)
        _ = mux.takeEvents()
        let delta = UInt32(Yamux.openWindowDelta)
        try mux.receive(Yamux.encode(Yamux.Frame(kind: .windowUpdate, flags: .ack, streamId: id, length: delta)))
        XCTAssertEqual(mux.takeEvents(), [.writable(id)])
        XCTAssertEqual(mux.write(id, left), left.count)
    }

    func testAPhoneOpensAtMost64StreamsAndNoneAfterGoAway() throws {
        var mux = YamuxMux(role: .phone)
        for _ in 0..<Yamux.maximumStreams { _ = try mux.open() }
        assertRefused("too_many_streams") { _ = try mux.open() }
        _ = mux.takeEvents()
        mux.reset(1)
        XCTAssertTrue(mux.takeEvents().contains(.reset(1)))
        XCTAssertEqual(try mux.open(), 129)
        mux.reset(3)
        try mux.receive(Yamux.encode(Yamux.Frame(kind: .goAway, flags: [], streamId: 0, length: Yamux.GoAway.normal)))
        assertRefused("gone_away") { _ = try mux.open() }
    }

    private func assertRefused(_ reason: String, _ label: String = "", _ operation: () throws -> Void) {
        XCTAssertThrowsError(try operation(), label) { error in
            XCTAssertEqual((error as? YamuxError)?.reason, reason, label)
        }
    }
}
