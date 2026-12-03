import Combine
import CompanionCore
import Foundation
import SwiftUI
import UserNotifications

/// Keeps the deck the computer sent and plans the morning notification from it.
/// A nil `view` means the computer has no deck for this phone, so the entry stays hidden.
@MainActor
final class BriefingStore: ObservableObject {
    @Published private(set) var view: BriefingView?

    private var session: Session?
    private var statusWatch: AnyCancellable?
    private var foreground = false
    private let notifier = MorningNotifier()

    func attach(to session: Session) {
        guard self.session !== session else { return }
        self.session = session
        statusWatch = session.$status.removeDuplicates().sink { [weak self] status in
            Task { @MainActor [weak self] in await self?.statusChanged(status) }
        }
    }

    private func statusChanged(_ status: Session.Status) async {
        switch status {
        case .unpaired:
            publish(nil)
        case .live:
            await refresh()
            if foreground { await reportPresence(.active) }
        default:
            break
        }
    }

    func refresh() async {
        guard let session else { return }
        if case let .success(fresh) = await session.loadBriefing() { publish(fresh) }
    }

    /// Sends `action` for `cardId`. The deck becomes the one the computer answers with, or loses the card.
    func perform(_ cardId: String, _ action: BriefingAction) async -> Result<BriefingActionAnswer, Error> {
        guard let session else { return .failure(APIError.transport("This computer is offline.")) }
        let result = await session.briefingAction(cardId: cardId, action: action)
        if case let .success(answer) = result {
            if let next = answer.view {
                publish(next)
            } else if action == .undo {
                await refresh()
            } else if let current = view {
                publish(current.without(cardId))
            }
        }
        return result
    }

    func sceneBecameActive() {
        foreground = true
        Task { [weak self] in
            await self?.refresh()
            await self?.reportPresence(.active)
        }
    }

    func sceneLeft() {
        foreground = false
        Task { [weak self] in await self?.reportPresence(.away) }
    }

    private func reportPresence(_ state: PresenceState) async {
        guard let session else { return }
        let reporter = PresenceReporter { try await session.sendPresence($0) }
        switch state {
        case .active: await reporter.foreground()
        case .away: await reporter.background()
        }
    }

    private func publish(_ next: BriefingView?) {
        view = next
        notifier.plan(at: BriefingRules.notifyAt(next, now: Date()))
    }
}

/// One local notification for the next morning brief. A new plan replaces the old one.
struct MorningNotifier {
    static let identifier = "bot.seira.companion.morning-briefing"
    static let routeKey = "seira.route"
    static let routeValue = "briefing"

    func plan(at date: Date?) {
        let center = UNUserNotificationCenter.current()
        center.removePendingNotificationRequests(withIdentifiers: [Self.identifier])
        guard let date else { return }
        let content = UNMutableNotificationContent()
        content.title = String(localized: "Your morning is ready")
        content.body = String(localized: "Open it to go through what needs you.")
        content.sound = .default
        content.userInfo = [Self.routeKey: Self.routeValue]
        let parts = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute, .second], from: date)
        let trigger = UNCalendarNotificationTrigger(dateMatching: parts, repeats: false)
        center.add(UNNotificationRequest(identifier: Self.identifier, content: content, trigger: trigger))
    }
}
