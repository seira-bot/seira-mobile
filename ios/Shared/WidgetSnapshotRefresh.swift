// The refresh of the widgets that follows a landed answer.
//
// A widget answer runs in the extension process, which has no Session to
// lean on — only the pairing metadata in the App Group and the token in
// the shared keychain. So the intent brings a miniature of the app's cold
// hydration: read the fleet through `ShortLivedComputer`, fold it
// exactly as a launch would, and publish the snapshot the same way the
// app's bridge does. A refresh that cannot
// reach the computer is never an error to surface — the widget keeps the
// snapshot it already has, minus the row the answer removed.
import CompanionCore
import Foundation
import WidgetKit

extension WidgetSnapshotStore {
    /// The store over the App Group container the app publishes into, or
    /// nil when the group is unavailable (an unsigned preview). Every
    /// reader and writer in the extension goes through this one door.
    static func makeAppGroupStore() -> WidgetSnapshotStore? {
        FileManager.default.containerURL(
            forSecurityApplicationGroupIdentifier: SeiraSharedConfiguration.appGroupIdentifier
        ).map { WidgetSnapshotStore(directory: $0) }
    }
}

/// Pulls the fleet fresh and republishes the snapshot — for the moment a
/// widget answer has just landed and the file on disk no longer matches
/// the world. Best effort by design: the caller has already removed the
/// answered row locally, so a refresh that fails anywhere simply leaves
/// that truthfully-older snapshot standing.
enum WidgetSnapshotRefresh {
    static func refresh(connection: Connection, token: String, store: WidgetSnapshotStore?) async {
        let computer = await ShortLivedComputer(
            connection: connection, token: token, refusals: SeiraSharedConnectionStore.refusedComputers
        )
        await refresh(from: computer, connectionID: connection.id, store: store)
        await computer.close()
    }

    /// Reads through `computer`, which stays open.
    static func refresh(from computer: ShortLivedComputer, connectionID: String, store: WidgetSnapshotStore?) async {
        guard let store else { return }
        guard
            let pulled = try? await computer.perform(
                operation: { client in try await client.fleetForHydration(messages: 50) }
            )
        else { return }
        var state = CompanionState()
        state.hydrate(pulled.fleet, waitingThreads: pulled.waitingThreads)
        let pulledRoutines = try? await computer.perform(
            operation: { client in try await client.routines().routines }
        )
        // Seed the elapsed clock from the snapshot being replaced, so a
        // refresh never resets a working bot's timer to now.
        let previous = store.read()
        var sinceClock = WidgetSinceClock(seed: previous)
        // The extension cannot see the app's Activity setting; the snapshot
        // the app last wrote carries it, so a refresh folds the same way.
        // Routines and prompts the pull cannot refresh stay as the app wrote them.
        let now = Date()
        let routines: [WidgetRoutine]?
        let routinesLeftToday: Int?
        if let pulledRoutines {
            let all = WidgetRoutine.next(from: pulledRoutines, bots: state.bots, now: now, limit: .max)
            routines = WidgetRoutine.kept(all, now: now)
            routinesLeftToday = WidgetRoutine.leftToday(in: all, now: now)
        } else {
            let held = previous?.connectionID == connectionID ? previous : nil
            routines = (held?.routines).map { WidgetRoutine.kept($0, now: now) }
            routinesLeftToday = held?.countedRoutinesLeftToday(at: now)
        }
        var snapshot = state.widgetSnapshot(
            connectionID: connectionID,
            detail: previous?.detail ?? .phoneDefault,
            now: now,
            routines: routines,
            prompts: previous?.prompts,
            routinesLeftToday: routinesLeftToday
        ) { chat in
            CharacterMood.forChat(chat, in: state).rawValue
        } since: { update in
            sinceClock.stamp(for: update.chat, kind: update.kind)
        }
        snapshot.lastAction = previous?.lastAction
        try? store.write(snapshot)
        WidgetCenter.shared.reloadAllTimelines()
    }
}
