import Foundation

public enum AnnouncementKind: String, Sendable {
    case sponsor, product, tip
}

public struct AnnouncementLink: Hashable, Sendable {
    public let label: String
    public let url: URL
}

/// One card of the Announcements page, in the reader's language.
public struct Announcement: Identifiable, Hashable, Sendable {
    public let id: String
    public let kind: AnnouncementKind
    public let label: String?
    public let title: String
    public let body: String
    public let links: [AnnouncementLink]
    public let at: Date
}

/// What the phone knows of the person and the computer. Nil is unknown, and a
/// card that needs an unknown fact stays out.
public struct AnnouncementFacts: Sendable {
    public var now: Date
    public var platform: String
    /// The language of the app as a BCP-47 tag.
    public var language: String
    public var computerVersion: String?
    public var isTeam: Bool?
    public var canAdminister: Bool
    /// Whether an organization's policy limits the AI providers.
    public var providersLimited: Bool?

    public init(
        now: Date, platform: String = "ios", language: String, computerVersion: String? = nil,
        isTeam: Bool? = nil, canAdminister: Bool = false, providersLimited: Bool? = nil
    ) {
        self.now = now
        self.platform = platform
        self.language = language
        self.computerVersion = computerVersion
        self.isTeam = isTeam
        self.canAdminister = canAdminister
        self.providersLimited = providersLimited
    }
}

/// Which cards of `GET /api/announcements` are for this person, by the rules
/// that `docs/ios-companion.md` in seira-bot/seira lists.
public enum AnnouncementRules {
    /// Where a person stands before they ever open the page: an older card
    /// counts as read. The desktop has the same date, 11 November 2026 UTC.
    public static let readBaseline = Date(timeIntervalSince1970: 1_794_355_200)

    private static let mostURLLength = 500
    private static let desktopLanguages: Set<String> = [
        "de", "es", "fr", "hi", "it", "ja", "ko", "pl", "ru", "tr", "uk", "vi",
    ]

    /// False when the owner turned announcements off, on a branded build, and
    /// when the computer does not say whether it is one.
    static func isOffered(_ answer: [String: JSONValue]) -> Bool {
        bool(answer["disabled"]) != true && bool(answer["branded"]) == false
    }

    /// The cards for this person, newest first.
    static func cards(_ answer: [String: JSONValue], facts: AnnouncementFacts) -> [Announcement] {
        guard case let .array(raw)? = answer["cards"] else { return [] }
        let updatedAt = time(answer["updatedAt"])
        var known = Set<String>()
        let cards = raw.compactMap { card($0, updatedAt: updatedAt, facts: facts) }.filter { known.insert($0.id).inserted }
        return cards.enumerated()
            .sorted { $0.element.at != $1.element.at ? $0.element.at > $1.element.at : $0.offset < $1.offset }
            .map(\.element)
    }

    public static func hasUnread(_ cards: [Announcement], readAt: Date?) -> Bool {
        cards.contains { $0.at > (readAt ?? readBaseline) }
    }

    /// The mark to keep when the person looks at `cards`. A phone whose clock
    /// is behind still counts them as read.
    public static func readMark(_ cards: [Announcement], now: Date) -> Date {
        cards.map(\.at).reduce(now, max)
    }

    /// Nil when `GET /api/config` does not say it.
    static func providersLimited(_ config: [String: JSONValue]) -> Bool? {
        switch config["managedPolicy"] {
        case .null?: return false
        case let .object(policy)?:
            if bool(policy["team"]) == true { return false }
            return bool(policy["companyModelsOnly"]) != false || text(policy["allowedEngines"]) != "all"
        default: return nil
        }
    }

    static func isTeam(_ config: [String: JSONValue]) -> Bool {
        if case .object? = config["team"] { return true }
        return false
    }

    /// Security: only a plain https address leaves the app for the browser.
    static func webAddress(_ text: String) -> URL? {
        let hasForbidden = text.unicodeScalars.contains {
            CharacterSet.whitespacesAndNewlines.contains($0) || CharacterSet.controlCharacters.contains($0) || $0 == "\\"
        }
        guard text.utf16.count <= mostURLLength, !hasForbidden,
              let url = URL(string: text), url.scheme?.lowercased() == "https",
              let host = url.host, host.contains("."), !host.hasSuffix("."),
              url.user == nil, url.password == nil else { return nil }
        return url
    }

    private static func card(_ raw: JSONValue, updatedAt: Date?, facts: AnnouncementFacts) -> Announcement? {
        guard case let .object(card) = raw,
              let kind = text(card["kind"]).flatMap(AnnouncementKind.init(rawValue:)),
              let ends = time(card["ends"]), ends > facts.now else { return nil }
        let starts = time(card["starts"])
        if card["starts"] != nil {
            guard let starts, starts <= facts.now else { return nil }
        }
        if kind == .sponsor, !showsSponsors(facts) { return nil }
        if let audience = card["audience"], !matches(audience, facts: facts) { return nil }
        guard let primary = link(card["primary"], facts: facts) else { return nil }
        var links = [primary]
        if let raw = card["secondary"] {
            guard let secondary = link(raw, facts: facts) else { return nil }
            links.append(secondary)
        }
        guard let id = text(card["id"]), !id.isEmpty,
              let title = localized(card["title"], facts.language),
              let body = localized(card["body"], facts.language),
              let at = starts ?? updatedAt else { return nil }
        return Announcement(
            id: id, kind: kind, label: localized(card["label"], facts.language),
            title: title, body: body, links: links, at: at
        )
    }

    private static func showsSponsors(_ facts: AnnouncementFacts) -> Bool {
        facts.providersLimited == false && (facts.canAdminister || facts.isTeam == false)
    }

    /// A button that opens a place of the desktop app gives nil: the phone has
    /// no such place to open.
    private static func link(_ raw: JSONValue?, facts: AnnouncementFacts) -> AnnouncementLink? {
        guard case let .object(button)? = raw, case let .object(action)? = button["action"],
              action.count == 1, let url = text(action["open_url"]).flatMap(webAddress),
              let label = localized(button["label"], facts.language) else { return nil }
        return AnnouncementLink(label: label, url: url)
    }

    /// True only when the phone can tell that each key matches. `surfaces`,
    /// `people` and `when` describe the desktop's page, and `plans` other than
    /// a Team Cloud's is not known here, so a card with one of them stays out.
    private static func matches(_ raw: JSONValue, facts: AnnouncementFacts) -> Bool {
        guard case let .object(audience) = raw else { return false }
        return audience.allSatisfy { key, value in
            switch key {
            case "minVersion": return compare(facts.computerVersion, text(value)).map { $0 >= 0 } ?? false
            case "maxVersion": return compare(facts.computerVersion, text(value)).map { $0 <= 0 } ?? false
            case "platforms": return texts(value).contains(facts.platform)
            case "languages":
                let language = desktopLanguage(facts.language)
                return texts(value).contains { $0 == language || $0 == String(language.prefix(2)) }
            case "plans": return facts.isTeam == true && texts(value).contains("team")
            default: return false
            }
        }
    }

    /// Nil when one of the two is not a plain version.
    static func compare(_ left: String?, _ right: String?) -> Int? {
        guard let a = version(left), let b = version(right) else { return nil }
        for (x, y) in zip(a, b) where x != y { return x < y ? -1 : 1 }
        return 0
    }

    private static func version(_ text: String?) -> [Int]? {
        guard let trimmed = text?.trimmingCharacters(in: .whitespacesAndNewlines) else { return nil }
        let core = trimmed.prefix { $0 != "-" && $0 != "+" }
        let parts = core.split(separator: ".", omittingEmptySubsequences: false)
        let isPlain = parts.allSatisfy { part in
            (1...6).contains(part.count) && part.allSatisfy { $0.isASCII && $0.isNumber }
        }
        return parts.count == 3 && isPlain ? parts.compactMap { Int($0) } : nil
    }

    /// The desktop's language for this person: English for a language that it
    /// does not have.
    private static func desktopLanguage(_ tag: String) -> String {
        let parts = tag.lowercased().split(whereSeparator: { $0 == "-" || $0 == "_" }).map(String.init)
        let isTraditional = !parts.contains("hans") && !Set(parts).isDisjoint(with: ["hant", "tw", "hk", "mo"])
        switch parts.first ?? "" {
        case "zh": return isTraditional ? "zh-tw" : "zh"
        case "pt": return "pt-br"
        case let base where desktopLanguages.contains(base): return base
        default: return "en"
        }
    }

    /// The keys of a text that suit `tag`, the best one first. The cards write
    /// Traditional Chinese as `zh-tw`.
    private static func languages(_ tag: String) -> [String] {
        let language = desktopLanguage(tag)
        let base = tag.lowercased().split(whereSeparator: { $0 == "-" || $0 == "_" }).first.map(String.init)
        return (language == "en" ? [] : [language]) + [base, "en"].compactMap { $0 }
    }

    /// A text is one string, or one string per language.
    private static func localized(_ raw: JSONValue?, _ tag: String) -> String? {
        var found = text(raw)
        if case let .object(all)? = raw {
            found = languages(tag).lazy.compactMap { text(all[$0]) }.first
        }
        guard let found, !found.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        return found
    }

    private static func text(_ value: JSONValue?) -> String? {
        if case let .string(text)? = value { return text }
        return nil
    }

    private static func texts(_ value: JSONValue?) -> [String] {
        if case let .array(all)? = value { return all.compactMap { text($0) } }
        return []
    }

    private static func bool(_ value: JSONValue?) -> Bool? {
        if case let .bool(flag)? = value { return flag }
        return nil
    }

    private static func time(_ value: JSONValue?) -> Date? {
        guard let text = text(value) else { return nil }
        let formatter = ISO8601DateFormatter()
        if let date = formatter.date(from: text) { return date }
        formatter.formatOptions.insert(.withFractionalSeconds)
        return formatter.date(from: text)
    }
}

/// When the person last looked at the announcements of each computer, as the
/// JSON text that the phone's settings keep.
public enum AnnouncementReadMarks {
    public static func mark(for connectionId: String, in stored: String) -> Date? {
        decode(stored)[connectionId].map(Date.init(timeIntervalSince1970:))
    }

    public static func setting(_ mark: Date, for connectionId: String, in stored: String) -> String {
        var marks = decode(stored)
        marks[connectionId] = mark.timeIntervalSince1970
        guard let data = try? JSONEncoder().encode(marks) else { return stored }
        return String(decoding: data, as: UTF8.self)
    }

    private static func decode(_ stored: String) -> [String: Double] {
        (try? JSONDecoder().decode([String: Double].self, from: Data(stored.utf8))) ?? [:]
    }
}

extension CompanionClient {
    /// The announcements for this person, newest first. Nil when this computer
    /// has no such page for this phone: an older one, a branded build, or an
    /// owner who turned announcements off. `facts` needs no part that the
    /// computer itself tells.
    public func announcements(_ facts: AnnouncementFacts) async throws -> [Announcement]? {
        let answer: [String: JSONValue]
        do {
            answer = try await send(try makeRequest("GET", "/api/announcements"), as: [String: JSONValue].self)
        } catch let APIError.status(code, _) where code == 403 || code == 404 {
            return nil
        }
        guard AnnouncementRules.isOffered(answer) else { return nil }
        guard case let .array(raw)? = answer["cards"], !raw.isEmpty else { return [] }
        var known = facts
        if let config = try? await send(try makeRequest("GET", "/api/config"), as: [String: JSONValue].self) {
            known.isTeam = AnnouncementRules.isTeam(config)
            known.providersLimited = AnnouncementRules.providersLimited(config)
        }
        known.computerVersion = (try? await computerVersion()) ?? nil
        try Task.checkCancellation()
        return AnnouncementRules.cards(answer, facts: known)
    }
}
