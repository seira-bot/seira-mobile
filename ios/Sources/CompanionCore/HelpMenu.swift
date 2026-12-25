import Foundation

/// The Help part of Settings. Advanced mode adds the entries of the desktop's
/// Help menu.
public enum HelpRow: CaseIterable, Hashable, Sendable {
    case helpCenter
    case whatsNew
    case announcements
    case faq
    case report
    case privacy
    case about

    /// `announcements` is whether the connected computer offers that page.
    public static func rows(advancedMode: Bool, announcements: Bool) -> [HelpRow] {
        advancedMode ? allCases.filter { $0 != .announcements || announcements } : [.faq, .report, .privacy]
    }
}

/// The part of `/api/health` that About reads.
struct ComputerHealth: Decodable {
    let version: String?
}

/// The version lines of About: the phone app, then the connected computer when
/// it says its version.
public enum AboutLine: Hashable, Sendable {
    case app(version: String)
    case computer(name: String, version: String)

    /// What a server sends when it cannot read its own version.
    private static let unknownVersion = "unknown"

    /// `computerName` is nil when no computer is connected.
    public static func lines(appVersion: String, computerName: String?, computerVersion: String?) -> [AboutLine] {
        var lines: [AboutLine] = []
        let app = appVersion.trimmingCharacters(in: .whitespacesAndNewlines)
        if !app.isEmpty { lines.append(.app(version: app)) }
        let version = (computerVersion ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if let computerName, !version.isEmpty, version != unknownVersion {
            lines.append(.computer(name: computerName, version: version))
        }
        return lines
    }
}
