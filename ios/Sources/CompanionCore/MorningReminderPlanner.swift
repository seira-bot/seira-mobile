import Foundation

/// The part of the system notification center that the morning reminder needs.
public protocol MorningNotificationCenter: Sendable {
    func pendingIdentifiers(_ completion: @escaping @Sendable ([String]) -> Void)
    func deliveredIdentifiers(_ completion: @escaping @Sendable ([String]) -> Void)
    func removePending(_ identifiers: [String])
    func removeDelivered(_ identifiers: [String])
    func add(identifier: String, planId: String, at date: Date, completion: @escaping @Sendable () -> Void)
}

/// Plans and takes down the morning reminder. The app is open when it plans, so a new plan replaces every
/// other morning reminder, a delivered one included. A delivered reminder of the current plan stays until
/// `withdraw`.
public final class MorningReminderPlanner: @unchecked Sendable {
    private let ledger: MorningPlanLedger
    private let center: MorningNotificationCenter
    private let lock = NSLock()
    private var scheduled: String?

    public init(ledger: MorningPlanLedger, center: MorningNotificationCenter) {
        self.ledger = ledger
        self.center = center
    }

    /// True while `carried` is the id of the plan that is current now.
    public func isCurrent(_ carried: String?) -> Bool { ledger.isCurrent(carried) }

    /// Plans the reminder for `date`. With no date, takes down every pending morning request and keeps the id
    /// of the current plan, so a reminder that was already delivered stays allowed.
    public func plan(at date: Date?) {
        guard let date else {
            setScheduled(nil)
            if let current = ledger.current {
                center.removePending([MorningReminders.identifier(planId: current)])
            }
            center.removePending([MorningReminders.identifierPrefix])
            sweep(delivered: false)
            return
        }
        let started = ledger.begin()
        let id = started.id
        let request = MorningReminders.identifier(planId: id)
        setScheduled(id)
        if let retired = started.retired {
            center.removePending([MorningReminders.identifier(planId: retired)])
        }
        center.add(identifier: request, planId: id, at: date) { [self] in
            if !isWanted(id) {
                center.removePending([request])
                center.removeDelivered([request])
            }
            sweep(delivered: true)
        }
    }

    /// Ends the plan and takes down every morning reminder, pending or already delivered. The delivered list is
    /// read after the pending removal, so a request that fires in between is still found.
    public func withdraw() {
        let retired = ledger.end()
        setScheduled(nil)
        var known = [MorningReminders.identifierPrefix]
        if let retired { known.append(MorningReminders.identifier(planId: retired)) }
        center.removePending(known)
        center.removeDelivered(known)
        sweep(delivered: true)
    }

    private func sweep(delivered: Bool) {
        center.pendingIdentifiers { [self] pending in
            center.removePending(MorningReminders.stale(pending, keep: scheduledRequest()))
            guard delivered else { return }
            center.deliveredIdentifiers { [self] shown in
                center.removeDelivered(MorningReminders.stale(shown, keep: ledger.current.map { MorningReminders.identifier(planId: $0) }))
            }
        }
    }

    private func isWanted(_ id: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return scheduled == id && ledger.isCurrent(id)
    }

    private func setScheduled(_ id: String?) {
        lock.lock()
        scheduled = id
        lock.unlock()
    }

    private func scheduledRequest() -> String? {
        lock.lock()
        defer { lock.unlock() }
        return scheduled.map { MorningReminders.identifier(planId: $0) }
    }
}
