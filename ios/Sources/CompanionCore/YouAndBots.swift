import Foundation

/// The effort that a new bot starts with. `providerDefault` is the computer's
/// answer when nobody chose one. `noEffort` is the level `none`: in an optional, `.none` would read as nil.
public enum NewBotEffort: Hashable, Sendable, CaseIterable {
    case providerDefault, noEffort, low, medium, high, xhigh, max

    init?(wire: String) {
        switch wire {
        case "none": self = .noEffort
        case "low": self = .low
        case "medium": self = .medium
        case "high": self = .high
        case "xhigh": self = .xhigh
        case "max": self = .max
        default: return nil
        }
    }
}

/// The memory that all bot work on the computer may use together, in GB as the
/// desktop writes it.
public enum BotMemoryLimit: Hashable, Sendable {
    case fixed(gb: String)
    /// Nobody chose a number, so the computer uses its own.
    case auto(gb: String)
}

/// What the phone shows of the desktop's "You and your bots" page. Nil means
/// that the computer did not send the value, or sent a shape that this app does
/// not know: its row stays hidden.
public struct YouAndBotsSettings: Equatable, Sendable {
    public let name: String?
    public let newBotEffort: NewBotEffort?
    public let groupTurnMinutes: Int?
    public let toolTimeMinutes: Int?
    public let botMemory: BotMemoryLimit?
    public let parallelThreads: Int?

    public init(
        name: String? = nil,
        newBotEffort: NewBotEffort? = nil,
        groupTurnMinutes: Int? = nil,
        toolTimeMinutes: Int? = nil,
        botMemory: BotMemoryLimit? = nil,
        parallelThreads: Int? = nil
    ) {
        self.name = name
        self.newBotEffort = newBotEffort
        self.groupTurnMinutes = groupTurnMinutes
        self.toolTimeMinutes = toolTimeMinutes
        self.botMemory = botMemory
        self.parallelThreads = parallelThreads
    }

    /// `canAdminister` is whether this phone's pairing has the admin scope.
    public init(config: ConfigStatus, canAdminister: Bool) {
        let name = config.profile?.name.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        // The desktop hides Limits from a member of a team who is not an admin.
        guard config.team == nil || canAdminister else {
            self.init(name: name.isEmpty ? nil : name, newBotEffort: Self.effort(config.newBots))
            return
        }
        // The desktop from the Mac App Store has no tool time setting, though its server still sends the number.
        let hasToolTime = config.macAppStore != JSONValue.bool(true)
        self.init(
            name: name.isEmpty ? nil : name,
            newBotEffort: Self.effort(config.newBots),
            groupTurnMinutes: Self.count(Self.field("turnTimeoutMinutes", of: config.rooms)),
            toolTimeMinutes: hasToolTime ? Self.count(Self.field("callTimeoutMinutes", of: config.mcp)) : nil,
            botMemory: Self.memory(config.botMemory),
            parallelThreads: Self.count(Self.field("maxConcurrentPerBot", of: config.threads))
        )
    }

    private static func effort(_ newBots: JSONValue?) -> NewBotEffort? {
        guard case let .some(.object(fields)) = newBots else { return nil }
        switch fields["effort"] {
        case nil, .some(.null): return .providerDefault
        case let .some(.string(level)): return NewBotEffort(wire: level)
        default: return nil
        }
    }

    /// `envGb` was fixed when the computer started Seira and wins over `gb`; a null `gb` is Auto.
    private static func memory(_ botMemory: JSONValue?) -> BotMemoryLimit? {
        guard case let .some(.object(fields)) = botMemory else { return nil }
        if let fixed = fields["envGb"], fixed != .null {
            return gigabytes(fixed).map { BotMemoryLimit.fixed(gb: $0) }
        }
        guard let saved = fields["gb"] else { return nil }
        if saved != .null {
            return gigabytes(saved).map { BotMemoryLimit.fixed(gb: $0) }
        }
        return gigabytes(fields["autoGb"]).map { BotMemoryLimit.auto(gb: $0) }
    }

    private static func field(_ key: String, of value: JSONValue?) -> JSONValue? {
        guard case let .some(.object(fields)) = value else { return nil }
        return fields[key]
    }

    private static func positive(_ value: JSONValue?) -> Double? {
        guard case let .some(.number(number)) = value, number > 0, number <= 1_000_000 else { return nil }
        return number
    }

    private static func count(_ value: JSONValue?) -> Int? {
        guard let number = positive(value), number == number.rounded() else { return nil }
        return Int(number)
    }

    private static func gigabytes(_ value: JSONValue?) -> String? {
        guard let number = positive(value) else { return nil }
        return number == number.rounded() ? String(Int(number)) : String(number)
    }
}
