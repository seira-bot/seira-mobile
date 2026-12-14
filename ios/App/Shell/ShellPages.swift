import CompanionCore
import SwiftUI
import UIKit

private struct ReturnToChatsKey: EnvironmentKey {
    static var defaultValue: () -> Void { {} }
}

extension EnvironmentValues {
    /// Goes back to the Chats tab, past every page pushed on top of it.
    var returnToChats: () -> Void {
        get { self[ReturnToChatsKey.self] }
        set { self[ReturnToChatsKey.self] = newValue }
    }

    /// Opens a chat on top of the current page; nil where no page stack can show one.
    var openChat: ((Chat) -> Void)? {
        get { self[OpenChatKey.self] }
        set { self[OpenChatKey.self] = newValue }
    }
}

private struct OpenChatKey: EnvironmentKey {
    static var defaultValue: ((Chat) -> Void)? { nil }
}

struct TeamMapPage: View {
    @EnvironmentObject private var session: Session
    @Environment(\.returnToChats) private var returnToChats
    @State private var map: TeamMap?
    @State private var addingDepartment = false

    var body: some View {
        let layout = TeamMapRules.layout(session.state)
        List {
            if layout.isEmpty {
                Text("No one on the team yet.").foregroundStyle(Color.seiraMut)
            }
            if let chief = layout.chief {
                Section { botRow(chief) } header: { Text("Seira") }
            }
            ForEach(layout.groups) { group in
                Section {
                    ForEach(group.bots) { botRow($0) }
                    if group.bots.isEmpty {
                        Text("No bots in this department.").font(.caption).foregroundStyle(Color.seiraMut)
                    }
                } header: {
                    if let name = group.name { Text(verbatim: name) } else { Text("Bots") }
                }
            }
            Section {
                Button {
                    Haptics.selection()
                    addingDepartment = true
                } label: {
                    Label("Add department", systemImage: "plus")
                        .frame(minHeight: 44)
                }
                .accessibilityIdentifier("add-department")
            }
        }
        .sheet(isPresented: $addingDepartment) {
            AddDepartmentSheet().environmentObject(session)
        }
        .navigationTitle("Team map")
        .seiraPageChrome()
        .navigationBarTitleDisplayMode(.inline)
        .task { map = await session.teamMap() }
        .refreshable { map = await session.teamMap() }
    }

    private func botRow(_ bot: Bot) -> some View {
        NavigationLink {
            BotProfilePage(botId: bot.id, onDeleted: returnToChats)
        } label: {
            HStack(spacing: 12) {
                SeiraAvatar(bot: bot, size: 36)
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: bot.name).font(.headline)
                    if !bot.title.isEmpty {
                        Text(verbatim: bot.title).font(.caption).foregroundStyle(.secondary)
                    }
                }
                Spacer(minLength: 0)
                statusLabel(TeamMapRules.status(map, botId: bot.id))
            }
        }
    }

    @ViewBuilder
    private func statusLabel(_ status: TeamStatus?) -> some View {
        switch status {
        case .working: Text("Working").font(.caption).foregroundStyle(Color.seiraOk)
        case .waiting: Text("Waiting").font(.caption).foregroundStyle(Color.seiraWarn)
        case nil: EmptyView()
        }
    }
}

struct DepartmentMemoryPage: View {
    @EnvironmentObject private var session: Session

    var body: some View {
        List {
            if session.canAdminister {
                NavigationLink { TeamMemoryView(section: "") } label: {
                    Label("General", systemImage: "tray.full")
                }
                ForEach(session.state.sidebarSections) { section in
                    NavigationLink { TeamMemoryView(section: section.name) } label: {
                        Label { Text(verbatim: section.name) } icon: { Image(systemName: "folder") }
                    }
                }
            }
        }
        .navigationTitle("Department memory")
        .seiraPageChrome()
        .navigationBarTitleDisplayMode(.inline)
    }
}

struct ComputersPage: View {
    @EnvironmentObject private var session: Session
    @State private var copied = false

    var body: some View {
        List {
            Section("Paired computers") {
                ForEach(session.connections) { computer in
                    computerRow(computer)
                }
            }
            if let current = session.connection {
                Section("Address") {
                    HStack {
                        Text(verbatim: "\(current.host):\(current.port)")
                            .font(.system(.body, design: .monospaced))
                            .lineLimit(1)
                        Spacer()
                        Button {
                            UIPasteboard.general.string = "\(current.host):\(current.port)"
                            copied = true
                        } label: {
                            Text(copied ? LocalizedStringKey("Copied") : LocalizedStringKey("Copy"))
                        }
                    }
                    Button("Try reconnecting") { session.connect() }
                }
            }
            if session.canAdminister {
                Section {
                    NavigationLink { UsageView() } label: {
                        Label("AI usage", systemImage: "chart.bar")
                    }
                    NavigationLink { ConnectedAppsView() } label: {
                        Label("Connected apps", systemImage: "link")
                    }
                }
            }
            let bots = session.state.bots.filter { $0.hidden != true }
            if !bots.isEmpty {
                Section("Bot screens") {
                    ForEach(bots) { bot in
                        NavigationLink { ComputerView(bot: bot) } label: {
                            HStack(spacing: 12) {
                                SeiraAvatar(bot: bot, size: 32)
                                Text(verbatim: bot.name)
                            }
                        }
                    }
                }
            }
        }
        .navigationTitle("Computers")
        .seiraPageChrome()
        .navigationBarTitleDisplayMode(.inline)
    }

    private func computerRow(_ computer: Connection) -> some View {
        let isCurrent = computer.id == session.connection?.id
        return Button {
            if !isCurrent { session.switchComputer(to: computer.id) }
        } label: {
            HStack {
                Label { Text(verbatim: computer.name) } icon: { Image(systemName: "desktopcomputer") }
                Spacer()
                if isCurrent { Image(systemName: "checkmark").foregroundStyle(Color.seiraOk) }
            }
        }
        .foregroundStyle(Color.seiraInk)
    }
}

struct BotProfilesPage: View {
    @EnvironmentObject private var session: Session
    @Environment(\.returnToChats) private var returnToChats

    var body: some View {
        List(session.state.bots.filter { $0.hidden != true }) { bot in
            NavigationLink { BotProfilePage(botId: bot.id, onDeleted: returnToChats) } label: {
                HStack(spacing: 12) {
                    SeiraAvatar(bot: bot, size: 40)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(verbatim: bot.name).font(.headline)
                        if !bot.title.isEmpty {
                            Text(verbatim: bot.title).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }
            }
        }
        .navigationTitle("Bot profiles")
        .seiraPageChrome()
        .navigationBarTitleDisplayMode(.inline)
    }
}

/// Desktop's Archived bots: the bots taken off the list, each with Restore.
/// Advanced mode, admin pairing only: restoring patches `hidden`, which the computer takes from an admin only.
struct ArchivedBotsPage: View {
    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @AppStorage(PrefKey.advancedMode) private var advancedMode = false
    @State private var runtime: RuntimeBinding
    @State private var busy = false
    @State private var failure: LocalizedStringKey?
    @State private var answer: String?

    init(runtime: RuntimeBinding) {
        _runtime = State(initialValue: runtime)
    }

    private var canRestore: Bool {
        advancedMode && session.canAdminister && session.status != .unauthorized && session.isCurrent(runtime)
    }

    private var archived: [Bot] { ArchivedBots.of(session.state.bots) }

    var body: some View {
        Group {
            if canRestore {
                archiveList
            }
        }
        .onValueChange(of: canRestore, initial: true) { allowed in
            if !allowed { dismiss() }
        }
    }

    private var archiveList: some View {
        List {
            Section {
                ForEach(archived) { bot in row(bot) }
            } header: {
                Text("Conversations are kept until you choose to delete a bot.")
            } footer: {
                status
            }
        }
        .navigationTitle("Archived bots")
        .seiraPageChrome()
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                if archived.count > 1 {
                    Button("Restore all") { restore(archived) }
                        .disabled(busy)
                        .accessibilityIdentifier("archived-restore-all")
                }
            }
        }
        .onValueChange(of: archived.isEmpty, initial: true) { empty in
            if empty, !busy { dismiss() }
        }
    }

    @ViewBuilder
    private var status: some View {
        if let failure {
            Text(failure)
                .foregroundStyle(Color.seiraBad)
                .accessibilityIdentifier("archived-failed")
        } else if let answer {
            Text(verbatim: answer)
                .foregroundStyle(Color.seiraInk2)
        }
    }

    private func row(_ bot: Bot) -> some View {
        HStack(spacing: 12) {
            SeiraAvatar(bot: bot, size: 36)
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: bot.name).font(.headline).lineLimit(1)
                if !bot.title.isEmpty {
                    Text(verbatim: bot.title).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                }
            }
            Spacer(minLength: 0)
            Button("Restore") { restore([bot]) }
                .buttonStyle(.borderless)
                .disabled(busy)
                .accessibilityIdentifier("archived-restore-\(bot.id)")
        }
    }

    private func restore(_ bots: [Bot]) {
        guard canRestore, !busy, let first = bots.first else { return }
        let expected = runtime
        busy = true
        failure = nil
        Task {
            var restored = 0
            for bot in bots {
                guard UserDefaults.standard.bool(forKey: PrefKey.advancedMode), canRestore else { break }
                let result = await session.setArchived(botId: bot.id, archived: false, expected: expected)
                guard canRestore else { break }
                guard result == .saved else {
                    failure = result == .forbidden ? "Change this on the computer." : "Could not save. Try again."
                    break
                }
                restored += 1
            }
            busy = false
            if restored == 1, bots.count == 1 {
                announce(String(localized: "\(first.name) restored"))
            } else if restored > 0 {
                announce(String(localized: "\(restored) bots restored"))
            }
            if archived.isEmpty { dismiss() }
        }
    }

    private func announce(_ text: String) {
        Haptics.success()
        answer = text
        UIAccessibility.post(notification: .announcement, argument: text)
    }
}
