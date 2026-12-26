import CompanionCore
import SwiftUI

/// The desktop's Data page: the computer changes these settings, and a phone can only restore from the Trash.
/// As on the desktop, only an owner or an admin has it, and only in Advanced mode.
struct DataSettingsView: View {
    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @AppStorage(PrefKey.advancedMode) private var advancedMode = false
    @State private var loaded: Loaded?
    @State private var failed = false
    @State private var attempt = 0
    @State private var space: LoadedSpace?
    @State private var spaceAttempt = 0
    @State private var trash: LoadedTrash?
    @State private var trashAttempt = 0
    @State private var restoring: TrashedThread?

    private struct LoadedTrash {
        let connectionId: String
        let load: Session.TrashLoad
        var refused = false
    }

    private struct LoadedSpace {
        let connectionId: String
        let load: Session.StorageLoad
    }

    /// A part of the page that loads after the settings, on its own.
    private struct PartRequest: Equatable {
        let connectionId: String?
        let live: Bool
        let attempt: Int
    }

    private struct Loaded {
        let connectionId: String
        let settings: DataSettings
    }

    private struct Request: Equatable {
        let connectionId: String?
        let live: Bool
        let attempt: Int
    }

    private var allowed: Bool { advancedMode && session.canAdminister }

    private var request: Request {
        Request(connectionId: session.connection?.id, live: session.status == .live, attempt: attempt)
    }

    private var settings: DataSettings? {
        loaded?.connectionId == session.connection?.id ? loaded?.settings : nil
    }

    private var currentSpace: Session.StorageLoad? {
        space?.connectionId == session.connection?.id ? space?.load : nil
    }

    /// Measuring can take a while on a large computer, so it starts after the settings and never holds them back.
    private var spaceRequest: PartRequest { partRequest(attempt: spaceAttempt) }

    private var trashRequest: PartRequest { partRequest(attempt: trashAttempt) }

    private var currentTrash: LoadedTrash? {
        trash?.connectionId == session.connection?.id ? trash : nil
    }

    private func partRequest(attempt: Int) -> PartRequest {
        PartRequest(
            connectionId: allowed && settings != nil ? session.connection?.id : nil,
            live: session.status == .live,
            attempt: attempt
        )
    }

    var body: some View {
        List {
            if allowed { content }
        }
        .navigationTitle("Data")
        .seiraPageChrome()
        .task(id: request) { await load() }
        .task(id: spaceRequest) { await loadSpace(of: spaceRequest.connectionId) }
        .task(id: trashRequest) { await loadTrash(of: trashRequest.connectionId) }
        .task(id: allowed) { if !allowed { dismiss() } }
    }

    @ViewBuilder private var content: some View {
        if failed {
            Section {
                Label("These settings could not be loaded.", systemImage: "exclamationmark.triangle")
                    .foregroundStyle(Color.seiraWarningText)
                Button("Try again") { attempt += 1 }
            }
        } else if let settings {
            if settings.isEmpty {
                Section {
                    Text("This computer does not send these settings. Update Seira on the computer to see them.")
                }
            } else {
                DataSettingsRows(settings: settings)
            }
            TrashRows(
                load: currentTrash?.load,
                refused: currentTrash?.refused == true,
                busy: restoring != nil,
                retry: { trashAttempt += 1 },
                restore: { thread in Task { await restore(thread) } }
            )
            BotSpaceRows(load: currentSpace) { spaceAttempt += 1 }
        } else {
            Section { HStack { Spacer(); ProgressView(); Spacer() } }
        }
    }

    private func load() async {
        failed = false
        let connectionId = session.connection?.id
        let config = await session.configStatus()
        guard !Task.isCancelled, connectionId == session.connection?.id else { return }
        if let config, let connectionId {
            loaded = Loaded(connectionId: connectionId, settings: DataSettings(config))
        } else {
            failed = true
        }
    }

    private func loadSpace(of connectionId: String?) async {
        guard let connectionId, connectionId == session.connection?.id else { return }
        if let known = currentSpace, known != .failed { return }
        space = nil
        let load = await session.loadStorageReport()
        guard !Task.isCancelled, connectionId == session.connection?.id else { return }
        space = LoadedSpace(connectionId: connectionId, load: load)
    }

    private func loadTrash(of connectionId: String?) async {
        guard let connectionId, connectionId == session.connection?.id else { return }
        if let known = currentTrash?.load, known != .failed { return }
        trash = nil
        let load = await session.loadTrash()
        guard !Task.isCancelled, connectionId == session.connection?.id else { return }
        trash = LoadedTrash(connectionId: connectionId, load: load)
    }

    private func restore(_ thread: TrashedThread) async {
        guard restoring == nil, let shown = currentTrash, case let .threads(threads) = shown.load else { return }
        let connectionId = shown.connectionId
        restoring = thread
        defer { restoring = nil }
        trash?.refused = false
        let result = await session.restoreFromTrash(thread)
        guard connectionId == session.connection?.id else { return }
        if result == .restored {
            trash = LoadedTrash(connectionId: connectionId, load: .threads(threads.filter { $0 != thread }))
            return
        }
        let fresh = await session.loadTrash()
        guard connectionId == session.connection?.id else { return }
        guard case let .threads(left) = fresh else {
            trash = LoadedTrash(connectionId: connectionId, load: shown.load, refused: true)
            return
        }
        // The answer of a restore can be lost after the computer did it.
        let gone = !left.contains { $0.threadId == thread.threadId }
        trash = LoadedTrash(connectionId: connectionId, load: fresh, refused: result == .refused || !gone)
    }
}

/// The deleted conversations, each with a way back. Deleting one for good stays on the computer. It is above the space
/// of the bots, whose late answer would move a button that the person is about to tap. `load` is nil while it loads.
private struct TrashRows: View {
    let load: Session.TrashLoad?
    let refused: Bool
    let busy: Bool
    let retry: () -> Void
    let restore: (TrashedThread) -> Void

    var body: some View {
        switch load {
        case .unavailable?:
            EmptyView()
        case let .threads(threads)?:
            Section {
                if threads.isEmpty { Text("Nothing in the Trash.").foregroundStyle(Color.seiraInk2) }
                ForEach(threads) { thread in
                    TrashRow(thread: thread, busy: busy) { restore(thread) }
                }
                if refused {
                    Label("That didn't work. Try again.", systemImage: "exclamationmark.triangle")
                        .foregroundStyle(Color.seiraWarningText)
                }
            } header: {
                Text("Trash")
            } footer: {
                Text("Deleted conversations stay here for 30 days, then they are deleted for good. To delete one now, use the computer.")
            }
        case .failed?:
            Section("Trash") {
                Label("Couldn't load the Trash.", systemImage: "exclamationmark.triangle")
                    .foregroundStyle(Color.seiraWarningText)
                Button("Try again", action: retry)
            }
        case nil:
            Section("Trash") { Text("Loading…").foregroundStyle(Color.seiraInk2) }
        }
    }
}

private struct TrashRow: View {
    let thread: TrashedThread
    let busy: Bool
    let restore: () -> Void

    private var title: Text {
        thread.title.map { Text(verbatim: $0) } ?? Text("Untitled conversation")
    }

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                title
                Text(verbatim: thread.ownerName).font(.footnote).foregroundStyle(Color.seiraInk2)
                Text("Deleted for good in \(thread.daysLeft(now: Date())) days")
                    .font(.footnote)
                    .foregroundStyle(Color.seiraInk2)
            }
            .accessibilityElement(children: .combine)
            Spacer(minLength: 0)
            Button("Restore", action: restore)
                .buttonStyle(.bordered)
                .disabled(busy)
                .accessibilityLabel(Text("Restore \(title)"))
        }
    }
}

/// What each bot uses, below the settings so that a late answer moves none of them. `load` is nil while the computer
/// measures.
private struct BotSpaceRows: View {
    let load: Session.StorageLoad?
    let retry: () -> Void
    @Environment(\.locale) private var locale

    var body: some View {
        switch load {
        case .unavailable?:
            EmptyView()
        case let .report(report)?:
            Section {
                ForEach(Array(report.bots.enumerated()), id: \.offset) { _, bot in
                    LabeledContent {
                        size(bot.bytes)
                    } label: {
                        Text(verbatim: bot.name)
                    }
                }
                if let bytes = report.updates {
                    ReadOnlySettingRow(title: "Old update downloads", value: size(bytes))
                }
                if let bytes = report.temporary {
                    ReadOnlySettingRow(title: "Temporary files", value: size(bytes))
                }
            } header: {
                Text("Space used by bots")
            } footer: {
                Text("Clear history and free up space on the computer.")
            }
        case .failed?:
            Section("Space used by bots") {
                Label("The space could not be measured.", systemImage: "exclamationmark.triangle")
                    .foregroundStyle(Color.seiraWarningText)
                Button("Try again", action: retry)
            }
        case nil:
            Section("Space used by bots") { Text("Measuring…").foregroundStyle(Color.seiraInk2) }
        }
    }

    private func size(_ bytes: Int) -> Text { Text(verbatim: StorageReport.size(bytes, locale: locale)) }
}

private struct DataSettingsRows: View {
    let settings: DataSettings

    var body: some View {
        Section {
            Text("These are changed on the computer.")
                .foregroundStyle(Color.seiraInk2)
                .listRowBackground(Color.clear)
        }
        if let limit = settings.oldConversations {
            // The desktop has this row in its list of the space that the bots use.
            Section {
                ReadOnlySettingRow(title: "Clear old conversations automatically", value: text(limit))
            }
        }
        if settings.oldEventLogs != nil || settings.eventLogSize != nil {
            Section("Event log cleanup") { eventLogRows }
        }
        if let days = settings.approvalDays {
            Section {
                ReadOnlySettingRow(title: "Days to keep", value: Text(verbatim: String(days)))
            } header: {
                Text("Approval history")
            } footer: {
                if settings.approvalDaysFixed { Text("This is set outside the app, so Seira can't change it.") }
            }
        }
    }

    @ViewBuilder private var eventLogRows: some View {
        if let limit = settings.oldEventLogs {
            ReadOnlySettingRow(title: "Delete old event logs", value: text(limit))
        }
        if let limit = settings.eventLogSize {
            ReadOnlySettingRow(title: "Limit each event log", value: text(limit))
        }
    }

    private func text(_ limit: DataLimit) -> Text {
        switch limit {
        case .off: return Text("Turned off")
        case let .days(days): return Text("After \(days) days")
        case let .size(mib): return Text("\(mib) MiB")
        }
    }
}
