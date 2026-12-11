import Foundation

/// One plan in the side menu: the share left in each window it reports.
public struct PlanRing: Hashable, Sendable {
    public var engine: String
    public var name: String
    public var driver: String
    /// The weekly window, or the only long window the plan reports.
    public var outerLeft: Int?
    public var outerTone: UsageTone?
    /// The 5-hour window, when the plan reports one next to a longer window.
    public var innerLeft: Int?
    public var innerTone: UsageTone?
    public var weeklyLeft: Int?
    public var fiveHourLeft: Int?
    /// The lowest share left over all windows.
    public var left: Int
    public var tone: UsageTone
}

/// A plan that is near or at its limit, for the chip above the chat field.
public struct PlanLimitWarning: Hashable, Sendable {
    public var name: String
    public var left: Int
    public var tone: UsageTone
}

public enum PlanUsageRules {
    public static func rings(_ engines: [EngineLimit]) -> [PlanRing] {
        EngineUsage.reporting(engines).compactMap { ring($0) }
    }

    public static func ring(_ limit: EngineLimit) -> PlanRing? {
        let rows = usageRows(limit)
        guard let left = rows.map(\.left).min() else { return nil }
        func first(_ kind: LimitWindowKind) -> UsageRow? {
            rows.first { EngineUsage.windowKind($0.window) == kind }
        }
        let weekly = first(.weekly)
        let fiveHour = first(.fiveHour)
        let longest = weekly ?? first(.other)
        let outer = longest ?? fiveHour
        let inner = longest == nil ? nil : fiveHour
        let tone = rows.map(\.tone).max { severity($0) < severity($1) } ?? .fine
        return PlanRing(
            engine: limit.engine,
            name: displayName(limit),
            driver: limit.driver,
            outerLeft: outer?.left,
            outerTone: outer?.tone,
            innerLeft: inner?.left,
            innerTone: inner?.tone,
            weeklyLeft: weekly?.left,
            fiveHourLeft: fiveHour?.left,
            left: left,
            tone: tone
        )
    }

    /// The warning for the engine a chat runs on, or nil while its plan has room.
    public static func warning(_ engines: [EngineLimit], instanceId: String?) -> PlanLimitWarning? {
        guard let instanceId,
              let limit = engines.first(where: { $0.engine == instanceId }),
              let plan = ring(limit),
              plan.tone != .fine
        else { return nil }
        return PlanLimitWarning(name: plan.name, left: plan.left, tone: plan.tone)
    }

    static func displayName(_ limit: EngineLimit) -> String {
        guard limit.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return limit.name }
        return limit.engine.prefix(1).uppercased() + limit.engine.dropFirst()
    }

    private static func severity(_ tone: UsageTone) -> Int {
        switch tone {
        case .fine: return 0
        case .near: return 1
        case .out: return 2
        }
    }
}

/// What one ask for plan usage gave.
public enum PlanUsageOutcome: Hashable, Sendable {
    case report(EngineLimitsReport)
    /// The computer does not share usage with this phone.
    case unavailable
    case failed
}

/// The last usage report of the paired computer, shared by the side menu and
/// the chats, and when the next ask is due.
public struct PlanUsageLedger: Sendable {
    public static let minimumGap: TimeInterval = 60

    public struct Snapshot: Hashable, Sendable {
        public var connectionId: String
        public var report: EngineLimitsReport
    }

    private struct Ask: Hashable, Sendable {
        var connectionId: String
        var at: Date
    }

    public private(set) var snapshot: Snapshot?
    /// The computer that shares no plan usage. It is not asked again.
    public private(set) var hiddenFor: String?
    private var lastAsk: Ask?
    private var asking: Set<String> = []

    public init() {}

    public func engines(for connectionId: String?) -> [EngineLimit] {
        guard let snapshot, snapshot.connectionId == connectionId else { return [] }
        return snapshot.report.engines
    }

    public func hidden(for connectionId: String?) -> Bool {
        connectionId != nil && hiddenFor == connectionId
    }

    public mutating func accept(_ report: EngineLimitsReport, for connectionId: String) {
        snapshot = Snapshot(connectionId: connectionId, report: report)
        if report.engines.isEmpty {
            hiddenFor = connectionId
        } else if hiddenFor == connectionId {
            hiddenFor = nil
        }
    }

    /// At most one ask a minute per computer, unless `force` is set.
    public func due(_ connectionId: String, now: Date, force: Bool = false) -> Bool {
        guard let lastAsk else { return true }
        return force || lastAsk.connectionId != connectionId
            || now.timeIntervalSince(lastAsk.at) >= Self.minimumGap
    }

    /// True when the caller may ask now. Each true needs one `finish`.
    public mutating func begin(_ connectionId: String, now: Date, force: Bool = false) -> Bool {
        guard !asking.contains(connectionId), due(connectionId, now: now, force: force) else { return false }
        asking.insert(connectionId)
        return true
    }

    public mutating func finish(_ connectionId: String, outcome: PlanUsageOutcome, now: Date) {
        asking.remove(connectionId)
        switch outcome {
        case let .report(report):
            lastAsk = Ask(connectionId: connectionId, at: now)
            accept(report, for: connectionId)
        case .unavailable:
            lastAsk = Ask(connectionId: connectionId, at: now)
            accept(EngineLimitsReport(checkedAt: 0, engines: []), for: connectionId)
        case .failed:
            // A failed ask does not count, so the next trigger asks again.
            break
        }
    }
}
