import Foundation

public struct PairedPhone: Hashable, Sendable {
    public var name: String
    /// Epoch milliseconds. Nil when the computer sent no time that this app can
    /// read.
    public var lastSeenAt: Double?
    public var isThisPhone: Bool

    public init(name: String, lastSeenAt: Double?, isThisPhone: Bool) {
        self.name = name
        self.lastSeenAt = lastSeenAt
        self.isThisPhone = isThisPhone
    }
}

/// The ways in that a phone may use. A way that the computer did not say is nil.
public struct PhoneWaysIn: Hashable, Sendable {
    public var sameWifi: Bool?
    public var anywhere: Bool?

    public init(sameWifi: Bool?, anywhere: Bool?) {
        self.sameWifi = sameWifi
        self.anywhere = anywhere
    }
}

/// The phones that are paired with the computer, as `GET /api/companion/devices`
/// tells them to a phone: this phone first, then the one that was seen last.
/// `ways` is nil for a server that this phone is paired with directly.
public struct PairedPhones: Hashable, Sendable {
    public var phones: [PairedPhone]
    public var ways: PhoneWaysIn?

    /// The last millisecond of the year 9999.
    private static let latest: Double = 253_402_300_799_999

    public init(phones: [PairedPhone], ways: PhoneWaysIn?) {
        self.phones = phones
        self.ways = ways
    }

    /// Nil when this app cannot read the answer. An entry without a name is left
    /// out. The phone that asks is always in the list, so an answer without any
    /// phone is not one that this app knows.
    public init?(_ answer: [String: JSONValue]) {
        guard case let .array(sent)? = answer["devices"] else { return nil }
        let read = sent.compactMap(Self.phone)
        if read.isEmpty { return nil }
        // `sorted` is not documented as stable, so equal phones keep their place by index.
        phones = read.enumerated().sorted { first, second in
            let (a, b) = (first.element, second.element)
            if a.isThisPhone != b.isThisPhone { return a.isThisPhone }
            let (seenA, seenB) = (a.lastSeenAt ?? 0, b.lastSeenAt ?? 0)
            return seenA == seenB ? first.offset < second.offset : seenA > seenB
        }.map(\.element)
        ways = Self.waysIn(answer["ways"])
    }

    private static func phone(_ value: JSONValue) -> PairedPhone? {
        guard case let .object(fields) = value, case let .string(name)? = fields["name"],
              !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        else { return nil }
        return PairedPhone(name: name, lastSeenAt: time(fields["lastSeenAt"]), isThisPhone: flag(fields["you"]) == true)
    }

    private static func waysIn(_ value: JSONValue?) -> PhoneWaysIn? {
        guard case let .object(fields)? = value else { return nil }
        let ways = PhoneWaysIn(sameWifi: flag(fields["wifi"]), anywhere: flag(fields["anywhere"]))
        return ways.sameWifi == nil && ways.anywhere == nil ? nil : ways
    }

    private static func flag(_ value: JSONValue?) -> Bool? {
        guard case let .bool(flag)? = value else { return nil }
        return flag
    }

    private static func time(_ value: JSONValue?) -> Double? {
        guard case let .number(time)? = value, time > 0, time < latest else { return nil }
        return time
    }
}

extension CompanionClient {
    /// The phones that are paired with this computer. Nil when it has no such
    /// route for a phone, such as an older one.
    public func pairedPhones() async throws -> PairedPhones? {
        let request = try makeRequest("GET", "/api/companion/devices")
        do {
            return PairedPhones(try await send(request, as: [String: JSONValue].self))
        } catch let APIError.status(code, _) where code == 403 || code == 404 {
            return nil
        }
    }
}
