// Where the chat's preferences are stored.
//
// `@AppStorage` rather than an observable object on purpose: the settings
// screen writes these and the chat reads them, and AppStorage already keeps
// both in step through UserDefaults. One place for the key strings is the
// only thing a shared type is needed for.
import Foundation
import SwiftUI
import CompanionCore

enum PrefKey {
    static let islandIntro = "companion.prefs.islandIntro"
    static let islandSeen = "companion.prefs.islandSeen"
    static let activityDetail = "companion.prefs.activityDetail"
    static let quickReplies = "companion.prefs.quickReplies"
    static let language = "companion.prefs.language"
    /// The language dictation tries first. Empty follows the phone.
    static let voiceLanguage = "companion.prefs.voiceLanguage"
    /// Per device, like the desktop's sidebar density: a phone and a laptop
    /// have different room for a list.
    static let rosterDensity = "companion.prefs.rosterDensity"
    /// Live calls: speaker (true, the default) or earpiece. A phone-side choice.
    static let liveSpeaker = "companion.prefs.liveSpeaker"
    static let appearance = "companion.prefs.appearance"
    /// Alerts when a bot waits for an answer. Default on.
    static let notifyApprovals = "companion.prefs.notifyApprovals"
    /// Alerts when a bot finishes a job or sends an update. Default on.
    static let notifyUpdates = "companion.prefs.notifyUpdates"
    static let notifyRoutines = "companion.prefs.notifyRoutines"
    /// Captions on the Live call screen. Default on.
    static let liveCaptions = "companion.prefs.liveCaptions"
    /// The extra menus and tools of the computer's Advanced mode. Per phone,
    /// off by default.
    static let advancedMode = "companion.prefs.advancedMode"
    /// Your own bubbles take the colour of the bot in a one-to-one chat.
    /// Per phone, off by default; Advanced mode shows the switch.
    static let botColorBubbles = "companion.prefs.botColorBubbles"
    /// The format buttons in the message box. Per phone, off by default.
    static let formatRow = "companion.prefs.formatRow"
    /// `AnnouncementReadMarks`: when each computer's announcements were read.
    static let announcementsRead = "companion.prefs.announcementsRead"
}

extension ActivityDetail {
    /// The reader's Activity setting, for code that is not a view and so
    /// cannot hold an `@AppStorage` of its own: Live Activities, the widget
    /// writer and Walkie read the same line the Updates pill does.
    static var stored: ActivityDetail {
        ActivityDetail(rawValue: UserDefaults.standard.string(forKey: PrefKey.activityDetail) ?? "") ?? .phoneDefault
    }
}

/// The set of chats whose island intro has already played.
///
/// Stored as JSON in the same defaults as everything else rather than in its
/// own store: it is a handful of ids, and a chat that loses its entry simply
/// plays its intro once more.
enum IslandSeen {
    static func contains(_ id: String, in json: String) -> Bool {
        decode(json).contains(id)
    }

    static func adding(_ id: String, to json: String) -> String {
        var seen = decode(json)
        guard seen.insert(id).inserted else { return json }
        guard let data = try? JSONEncoder().encode(seen.sorted()) else { return json }
        return String(decoding: data, as: UTF8.self)
    }

    private static func decode(_ json: String) -> Set<String> {
        guard let data = json.data(using: .utf8),
              let list = try? JSONDecoder().decode([String].self, from: data) else { return [] }
        return Set(list)
    }
}

extension VoiceLanguages {
    /// The language chosen for dictation, or nil to follow the phone. Read for
    /// code that is not a view, like the recognizer setup.
    static var stored: String? {
        fromStored(UserDefaults.standard.string(forKey: PrefKey.voiceLanguage))
    }
}
