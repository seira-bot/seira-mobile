import Foundation

/// The team a Team Cloud is the home of (`team` in `GET /api/config`).
public struct ConfigTeam: Codable, Equatable, Sendable {
    public var id: String
    public var name: String?
}

/// One file or folder of the team (`GET /api/team-files`).
public struct TeamFile: Codable, Equatable, Identifiable, Sendable {
    public init(name: String, path: String, kind: String, size: Int, modifiedAt: Double) {
        self.name = name
        self.path = path
        self.kind = kind
        self.size = size
        self.modifiedAt = modifiedAt
    }

    public var name: String
    /// Relative to the team's folder, "/"-separated.
    public var path: String
    public var kind: String
    public var size: Int
    public var modifiedAt: Double

    public var id: String { path }
    public var isFolder: Bool { kind == "folder" }
}

/// What one folder of the team holds.
public struct TeamFilesListing: Codable, Equatable, Sendable {
    public var path: String
    public var entries: [TeamFile]
}

public enum TeamFilesRules {
    /// Folders first, then by name.
    public static func sorted(_ entries: [TeamFile]) -> [TeamFile] {
        entries.sorted {
            if $0.isFolder != $1.isFolder { return $0.isFolder }
            return $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending
        }
    }

    /// A phone opens files up to the same size as a file from a chat.
    public static func openable(_ file: TeamFile) -> Bool {
        !file.isFolder && file.size <= CompanionClient.maximumFileDownloadBytes
    }
}

public enum TeamFilesResult: Equatable, Sendable {
    case loaded(TeamFilesListing)
    case forbidden
    case failed
}
