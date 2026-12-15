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
}
