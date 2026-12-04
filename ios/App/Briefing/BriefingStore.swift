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
    private var runtimeWatch: AnyCancellable?
    private var foreground = false
    private var shelf = BriefingShelf()
    private var reporter: PresenceReporter?
    private let notifier = MorningNotifier()

    func attach(to session: Session) {
        guard self.session !== session else { return }
        self.session = session
        reporter = PresenceReporter(
            isCurrent: { binding in await session.isCurrent(binding) },
            send: { state, binding in try await session.sendPresence(state, for: binding) }
        )
        statusWatch = session.$status.removeDuplicates().sink { [weak self] status in
            Task { @MainActor [weak self] in await self?.statusChanged(status) }
        }
        runtimeWatch = session.$runtimeGeneration.removeDuplicates().sink { [weak self] _ in
            Task { @MainActor [weak self] in self?.runtimeChanged() }
        }
    }

    private func statusChanged(_ status: Session.Status) async {
        switch status {
        case .unpaired, .unauthorized:
            clear()
        case .live:
            await refresh()
            if foreground { reportPresence(.active) }
        default:
            break
        }
    }

    private func runtimeChanged() {
        guard let session else { return }
        if shelf.clearIfRetired(current: session.currentRuntimeBinding()) { sync() }
    }

    func refresh() async {
        guard let session else { return }
        let binding = session.currentRuntimeBinding()
        guard binding.connectionID != nil else { return clear() }
        guard case let .success(fresh) = await session.loadBriefing() else { return }
        if shelf.show(fresh, for: binding, current: session.currentRuntimeBinding()) { sync() }
    }

    /// Sends `action` for `cardId`. The deck becomes the one the computer answers with, or loses the card.
    /// An answer that says the action did not happen, or that comes from a retired runtime, is a failure
    /// and changes nothing.
    func perform(_ cardId: String, _ action: BriefingAction) async -> Result<BriefingActionAnswer, Error> {
        guard let session else { return .failure(APIError.transport("This computer is offline.")) }
        let binding = session.currentRuntimeBinding()
        guard binding.connectionID != nil else { return .failure(APIError.transport("This computer is offline.")) }
        let result = await session.briefingAction(cardId: cardId, action: action)
        guard case let .success(answer) = result else { return result }
        switch shelf.settle(answer, action: action, cardId: cardId, for: binding, current: session.currentRuntimeBinding()) {
        case .applied:
            sync()
        case .reread:
            await refresh()
        case .rejected:
            return .failure(BriefingActionNotDone())
        }
        return result
    }

    func sceneBecameActive() {
        foreground = true
        Task { [weak self] in
            await self?.refresh()
            self?.reportPresence(.active)
        }
    }

    func sceneLeft() {
        foreground = false
        reportPresence(.away)
    }

    private func reportPresence(_ state: PresenceState) {
        guard let session, let reporter else { return }
        let binding = session.currentRuntimeBinding()
        guard binding.connectionID != nil else { return }
        let ticket = reporter.ticket(state, for: binding)
        Task { await reporter.deliver(ticket) }
    }

    private func clear() {
        shelf.clear()
        sync()
    }

    private func sync() {
        view = shelf.view
        notifier.plan(at: BriefingRules.notifyAt(view, now: Date()))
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
