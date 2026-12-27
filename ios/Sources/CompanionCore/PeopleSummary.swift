import Foundation

public enum PeopleState: String, Hashable, Sendable {
    /// The computer keeps the list.
    case listed
    /// An organization's Admin keeps the list, and the people are those who
    /// signed in here.
    case managedElsewhere
    case notShared
    case myCloud
    case teamCloud

    /// Only the owner uses such a place, so it has no People page.
    public var isForOnePerson: Bool { self == .notShared || self == .myCloud }
}

public enum PersonRole: String, Hashable, Sendable {
    case admin
    case member
}

public struct PersonEntry: Hashable, Sendable {
    /// An address, or an `@domain` entry that lets in everyone there.
    public var entry: String
    /// Nil when this app cannot read it.
    public var role: PersonRole?
    /// Epoch milliseconds.
    public var lastSeenAt: Double?
    /// The devices that are signed in now. Nil when this app cannot read it.
    public var devices: Int?
    /// The `@domain` entry that let this person in.
    public var via: String?

    public init(entry: String, role: PersonRole?, lastSeenAt: Double?, devices: Int?, via: String? = nil) {
        self.entry = entry
        self.role = role
        self.lastSeenAt = lastSeenAt
        self.devices = devices
        self.via = via
    }

    /// The domain of an entry that lets in everyone there, without its `@`.
    public var domain: String? { entry.hasPrefix("@") ? String(entry.dropFirst()) : nil }
}

/// How many people hold a place. A nil `limit` is no limit.
public struct PeoplePlaces: Hashable, Sendable {
    public var used: Int
    public var limit: Int?

    public init(used: Int, limit: Int?) {
        self.used = used
        self.limit = limit
    }
}

/// Who can sign in to the computer, as `GET /api/people/summary` tells an
/// admin's phone, in the order of the computer. `places` is nil where no plan
/// applies.
public struct PeopleSummary: Hashable, Sendable {
    public var state: PeopleState
    public var people: [PersonEntry]
    public var places: PeoplePlaces?

    /// The last millisecond of the year 9999.
    private static let latest: Double = 253_402_300_799_999

    public init(state: PeopleState, people: [PersonEntry], places: PeoplePlaces?) {
        self.state = state
        self.people = people
        self.places = places
    }

    /// Nil when this app cannot read the answer, or does not know its state. An
    /// entry without an address is left out, and a list of only such entries is
    /// not an empty list.
    public init?(_ answer: [String: JSONValue]) {
        guard let name = Self.text(answer["state"]), let known = PeopleState(rawValue: name),
              case let .array(sent)? = answer["people"]
        else { return nil }
        let read = sent.compactMap(Self.person)
        if read.isEmpty && !sent.isEmpty { return nil }
        state = known
        people = read
        places = Self.places(answer["places"])
    }

    private static func person(_ value: JSONValue) -> PersonEntry? {
        guard case let .object(fields) = value, let entry = text(fields["entry"]) else { return nil }
        return PersonEntry(
            entry: entry, role: text(fields["role"]).flatMap(PersonRole.init(rawValue:)),
            lastSeenAt: time(fields["lastSeenAt"]), devices: count(fields["devices"]), via: text(fields["via"])
        )
    }

    private static func places(_ value: JSONValue?) -> PeoplePlaces? {
        guard case let .object(fields)? = value, let used = count(fields["used"]) else { return nil }
        if case .null? = fields["limit"] { return PeoplePlaces(used: used, limit: nil) }
        return count(fields["limit"]).map { PeoplePlaces(used: used, limit: $0) }
    }

    private static func text(_ value: JSONValue?) -> String? {
        guard case let .string(text)? = value, !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        else { return nil }
        return text
    }

    private static func count(_ value: JSONValue?) -> Int? {
        guard case let .number(count)? = value, count >= 0, count <= 1_000_000_000, count.rounded() == count
        else { return nil }
        return Int(count)
    }

    private static func time(_ value: JSONValue?) -> Double? {
        guard case let .number(time)? = value, time > 0, time < latest else { return nil }
        return time
    }
}

extension CompanionClient {
    /// Who can sign in to this computer. Nil when it has no such route for a
    /// phone, such as an older one.
    public func peopleSummary() async throws -> PeopleSummary? {
        let request = try makeRequest("GET", "/api/people/summary")
        do {
            return PeopleSummary(try await send(request, as: [String: JSONValue].self))
        } catch let APIError.status(code, _) where code == 404 {
            return nil
        }
    }
}
