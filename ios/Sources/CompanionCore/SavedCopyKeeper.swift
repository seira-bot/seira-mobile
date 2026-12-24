import Foundation

/// What the phone showed at one moment, with the store epoch of that moment.
public struct SavedCopyMoment: Sendable {
    let state: CompanionState
    let owner: SavedCopyOwner
    let epoch: Int
    /// Rises with every moment, so a late one never replaces a newer one.
    let order: Int

    /// Nil before the computer answered, and when it did not say whose answer it gave.
    public init?(state: CompanionState, connection: Connection, epoch: Int, order: Int) {
        guard state.answered, let servedFor = state.servedFor,
              let owner = SavedCopyOwner(connection: connection, servedFor: servedFor) else { return nil }
        self.state = state
        self.owner = owner
        self.epoch = epoch
        self.order = order
    }
}

/// Keeps the saved copy of the active pairing close to what the phone shows: at once when the computer first answers
/// or when something the copy holds is gone, every ten seconds after that, and when the app leaves the screen. It
/// works away from the main actor.
public actor SavedCopyKeeper {
    public static let saveInterval: TimeInterval = 10

    private let store: SavedCopyStore
    private var held: (copy: SavedCopy, epoch: Int)?
    private var order = 0

    public init(store: SavedCopyStore) {
        self.store = store
    }

    /// The copy the phone opened from disk.
    public func opened(_ copy: SavedCopy, epoch: Int, order: Int) {
        guard order > self.order else { return }
        self.order = order
        held = (copy, epoch)
    }

    /// Saves only when there is no copy of this workspace yet, or when it holds something that is gone.
    public func check(_ moment: SavedCopyMoment) {
        guard moment.order > order else { return }
        order = moment.order
        if let current = current(for: moment), !current.hasLost(in: moment.state) { return }
        write(moment)
    }

    /// Saves what the phone showed, unless nothing changed.
    public func save(_ moment: SavedCopyMoment) {
        guard moment.order > order else { return }
        order = moment.order
        write(moment)
    }

    private func current(for moment: SavedCopyMoment) -> SavedCopy? {
        guard let held, held.epoch == moment.epoch, held.copy.owner == moment.owner else { return nil }
        return held.copy
    }

    private func write(_ moment: SavedCopyMoment) {
        let state = moment.state
        var copy = SavedCopy(state: state, owner: moment.owner, savedAt: Int64(Date().timeIntervalSince1970 * 1000))
        let earlier = current(for: moment)
        // The list moves on while the open chat still loads. The chat saved before stays, if it still exists.
        if copy.chat == nil, let chat = earlier?.chat, SavedCopy.hasChat(chat.threadId, in: state),
           !state.hasLoadedPage(forThread: chat.threadId) {
            copy.chat = chat
        }
        if var same = earlier {
            same.savedAt = copy.savedAt
            if same == copy { return }
        }
        if store.save(copy, epoch: moment.epoch) { held = (copy, moment.epoch) }
    }
}
