import Foundation

/// One community template in `GET /api/team-library/catalog`.
public struct TeamCatalogEntry: Decodable, Hashable, Sendable, Identifiable {
    public struct Requires: Decodable, Hashable, Sendable {
        public var apps: [String]
        public init(from decoder: Decoder) throws {
            let container = try decoder.container(keyedBy: CodingKeys.self)
            apps = (try? container.decodeIfPresent([String].self, forKey: .apps)) ?? []
        }
        private enum CodingKeys: String, CodingKey { case apps }
    }

    public var slug: String
    public var name: String
    public var summary: String
    public var category: String
    public var outcome: String?
    public var setupMinutes: Double?
    public var members: Int
    public var skills: [String]
    public var requires: [String]

    public var id: String { slug }

    private enum CodingKeys: String, CodingKey {
        case slug, name, summary, category, outcome, setupMinutes, members, skills, requires
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        slug = try container.decode(String.self, forKey: .slug)
        name = try container.decode(String.self, forKey: .name)
        summary = (try? container.decodeIfPresent(String.self, forKey: .summary)) ?? ""
        category = (try? container.decodeIfPresent(String.self, forKey: .category)) ?? ""
        outcome = try? container.decodeIfPresent(String.self, forKey: .outcome)
        setupMinutes = try? container.decodeIfPresent(Double.self, forKey: .setupMinutes)
        members = (try? container.decodeIfPresent(Int.self, forKey: .members)) ?? 0
        skills = (try? container.decodeIfPresent([String].self, forKey: .skills)) ?? []
        requires = ((try? container.decodeIfPresent(Requires.self, forKey: .requires)) ?? nil)?.apps ?? []
    }
}

public struct TeamCatalog: Decodable, Sendable {
    public var repositoryUrl: String
    public var teams: [TeamCatalogEntry]

    private enum CodingKeys: String, CodingKey { case repositoryUrl, teams }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        repositoryUrl = (try? container.decodeIfPresent(String.self, forKey: .repositoryUrl)) ?? ""
        teams = ((try? container.decodeIfPresent([Lossy<TeamCatalogEntry>].self, forKey: .teams)) ?? nil)?.compactMap(\.value) ?? []
    }
}

/// What `POST /api/teams/import?mode=add` made. Only the bots are read whole; the rest are counted.
public struct TeamImportResult: Decodable, Sendable {
    public var bots: [Bot]
    public var connections: Int
    public var presets: Int

    private enum CodingKeys: String, CodingKey { case bots, connections, presets }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        bots = ((try? container.decodeIfPresent([Lossy<Bot>].self, forKey: .bots)) ?? nil)?.compactMap(\.value) ?? []
        connections = ((try? container.decodeIfPresent([JSONValue].self, forKey: .connections)) ?? nil)?.count ?? 0
        presets = ((try? container.decodeIfPresent([JSONValue].self, forKey: .presets)) ?? nil)?.count ?? 0
    }
}

/// What the Templates page decides without drawing anything.
public enum TemplatesRules {
    /// The first part of the line shown after a template is added.
    public enum Added: Equatable, Sendable {
        case presets(Int)
        case one
        case many(Int)
    }

    /// As desktop's search: the name, summary, category, skills and apps, case ignored.
    public static func matches(_ entry: TeamCatalogEntry, shownName: String, shownSummary: String, search: String) -> Bool {
        let needle = search.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if needle.isEmpty { return true }
        let fields = [
            shownName, shownSummary, entry.name, entry.summary, entry.category,
            entry.skills.joined(separator: " "), entry.requires.joined(separator: " "),
        ]
        return fields.joined(separator: " ").lowercased().contains(needle)
    }

    /// Where to go after adding: the first bot that is not hidden, as desktop selects it.
    public static func firstBot(_ result: TeamImportResult) -> Bot? {
        result.bots.first { $0.hidden != true }
    }

    /// As desktop words it: the presets only when no bot came, else the count of bots.
    public static func added(_ result: TeamImportResult) -> Added {
        let count = result.bots.count
        if count == 0, result.presets > 0 { return .presets(result.presets) }
        return count == 1 ? .one : .many(count)
    }
}

/// What a template brings, as desktop's Details sheet shows it (`shared/share-details.ts`).
/// A preview only: the computer validates the template again when it is added.
public struct TemplatePreview: Hashable, Sendable {
    public struct Member: Hashable, Sendable {
        public var key: String
        public var name: String
        public var title: String?
        public var instructions: String?
        public var lead: Bool
    }

    public struct Line: Hashable, Sendable {
        public var name: String
        public var detail: String?
    }

    public struct Routine: Hashable, Sendable {
        public var name: String
        public var bot: String
        public var prompt: String
    }

    public struct GroupChat: Hashable, Sendable {
        public var name: String
        public var members: [String]
    }

    public var name: String
    public var summary: String?
    public var bots: [Member]
    public var skills: [Line]
    public var routines: [Routine]
    public var apps: [Line]
    public var groupChats: [GroupChat]
    public var brief: String?

    /// A package or a legacy team file; nil for anything else.
    public init?(manifest: JSONValue) {
        guard case let .object(root) = manifest else { return nil }
        let format = root.text("format") == "openmaus.package" ? "seira.package" : root.text("format")
        switch format {
        case "seira.package":
            guard case let .object(pkg)? = root["package"] else { return nil }
            self.init(package: pkg)
        case "seira.team":
            guard case let .object(team)? = root["team"] else { return nil }
            self.init(team: team)
        default:
            return nil
        }
    }

    private init?(package pkg: [String: JSONValue]) {
        guard let name = pkg.text("name") else { return nil }
        let agents = pkg.objects("agents")
        var names: [String: String] = [:]
        for agent in agents {
            if let key = agent.text("key") { names[key] = agent.text("name") ?? key }
        }
        let team = pkg.object("team")
        // v1 packages name their lead chiefOfStaff; the computer turns that into team.leader.
        let leader = team?.text("leader") ?? pkg.text("chiefOfStaff")
        let referenced = Set(agents.flatMap { $0.strings("skills") })
        self.name = name
        summary = pkg.text("summary")
        bots = agents.compactMap { agent in
            guard let key = agent.text("key") else { return nil }
            let instructions = [agent.text("description"), agent.text("soul")].compactMap { $0 }.joined(separator: "\n\n")
            return Member(key: key, name: agent.text("name") ?? key, title: agent.text("title"),
                          instructions: instructions.isEmpty ? nil : instructions, lead: leader == key)
        }
        skills = (pkg.object("skills")?.objects("entries") ?? [])
            .filter { agents.isEmpty || referenced.contains($0.text("name") ?? "") }
            .compactMap { skill in skill.text("name").map { Line(name: $0, detail: skill.text("description")) } }
        routines = pkg.objects("routines").compactMap { routine in
            guard let routineName = routine.text("name") else { return nil }
            let agent = routine.text("agent") ?? ""
            return Routine(name: routineName, bot: names[agent] ?? agent, prompt: routine.text("prompt") ?? "")
        }
        apps = ((pkg.object("requirements")?.objects("apps") ?? []) + pkg.objects("connections"))
            .compactMap { app in app.text("label").map { Line(name: $0, detail: app.text("reason")) } }
        groupChats = pkg.objects("rooms").compactMap { room in
            room.text("name").map { GroupChat(name: $0, members: room.strings("members").map { names[$0] ?? $0 }) }
        }
        brief = team?.text("brief")
    }

    private init?(team: [String: JSONValue]) {
        guard let name = team.text("name") else { return nil }
        let members = team.objects("members").enumerated().compactMap { index, member -> Member? in
            guard let memberName = member.text("name") else { return nil }
            return Member(key: member.text("key") ?? String(index), name: memberName, title: member.text("title"),
                          instructions: member.text("description"), lead: false)
        }
        guard !members.isEmpty else { return nil }
        self.name = name
        summary = team.text("description")
        bots = members
        skills = []
        routines = []
        apps = []
        groupChats = []
        brief = nil
    }
}

private extension Dictionary where Key == String, Value == JSONValue {
    func text(_ key: String) -> String? {
        guard case let .string(value)? = self[key] else { return nil }
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }

    func object(_ key: String) -> [String: JSONValue]? {
        guard case let .object(value)? = self[key] else { return nil }
        return value
    }

    func objects(_ key: String) -> [[String: JSONValue]] {
        guard case let .array(values)? = self[key] else { return [] }
        return values.compactMap { value in
            guard case let .object(object) = value else { return nil }
            return object
        }
    }

    func strings(_ key: String) -> [String] {
        guard case let .array(values)? = self[key] else { return [] }
        return values.compactMap { value in
            guard case let .string(text) = value else { return nil }
            return text
        }
    }
}
