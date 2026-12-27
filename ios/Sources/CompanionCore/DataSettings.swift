import Foundation

/// When the computer removes something by itself.
public enum DataLimit: Hashable, Sendable {
    /// Nobody turned it on, so nothing is removed.
    case off
    case days(Int)
    /// In MiB as the desktop writes it.
    case size(mib: String)
}

/// What the phone shows of the desktop's Data page. Nil means that the computer
/// did not send the value, or sent a shape that this app does not know: its row
/// stays hidden.
public struct DataSettings: Hashable, Sendable {
    public var oldConversations: DataLimit?
    public var oldEventLogs: DataLimit?
    public var eventLogSize: DataLimit?
    public var approvalDays: Int?
    /// The days were set outside the app, so the desktop cannot change them either.
    public var approvalDaysFixed = false

    private static let maxDays = 1_000_000.0
    private static let bytesPerMiB = 1_048_576.0

    public init() {}

    public init(_ config: ConfigStatus) {
        if case let .some(.object(threads)) = config.threads {
            oldConversations = Self.limit(threads["cleanupDays"], Self.days)
            oldEventLogs = Self.limit(threads["eventLogRetentionDays"], Self.days)
            eventLogSize = Self.limit(threads["eventLogMaxBytes"], Self.size)
        }
        if case let .some(.object(decisions)) = config.decisions {
            approvalDays = Self.whole(decisions["retentionDays"], max: Self.maxDays)
            approvalDaysFixed = approvalDays != nil && decisions["fixed"] == JSONValue.bool(true)
        }
    }

    public var isEmpty: Bool { self == DataSettings() }

    /// The computer leaves out a limit that is off. An older one sends no `threads` at all, which says nothing.
    private static func limit(_ value: JSONValue?, _ read: (JSONValue) -> DataLimit?) -> DataLimit? {
        guard let value, value != .null else { return .off }
        return read(value)
    }

    private static func days(_ value: JSONValue) -> DataLimit? {
        whole(value, max: maxDays).map { DataLimit.days($0) }
    }

    /// The desktop writes at most two decimals, and none that it does not need.
    private static func size(_ value: JSONValue) -> DataLimit? {
        guard let bytes = whole(value, max: bytesPerMiB * 1_000_000) else { return nil }
        let hundredths = Int((Double(bytes) * 100 / bytesPerMiB).rounded())
        guard hundredths > 0 else { return nil }
        let rest = hundredths % 100
        var text = String(hundredths / 100)
        if rest > 0 { text += rest % 10 == 0 ? ".\(rest / 10)" : (rest < 10 ? ".0\(rest)" : ".\(rest)") }
        return .size(mib: text)
    }

    private static func whole(_ value: JSONValue?, max: Double) -> Int? {
        guard case let .some(.number(number)) = value, number > 0, number <= max, number == number.rounded()
        else { return nil }
        return Int(number)
    }
}
