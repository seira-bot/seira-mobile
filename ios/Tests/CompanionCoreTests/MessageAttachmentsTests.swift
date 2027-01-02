import Foundation
import UniformTypeIdentifiers
import XCTest
@testable import CompanionCore

final class MessageAttachmentsTests: XCTestCase {
    func testClassifiesWebAndAbsoluteDesktopLinks() throws {
        let web = try XCTUnwrap(LocalMessageLink.resolve("https://example.com/report.md?q=1"))
        XCTAssertEqual(web, .web(try XCTUnwrap(URL(string: "https://example.com/report.md?q=1"))))
        XCTAssertEqual(
            LocalMessageLink.resolve("/Users/milind/Documents/report.md"),
            .desktopFile(path: "/Users/milind/Documents/report.md")
        )
        XCTAssertEqual(
            LocalMessageLink.resolve("file:///Users/milind/My%20Report.md"),
            .desktopFile(path: "/Users/milind/My Report.md")
        )
        XCTAssertEqual(
            LocalMessageLink.resolve(#"C:\Users\Milind\report.md"#),
            .desktopFile(path: #"C:\Users\Milind\report.md"#)
        )
        XCTAssertEqual(
            LocalMessageLink.resolve(try XCTUnwrap(URL(string: #"C:\Users\Milind\report.md"#))),
            .desktopFile(path: #"C:\Users\Milind\report.md"#)
        )
        XCTAssertEqual(
            LocalMessageLink.resolve("file:///C:/Users/Milind/report.md"),
            .desktopFile(path: "C:/Users/Milind/report.md")
        )
        XCTAssertEqual(
            LocalMessageLink.resolve(#"\\server\share\report.md"#),
            .desktopFile(path: #"\\server\share\report.md"#)
        )
        XCTAssertEqual(
            LocalMessageLink.resolve("file://server/share/report.md"),
            .desktopFile(path: #"\\server\share\report.md"#)
        )
        XCTAssertEqual(
            LocalMessageLink.resolve("//files.example.com/report.md"),
            .web(try XCTUnwrap(URL(string: "https://files.example.com/report.md")))
        )
        XCTAssertEqual(
            LocalMessageLink.resolve("docs/My Report.md"),
            .desktopFile(path: "docs/My Report.md")
        )
        XCTAssertEqual(
            LocalMessageLink.resolve("./reports/Quarter%20One.md?download=1#latest"),
            .desktopFile(path: "./reports/Quarter One.md")
        )
        XCTAssertEqual(
            LocalMessageLink.resolve("/C:/posix/report.md"),
            .desktopFile(path: "/C:/posix/report.md")
        )
    }

    func testRejectsMalformedEmptyAndCustomSchemeLinks() {
        XCTAssertNil(LocalMessageLink.resolve("#section"))
        XCTAssertNil(LocalMessageLink.resolve("?download=1"))
        XCTAssertNil(LocalMessageLink.resolve("seira://pair?token=secret"))
        XCTAssertNil(LocalMessageLink.resolve("javascript:alert(1)"))
        XCTAssertNil(LocalMessageLink.resolve("https:///missing-host.md"))
        XCTAssertNil(LocalMessageLink.resolve("file:///tmp/report.md?replace=1"))
        XCTAssertNil(LocalMessageLink.resolve("docs/bad%ZZ.md"))
        XCTAssertNil(LocalMessageLink.resolve("/tmp/bad\0name.md"))
    }

    func testAttachmentPolicyAcceptsSupportedImageAndMarkdown() throws {
        let attachments = [
            PendingMessageAttachment(
                data: Data([0x89, 0x50]),
                name: "photo.png",
                mime: "IMAGE/PNG; charset=binary",
                kind: .image
            ),
            PendingMessageAttachment(
                data: Data("# Notes".utf8),
                name: "notes.md",
                mime: "text/markdown",
                kind: .file
            ),
        ]

        XCTAssertNoThrow(try AttachmentPolicy.validate(attachments))
        XCTAssertEqual(AttachmentPolicy.kind(forMIME: " IMAGE/JPEG "), .image)
        XCTAssertEqual(AttachmentPolicy.kind(forMIME: "application/pdf"), .file)
        XCTAssertNil(AttachmentPolicy.kind(forMIME: "application/zip"))
    }

    func testAttachmentPolicyRejectsCountTypeNameAndSize() {
        let valid = PendingMessageAttachment(
            data: Data([1]), name: "notes.txt", mime: "text/plain", kind: .file
        )
        XCTAssertThrowsError(try AttachmentPolicy.validate(Array(repeating: valid, count: 5))) {
            XCTAssertEqual($0 as? AttachmentPolicyError, .tooManyItems)
        }
        XCTAssertThrowsError(try AttachmentPolicy.validate([
            PendingMessageAttachment(data: Data([1]), name: "archive.zip", mime: "application/zip", kind: .file),
        ])) {
            XCTAssertEqual($0 as? AttachmentPolicyError, .unsupportedType("archive.zip"))
        }
        XCTAssertThrowsError(try AttachmentPolicy.validate([
            PendingMessageAttachment(data: Data([1]), name: "../notes.txt", mime: "text/plain", kind: .file),
        ])) {
            XCTAssertEqual($0 as? AttachmentPolicyError, .invalidName)
        }
        XCTAssertThrowsError(try AttachmentPolicy.validate([
            PendingMessageAttachment(
                data: Data(repeating: 0, count: AttachmentPolicy.maximumImageBytes + 1),
                name: "huge.png",
                mime: "image/png",
                kind: .image
            ),
        ])) {
            XCTAssertEqual($0 as? AttachmentPolicyError, .itemTooLarge(name: "huge.png", limitMB: 10))
        }
    }

    func testVideosAreFilesAndMixWithPhotos() throws {
        for mime in ["video/mp4", "video/quicktime", "video/webm", "VIDEO/MP4; codecs=avc1"] {
            XCTAssertEqual(AttachmentPolicy.kind(forMIME: mime), .file, mime)
        }
        XCTAssertNil(AttachmentPolicy.kind(forMIME: "video/x-msvideo"))
        XCTAssertNoThrow(try AttachmentPolicy.validate([
            PendingMessageAttachment(data: Data([1]), name: "Photo.jpg", mime: "image/jpeg", kind: .image),
            PendingMessageAttachment(data: Data([1]), name: "IMG_1.MOV", mime: "video/quicktime", kind: .file),
        ]))
    }

    func testPickerItemIsAVideoOnlyWithoutAnImageType() {
        XCTAssertTrue(AttachmentPolicy.isVideo([.quickTimeMovie]))
        XCTAssertTrue(AttachmentPolicy.isVideo([.mpeg4Movie]))
        XCTAssertFalse(AttachmentPolicy.isVideo([.livePhoto, .heic, .quickTimeMovie]))
        XCTAssertFalse(AttachmentPolicy.isVideo([.jpeg]))
        XCTAssertFalse(AttachmentPolicy.isVideo([]))
    }

    func testReadFileKeepsTheVideoAsItIs() throws {
        let url = try temporaryFile("clip.mp4", bytes: 12)
        let video = try AttachmentPolicy.readFile(at: url, name: "clip.mp4", mime: "video/mp4")
        let copy = try XCTUnwrap(video.file)
        XCTAssertEqual(try Data(contentsOf: copy.url), try Data(contentsOf: url))
        XCTAssertNotEqual(copy.url, url)
        XCTAssertTrue(video.data.isEmpty)
        XCTAssertEqual(video.bytes, 12)
        XCTAssertEqual(video.name, "clip.mp4")
        XCTAssertEqual(video.mime, "video/mp4")
        XCTAssertEqual(video.kind, .file)
    }

    func testReadFileNamesTheLimitThatWasPassed() throws {
        for (name, mime, limit, limitMB) in [
            ("full.pdf", "application/pdf", AttachmentPolicy.maximumFileBytes, 25),
            ("full.mov", "video/quicktime", AttachmentPolicy.maximumVideoBytes, 100),
        ] {
            let full = try AttachmentPolicy.readFile(at: temporaryFile(name, bytes: limit), name: name, mime: mime)
            XCTAssertEqual(full.bytes, limit)
            XCTAssertNoThrow(try AttachmentPolicy.validate([full]))
            let long = try temporaryFile(name, bytes: limit + 1)
            XCTAssertThrowsError(try AttachmentPolicy.readFile(at: long, name: name, mime: mime)) {
                XCTAssertEqual($0 as? AttachmentPolicyError, .itemTooLarge(name: name, limitMB: limitMB))
                XCTAssertEqual($0.localizedDescription, "\(name) is larger than \(limitMB) MB.")
            }
        }
        let limit = AttachmentPolicy.maximumFileBytes
        let full = try temporaryFile("full.pdf", bytes: limit)
        XCTAssertThrowsError(try AttachmentPolicy.readFile(
            at: full, name: "full.pdf", mime: "application/pdf",
            usedBytes: AttachmentPolicy.maximumTotalBytes - limit + 1
        )) {
            XCTAssertEqual($0 as? AttachmentPolicyError, .totalTooLarge)
        }
        XCTAssertThrowsError(
            try AttachmentPolicy.readFile(at: full, name: "full.avi", mime: "video/x-msvideo")
        ) {
            XCTAssertEqual($0 as? AttachmentPolicyError, .unsupportedType("full.avi"))
        }
    }

    func testAVideoDoesNotCountForTheLimitOfTheWholeMessage() throws {
        let url = try temporaryFile("long.mov", bytes: 60 * 1_024 * 1_024)
        let used = AttachmentPolicy.maximumTotalBytes
        let video = try AttachmentPolicy.readFile(at: url, name: "long.mov", mime: "video/quicktime", usedBytes: used)
        XCTAssertNoThrow(try AttachmentPolicy.validate([video, video]))
    }

    func testTheCopyOfAVideoGoesAwayWithItsLastReference() throws {
        let url = try temporaryFile("clip.mp4", bytes: 12)
        var video: PendingMessageAttachment? = try AttachmentPolicy.readFile(at: url, name: "clip.mp4", mime: "video/mp4")
        var second = video
        let copy = try XCTUnwrap(video?.file?.url)
        video = nil
        XCTAssertTrue(FileManager.default.fileExists(atPath: copy.path))
        XCTAssertNotNil(second)
        second = nil
        XCTAssertFalse(FileManager.default.fileExists(atPath: copy.path))
        XCTAssertTrue(FileManager.default.fileExists(atPath: url.path))
    }

    /// Sparse, so a file at the size limit costs no disk space.
    private func temporaryFile(_ name: String, bytes: Int) throws -> URL {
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
