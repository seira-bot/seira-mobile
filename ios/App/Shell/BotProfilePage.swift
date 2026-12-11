import CompanionCore
import SwiftUI

/// A bot's page: who it is, then Activity, Settings, Library and Computer.
struct BotProfilePage: View {
    let botId: String
    var initialTab: ProfileTab = .activity
    var onDeleted: () -> Void = {}
    /// Opens the bot's chat; absent where the page sits over that chat already.
    var onMessage: (() -> Void)? = nil
    /// Opens the bot's chat on a thread that the page made.
    var onOpenChat: ((Bot) -> Void)? = nil

    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openChat) private var openChat
    @State private var tab: ProfileTab = .activity
    @State private var showingChangeLook = false

    private var bot: Bot? { session.state.bot(botId) }

    var body: some View {
        Group {
            if let bot {
                VStack(spacing: 0) {
                    header(bot)
                    tabBar
                    content(bot)
                }
            } else {
                EmptyStateView(String(localized: "This bot is gone"), systemImage: "person.crop.circle.badge.xmark")
            }
        }
        .background(SeiraWall())
        .navigationTitle("")
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(.hidden, for: .navigationBar)
        .onAppear { tab = initialTab }
        .sheet(isPresented: $showingChangeLook) {
            if let bot {
                ChangeLookSheet(bot: bot).environmentObject(session)
            }
        }
    }

    /// The bot large on its own light, its name, what it does, and the two things to do with it.
    private func header(_ bot: Bot) -> some View {
        let tint = SeiraIdentity.color(hex: bot.color)
        return VStack(spacing: 6) {
            BotAvatarView(bot: bot, size: 120, state: .idle)
                .shadow(color: .black.opacity(0.35), radius: 18, y: 14)
                .accessibilityHidden(true)
            Text(verbatim: bot.name)
                .font(.seiraDisplay(32))
                .tracking(-0.8)
                .foregroundStyle(Color.seiraFg)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .padding(.top, 4)
            Text(verbatim: statusLine(bot))
                .font(.seira(16, relativeTo: .subheadline))
                .foregroundStyle(Color.seiraMut)
                .lineLimit(1)
            GlassGroup(spacing: 10) {
                HStack(spacing: 10) {
                    if let onMessage {
                        heroButton("Message", symbol: "bubble.left", action: onMessage)
                    }
                    heroButton("Change look", symbol: "face.smiling") { showingChangeLook = true }
                }
            }
            .padding(.top, 10)
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 16)
        .padding(.top, 4)
        .padding(.bottom, 16)
        .background(
            RadialGradient(colors: [tint.opacity(0.32), tint.opacity(0)], center: .top, startRadius: 10, endRadius: 260)
                .ignoresSafeArea()
        )
    }

    private func statusLine(_ bot: Bot) -> String {
        let doing = bot.busy == true ? String(localized: "Working") : String(localized: "Idle")
        let role = bot.title.trimmingCharacters(in: .whitespacesAndNewlines)
        return role.isEmpty ? doing : "\(role) · \(doing)"
    }

    private func heroButton(_ title: LocalizedStringKey, symbol: String, action: @escaping () -> Void) -> some View {
        Button {
            Haptics.selection()
            action()
        } label: {
            HStack(spacing: 8) {
                DesignSymbol(symbol: symbol, size: 19)
                Text(title)
            }
                .font(.seira(15.5, .semibold, relativeTo: .subheadline))
                .foregroundStyle(Color.seiraInk)
                .padding(.horizontal, 20)
                .frame(height: 46)
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .glassCapsule()
    }

    private var tabBar: some View {
        SeiraSegments(selection: $tab, options: ProfileTab.allCases.map { (value: $0, title: title(of: $0)) })
            .padding(.horizontal, 16)
            .padding(.bottom, 10)
    }

    private func title(of tab: ProfileTab) -> LocalizedStringKey {
        switch tab {
        case .activity: return "Activity"
        case .settings: return "Settings"
        case .library: return "Library"
        case .computer: return "Computer"
        }
    }

    @ViewBuilder
    private func content(_ bot: Bot) -> some View {
        switch tab {
        case .activity: BotActivityView(bot: bot, embedded: true)
        case .settings:
            // With neither `onMessage` nor `openChat`, the page sits over the bot's chat, so closing it opens that chat.
            BotSettingsTab(
                bot: bot, onDeleted: onDeleted,
                onOpenTab: { tab = $0 },
                onOpenChat: {
                    if let onMessage {
                        onMessage()
                    } else if let openChat {
                        openChat(Chat.bot(bot))
                    } else {
                        dismiss()
                    }
                },
                onOpenThread: onOpenChat
            )
        case .library: BotLibraryTab(bot: bot)
        case .computer: ComputerView(bot: bot)
        }
    }
}

private struct BotSettingsTab: View {
    let bot: Bot
    let onDeleted: () -> Void
    let onOpenTab: (ProfileTab) -> Void
    let onOpenChat: () -> Void
    let onOpenThread: ((Bot) -> Void)?

    @AppStorage(PrefKey.advancedMode) private var advancedMode = false
    @EnvironmentObject private var session: Session
    @State private var draft: ProfileDraft
    @State private var baseline: ProfileDraft
    @State private var notifications: Bool
    @State private var busy = false
    @State private var sendingSetup = false
    @State private var confirmingDelete = false
    @State private var movingToDepartment = false
    @State private var pickedDepartment: String?

    init(
        bot: Bot,
        onDeleted: @escaping () -> Void,
        onOpenTab: @escaping (ProfileTab) -> Void,
        onOpenChat: @escaping () -> Void,
        onOpenThread: ((Bot) -> Void)?
    ) {
        self.bot = bot
        self.onDeleted = onDeleted
        self.onOpenTab = onOpenTab
        self.onOpenThread = onOpenThread
        self.onOpenChat = onOpenChat
        let seed = ProfileDraft.of(bot)
        _draft = State(initialValue: seed)
        _baseline = State(initialValue: seed)
        _notifications = State(initialValue: bot.notifications)
    }

    var body: some View {
        Form {
            Section {
                NavigationLink {
                    BotOverviewView(bot: bot, extras: overviewExtras)
                } label: {
                    Label("What this bot does", systemImage: "list.bullet.rectangle")
                }
            }
            Section("Identity") {
                TextField("Name", text: $draft.name)
                    .textInputAutocapitalization(.words)
                TextField("Title", text: $draft.title)
                TextField("What this agent does", text: $draft.description, axis: .vertical)
                    .lineLimit(3...8)
            }
            Section("Instructions") {
                TextField("How this bot should work", text: $draft.soul, axis: .vertical)
                    .lineLimit(4...12)
            }
            Section("Reply style") {
                Picker("Reply style", selection: $draft.replyStyle) {
                    Text("Not set").tag(ReplyStyle?.none)
                    Text("Default").tag(Optional(ReplyStyle.default))
                    Text("Conversational").tag(Optional(ReplyStyle.conversational))
                }
            }
            Section {
                Toggle("Agent notifications", isOn: $notifications)
                    .toggleStyle(SeiraToggleStyle())
            }
            Section {
                Button("Save profile changes") { Task { await save() } }
                    .disabled(!ProfileDraftRules.canSave(draft, baseline: baseline, busy: busy))
            }
            Section {
                Button("Delete \(bot.name)", role: .destructive) { confirmingDelete = true }
                    .disabled(busy)
            }
            BotActionsSection(
                bot: bot, moving: $movingToDepartment, pickedDepartment: $pickedDepartment, onOpenChat: onOpenThread
            )
        }
        .scrollContentBackground(.hidden)
        .sheet(isPresented: $movingToDepartment) {
            DepartmentSheet(
                bot: bot,
                departments: BotDepartments.names(in: session.state.bots, declared: session.state.declaredSections)
            ) { name in
                movingToDepartment = false
                pickedDepartment = name
            }
        }
        .onValueChange(of: notifications) { value in
            guard value != bot.notifications else { return }
            Task { _ = await session.updateProfile(BotProfilePatch(notifications: value), for: bot) }
        }
        .confirmationDialog("Delete \(bot.name)?", isPresented: $confirmingDelete, titleVisibility: .visible) {
            Button("Delete", role: .destructive) { Task { await delete() } }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("This cannot be undone.")
        }
    }

    /// The Advanced-mode parts of the overview; nil in Simple mode.
    private var overviewExtras: OverviewExtras? {
        guard advancedMode else { return nil }
        let onSetup: (() -> Void)? = OverviewExtrasRules.canSetUp(canAdminister: session.canAdminister, busy: bot.busy) && !sendingSetup
            ? { setUp() }
            : nil
        return OverviewExtras(
            onOpenSection: { section in onOpenTab(OverviewExtrasRules.tab(forSection: section)) },
            onSetup: onSetup,
            onRestored: { restored in
                let next = ProfileDraftRules.restored(draft, baseline: baseline, soul: restored.soul ?? "")
                draft = next.draft
                baseline = next.baseline
            }
        )
    }

    /// Sends `/setup` in the bot's chat, then opens that chat, as on the desktop and Android.
    private func setUp() {
        guard !sendingSetup else { return }
        sendingSetup = true
        let chat = Chat.bot(bot)
        Task {
            await session.send("/setup", to: chat)
            sendingSetup = false
            onOpenChat()
        }
    }

    private func save() async {
        busy = true
        defer { busy = false }
        let patch = ProfileDraftRules.patch(draft, baseline: baseline)
        guard await session.updateProfile(patch, for: bot) != nil else { return }
        baseline = draft
    }

    private func delete() async {
        busy = true
        defer { busy = false }
        if await session.deleteBot(bot) { onDeleted() }
    }
}

private struct BotLibraryTab: View {
    let bot: Bot

    @EnvironmentObject private var session: Session
    @State private var items: [CompanionCore.LibraryItem]?
    @State private var failed = false

    var body: some View {
        List {
            if let items {
                if items.isEmpty {
                    Text("Nothing here yet. Tables and notes that \(bot.name) makes show up here.")
                        .foregroundStyle(Color.seiraMut)
                }
                ForEach(items) { item in
                    NavigationLink { LibraryItemPage(bot: bot, item: item) } label: {
                        HStack {
                            Text(verbatim: item.title)
                            Spacer()
                            if let count = item.count {
                                Text("\(count)").foregroundStyle(Color.seiraMut)
                            }
                        }
                    }
                }
            }
            if failed {
                EmptyStateView(String(localized: "Couldn't load"), systemImage: "wifi.exclamationmark")
            }
        }
        .scrollContentBackground(.hidden)
        .overlay { if items == nil && !failed { ProgressView() } }
        .task(id: session.connection?.id) { await load() }
        .refreshable { await load() }
    }

    private func load() async {
        if let data = await session.botData(for: bot) {
            items = ProfileLibraryRules.items(data)
            failed = false
        } else {
            failed = true
        }
    }
}

private struct LibraryItemPage: View {
    let bot: Bot
    let item: CompanionCore.LibraryItem

    @EnvironmentObject private var session: Session
    @State private var columns: [String] = []
    @State private var rows: [[String]] = []
    @State private var total: Int64 = 0
    @State private var loading = false

    var body: some View {
        List {
            if let text = item.text {
                Text(verbatim: text).textSelection(.enabled)
            } else {
                ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                    VStack(alignment: .leading, spacing: 2) {
                        ForEach(Array(row.enumerated()), id: \.offset) { index, cell in
                            HStack(alignment: .top) {
                                Text(verbatim: index < columns.count ? columns[index] : "")
                                    .font(.seira(12, relativeTo: .caption))
                                    .foregroundStyle(Color.seiraMut)
                                    .frame(width: 90, alignment: .leading)
                                Text(verbatim: cell).font(.seira(14, relativeTo: .subheadline))
                            }
                        }
                    }
                    .padding(.vertical, 4)
                }
                if ProfileLibraryRules.hasMore(loaded: rows.count, total: total) {
                    Button("Show more") { Task { await loadMore() } }.disabled(loading)
                }
            }
        }
        .navigationTitle(item.title)
        .navigationBarTitleDisplayMode(.inline)
        .task { if item.text == nil { await loadMore() } }
    }

    private func loadMore() async {
        loading = true
        defer { loading = false }
        let request = ProfileLibraryRules.request(item, offset: rows.count)
        guard let page = await session.botDataPage(for: bot, request: request) else { return }
        if columns.isEmpty { columns = (page.columns ?? []).map(\.name) }
        let pageRows: [[String]] = page.rows.map { (row: [JSONValue]) -> [String] in
            row.map { ProfileLibraryRules.cell($0) }
        }
        rows += pageRows
        total = page.rowCount ?? Int64(rows.count)
    }
}
