import CompanionCore
import XCTest
@testable import SeiraCompanion

@MainActor
final class VideoPreviewTests: XCTestCase {
    private func preview(_ name: String, _ mime: String) throws -> FilePreviewItem {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(name)
        let file = DownloadedFile(data: Data(), filename: name, contentType: mime, localURL: url)
        return try XCTUnwrap(FilePreviewItem(downloaded: file))
    }

    func testWebMUsesTheShareInstructions() throws {
        XCTAssertEqual(try preview("movie.WEBM", "application/octet-stream").kind, .webM)
        XCTAssertEqual(try preview("video", "Video/WebM; codecs=vp9").kind, .webM)
        XCTAssertEqual(try preview("audio", "audio/webm").kind, .webM)
    }

    func testOtherFormatsKeepTheirPreview() throws {
        XCTAssertEqual(try preview("movie.mp4", "video/mp4").kind, .quickLook)
        XCTAssertEqual(try preview("movie.mov", "video/quicktime").kind, .quickLook)
        XCTAssertEqual(try preview("movie.webm.txt", "text/plain").kind, .text)
        XCTAssertEqual(try preview("notes.md", "text/markdown").kind, .markdown)
    }

    func testAPickedVideoKeepsItsNameAndType() throws {
        for (name, mime) in [
            ("IMG_0001.MOV", "video/quicktime"), ("clip.mp4", "video/mp4"), ("clip.webm", "video/webm"),
        ] {
            let video = try PickedVideo.read(temporaryVideo(name, bytes: 8))
            XCTAssertEqual(video.name, name)
            XCTAssertEqual(video.mime, mime)
            XCTAssertEqual(video.kind, .file)
            XCTAssertEqual(video.bytes, 8)
        }
    }

    func testAPickedVideoOverTheLimitNamesTheLimit() throws {
        let url = try temporaryVideo("long.mov", bytes: AttachmentPolicy.maximumVideoBytes + 1)
        XCTAssertThrowsError(try PickedVideo.read(url)) {
            XCTAssertEqual($0 as? AttachmentPolicyError, .itemTooLarge(name: "long.mov", limitMB: 100))
        }
    }

    private func temporaryVideo(_ name: String, bytes: Int) throws -> URL {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        addTeardownBlock { try? FileManager.default.removeItem(at: folder) }
        let url = folder.appendingPathComponent(name)
        XCTAssertTrue(FileManager.default.createFile(atPath: url.path, contents: nil))
        let handle = try FileHandle(forWritingTo: url)
        try handle.truncate(atOffset: UInt64(bytes))
        try handle.close()
        return url
    }
}
