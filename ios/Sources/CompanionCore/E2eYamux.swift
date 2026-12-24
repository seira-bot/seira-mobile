import Foundation

/// The peer broke the multiplexing profile. The answer is always GoAway(1), then close with 4000.
struct YamuxError: Error, Equatable {
    let reason: String
}

enum Yamux {
    static let headerBytes = 12
    static let maximumDataPayload = E2eSession.maximumPlaintextBytes - headerBytes
    static let initialWindow = 256 * 1024
    static let streamWindow = 2 * 1024 * 1024
    static let openWindowDelta = streamWindow - initialWindow
    static let windowUpdateAfter = 1024 * 1024
    static let maximumStreams = 64
    static let maximumStreamId: UInt32 = 0x7fff_ffff

    enum Kind: UInt8 {
        case data = 0
        case windowUpdate = 1
        case ping = 2
        case goAway = 3
    }

    struct Flags: OptionSet, Equatable {
        let rawValue: UInt16
        static let syn = Flags(rawValue: 1)
        static let ack = Flags(rawValue: 2)
        static let fin = Flags(rawValue: 4)
        static let rst = Flags(rawValue: 8)
        static let known: Flags = [.syn, .ack, .fin, .rst]
    }

    enum GoAway {
        static let normal: UInt32 = 0
        static let protocolError: UInt32 = 1
        static let removed: UInt32 = 3
    }

    /// `length` is the window delta, ping value or GoAway code when the frame carries no `data`.
    struct Frame {
        let kind: Kind
        let flags: Flags
        let streamId: UInt32
        let length: UInt32
        var data = Data()
    }

    static func encode(_ frame: Frame) -> Data {
        var bytes = Data(capacity: headerBytes + frame.data.count)
        bytes.append(0)
        bytes.append(frame.kind.rawValue)
        bytes.append(UInt8(frame.flags.rawValue >> 8))
        bytes.append(UInt8(frame.flags.rawValue & 0xff))
        append(frame.streamId, to: &bytes)
        append(frame.length, to: &bytes)
        bytes.append(frame.data)
        return bytes
    }

    private static func append(_ value: UInt32, to bytes: inout Data) {
        for shift: UInt32 in [24, 16, 8, 0] {
            bytes.append(UInt8((value >> shift) & 0xff))
        }
    }

    static func decode(_ bytes: Data) throws -> Frame {
        guard bytes.count >= headerBytes else { throw YamuxError(reason: "short_frame") }
        let header = [UInt8](bytes.prefix(headerBytes))
        guard header[0] == 0 else { throw YamuxError(reason: "version") }
        guard let kind = Kind(rawValue: header[1]) else { throw YamuxError(reason: "type") }
        let flags = Flags(rawValue: UInt16(header[2]) << 8 | UInt16(header[3]))
        guard flags.isSubset(of: .known) else { throw YamuxError(reason: "flags") }
        let streamId = number(header[4..<8])
        let length = number(header[8..<12])
        if kind == .data {
            guard length <= maximumDataPayload else { throw YamuxError(reason: "data_too_large") }
            guard bytes.count == headerBytes + Int(length) else { throw YamuxError(reason: "data_length") }
            guard streamId != 0 else { throw YamuxError(reason: "stream_zero") }
            let data = Data(bytes.dropFirst(headerBytes))
            return Frame(kind: kind, flags: flags, streamId: streamId, length: length, data: data)
        }
        guard bytes.count == headerBytes else { throw YamuxError(reason: "trailing_bytes") }
        if kind == .windowUpdate {
            guard streamId != 0 else { throw YamuxError(reason: "stream_zero") }
        } else {
            guard streamId == 0 else { throw YamuxError(reason: "session_frame_stream") }
            if kind == .ping, flags != .syn, flags != .ack { throw YamuxError(reason: "ping_flags") }
            if kind == .goAway, !flags.isEmpty { throw YamuxError(reason: "goaway_flags") }
        }
        return Frame(kind: kind, flags: flags, streamId: streamId, length: length)
    }

    private static func number(_ bytes: ArraySlice<UInt8>) -> UInt32 {
        bytes.reduce(0) { $0 << 8 | UInt32($1) }
    }
}

/// The stream rules of one session, without any I/O. The phone opens every stream.
///
/// Each call adds to `events`. The caller takes them with `takeEvents` after the call, also when it threw.
struct YamuxMux {
    enum Role {
        case phone
        case computer
    }

    enum Event: Equatable {
        case send(Data)
        case opened(UInt32)
        case data(UInt32, Data)
        case ended(UInt32)
        case reset(UInt32)
        case writable(UInt32)
        case goAway(UInt32)
        case pong(UInt32)
    }

    private struct StreamState {
        var established = false
        var receiveWindow: Int
        var sendWindow: Int
        var uncredited = 0
        var localFin = false
        var remoteFin = false
    }

    private let role: Role
    private var streams: [UInt32: StreamState] = [:]
    private var highestId: UInt32 = 0
    private var localGoneAway = false
    private var peerGoneAway = false
    private var events: [Event] = []

    init(role: Role) {
        self.role = role
    }

    mutating func takeEvents() -> [Event] {
        defer { events = [] }
        return events
    }

    mutating func open() throws -> UInt32 {
        guard role == .phone else { throw YamuxError(reason: "computer_open") }
        guard !localGoneAway, !peerGoneAway else { throw YamuxError(reason: "gone_away") }
        guard streams.count < Yamux.maximumStreams else { throw YamuxError(reason: "too_many_streams") }
        let id = highestId == 0 ? 1 : highestId + 2
        guard id <= Yamux.maximumStreamId else { throw YamuxError(reason: "ids_exhausted") }
        highestId = id
        streams[id] = StreamState(receiveWindow: Yamux.streamWindow, sendWindow: Yamux.initialWindow)
        window(id, Yamux.openWindowDelta, .syn)
        return id
    }

    mutating func accept(_ id: UInt32) {
        guard role == .computer, var stream = streams[id], !stream.established else { return }
        stream.established = true
        stream.receiveWindow += Yamux.openWindowDelta
        streams[id] = stream
        window(id, Yamux.openWindowDelta, .ack)
    }

    /// Sends at most one frame and returns how many bytes it took. 0 means: wait for `writable`.
    mutating func write(_ id: UInt32, _ bytes: Data) -> Int {
        guard var stream = streams[id], !stream.localFin, role == .phone || stream.established else { return 0 }
        let taken = min(bytes.count, stream.sendWindow, Yamux.maximumDataPayload)
        guard taken > 0 else { return 0 }
        stream.sendWindow -= taken
        streams[id] = stream
        let data = Data(bytes.prefix(taken))
        send(Yamux.Frame(kind: .data, flags: [], streamId: id, length: UInt32(taken), data: data))
        return taken
    }

    mutating func finish(_ id: UInt32) {
        guard var stream = streams[id], !stream.localFin else { return }
        stream.localFin = true
        streams[id] = stream.remoteFin ? nil : stream
        window(id, 0, .fin)
    }

    mutating func reset(_ id: UInt32) {
        guard streams.removeValue(forKey: id) != nil else { return }
        window(id, 0, .rst)
        events.append(.reset(id))
    }

    /// The reader took `bytes`; the peer gets them back as window once they are worth a frame.
    mutating func consumed(_ id: UInt32, _ bytes: Int) {
        guard var stream = streams[id], !stream.remoteFin else { return }
        stream.uncredited += bytes
        let delta = stream.uncredited
        if delta >= Yamux.windowUpdateAfter {
            stream.uncredited = 0
            stream.receiveWindow += delta
            window(id, delta, [])
        }
        streams[id] = stream
    }

    mutating func ping(_ value: UInt32) {
        send(Yamux.Frame(kind: .ping, flags: .syn, streamId: 0, length: value))
    }

    mutating func goAway(_ code: UInt32) {
        localGoneAway = true
        send(Yamux.Frame(kind: .goAway, flags: [], streamId: 0, length: code))
    }

    /// Every error from here ends the session.
    mutating func receive(_ bytes: Data) throws {
        let frame = try Yamux.decode(bytes)
        if frame.kind == .ping {
            if frame.flags == .syn {
                send(Yamux.Frame(kind: .ping, flags: .ack, streamId: 0, length: frame.length))
            } else {
                events.append(.pong(frame.length))
            }
        } else if frame.kind == .goAway {
            peerGoneAway = true
            events.append(.goAway(frame.length))
        } else if frame.flags.contains(.syn) {
            try receiveOpen(frame)
        } else if frame.flags.contains(.ack) {
            try receiveAck(frame)
        } else if let stream = try known(frame.streamId) {
            try receive(frame, flags: frame.flags, on: stream)
        }
    }

    /// Nil for a stream that ended: an RST and the peer's last frames cross. An ID never opened is an error.
    private func known(_ id: UInt32) throws -> StreamState? {
        guard id % 2 == 1, id <= highestId else { throw YamuxError(reason: "unknown_stream") }
        return streams[id]
    }

    private mutating func receiveOpen(_ frame: Yamux.Frame) throws {
        guard role == .computer else { throw YamuxError(reason: "computer_opened_stream") }
        guard frame.kind == .windowUpdate, frame.flags == .syn else { throw YamuxError(reason: "open_flags") }
        guard frame.streamId % 2 == 1 else { throw YamuxError(reason: "even_stream") }
        guard frame.streamId > highestId else { throw YamuxError(reason: "stream_reused") }
        highestId = frame.streamId
        if localGoneAway || streams.count >= Yamux.maximumStreams {
            window(frame.streamId, 0, .rst)
            return
        }
        streams[frame.streamId] = StreamState(
            receiveWindow: Yamux.initialWindow, sendWindow: Yamux.initialWindow + Int(frame.length)
        )
        events.append(.opened(frame.streamId))
    }

    private mutating func receiveAck(_ frame: Yamux.Frame) throws {
        guard role == .phone else { throw YamuxError(reason: "phone_ack") }
        guard frame.kind == .windowUpdate, frame.flags.isSubset(of: [.ack, .fin, .rst]) else {
            throw YamuxError(reason: "ack_flags")
        }
        guard var stream = try known(frame.streamId) else { return }
        guard !stream.established else { throw YamuxError(reason: "duplicate_ack") }
        stream.established = true
        try receive(frame, flags: frame.flags.subtracting(.ack), on: stream)
    }

    private mutating func receive(_ frame: Yamux.Frame, flags: Yamux.Flags, on current: StreamState) throws {
        let id = frame.streamId
        if flags.contains(.rst) {
            streams[id] = nil
            events.append(.reset(id))
            return
        }
        var stream = current
        let fin = flags.contains(.fin)
        if frame.kind == .data {
            if stream.remoteFin, frame.length > 0 || fin { throw YamuxError(reason: "data_after_fin") }
            guard frame.length <= stream.receiveWindow else { throw YamuxError(reason: "window_exceeded") }
            stream.receiveWindow -= Int(frame.length)
            if frame.length > 0 { events.append(.data(id, frame.data)) }
        } else if frame.length > 0 {
            stream.sendWindow += Int(frame.length)
            events.append(.writable(id))
        }
        if fin {
            guard !stream.remoteFin else { throw YamuxError(reason: "data_after_fin") }
            stream.remoteFin = true
            events.append(.ended(id))
        }
        streams[id] = stream.remoteFin && stream.localFin ? nil : stream
    }

    private mutating func window(_ id: UInt32, _ delta: Int, _ flags: Yamux.Flags) {
        send(Yamux.Frame(kind: .windowUpdate, flags: flags, streamId: id, length: UInt32(delta)))
    }

    private mutating func send(_ frame: Yamux.Frame) {
        events.append(.send(Yamux.encode(frame)))
    }
}
