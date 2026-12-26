import Foundation

/// The periods of the desktop's Spending page, in its order.
public enum SpendingPeriod: CaseIterable, Hashable, Sendable {
    case today, week, month, lastMonth, days30

    /// The first and the last day as `YYYY-MM-DD`. The computer keeps its books
    /// in UTC, so these are the days in UTC.
    public func days(now: Date) -> (from: String, to: String) {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(secondsFromGMT: 0) ?? .current
        func text(_ date: Date) -> String {
            let parts = calendar.dateComponents([.year, .month, .day], from: date)
            return String(format: "%04d-%02d-%02d", parts.year ?? 0, parts.month ?? 0, parts.day ?? 0)
        }
        func back(_ days: Int, from date: Date) -> Date {
            calendar.date(byAdding: .day, value: -days, to: date) ?? date
        }
        func firstOfMonth(_ date: Date) -> Date {
            calendar.date(from: calendar.dateComponents([.year, .month], from: date)) ?? date
        }
        switch self {
        case .today: return (text(now), text(now))
        case .week: return (text(back(6, from: now)), text(now))
        case .month: return (text(firstOfMonth(now)), text(now))
        case .lastMonth:
            let last = back(1, from: firstOfMonth(now))
            return (text(firstOfMonth(last)), text(last))
        case .days30: return (text(back(29, from: now)), text(now))
        }
    }
}

/// What one bot or one model used. A nil `costUsd` means that no turn has a price.
public struct SpendingShare: Hashable, Sendable {
    public var name: String
    public var tokens: Int
    public var costUsd: Double?
    public var privateBot: Bool

    public init(name: String, tokens: Int, costUsd: Double?, privateBot: Bool = false) {
        self.name = name
        self.tokens = tokens
        self.costUsd = costUsd
        self.privateBot = privateBot
    }
}

/// This month's limit for the whole computer, whatever the period of the report is.
public struct SpendingBudget: Hashable, Sendable {
    public var spentUsd: Double
    public var monthlyUsd: Double
    public var percent: Int
    public var nearing: Bool
    public var reached: Bool

    public init(spentUsd: Double, monthlyUsd: Double, percent: Int, nearing: Bool, reached: Bool) {
        self.spentUsd = spentUsd
        self.monthlyUsd = monthlyUsd
        self.percent = percent
        self.nearing = nearing
        self.reached = reached
    }
}

/// The spending of one period, from `GET /api/usage`. `notBilledUsd` is the part
/// that ran on an AI signed in with a subscription, and `unpricedTurns` have no
/// price, so the cost leaves them out.
public struct SpendingReport: Hashable, Sendable {
    public var turns: Int
    public var tokens: Int
    public var costUsd: Double?
    public var notBilledUsd: Double
    public var unpricedTurns: Int
    public var bots: [SpendingShare]
    public var models: [SpendingShare]
    public var budget: SpendingBudget?

    private static let privateBot = "bot:private"
    private static let maxRows = 8
    private static let maxPercent = 1_000_000.0
    /// Sums of thousands of such numbers still fit in an Int.
    private static let maxAmount = 1_000_000_000_000_000.0

    public init(
        turns: Int, tokens: Int, costUsd: Double?, notBilledUsd: Double, unpricedTurns: Int,
        bots: [SpendingShare], models: [SpendingShare], budget: SpendingBudget?
    ) {
        self.turns = turns
        self.tokens = tokens
        self.costUsd = costUsd
        self.notBilledUsd = notBilledUsd
        self.unpricedTurns = unpricedTurns
        self.bots = bots
        self.models = models
        self.budget = budget
    }

    /// Nil when the answer has no total that this app can read. A part that it
    /// cannot read is left out. The answer is grouped by bot and split by model.
    /// `modelNames` maps the id of a model to its name.
    public init?(_ answer: [String: JSONValue], modelNames: [String: String] = [:]) {
        guard let total = Counts(answer["total"]) else { return nil }
        let groups = Self.objects(answer["groups"])
        var order: [String] = []
        var models: [String: (id: String, counts: Counts)] = [:]
        for piece in groups.flatMap({ Self.objects($0["segments"]) }) {
            guard let id = Self.text(piece["label"]), let found = Counts(.object(piece)) else { continue }
            let key = Self.text(piece["key"]) ?? id
            if let known = models[key] {
                models[key] = (id, known.counts.adding(found))
            } else {
                order.append(key)
                models[key] = (id, found)
            }
        }
        let bots: [SpendingShare] = groups.compactMap { group in
            guard let name = Self.text(group["label"]), let counts = Counts(.object(group)) else { return nil }
            return SpendingShare(
                name: name, tokens: counts.used, costUsd: counts.costUsd,
                privateBot: Self.text(group["key"]) == Self.privateBot
            )
        }
        let named: [SpendingShare] = order.compactMap { key in
            guard let model = models[key] else { return nil }
            return SpendingShare(
                name: modelNames[model.id] ?? model.id, tokens: model.counts.used, costUsd: model.counts.costUsd
            )
        }
        var notBilled = 0.0
        if case let .object(fields)? = answer["notBilled"] { notBilled = Self.amount(fields["usd"]) ?? 0 }
        self.init(
            turns: total.turns, tokens: total.input + total.output, costUsd: total.costUsd, notBilledUsd: notBilled,
            unpricedTurns: total.unpriced, bots: Self.largest(bots), models: Self.largest(named),
            budget: Self.budget(answer["budget"])
        )
    }

    /// The names of the desktop: the first AI that offers a model gives its name.
    public static func modelNames(_ instances: [Instance]) -> [String: String] {
        var names: [String: String] = [:]
        for option in instances.flatMap(\.models.options) where names[option.id] == nil {
            if !option.label.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { names[option.id] = option.label }
        }
        return names
    }

    /// The text of the desktop: a sliver of a cent never reads as nothing.
    public static func cost(_ usd: Double?, locale: Locale) -> String {
        guard let usd else { return "—" }
        if usd > 0 && usd < 0.001 { return "<$" + number(0.001, least: 3, most: 3, locale: locale) }
        let digits = usd == 0 ? 0 : usd < 0.01 ? 3 : 2
        return "$" + number(usd, least: digits, most: digits, locale: locale)
    }

    public static func tokens(_ count: Int, locale: Locale) -> String {
        if count < 1_000 { return number(Double(count), least: 0, most: 0, locale: locale) }
        if count < 1_000_000 { return scaled(Double(count) / 1_000, locale: locale) + "k" }
        return scaled(Double(count) / 1_000_000, locale: locale) + "M"
    }

    public static func percent(_ value: Int, locale: Locale) -> String {
        let format = NumberFormatter()
        format.locale = locale
        format.numberStyle = .percent
        format.maximumFractionDigits = 0
        return format.string(from: NSNumber(value: Double(value) / 100)) ?? "\(value)%"
    }

    private static func scaled(_ value: Double, locale: Locale) -> String {
        number(value, least: 0, most: value >= 100 ? 0 : 1, locale: locale)
    }

    private static func number(_ value: Double, least: Int, most: Int, locale: Locale) -> String {
        let format = NumberFormatter()
        format.locale = locale
        format.numberStyle = .decimal
        format.usesGroupingSeparator = false
        format.minimumFractionDigits = least
        format.maximumFractionDigits = most
        format.roundingMode = .halfUp
        return format.string(from: NSNumber(value: value)) ?? String(value)
    }

    /// The rows of the desktop: the eight with the most tokens, and none that
    /// used nothing. The sort keeps the order of the computer between equals.
    private static func largest(_ shares: [SpendingShare]) -> [SpendingShare] {
        let sorted = shares.enumerated().filter { $0.element.tokens > 0 }.sorted { first, second in
            first.element.tokens == second.element.tokens
                ? first.offset < second.offset
                : first.element.tokens > second.element.tokens
        }
        return sorted.prefix(maxRows).map(\.element)
    }

    private static func budget(_ value: JSONValue?) -> SpendingBudget? {
        guard case let .object(fields)? = value, let spent = amount(fields["spentUsd"]),
              let monthly = amount(fields["monthlyUsd"]), monthly > 0,
              let percent = amount(fields["percent"]), percent <= maxPercent
        else { return nil }
        return SpendingBudget(
            spentUsd: spent, monthlyUsd: monthly, percent: Int(percent),
            nearing: fields["warn"] == .bool(true), reached: fields["exceeded"] == .bool(true)
        )
    }

    private static func objects(_ value: JSONValue?) -> [[String: JSONValue]] {
        guard case let .array(items)? = value else { return [] }
        return items.compactMap { item in
            guard case let .object(fields) = item else { return nil }
            return fields
        }
    }

    private static func text(_ value: JSONValue?) -> String? {
        guard case let .string(text)? = value, !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        else { return nil }
        return text
    }

    private static func amount(_ value: JSONValue?) -> Double? {
        guard case let .number(number)? = value, number >= 0, number <= maxAmount else { return nil }
        return number
    }

    private struct Counts {
        var turns: Int
        var input: Int
        var output: Int
        var cached: Int
        var costUsd: Double?
        var unpriced: Int

        /// What the desktop shows for a bot or a model: input that came from a
        /// cache does not count.
        var used: Int { max(0, input - min(cached, input)) + output }

        init?(_ value: JSONValue?) {
            guard case let .object(fields)? = value, let turns = Self.whole(fields["turns"]),
                  let input = Self.whole(fields["input"]), let output = Self.whole(fields["output"])
            else { return nil }
            self.turns = turns
            self.input = input
            self.output = output
            cached = Self.whole(fields["cachedInput"]) ?? 0
            costUsd = SpendingReport.amount(fields["costUsd"])
            unpriced = Self.whole(fields["unpriced"]) ?? 0
        }

        func adding(_ other: Counts) -> Counts {
            var sum = self
            sum.turns += other.turns
            sum.input += other.input
            sum.output += other.output
            sum.cached += other.cached
            if costUsd != nil || other.costUsd != nil { sum.costUsd = (costUsd ?? 0) + (other.costUsd ?? 0) }
            sum.unpriced += other.unpriced
            return sum
        }

        private static func whole(_ value: JSONValue?) -> Int? {
            guard let number = SpendingReport.amount(value), number == number.rounded() else { return nil }
            return Int(number)
        }
    }
}

extension CompanionClient {
    /// The spending of `period` by bot and by model. Nil when this computer has
    /// no such route for a phone, such as an older one.
    public func spendingReport(_ period: SpendingPeriod, now: Date = Date()) async throws -> SpendingReport? {
        let days = period.days(now: now)
        let request = try makeRequest(
            "GET", "/api/usage",
            query: [
                URLQueryItem(name: "from", value: days.from), URLQueryItem(name: "to", value: days.to),
                URLQueryItem(name: "groupBy", value: "bot"), URLQueryItem(name: "splitBy", value: "model"),
            ]
        )
        let answer: [String: JSONValue]
        do {
            answer = try await send(request, as: [String: JSONValue].self)
        } catch let APIError.status(code, _) where code == 404 {
            return nil
        }
        guard let report = SpendingReport(answer) else { return nil }
        if report.models.isEmpty { return report }
        // The spending is complete without the names, so it shows the ids of
        // the models when these do not come.
        guard let offered = try? await instances() else { return report }
        return SpendingReport(answer, modelNames: SpendingReport.modelNames(offered))
    }
}
