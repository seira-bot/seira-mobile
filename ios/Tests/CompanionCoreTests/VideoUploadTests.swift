import Foundation
import Network
import XCTest
@testable import CompanionCore

/// Uploads over a real connection: a stubbed protocol reports no progress and cannot lose a connection.
final class VideoUploadTests: XCTestCase {
    private let size = 30 * 1_024 * 1_024
    private let uploadId = "7DB8737D-85B9-4BE5-A3D8-FA8D74EBA52B"

    func testAVideoOverTheFileLimitArrivesWholeAndReportsItsProgress() async throws {
        let computer = try await UploadComputer.started(.answer, for: self)
        let progress = ReportedShares()
        let uploaded = try await client(computer).uploadFile(
            at: temporaryFile(bytes: size), name: "clip.mp4", mime: "video/mp4", uploadId: uploadId
        ) { progress.add($0) }

        XCTAssertEqual(uploaded, UploadedFile(path: "/files/clip.mp4", name: "clip.mp4"))
        XCTAssertEqual(computer.bodyBytes, size)
        let head = computer.head.lowercased()
        XCTAssertTrue(head.hasPrefix("post /api/files?name=clip.mp4&uploadid=\(uploadId.lowercased()) "), head)
        XCTAssertTrue(head.contains("content-length: \(size)\r\n"), head)
        XCTAssertTrue(head.contains("content-type: video/mp4\r\n"), head)
        XCTAssertTrue(head.contains("authorization: bearer paired-token\r\n"), head)
        XCTAssertEqual(progress.values.last, 1)
        XCTAssertGreaterThan(progress.values.count, 1)
        XCTAssertEqual(progress.values, progress.values.sorted())
    }

    func testALostConnectionEndsTheUpload() async throws {
        let computer = try await UploadComputer.started(.drop(after: 1_024 * 1_024), for: self)
        do {
            _ = try await client(computer).uploadFile(at: temporaryFile(bytes: size), name: "clip.mp4", mime: "video/mp4")
            XCTFail("expected a lost connection")
        } catch APIError.transport {
            XCTAssertLessThan(computer.bodyBytes, size)
        }
    }

    func testACancelledUploadStopsWithoutAnotherError() async throws {
        let computer = try await UploadComputer.started(.stall(after: 1_024 * 1_024), for: self)
        let client = client(computer)
        let file = try temporaryFile(bytes: size)
        let upload = Task { try await client.uploadFile(at: file, name: "clip.mp4", mime: "video/mp4") }
        let deadline = Date().addingTimeInterval(30)
        while computer.bodyBytes < 1_024 * 1_024, Date() < deadline { try await Task.sleep(nanoseconds: 10_000_000) }
        upload.cancel()
        do {
            _ = try await upload.value
            XCTFail("expected a cancelled upload")
        } catch is CancellationError {
            XCTAssertLessThan(computer.bodyBytes, size)
        }
    }

    func testTheSizeIsCheckedBeforeTheRequest() async throws {
        let computer = try await UploadComputer.started(.answer, for: self)
        let client = client(computer)
        let cases = [
            ("video/mp4", AttachmentPolicy.maximumVideoBytes + 1, "100 MB"),
            ("application/pdf", AttachmentPolicy.maximumFileBytes + 1, "25 MB"),
            ("video/mp4", 0, "no longer"),
        ]
        for (mime, bytes, words) in cases {
            do {
                _ = try await client.uploadFile(at: temporaryFile(bytes: bytes), name: "clip", mime: mime)
                XCTFail("expected a refusal of \(bytes) bytes as \(mime)")
            } catch APIError.transport(let message) {
                XCTAssertTrue(message.contains(words), message)
            }
        }
        XCTAssertEqual(computer.head, "")
    }

    private func client(_ computer: UploadComputer) -> CompanionClient {
        let session = URLSession(configuration: .ephemeral)
        addTeardownBlock { session.invalidateAndCancel() }
        return CompanionClient(
            connection: Connection(name: "Mac", host: "127.0.0.1", port: computer.port),
            token: "paired-token",
            session: session
        )
    }

    /// Sparse, so it costs no disk space.
    private func temporaryFile(bytes: Int) throws -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        addTeardownBlock { try? FileManager.default.removeItem(at: url) }
        XCTAssertTrue(FileManager.default.createFile(atPath: url.path, contents: nil))
        let handle = try FileHandle(forWritingTo: url)
        try handle.truncate(atOffset: UInt64(bytes))
        try handle.close()
        return url
    }
}

private final class ReportedShares: @unchecked Sendable {
    private let lock = NSLock()
    private var seen: [Double] = []

    var values: [Double] { lock.withLock { seen } }
    func add(_ value: Double) { lock.withLock { seen.append(value) } }
}

/// Reads one upload and answers it, drops the connection, or stops reading.
private final class UploadComputer: @unchecked Sendable {
    enum Behavior {
        case answer
        case drop(after: Int)
        case stall(after: Int)
    }

    private let behavior: Behavior
    private let listener: NWListener
    private let queue = DispatchQueue(label: "upload-computer")
    private let lock = NSLock()
    private var connections: [NWConnection] = []
    private var received = 0
    private var requestHead = ""
    private var buffer = Data()

    var bodyBytes: Int { lock.withLock { received } }
    var head: String { lock.withLock { requestHead } }
    var port: Int { Int(listener.port?.rawValue ?? 0) }

    static func started(_ behavior: Behavior, for test: XCTestCase) async throws -> UploadComputer {
        let computer = try UploadComputer(behavior)
        test.addTeardownBlock { computer.stop() }
        try await computer.start()
        return computer
    }

    private init(_ behavior: Behavior) throws {
        self.behavior = behavior
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: .ipv4(.loopback), port: .any)
        listener = try NWListener(using: parameters)
    }

    private func start() async throws {
        listener.newConnectionHandler = { [weak self] connection in
            guard let self else { return }
            self.connections.append(connection)
            connection.start(queue: self.queue)
            self.read(connection)
        }
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            listener.stateUpdateHandler = { [listener] state in
                switch state {
                case .ready:
                    listener.stateUpdateHandler = nil
                    continuation.resume()
                case .failed(let error):
                    listener.stateUpdateHandler = nil
                    continuation.resume(throwing: error)
                default:
                    break
                }
            }
            listener.start(queue: queue)
        }
    }

    private func stop() {
        listener.cancel()
        queue.sync { connections.forEach { $0.cancel() } }
    }

    private func read(_ connection: NWConnection) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 64 * 1_024) { [weak self] data, _, isLast, error in
            guard let self else { return }
            if let data { self.took(data) }
            switch self.behavior {
            case .drop(let limit) where self.bodyBytes >= limit:
                connection.cancel()
            case .stall(let limit) where self.bodyBytes >= limit:
                break
            default:
                if self.isComplete {
                    self.answer(connection)
                } else if !isLast, error == nil {
                    self.read(connection)
                }
            }
        }
    }

    private func took(_ data: Data) {
        guard head.isEmpty else {
            lock.withLock { received += data.count }
            return
        }
        buffer.append(data)
        guard let end = buffer.range(of: Data("\r\n\r\n".utf8)) else { return }
        lock.withLock {
            requestHead = String(decoding: buffer[..<end.upperBound], as: UTF8.self)
            received = buffer.count - end.upperBound
        }
    }

    private var isComplete: Bool {
        let length = head.components(separatedBy: "\r\n").lazy
            .filter { $0.lowercased().hasPrefix("content-length:") }
            .compactMap { Int($0.dropFirst("content-length:".count).trimmingCharacters(in: .whitespaces)) }
            .first
        return length == bodyBytes
    }

    private func answer(_ connection: NWConnection) {
        let body = #"{"path":"/files/clip.mp4","name":"clip.mp4","mime":"video/mp4","bytes":1}"#
        let reply = "HTTP/1.1 201 Created\r\nContent-Type: application/json\r\nContent-Length: \(body.utf8.count)\r\n\r\n\(body)"
        connection.send(content: Data(reply.utf8), completion: .contentProcessed { _ in })
    }
}
