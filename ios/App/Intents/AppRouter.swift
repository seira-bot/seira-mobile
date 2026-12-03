import Foundation

enum AppRoute: Equatable {
    /// Security invariant: any app can open a `seira://` link, so a link never
    /// starts a call. Only the app's own intent sets `confirmed`; every other
    /// call waits for the person to tap Start call.
    case talk(confirmed: Bool)
    case newChat
    /// seira://new-task: the message field of the main bot. It sends nothing.
    case newTask
    /// seira://briefing: the morning deck. It only shows cards; a link never answers one.
    case briefing
}

@MainActor
final class AppRouter: ObservableObject {
    static let shared = AppRouter()

    @Published var pending: AppRoute?
    /// Counts requests to open the morning deck; the roster pushes the page when it changes.
    @Published var briefingRequest = 0

    nonisolated static func route(for url: URL) -> AppRoute? {
        guard url.scheme?.lowercased() == "seira" else { return nil }
        switch url.host?.lowercased() {
        case "talk": return .talk(confirmed: false)
        case "new-chat": return .newChat
        case "new-task": return .newTask
        case "briefing": return .briefing
        default: return nil
        }
    }
}
