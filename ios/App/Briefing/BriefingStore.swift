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
    /// The brief binding the shown deck came from. Actions take their binding from here.
    @Published private(set) var shownFor: BriefBinding?

    private var session: Session?
    private var statusWatch: AnyCancellable?
    private var runtimeWatch: AnyCancellable?
    private var lifecycle = PresenceLifecycle()
    private var shelf = BriefingShelf()
    private var reporter: PresenceReporter?
    private let notifier = MorningNotifier()

    func attach(to session: Session) {
        guard self.session !== session else { return }
        self.session = session
        reporter = PresenceReporter(
            isServing: { binding in await session.isServing(binding) },
            isWanted: { [weak self] state in await self?.lifecycle.isWanted(state) ?? false },
            send: { state, binding in try await session.sendPresence(state, for: binding) }
        )
        statusWatch = session.$status.removeDuplicates().sink { [weak self] status in
            Task { @MainActor [weak self] in await self?.statusChanged(status) }
        }
        runtimeWatch = session.$runtimeGeneration.removeDuplicates().sink { [weak self] _ in
            Task { @MainActor [weak self] in self?.dropIfRetired() }
        }
    }

    private func statusChanged(_ status: Session.Status) async {
        switch status {
        case .unpaired, .unauthorized:
            clear()
        case .live:
            await refresh()
            if let state = lifecycle.pingOnLive() { reportPresence(state) }
        default:
            dropIfRetired()
        }
    }

    private func dropIfRetired() {
        guard let session else { return }
        if shelf.clearIfRetired(current: session.accessBinding()) { sync() }
    }

    func refresh() async {
        guard let session else { return }
        guard let access = session.accessBinding() else { return clear() }
        dropIfRetired()
        await reread(shelf.begin(access))
    }

    private func reread(_ started: BriefBinding) async {
        guard let session, case let .success(fresh) = await session.loadBriefing(for: started.access) else { return }
        if shelf.show(fresh, for: started, current: session.accessBinding()) { sync() }
    }

    /// Sends `action` for `cardId` for the deck that `binding` came with. A binding that is no longer served is
    /// refused before anything is sent. An answer that says the action did not happen, or that arrives after the
    /// binding ended, is a failure and changes nothing.
    func perform(_ cardId: String, _ action: BriefingAction, for binding: BriefBinding) async -> Result<BriefingActionAnswer, Error> {
        guard let session, shelf.serves(binding, current: session.accessBinding()) else {
            return .failure(BriefingActionNotDone())
        }
        let result = await session.briefingAction(for: binding.access, cardId: cardId, action: action)
        guard case let .success(answer) = result else {
            if case .failure(let error) = result, error is BriefingRefused,
               shelf.refuse(binding, current: session.accessBinding()) {
                sync()
            }
            return result
        }
        switch shelf.settle(answer, action: action, cardId: cardId, for: binding, current: session.accessBinding()) {
        case .applied:
            sync()
        case .reread:
            await reread(binding)
        case .rejected:
            return .failure(BriefingActionNotDone())
        }
        return result
    }

    /// True while `binding` is still the one the app serves.
    func serves(_ binding: BriefBinding) -> Bool {
        shelf.serves(binding, current: session?.accessBinding())
    }

    func sceneBecameActive() {
        reportPresence(lifecycle.sceneBecameActive())
        Task { [weak self] in await self?.refresh() }
    }

    func sceneLeft() {
        reportPresence(lifecycle.sceneLeft())
    }

    private func reportPresence(_ state: PresenceState) {
        guard let reporter else { return }
        let ticket = reporter.ticket(state, for: session?.accessBinding())
        Task { await reporter.deliver(ticket) }
    }

    private func clear() {
        shelf.clear()
        sync()
    }

    private func sync() {
        view = shelf.view
        shownFor = shelf.shownFor
        guard view != nil else { return notifier.withdraw() }
        notifier.plan(at: BriefingRules.notifyAt(view, now: Date()), generation: shelf.generation)
    }
}

/// One local notification for the next morning brief. A new plan replaces the old one.
struct MorningNotifier {
    static let identifier = "bot.seira.companion.morning-briefing"
    static let routeKey = "seira.route"
    static let routeValue = "briefing"
    static let generationKey = "seira.briefing-generation"
    private static let plannedKey = "seira.briefing-planned-generation"

    func plan(at date: Date?, generation: Int) {
        let center = UNUserNotificationCenter.current()
        center.removePendingNotificationRequests(withIdentifiers: [Self.identifier])
        guard let date else {
            UserDefaults.standard.removeObject(forKey: Self.plannedKey)
            return
        }
        UserDefaults.standard.set(generation, forKey: Self.plannedKey)
        let content = UNMutableNotificationContent()
        content.title = String(localized: "Your morning is ready")
        content.body = String(localized: "Open it to go through what needs you.")
        content.sound = .default
        content.userInfo = [Self.routeKey: Self.routeValue, Self.generationKey: generation]
        let parts = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute, .second], from: date)
        let trigger = UNCalendarNotificationTrigger(dateMatching: parts, repeats: false)
        center.add(UNNotificationRequest(identifier: Self.identifier, content: content, trigger: trigger))
    }

    /// Ends the plan and takes down a reminder that is pending or already delivered.
    func withdraw() {
        let center = UNUserNotificationCenter.current()
        UserDefaults.standard.removeObject(forKey: Self.plannedKey)
        center.removePendingNotificationRequests(withIdentifiers: [Self.identifier])
        center.removeDeliveredNotifications(withIdentifiers: [Self.identifier])
    }

    /// True while the reminder with `userInfo` belongs to the plan that is current now.
    static func isCurrent(_ userInfo: [AnyHashable: Any]) -> Bool {
        BriefingRules.shouldDeliver(
            planned: UserDefaults.standard.object(forKey: plannedKey) as? Int,
            carried: userInfo[generationKey] as? Int
        )
    }
}
