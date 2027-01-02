import Foundation
import UniformTypeIdentifiers

/// A copy of a picked file that the app owns. It is deleted with the last reference to it.
public final class AttachmentFile: Hashable, Sendable {
    private static let root = FileManager.default.temporaryDirectory
        .appendingPathComponent("attachment-files", isDirectory: true)
    /// One folder for each launch. Finding it deletes what an earlier launch left behind.
    private static let folder: URL = {
        try? FileManager.default.removeItem(at: root)
        return root.appendingPathComponent(UUID().uuidString, isDirectory: true)
    }()

    public let url: URL
    public let bytes: Int

    public static func removeLeftovers() { _ = folder }

    /// `check` gets the size so far before each write, because a provider can report no size or a wrong one.
    init(copying source: URL, check: (Int) throws -> Void) throws {
        try FileManager.default.createDirectory(at: Self.folder, withIntermediateDirectories: true)
        let copy = Self.folder.appendingPathComponent(UUID().uuidString)
        guard FileManager.default.createFile(atPath: copy.path, contents: nil) else {
            throw CocoaError(.fileWriteUnknown)
        }
        var copied = 0
        do {
            let input = try FileHandle(forReadingFrom: source)
            defer { try? input.close() }
            let output = try FileHandle(forWritingTo: copy)
            defer { try? output.close() }
            while try autoreleasepool(invoking: {
                guard let chunk = try input.read(upToCount: 1_024 * 1_024), !chunk.isEmpty else { return false }
                try check(copied + chunk.count)
                try output.write(contentsOf: chunk)
                copied += chunk.count
                return true
            }) {}
        } catch {
            try? FileManager.default.removeItem(at: copy)
            throw error
        }
        url = copy
        bytes = copied
    }

    deinit {
        try? FileManager.default.removeItem(at: url)
    }

    public static func == (lhs: AttachmentFile, rhs: AttachmentFile) -> Bool { lhs === rhs }
    public func hash(into hasher: inout Hasher) { hasher.combine(ObjectIdentifier(self)) }
}

/// One attachment waiting in the mobile composer. The bytes are app-owned:
/// picker URLs are copied before this value is created, so a later send never
/// depends on a security-scoped URL still being alive.
public struct PendingMessageAttachment: Identifiable, Hashable, Sendable {
    public enum Kind: Hashable, Sendable {
        case image
        case file
    }

    public let id: UUID
    /// Empty when the bytes are in `file`.
    public let data: Data
    /// Set for a video, which is too large to keep in memory.
    public let file: AttachmentFile?
    public let name: String
    public let mime: String
    public let kind: Kind

    public init(
        id: UUID = UUID(),
        data: Data,
        name: String,
        mime: String,
        kind: Kind
    ) {
        self.id = id
        self.data = data
        file = nil
        self.name = name
        self.mime = mime
        self.kind = kind
    }

    init(file: AttachmentFile, name: String, mime: String) {
        id = UUID()
        data = Data()
        self.file = file
        self.name = name
        self.mime = mime
        kind = .file
    }

    public var bytes: Int { file?.bytes ?? data.count }
}

public enum AttachmentPolicyError: Error, LocalizedError, Equatable, Sendable {
    case tooManyItems
    case totalTooLarge
    case invalidName
    case unsupportedType(String)
    case itemTooLarge(name: String, limitMB: Int)

    public var errorDescription: String? {
        switch self {
        case .tooManyItems:
            return "Attach up to 4 items at a time."
        case .totalTooLarge:
            return "Those photos and documents are larger than 50 MB together."
        case .invalidName:
            return "That file doesn't have a valid filename."
        case let .unsupportedType(name):
            return "\(name) isn't a supported attachment. Try an image, video, PDF, text, Word, Excel, or PowerPoint file."
        case let .itemTooLarge(name, limitMB):
            return "\(name) is larger than \(limitMB) MB."
        }
    }
}

/// The same limits apply to the in-app composer and the Share extension.
/// Keeping the policy in CompanionCore prevents either entry point from
/// accepting an attachment that the authenticated upload route will reject.
public enum AttachmentPolicy {
    public static let maximumItems = 4
    /// For the images and documents of one message. A video goes out from its file, so it does not count.
    public static let maximumTotalBytes = 50 * 1_024 * 1_024
    public static let maximumImageBytes = 10 * 1_024 * 1_024
    public static let maximumFileBytes = 25 * 1_024 * 1_024
    public static let maximumVideoBytes = 100 * 1_024 * 1_024

    public static let imageMIMETypes: Set<String> = [
        "image/png", "image/jpeg", "image/gif", "image/webp",
    ]

    public static let documentMIMETypes: Set<String> = [
        "text/plain", "text/markdown", "text/csv", "text/tab-separated-values",
        "application/json", "application/pdf", "application/rtf", "text/rtf",
        "application/msword",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.ms-excel",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.oasis.opendocument.text",
        "application/vnd.oasis.opendocument.spreadsheet",
        "application/vnd.oasis.opendocument.presentation",
    ]

    public static let videoMIMETypes: Set<String> = [
        "video/mp4", "video/quicktime", "video/webm",
    ]

    /// Everything that is sent as a file, not as an image.
    public static let fileMIMETypes = documentMIMETypes.union(videoMIMETypes)

    public static func normalizedMIME(_ value: String) -> String {
        value.split(separator: ";", maxSplits: 1, omittingEmptySubsequences: true)
            .first.map(String.init)?
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased() ?? ""
    }

    public static func kind(forMIME value: String) -> PendingMessageAttachment.Kind? {
        let mime = normalizedMIME(value)
        if imageMIMETypes.contains(mime) { return .image }
        if fileMIMETypes.contains(mime) { return .file }
        return nil
    }

    public static func isVideo(mime value: String) -> Bool { videoMIMETypes.contains(normalizedMIME(value)) }

    /// The limit of one item that is sent as a file.
    public static func fileLimit(forMIME value: String) -> Int {
        isVideo(mime: value) ? maximumVideoBytes : maximumFileBytes
    }

    /// A Live Photo also offers its movie, so an item with any image type stays a photo.
    public static func isVideo(_ types: [UTType]) -> Bool {
        types.contains { $0.conforms(to: .movie) } && !types.contains { $0.conforms(to: .image) }
    }

    /// Reads a picked file into a draft attachment. The size is checked before the read, and the
    /// read stops one byte past the limit, because a provider can report no size or a wrong one.
    /// A video is copied to a file of the app and never held in memory. `usedBytes` is what the draft already holds.
    public static func readFile(
        at url: URL,
        name: String,
        mime rawMIME: String,
        usedBytes: Int = 0
    ) throws -> PendingMessageAttachment {
        let mime = normalizedMIME(rawMIME)
        guard let kind = Self.kind(forMIME: mime) else { throw AttachmentPolicyError.unsupportedType(name) }
        let isVideo = Self.isVideo(mime: mime)
        let itemLimit = kind == .image ? maximumImageBytes : fileLimit(forMIME: mime)
        let readLimit = isVideo ? itemLimit : min(itemLimit, max(0, maximumTotalBytes - usedBytes))
        func check(_ bytes: Int) throws {
            guard bytes <= itemLimit else {
                throw AttachmentPolicyError.itemTooLarge(name: name, limitMB: itemLimit / (1_024 * 1_024))
            }
            guard bytes <= readLimit else { throw AttachmentPolicyError.totalTooLarge }
        }
        if let size = try url.resourceValues(forKeys: [.fileSizeKey]).fileSize { try check(size) }
        if isVideo {
            return PendingMessageAttachment(file: try AttachmentFile(copying: url, check: check), name: name, mime: mime)
        }
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        let data = try handle.read(upToCount: readLimit + 1) ?? Data()
        try check(data.count)
        return PendingMessageAttachment(data: data, name: name, mime: mime, kind: kind)
    }

    public static func validate(_ attachments: [PendingMessageAttachment]) throws {
        guard attachments.count <= maximumItems else { throw AttachmentPolicyError.tooManyItems }
        guard attachments.reduce(0, { $0 + $1.data.count }) <= maximumTotalBytes else {
            throw AttachmentPolicyError.totalTooLarge
        }

        for attachment in attachments {
            let name = attachment.name.trimmingCharacters(in: .whitespacesAndNewlines)
            guard validDisplayName(name) else { throw AttachmentPolicyError.invalidName }
            let mime = normalizedMIME(attachment.mime)
            switch attachment.kind {
            case .image:
                guard imageMIMETypes.contains(mime) else {
                    throw AttachmentPolicyError.unsupportedType(name)
                }
                guard attachment.data.count <= maximumImageBytes else {
                    throw AttachmentPolicyError.itemTooLarge(name: name, limitMB: 10)
                }
            case .file:
                guard fileMIMETypes.contains(mime) else {
                    throw AttachmentPolicyError.unsupportedType(name)
                }
                let limit = fileLimit(forMIME: mime)
                guard attachment.bytes <= limit else {
                    throw AttachmentPolicyError.itemTooLarge(name: name, limitMB: limit / (1_024 * 1_024))
                }
            }
        }
    }

    static func validMIME(_ value: String) -> Bool {
        let mime = normalizedMIME(value)
        guard !mime.isEmpty, mime.utf8.count <= 127, mime.contains("/") else { return false }
        return mime.utf8.allSatisfy { byte in
            (48...57).contains(byte) || (65...90).contains(byte) || (97...122).contains(byte)
                || [33, 35, 36, 38, 43, 45, 46, 47, 94, 95].contains(byte)
        }
    }

    private static func validDisplayName(_ value: String) -> Bool {
        !value.isEmpty && value.utf8.count <= 255
            && !value.contains("/") && !value.contains("\\")
            && !value.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains)
    }
}

/// What tapping a Markdown link in a message is allowed to do. Web links go
/// to the system. Absolute desktop paths go back through the authenticated
/// companion file route. Relative paths are resolved by that route against
/// the originating conversation's workspace. Custom schemes do nothing.
public enum LocalMessageLink: Equatable, Sendable {
    case web(URL)
    case desktopFile(path: String)

    public static func resolve(_ rawValue: String) -> LocalMessageLink? {
        let value = rawValue.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !value.isEmpty, value.utf8.count <= 8_192,
              !value.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains)
        else { return nil }

        if isWindowsAbsolutePath(value) || isBackslashUNCPath(value) {
            return .desktopFile(path: value)
        }
        // In Markdown, //host/path is a protocol-relative web link. Keep it
        // out of the UNC path branch; file://host/path remains the explicit
        // spelling for a network share.
        if value.hasPrefix("//") {
            guard let components = URLComponents(string: "https:\(value)"),
                  let url = components.url,
                  components.host?.isEmpty == false
            else { return nil }
            return .web(url)
        }
        if value.hasPrefix("/") { return .desktopFile(path: value) }

        if let schemeRange = value.range(
            of: #"^[A-Za-z][A-Za-z0-9+.-]*:"#,
            options: .regularExpression
        ) {
            guard schemeRange.lowerBound == value.startIndex,
                  let components = URLComponents(string: value),
                  let scheme = components.scheme?.lowercased()
            else { return nil }
            if scheme == "http" || scheme == "https" {
                guard let url = components.url, components.host?.isEmpty == false else { return nil }
                return .web(url)
            }
            if scheme == "file" {
                guard components.query == nil, components.fragment == nil else { return nil }
                guard var path = components.percentEncodedPath.removingPercentEncoding else { return nil }
                if path.hasPrefix("/"), isWindowsAbsolutePath(String(path.dropFirst())) {
                    path.removeFirst()
                }
                if let host = components.host, !host.isEmpty, host.lowercased() != "localhost" {
                    let sharePath = path.replacingOccurrences(of: "/", with: "\\")
                    path = "\\\\\(host)\(sharePath)"
                }
                guard path.hasPrefix("/") || isWindowsAbsolutePath(path) || isBackslashUNCPath(path) else {
                    return nil
                }
                return .desktopFile(path: path)
            }
            return nil
        }

        // Query strings and fragments belong to the Markdown target, not the
        // local filename. Decode the path the same way as the scoped server
        // matcher, while refusing query-only/fragment-only links.
        let delimiter = value.firstIndex(where: { $0 == "?" || $0 == "#" }) ?? value.endIndex
        let pathPart = String(value[..<delimiter])
        guard !pathPart.isEmpty, let path = pathPart.removingPercentEncoding, !path.isEmpty else { return nil }
        return .desktopFile(path: path)
    }

    public static func resolve(_ url: URL) -> LocalMessageLink? {
        let value = url.absoluteString
        if let decoded = value.removingPercentEncoding,
           isWindowsAbsolutePath(decoded) || isBackslashUNCPath(decoded) {
            return .desktopFile(path: decoded)
        }
        return resolve(value)
    }

    private static func isWindowsAbsolutePath(_ value: String) -> Bool {
        let bytes = Array(value.utf8)
        guard bytes.count >= 3 else { return false }
        let letter = (65...90).contains(bytes[0]) || (97...122).contains(bytes[0])
        return letter && bytes[1] == 58 && (bytes[2] == 47 || bytes[2] == 92)
    }

    private static func isBackslashUNCPath(_ value: String) -> Bool {
        value.hasPrefix("\\\\")
    }
}

/// Bytes returned by the authenticated file route. `localURL` is nil on the
/// low-level client and populated by Session after it safely writes a preview
/// into the app's temporary directory.
public struct DownloadedFile: Sendable {
    public let data: Data
    public let filename: String
    public let contentType: String
    public let localURL: URL?

    public init(data: Data, filename: String, contentType: String, localURL: URL? = nil) {
        self.data = data
        self.filename = filename
        self.contentType = contentType
        self.localURL = localURL
    }

    public func stored(at url: URL) -> DownloadedFile {
        DownloadedFile(data: data, filename: filename, contentType: contentType, localURL: url)
    }
}
