import Foundation

/// Which bots may use one entry of the Vault.
public enum VaultBots: Hashable, Sendable {
    case all
    /// The ids of these bots only. An empty list is no bot.
    case only([String])
    /// The computer sent a shape that this app does not know, so the page says
    /// nothing about it.
    case unknown
}

public struct VaultLogin: Hashable, Sendable {
    public var site: String
    public var hasTwoFactorKey: Bool
    public var bots: VaultBots

    public init(site: String, hasTwoFactorKey: Bool, bots: VaultBots) {
        self.site = site
        self.hasTwoFactorKey = hasTwoFactorKey
        self.bots = bots
    }
}

public struct VaultSecret: Hashable, Sendable {
    public var name: String
    public var bots: VaultBots

    public init(name: String, bots: VaultBots) {
        self.name = name
        self.bots = bots
    }
}

/// The names in the computer's Vault, as `GET /api/vault` tells them to a phone.
/// It reads only the fields below: an older server that this phone is paired
/// with directly answers with more, and those never leave the answer.
public struct VaultNames: Hashable, Sendable {
    public var logins: [VaultLogin]
    public var secrets: [VaultSecret]
    public var onePassword: Bool
    public var bitwarden: Bool

    public var isEmpty: Bool { logins.isEmpty && secrets.isEmpty }

    public init(logins: [VaultLogin], secrets: [VaultSecret], onePassword: Bool, bitwarden: Bool) {
        self.logins = logins
        self.secrets = secrets
        self.onePassword = onePassword
        self.bitwarden = bitwarden
    }

    /// Nil when this app cannot read the answer. An entry that it cannot read is
    /// left out, but an answer with only such entries is not an empty Vault.
    public init?(_ answer: [String: JSONValue]) {
        guard case let .array(sentLogins)? = answer["logins"], case let .array(sentSecrets)? = answer["secrets"]
        else { return nil }
        logins = sentLogins.compactMap(Self.login)
        secrets = sentSecrets.compactMap(Self.secret)
        onePassword = Self.connected(answer["onePassword"])
        bitwarden = Self.connected(answer["bitwarden"])
        if isEmpty && !(sentLogins.isEmpty && sentSecrets.isEmpty) { return nil }
    }

    private static func login(_ value: JSONValue) -> VaultLogin? {
        guard case let .object(fields) = value, let site = text(fields["site"]) else { return nil }
        return VaultLogin(site: site, hasTwoFactorKey: fields["hasTotp"] == .bool(true), bots: bots(fields["bots"]))
    }

    private static func secret(_ value: JSONValue) -> VaultSecret? {
        guard case let .object(fields) = value, let name = text(fields["name"]) else { return nil }
        return VaultSecret(name: name, bots: bots(fields["bots"]))
    }

    private static func connected(_ value: JSONValue?) -> Bool {
        guard case let .object(fields)? = value else { return false }
        return fields["connected"] == .bool(true)
    }

    private static func bots(_ value: JSONValue?) -> VaultBots {
        if value == .string("all") { return .all }
        guard case let .array(sent)? = value else { return .unknown }
        let ids = sent.compactMap { text($0) }
        return ids.count == sent.count ? .only(ids) : .unknown
    }

    private static func text(_ value: JSONValue?) -> String? {
        guard case let .string(text)? = value, !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        else { return nil }
        return text
    }
}

extension CompanionClient {
    /// The names in the Vault. Nil when this computer has no such route for a
    /// phone, such as an older one.
    public func vaultNames() async throws -> VaultNames? {
        let request = try makeRequest("GET", "/api/vault")
        do {
            return VaultNames(try await send(request, as: [String: JSONValue].self))
        } catch let APIError.status(code, _) where code == 404 {
            return nil
        }
    }
}
