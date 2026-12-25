import CompanionCore
import SwiftUI

/// The desktop's "You and your bots" settings, to read. The computer is the
/// only place that changes them.
struct YouAndBotsView: View {
    @EnvironmentObject private var session: Session
    @State private var loaded: Loaded?
    @State private var failed = false

    private struct Loaded {
        let connectionId: String?
        let config: ConfigStatus
    }

    private struct Request: Equatable {
        let connectionId: String?
        let live: Bool
    }

    private var request: Request {
        Request(connectionId: session.connection?.id, live: session.status == .live)
    }

    private var settings: YouAndBotsSettings? {
        guard let loaded, loaded.connectionId == session.connection?.id else { return nil }
        return YouAndBotsSettings(config: loaded.config, canAdminister: session.canAdminister)
    }

    var body: some View {
        List {
            if let settings {
                YouAndBotsRows(settings: settings)
            } else if failed {
                Section {
                    Label("These settings could not be loaded.", systemImage: "exclamationmark.triangle")
                        .foregroundStyle(Color.seiraWarningText)
                    Button("Try again") { Task { await load() } }
                }
            } else {
                Section { HStack { Spacer(); ProgressView(); Spacer() } }
            }
        }
        .navigationTitle("You and your bots")
        .seiraPageChrome()
        .task(id: request) { await load() }
    }

    private func load() async {
        failed = false
        let connectionId = session.connection?.id
        let config = await session.configStatus()
        guard !Task.isCancelled, connectionId == session.connection?.id else { return }
        if let config {
            loaded = Loaded(connectionId: connectionId, config: config)
        } else {
            failed = true
        }
    }
}

private struct YouAndBotsRows: View {
    let settings: YouAndBotsSettings

    private var hasLimits: Bool {
        settings.groupTurnMinutes != nil || settings.toolTimeMinutes != nil
            || settings.botMemory != nil || settings.parallelThreads != nil
    }

    var body: some View {
        Section {
            if let name = settings.name {
                ReadOnlySettingRow(title: "Your name", value: Text(verbatim: name))
            }
        } header: {
            if settings.name != nil { Text("About you") }
        } footer: {
            Text("These are changed on the computer.")
        }
        if let effort = settings.newBotEffort {
            Section("New bots") {
                ReadOnlySettingRow(title: "Effort for new bots", value: Text(effort.label))
            }
        }
        if hasLimits {
            Section("Limits") { limitRows }
        }
    }

    @ViewBuilder private var limitRows: some View {
        if let minutes = settings.groupTurnMinutes {
            ReadOnlySettingRow(title: "Stop a group turn after", value: Text("\(minutes) minutes"))
        }
        if let minutes = settings.toolTimeMinutes {
            ReadOnlySettingRow(title: "Tool time limit", value: Text("\(minutes) minutes"))
        }
        if let memory = settings.botMemory {
            ReadOnlySettingRow(title: "Memory for bots", value: memoryText(memory))
        }
        if let threads = settings.parallelThreads {
            ReadOnlySettingRow(title: "Parallel threads", value: Text(verbatim: String(threads)))
        }
    }

    private func memoryText(_ limit: BotMemoryLimit) -> Text {
        switch limit {
        case let .fixed(gb): return Text("\(gb) GB")
        case let .auto(gb): return Text("Auto (\(gb) GB)")
        }
    }
}

private extension NewBotEffort {
    var label: LocalizedStringKey {
        switch self {
        case .providerDefault: return "Provider default"
        case .noEffort: return "None"
        case .low: return "Low"
        case .medium: return "Medium"
        case .high: return "High"
        case .xhigh: return "X-High"
        case .max: return "Max"
        }
    }
}
