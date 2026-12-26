import CompanionCore
import SwiftUI

/// The desktop's Data page, to read only: the computer changes these settings. As on the desktop, only an
/// owner or an admin has it, and only in Advanced mode.
struct DataSettingsView: View {
    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @AppStorage(PrefKey.advancedMode) private var advancedMode = false
    @State private var loaded: Loaded?
    @State private var failed = false
    @State private var attempt = 0
    @State private var space: LoadedSpace?
    @State private var spaceAttempt = 0

    private struct LoadedSpace {
        let connectionId: String
        let load: Session.StorageLoad
    }

    private struct SpaceRequest: Equatable {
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
    private var spaceRequest: SpaceRequest {
        SpaceRequest(
            connectionId: allowed && settings != nil ? session.connection?.id : nil,
            live: session.status == .live,
            attempt: spaceAttempt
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
