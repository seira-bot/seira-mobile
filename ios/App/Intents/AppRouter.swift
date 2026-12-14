import CompanionCore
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

    private let now: () -> ContinuousClock.Instant
    private var talkAccess: AccessBinding?
    private var autoStartDeadline: ContinuousClock.Instant?

    init(now: @escaping () -> ContinuousClock.Instant = { ContinuousClock().now }) {
        self.now = now
    }

    @Published var pending: AppRoute? {
        didSet {
            talkAccess = nil
            autoStartDeadline = pending == .talk(confirmed: true) ? now().advanced(by: .seconds(30)) : nil
        }
    }

    /// Counts requests to open the morning deck; the roster pushes the page when it changes.
    @Published var briefingRequest = 0

    func cancelPendingTalk() {
        if case .talk = pending { pending = nil }
    }

    func takePendingTalk(status: Session.Status, access: AccessBinding?, active: Bool) -> AppRoute? {
        guard case .talk(let confirmed) = pending else { return nil }
        guard let access, talkAccess == nil || talkAccess == access else {
            pending = nil
            return nil
        }
        talkAccess = access
        if case .offline = status { autoStartDeadline = nil }
        guard active, status == .live else { return nil }

        // Only a recent intent on the same uninterrupted connection can start a call without another tap.
        let fresh = autoStartDeadline.map { now() < $0 } ?? false
        pending = nil
        return .talk(confirmed: confirmed && fresh)
    }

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
