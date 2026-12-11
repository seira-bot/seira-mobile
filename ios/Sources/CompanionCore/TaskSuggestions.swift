import Foundation

/// Where one suggestion stands. `started` is final.
public enum TaskSuggestionState: String, Hashable, Sendable {
    case open, hidden, started
}

/// What the person does with one suggestion. `show` is Undo after `hide`.
public enum TaskSuggestionAction: String, Hashable, Sendable {
    case start, hide, show
}

/// The action no longer applies, such as Start on a started entry. `current` is the card line as the computer has it now.
public struct TaskSuggestionConflict: Error, Sendable {
    public var current: Message

    public init(current: Message) {
        self.current = current
    }
}

/// One task a bot offers to do. `icon` is always a name from `TaskSuggestions.icons`.
public struct TaskSuggestion: Hashable, Sendable {
    public var id: String
    public var title: String
    public var description: String?
    public var icon: String
    public var state: TaskSuggestionState

    public init(id: String, title: String, description: String?, icon: String, state: TaskSuggestionState) {
        self.id = id
        self.title = title
        self.description = description
        self.icon = icon
        self.state = state
    }
}

/// The "Tasks I could help with" card on a bot line, as the phone can show it. A nil `intro` means the phone shows its
/// own heading.
public struct TaskSuggestionsCard: Codable, Hashable, Sendable {
    public var intro: String?
    public var suggestions: [TaskSuggestion]

    public init(intro: String?, suggestions: [TaskSuggestion]) {
        self.intro = intro
        self.suggestions = suggestions
    }

    private struct RawEntry: Decodable {
        var id: String?
        var title: String?
        var description: String?
        var icon: String?
        var state: String?

        enum CodingKeys: String, CodingKey { case id, title, description, icon, state }

        init(from decoder: any Decoder) throws {
            let container = try? decoder.container(keyedBy: CodingKeys.self)
            id = try? container?.decode(String.self, forKey: .id)
            title = try? container?.decode(String.self, forKey: .title)
            description = try? container?.decode(String.self, forKey: .description)
            icon = try? container?.decode(String.self, forKey: .icon)
            state = try? container?.decode(String.self, forKey: .state)
        }
    }

    enum CodingKeys: String, CodingKey { case intro, suggestions }

    /// Decoding never throws: an entry the phone cannot show is dropped, so the line still renders.
    public init(from decoder: any Decoder) throws {
        let container = try? decoder.container(keyedBy: CodingKeys.self)
        let entries = (try? container?.decode([RawEntry].self, forKey: .suggestions)) ?? []
        var kept: [TaskSuggestion] = []
        var seen = Set<String>()
        for entry in entries.prefix(TaskSuggestions.readLimit) {
            if kept.count == TaskSuggestions.max { break }
            guard let id = TaskSuggestions.text(entry.id, max: Int.max),
                  let title = TaskSuggestions.text(entry.title, max: TaskSuggestions.titleMax),
                  let state = entry.state.flatMap(TaskSuggestionState.init(rawValue:)),
                  seen.insert(id).inserted
            else { continue }
            kept.append(TaskSuggestion(
                id: id,
                title: title,
                description: TaskSuggestions.text(entry.description, max: TaskSuggestions.descriptionMax),
                icon: TaskSuggestions.icon(entry.icon),
                state: state
            ))
        }
        let rawIntro = try? container?.decode(String.self, forKey: .intro)
        intro = TaskSuggestions.text(rawIntro, max: TaskSuggestions.introMax)
        suggestions = kept
    }

    public func encode(to encoder: any Encoder) throws {
        var container = encoder.container(keyedBy: CodingKeys.self)
        try container.encodeIfPresent(intro, forKey: .intro)
        var list = container.nestedUnkeyedContainer(forKey: .suggestions)
        for suggestion in suggestions {
            var entry: [String: String] = [
                "id": suggestion.id,
                "title": suggestion.title,
                "icon": suggestion.icon,
                "state": suggestion.state.rawValue,
            ]
            if let description = suggestion.description { entry["description"] = description }
            try list.encode(entry)
        }
    }
}

/// The `taskSuggestions` field on a bot line (seira `phone-protocol/src/task-suggestions.ts`). Start sends the title as the
/// person's own line, so the card grants nothing that the person could not type. The server owns the state; the phone
/// only reads it and asks for a change.
public enum TaskSuggestions {
    public static let max = 5
    public static let titleMax = 80
    public static let descriptionMax = 240
    public static let introMax = 200
    /// How many entries are read at most, so a huge list costs a bounded amount of work.
    static let readLimit = 16

    public static let icons = ["idea", "mail", "calendar", "document", "search", "chart", "reminder", "message", "task"]
    public static let defaultIcon = "idea"

    /// The card of a line, or nil when the line has none the phone can show.
    public static func card(_ message: Message) -> TaskSuggestionsCard? {
        guard message.role == .bot, let card = message.taskSuggestions, !card.suggestions.isEmpty else { return nil }
        return card
    }

    public static func icon(_ value: String?) -> String {
        guard let value, icons.contains(value) else { return defaultIcon }
        return value
    }

    static func text(_ value: String?, max: Int) -> String? {
        guard let value else { return nil }
        let clean = value
            .replacingOccurrences(of: "[\\u0000-\\u001F\\u007F]", with: " ", options: .regularExpression)
            .replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespaces)
        guard !clean.isEmpty, clean.unicodeScalars.count <= max else { return nil }
        return clean
    }
}

/// What the deck shows of a card (seira-bot/seira#602). The server owns each state; the phone only remembers which
/// entries it is changing now and which ones it hid in this view, so it can offer Undo for those.
public enum TaskSuggestionDeckRules {
    /// The open entries, in card order; the first is on top.
    public static func deck(_ card: TaskSuggestionsCard, busy: Set<String>) -> [TaskSuggestion] {
        card.suggestions.filter { $0.state == .open && !busy.contains($0.id) }
    }

    /// The entries hidden in this view: each gets a "Hidden · Undo" row. An entry hidden elsewhere is not drawn.
    public static func undoable(_ card: TaskSuggestionsCard, hiddenHere: Set<String>, busy: Set<String>) -> [TaskSuggestion] {
        card.suggestions.filter { $0.state == .hidden && hiddenHere.contains($0.id) && !busy.contains($0.id) }
    }

    public static func started(_ card: TaskSuggestionsCard) -> [TaskSuggestion] {
        card.suggestions.filter { $0.state == .started }
    }

    /// A swipe to the right starts the task; to the left hides it. Both use the same path as the buttons.
    public static func action(swipedRight: Bool) -> TaskSuggestionAction {
        swipedRight ? .start : .hide
    }

    /// Whether the line draws anything: a card with only entries hidden elsewhere draws nothing.
    public static func drawsAnything(_ card: TaskSuggestionsCard, hiddenHere: Set<String>) -> Bool {
        card.suggestions.contains { $0.state != .hidden || hiddenHere.contains($0.id) }
    }

    /// The entries hidden in this view after a change that the computer accepted.
    public static func hiddenHere(_ hiddenHere: Set<String>, after action: TaskSuggestionAction, on id: String) -> Set<String> {
        switch action {
        case .hide: return hiddenHere.union([id])
        case .show: return hiddenHere.subtracting([id])
        case .start: return hiddenHere
        }
    }
}
