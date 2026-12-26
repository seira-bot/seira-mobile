import Foundation

/// What one bot uses on the computer's disk.
public struct BotSpace: Hashable, Sendable {
    public var name: String
    public var bytes: Int

    public init(name: String, bytes: Int) {
        self.name = name
        self.bytes = bytes
    }
}

/// The space that the bots use, as `GET /api/storage` measured it. `bots` keeps
/// the order of the computer, the biggest first. `updates` (old update
/// downloads) and `temporary` (temporary files) belong to no bot; nil means that
/// the computer sent a shape that this app does not know.
public struct StorageReport: Hashable, Sendable {
    public var bots: [BotSpace]
    public var updates: Int?
    public var temporary: Int?

    private static let units = ["B", "KB", "MB", "GB", "TB"]
    /// The largest whole number that JSON from the computer holds exactly.
    private static let maxBytes = 9_007_199_254_740_991.0

    public init(bots: [BotSpace], updates: Int?, temporary: Int?) {
        self.bots = bots
        self.updates = updates
        self.temporary = temporary
    }

    /// Nil when the answer has nothing that this app can show. A bot that it
    /// cannot read is left out.
    public init?(_ answer: [String: JSONValue]) {
        guard case let .array(sent)? = answer["bots"] else { return nil }
        bots = sent.compactMap(Self.bot)
        updates = Self.bytes(answer["updaterBytes"])
        temporary = Self.bytes(answer["tmpBytes"])
        if bots.isEmpty && updates == nil && temporary == nil { return nil }
    }

    /// The text of the desktop: steps of 1024, with one decimal below 10.
    public static func size(_ bytes: Int, locale: Locale) -> String {
        var value = Double(bytes)
        var unit = 0
        while value >= 1024 && unit < units.count - 1 {
            value /= 1024
            unit += 1
        }
        let format = NumberFormatter()
        format.locale = locale
        format.numberStyle = .decimal
        format.minimumFractionDigits = 0
        format.maximumFractionDigits = unit == 0 || value >= 10 ? 0 : 1
        format.roundingMode = .halfUp
        let number = format.string(from: NSNumber(value: value)) ?? String(Int(value))
        return "\(number) \(units[unit])"
    }

    private static func bot(_ value: JSONValue) -> BotSpace? {
        guard case let .object(fields) = value, case let .string(name)? = fields["name"],
              !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, let bytes = Self.bytes(fields["totalBytes"])
        else { return nil }
        return BotSpace(name: name, bytes: bytes)
    }

    private static func bytes(_ value: JSONValue?) -> Int? {
        guard case let .number(number)? = value, number >= 0, number <= maxBytes, number == number.rounded()
        else { return nil }
        return Int(number)
    }
}

extension CompanionClient {
    /// The space that the bots use. Nil when this computer does not tell a
    /// phone, such as an older one. The computer measures when it is asked, and
    /// the sidecar allows 30 seconds for that; the usual 20 here would give up first.
    public func storageReport() async throws -> StorageReport? {
        var request = try makeRequest("GET", "/api/storage")
        request.timeoutInterval = 35
        do {
            return StorageReport(try await send(request, as: [String: JSONValue].self))
        } catch let APIError.status(code, _) where code == 403 || code == 404 {
            return nil
        }
    }
}
