import Foundation

/// The `uiPlace` field on a bot line (seira `phone-protocol/src/ui-place.ts`).
/// `id` is a place id of the computer's own map. A newer computer can send an
/// id that this build does not know. A payload this build cannot read has an
/// empty id, so the line still decodes.
public struct UiPlace: Codable, Hashable, Sendable {
    public let id: String

    public init(id: String) {
        self.id = id
    }

    private enum CodingKeys: String, CodingKey {
        case id
    }

    public init(from decoder: any Decoder) throws {
        let values = try? decoder.container(keyedBy: CodingKeys.self)
        id = (try? values?.decode(String.self, forKey: .id)) ?? ""
    }
}

/// The words of a place card. `steps` are the clicks in the desktop and web app.
public struct UiPlaceCopy: Equatable, Sendable {
    public let title: String
    public let position: String?
    public let steps: [String]

    public init(title: String, position: String? = nil, steps: [String] = []) {
        self.title = title
        self.position = position
        self.steps = steps
    }
}

/// A screen of the iOS app that a place card can open. The bot screens are
/// about the bot of the open chat.
public enum UiPlaceDestination: Hashable, Sendable {
    case search
    case automations
    case routineCalendar
    case connectedApps
    case estates
    case settings
    case botProfile(ProfileTab)
    case botComputer
}

public enum UiPlaceRules {
    private static let settingsPrefix = "Settings → "
    private static let clicksMark = ". Clicks: "
    private static let labelMark = ": "

    public static func drawsCard(_ message: Message) -> Bool {
        guard message.role == .bot, message.kind == .text, message.uiPlace != nil else { return false }
        return !trimmed(message.text ?? "").isEmpty
    }

    /// The server writes one of two fixed forms, "Settings → AI." or
    /// "Board: sidebar, a row under Inbox. Clicks: A → B.". Any other text
    /// stays as it came.
    public static func copy(_ text: String) -> UiPlaceCopy {
        let raw = trimmed(text)
        if raw.hasPrefix(settingsPrefix) { return UiPlaceCopy(title: withoutFinalDot(raw)) }
        guard let label = raw.range(of: labelMark, options: .literal),
              let clicks = raw.range(of: clicksMark, options: [.literal, .backwards]),
              label.lowerBound > raw.startIndex, clicks.lowerBound >= label.upperBound
        else { return UiPlaceCopy(title: raw) }
        return UiPlaceCopy(
            title: String(raw[..<label.lowerBound]),
            position: String(raw[label.upperBound..<clicks.lowerBound]),
            steps: withoutFinalDot(String(raw[clicks.upperBound...])).components(separatedBy: " → ")
        )
    }

    /// The screen of this app for a place id, or nil when this app has none,
    /// this pairing or mode may not open it, or the id is unknown. `inBotChat`
    /// is false in a room, which has no bot of its own to open.
    public static func destination(
        id: String?, inBotChat: Bool, canAdminister: Bool, advancedMode: Bool
    ) -> UiPlaceDestination? {
        switch id {
        case "sidebar.search": return .search
        case "sidebar.automations", "automations.page", "automations.list": return .automations
        case "automations.calendar": return .routineCalendar
        case "sidebar.apps", "apps.panel", "apps.connected": return canAdminister ? .connectedApps : nil
        case "sidebar.published-apps": return advancedMode ? .estates : nil
        case "sidebar.settings", "page:appearance", "light-dark", "text-size", "language", "notifications":
            return .settings
        case "chat.bot-name", "panel.tab-activity": return inBotChat ? .botProfile(.activity) : nil
        case "panel.settings": return inBotChat ? .botProfile(.settings) : nil
        case "panel.tab-library": return inBotChat ? .botProfile(.library) : nil
        case "panel.tab-computer": return inBotChat ? .botProfile(.computer) : nil
        case "chat.screen": return inBotChat ? .botComputer : nil
        default: return nil
        }
    }

    private static func trimmed(_ text: String) -> String {
        text.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func withoutFinalDot(_ text: String) -> String {
        text.hasSuffix(".") ? String(text.dropLast()) : text
    }
}
