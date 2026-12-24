import Foundation

/// The saved copies of this phone, one file each, in a directory that no backup reads.
///
/// Security invariants:
/// - `remove` and `showWorkspace` move the epoch of a computer on first. A write names the epoch it was prepared
///   under and checks it in the same lock as the write, so a write that ends after a delete leaves nothing.
/// - A copy is found only through the index, and only when the owner written inside the file is the one asked for.
/// - Files use complete protection, so nothing here can be read while the phone is locked. An index that cannot be
///   read opens and saves nothing, and a delete then takes every copy.
/// - A delete that fails is not forgotten: the copy stays unreachable, and `retain` deletes the file at the next start.
public final class SavedCopyStore: @unchecked Sendable {
    static let maxCopies = 5
    private static let maxIndexBytes = 256 * 1024
    private static let indexName = "index.json"
    private static let fileName = TextPattern(#"^copy-[0-9a-f-]{36}\.json\z"#)

    private struct Entry: Codable, Equatable {
        var owner: SavedCopyOwner
        var file: String
        var openedAt: Int64
    }

    private struct Index: Codable, Equatable {
        var format = SavedCopy.currentFormat
        var entries: [Entry] = []
        /// The workspace each computer showed last, by pairing id.
        var workspaces: [String: String] = [:]

        var newest: Int64 { entries.map(\.openedAt).max() ?? 0 }
    }

    private let directory: URL
    /// Runs inside a write, before its epoch check. Tests delete here.
    private let beforeCommit: () -> Void
    private let disk = NSRecursiveLock()
    private var cached: Index?
    private let epochLock = NSLock()
    private var epochs: [String: Int] = [:]

    public init(directory: URL, beforeCommit: @escaping () -> Void = {}) {
        self.directory = directory
        self.beforeCommit = beforeCommit
    }

    /// The store of the app, in Application Support.
    public convenience init() {
        self.init(directory: URL.applicationSupportDirectory.appendingPathComponent("SavedChats", isDirectory: true))
    }

    /// The epoch a write must be prepared under. It never waits for the disk.
    public func epoch(of connectionId: String) -> Int {
        epochLock.withLock { epochs[connectionId] ?? 0 }
    }

    private func moveEpoch(of connectionId: String) {
        epochLock.withLock { epochs[connectionId, default: 0] += 1 }
    }

    /// The last copy for `connection`, or nil. It opens only the workspace the computer showed last, and for a pairing
    /// that is pinned to an environment only when that is the same one.
    public func load(for connection: Connection) -> SavedCopy? {
        disk.withLock {
            guard var index = try? readIndex(), let environment = index.workspaces[connection.id],
                  connection.serverEnvironmentId == nil || connection.serverEnvironmentId == environment else { return nil }
            let access = SavedCopyOwner.access(of: connection)
            let own = index.entries.indices.filter {
                let owner = index.entries[$0].owner
                return owner.connectionId == connection.id && owner.environmentId == environment && owner.access == access
            }
            guard let position = own.max(by: { index.entries[$0].openedAt < index.entries[$1].openedAt }) else { return nil }
            let entry = index.entries[position]
            let data: Data?
            do {
                data = try read(entry.file, limit: SavedCopy.maxBytes)
            } catch {
                return nil
            }
            guard let copy = data.flatMap(SavedCopy.decode), copy.owner == entry.owner else {
                index.entries.remove(at: position)
                try? write(index)
                delete(entry.file)
                return nil
            }
            if entry.openedAt != index.newest {
                index.entries[position].openedAt = index.newest + 1
                try? write(index)
            }
            return copy
        }
    }

    /// Writes `copy` unless its computer was removed after `epoch` was read. True when the copy is on disk.
    @discardableResult
    public func save(_ copy: SavedCopy, epoch: Int) -> Bool {
        disk.withLock {
            let id = copy.owner.connectionId
            guard self.epoch(of: id) == epoch, let before = try? readIndex() else { return false }
            let file = "copy-\(UUID().uuidString.lowercased()).json"
            let fresh = Entry(owner: copy.owner, file: file, openedAt: max(copy.savedAt, before.newest + 1))
            var index = before
            // One workspace has one signed-in person per pairing: the copy of an earlier one goes with this write.
            index.entries.removeAll { $0.owner.connectionId == id && $0.owner.environmentId == copy.owner.environmentId }
            index.entries.append(fresh)
            index.entries = Array(index.entries.sorted { $0.openedAt > $1.openedAt }.prefix(Self.maxCopies))
            index.workspaces[id] = copy.owner.environmentId
            do {
                try replace(file, with: copy.encoded())
                beforeCommit()
                guard self.epoch(of: id) == epoch else {
                    delete(file)
                    return false
                }
                try write(index)
            } catch {
                delete(file)
                return false
            }
            for entry in before.entries where !index.entries.contains(entry) { delete(entry.file) }
            return true
        }
    }

    /// The computer moved to `environmentId`, or to a workspace the phone does not know yet. From here on only that
    /// workspace opens for this pairing, and a write prepared for the old one saves nothing, so it cannot name the old
    /// workspace again. When this cannot be written, the copies of the pairing go.
    public func showWorkspace(_ environmentId: String?, for connectionId: String) {
        moveEpoch(of: connectionId)
        disk.withLock {
            do {
                var index = try readIndex()
                guard index.workspaces[connectionId] != environmentId else { return }
                index.workspaces[connectionId] = environmentId
                try write(index)
            } catch {
                remove(connectionId)
            }
        }
    }

    /// Deletes every copy of a computer and makes every write that was prepared before now save nothing.
    public func remove(_ connectionId: String) {
        moveEpoch(of: connectionId)
        disk.withLock {
            guard let index = try? readIndex() else { return deleteFiles(except: []) }
            drop(from: index) { $0 != connectionId }
        }
    }

    /// Deletes every copy whose computer is not in `connectionIds`, and every file no entry names.
    public func retain(_ connectionIds: Set<String>) {
        disk.withLock {
            guard let index = try? readIndex() else { return }
            drop(from: index, keeping: connectionIds.contains)
            deleteFiles(except: Set((cached?.entries ?? []).map(\.file) + [Self.indexName]))
        }
    }

    private func drop(from index: Index, keeping keeps: (String) -> Bool) {
        var next = index
        next.entries.removeAll { !keeps($0.owner.connectionId) }
        next.workspaces = next.workspaces.filter { keeps($0.key) }
        guard next != index else { return }
        // Out of memory first, so a failed write below cannot bring a removed copy back while the app runs.
        cached = next
        // An index that still names a removed copy is worse than no index.
        if (try? write(next)) == nil { delete(Self.indexName) }
        for entry in index.entries where !next.entries.contains(entry) { delete(entry.file) }
    }

    /// Throws when the file is there but cannot be read now, as on a locked phone. A damaged index is an empty one.
    private func readIndex() throws -> Index {
        if let cached { return cached }
        var index = Index()
        if let data = try read(Self.indexName, limit: Self.maxIndexBytes),
           let stored = try? JSONDecoder().decode(Index.self, from: data),
           stored.format == SavedCopy.currentFormat, stored.entries.count <= Self.maxCopies,
           stored.entries.allSatisfy({ Self.fileName.matches($0.file) }) {
            index = stored
        }
        cached = index
        return index
    }

    private func write(_ index: Index) throws {
        try replace(Self.indexName, with: JSONEncoder().encode(index))
        cached = index
    }

    /// Nil when the file is missing, empty or over `limit`.
    private func read(_ name: String, limit: Int) throws -> Data? {
        let file = directory.appendingPathComponent(name)
        guard let size = try? FileManager.default.attributesOfItem(atPath: file.path)[.size] as? Int,
              (1...limit).contains(size) else { return nil }
        return try Data(contentsOf: file)
    }

    private func replace(_ name: String, with data: Data) throws {
        var folder = directory
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try folder.setResourceValues(values)
#if os(iOS)
        let options: Data.WritingOptions = [.atomic, .completeFileProtection]
#else
        let options: Data.WritingOptions = [.atomic]
#endif
        try data.write(to: directory.appendingPathComponent(name), options: options)
    }

    private func delete(_ name: String) {
        try? FileManager.default.removeItem(at: directory.appendingPathComponent(name))
    }

    private func deleteFiles(except names: Set<String>) {
        let files = (try? FileManager.default.contentsOfDirectory(atPath: directory.path)) ?? []
        for file in files where !names.contains(file) { delete(file) }
        if names.isEmpty { cached = Index() }
    }
}
