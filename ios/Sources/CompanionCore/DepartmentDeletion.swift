import Foundation

/// Which access a department deletion may use, and when its confirmation must close.
public enum DepartmentDeletionAccess {
    /// The access a delete action may use now. Nil when the pairing is not live, is not a server
    /// pairing, or has no admin scope (`canDelete` is false), or when access ended (`binding` is nil).
    public static func current(canDelete: Bool, binding: AccessBinding?) -> AccessBinding? {
        canDelete ? binding : nil
    }

    /// True while a confirmation opened with `target` may stay open. It closes when the pairing
    /// changes, the runtime moves, access ends, live status ends, or admin scope goes away.
    public static func keepsDialog(for target: AccessBinding, current: AccessBinding?) -> Bool {
        target.isCurrent(against: current)
    }
}

/// The department deletions that wait for an answer, one for each access binding. A request on one
/// computer does not hide the action on another. Only the request that set a pending state clears it.
public struct PendingDepartmentDeletions: Equatable, Sendable {
    private var requests: [String: UUID] = [:]

    public init() {}

    /// True while a deletion for `access` waits for an answer.
    public func isPending(for access: AccessBinding) -> Bool {
        requests[access.identity] != nil
    }

    /// Starts a deletion for `access`. Nil when one already waits for that access.
    public mutating func begin(for access: AccessBinding) -> UUID? {
        guard requests[access.identity] == nil else { return nil }
        let request = UUID()
        requests[access.identity] = request
        return request
    }

    /// Ends `request`. A late answer of an earlier request does not clear a newer one.
    public mutating func finish(_ request: UUID, for access: AccessBinding) {
        guard requests[access.identity] == request else { return }
        requests[access.identity] = nil
    }
}
