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

    var body: some View {
        List {
            if allowed { content }
        }
        .navigationTitle("Data")
        .seiraPageChrome()
        .task(id: request) { await load() }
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
