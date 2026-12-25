// The widget buttons that act without opening the app: send a saved prompt, run a routine now.
//
// Like the answer button, each runs in the widget extension. It resolves the pairing and its token,
// makes one request, and writes the result into the snapshot, so the widget can say "Sent" or
// "Could not send" and keep a way to open the chat.
import AppIntents
import CompanionCore
import Foundation
import WidgetKit

/// The pairing a widget action needs, resolved from what the app shares.
struct WidgetActionContext {
    let store: WidgetSnapshotStore
    let snapshot: WidgetSnapshot
    let connection: Connection
    let token: String

    static func load() -> WidgetActionContext? {
        guard
            let store = WidgetSnapshotStore.makeAppGroupStore(),
            let snapshot = store.read(),
            let connection = SeiraSharedConnectionStore.loadRegistry().connection(id: snapshot.connectionID),
            let token = try? SeiraSharedKeychain.token(for: connection.id)
        else { return nil }
        return WidgetActionContext(store: store, snapshot: snapshot, connection: connection, token: token)
    }
}

enum WidgetActionOutcome {
    /// Writes the result into the snapshot and redraws the widgets. Without a snapshot there is no widget to tell.
    static func record(_ kind: WidgetActionResult.Kind, threadId: String?) {
        guard let store = WidgetSnapshotStore.makeAppGroupStore(), var snapshot = store.read() else { return }
        snapshot.lastAction = WidgetActionResult(kind: kind, threadId: threadId)
        try? store.write(snapshot)
        WidgetCenter.shared.reloadAllTimelines()
    }
}

/// A prompt chip of the Quick task widget: send that text to the bot that got it before.
struct QuickTaskSendIntent: AppIntent {
    static var title: LocalizedStringResource = "Send task"
    static var isDiscoverable = false
    /// Security: StandBy shows widgets on a locked phone, and this starts work on the computer.
    static var authenticationPolicy: IntentAuthenticationPolicy = .requiresAuthentication

    @Parameter(title: "Text") var text: String
    @Parameter(title: "Bot") var botId: String

    init() {}

    init(text: String, botId: String) {
        self.text = text
        self.botId = botId
    }

    func perform() async throws -> some IntentResult {
        let message = text
        let bot = botId
        guard let context = WidgetActionContext.load() else {
            WidgetActionOutcome.record(.couldNotSend, threadId: nil)
            return .result()
        }
        let threadId = context.snapshot.prompts?.first { $0.botId == bot }?.threadId
        let computer = await ShortLivedComputer(
            connection: context.connection, token: context.token,
            refusals: SeiraSharedConnectionStore.refusedComputers
        )
        do {
            // A send is consumed on first delivery, so it replays onto another route only
            // when the failure proves the request never left the phone.
            _ = try await computer.perform(replay: .onlyWhenUndelivered) { client in
                try await client.send(text: message, toBot: bot)
            }
        } catch {
            WidgetActionOutcome.record(.couldNotSend, threadId: threadId)
            await computer.close()
            return .result()
        }
        WidgetActionOutcome.record(.sent, threadId: threadId)
        await computer.close()
        return .result()
    }
}

/// Run now of the Routines widget.
struct RoutineRunNowIntent: AppIntent {
    static var title: LocalizedStringResource = "Run routine now"
    static var isDiscoverable = false
    /// Security: StandBy shows widgets on a locked phone, and this starts work on the computer.
    static var authenticationPolicy: IntentAuthenticationPolicy = .requiresAuthentication

    @Parameter(title: "Routine") var routineId: String

    init() {}

    init(routineId: String) {
        self.routineId = routineId
    }

    func perform() async throws -> some IntentResult {
        let id = routineId
        guard let context = WidgetActionContext.load() else {
            WidgetActionOutcome.record(.couldNotSend, threadId: nil)
            return .result()
        }
        let threadId = context.snapshot.routines?.first { $0.id == id }?.threadId
        let computer = await ShortLivedComputer(
            connection: context.connection, token: context.token,
            refusals: SeiraSharedConnectionStore.refusedComputers
        )
        do {
            _ = try await computer.perform(replay: .onlyWhenUndelivered) { client in
                try await client.runRoutine(id: id)
            }
        } catch {
            WidgetActionOutcome.record(.couldNotSend, threadId: threadId)
            await computer.close()
            return .result()
        }
        WidgetActionOutcome.record(.started, threadId: threadId)
        await WidgetSnapshotRefresh.refresh(
            from: computer, connectionID: context.connection.id, store: context.store
        )
        await computer.close()
        return .result()
    }
}
