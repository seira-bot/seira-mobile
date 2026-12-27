// The roster.
//
// Home: the Chats tab as Bots, one foldable group per department, and group
// chats. Simple mode shows bots as tiles. Advanced mode (Settings) shows
// Seira on top and a row per bot with its threads beneath.
import SwiftUI
import CompanionCore

struct ChatListView: View {
    @EnvironmentObject private var session: Session
    @EnvironmentObject private var liveCall: LiveCallController
    @ObservedObject private var router = AppRouter.shared
    @AppStorage(PrefKey.activityDetail) private var activityDetail = ActivityDetail.phoneDefault.rawValue
    @AppStorage(PrefKey.rosterDensity) private var rosterDensity = RosterDensity.default.rawValue
    /// Driven so that making a bot can open it. Value-based navigation alone
    /// cannot push without a tap, and a new bot appearing silently at the
    /// bottom of the roster is a poor answer to pressing +.
    @State private var path = NavigationPath()
    @State private var draftScope = ThreadDraftScope()
    /// The right side of iPhone Duo open: the chat or page picked on the left.
    @State private var detailPath = NavigationPath()
    @State private var duoForm = DuoForm.none
    @State private var screenWidth: CGFloat = 0
    /// The tab bar folds to one round button while the list scrolls down, as on the design.
    @State private var barMinimized = false
    @State private var scrollTracker = RosterScrollTracker()
    @State private var tab = HomeTab.chats
    @AppStorage(PrefKey.advancedMode) private var advancedMode = false
    /// Folded group keys; a group that is not listed is open.
    @SceneStorage("home.foldedGroups") private var foldedGroups = ""
    @State private var addingBotsTo: HomeDepartmentTarget?
    @State private var newBotIn: HomeDepartmentTarget?
    @State private var renamingDepartment: HomeDepartmentTarget?
    @State private var confirmingDepartmentDeletion: DepartmentDeletion?
    @State private var pendingDepartmentDeletions = PendingDepartmentDeletions()
    @StateObject private var departmentPause = DepartmentPauseModel()
    @State private var showingWorkspaces = false
    @State private var showingNewBot = false
    @State private var showingNewRoutine = false
    @State private var showingNewChat = false
    @State private var showingUpdates = false
    @State private var showingWalkie = false
    @State private var showingNewGroup = false
    @State private var showingNewSection = false
    @State private var showingPlanUsage = false
    @State private var expandedBots = Set<String>()
    @State private var collapsedFolders = Set<String>()
    @State private var creatingThreads = Set<String>()
    @State private var managingThreads: Chat?
    @State private var disclosingLiveCall: Bot?
    @State private var openedSavedChat: OpenedSavedChat?
    @State private var unplacedBot: UnplacedBot?
    @State private var changingLook: Bot?
    /// The preview lines comfortable rows and search show, folded again only
    /// for a thread that changed. Filled while rendering: it is a cache,
    /// not something any view observes.
    @State private var previewCache = RosterPreviewCache()

    private struct DepartmentDeletion {
        let name: String
        let access: AccessBinding
    }

    /// Space between the header and whatever the list starts with.
    private static let listTopInset: CGFloat = 8
    private static let listBottomMargin: CGFloat = 16

    var body: some View {
        HStack(spacing: 0) {
            homeStack
                .frame(width: duoForm == .open ? screenWidth / 2 : nil)
            if duoForm == .open { detailStack }
            if duoForm != .none {
                homeRail(updates: session.state.updates(detail: activity))
                    .frame(width: HomeRail.width)
            }
        }
        // The shape of the screen, measured past the keyboard: a keyboard must not turn an iPhone into a Duo.
        .background {
            GeometryReader { proxy in
                Color.clear
                    .onAppear { measure(proxy.size) }
                    .onValueChange(of: proxy.size) { measure($0) }
            }
            .ignoresSafeArea(.keyboard)
        }
        // The rail stays beside a pushed chat; picking a tab there goes back to the list.
        .onValueChange(of: tab) { _ in
            barMinimized = false
            if duoForm == .closed || duoForm == .tall { path = NavigationPath() }
        }
    }

    private func measure(_ size: CGSize) {
        screenWidth = size.width
        let form = DuoForm.of(size)
        if form != duoForm { duoForm = form }
    }

    /// The chat or page on the right of iPhone Duo open. Empty, it opens the chief, or the first bot.
    private var detailStack: some View {
        NavigationStack(path: $detailPath) {
            SeiraWall()
                .toolbar(.hidden, for: .navigationBar)
                .navigationDestination(for: ThreadRoute.self) { threadPage($0, in: $detailPath) }
                .navigationDestination(for: HomeRoute.self) { route in
                    routePage(route).environment(\.returnToChats, { resetNavigation() })
                        .environment(\.openChat, { show($0) })
                }
                .task {
                    if detailPath.isEmpty,
                       let first = homeChief ?? session.state.bots.first(where: { $0.hidden != true }) {
                        show(Chat.bot(first))
                    }
                }
        }
        .overlay(alignment: .leading) {
            Rectangle().fill(Color.seiraLine).frame(width: 0.5).ignoresSafeArea()
        }
    }

    /// Opens a chat or page: over the list on a phone, on the right of iPhone Duo open.
    private func show(_ value: HomeRoute) {
        if duoForm == .open {
            detailPath = NavigationPath()
            detailPath.append(value)
        } else {
            path.append(value)
        }
    }

    private func show(_ chat: Chat, replacingStack: Bool = false) {
        let stack = duoForm == .open ? $detailPath : $path
        var next = replacingStack || duoForm == .open ? NavigationPath() : stack.wrappedValue
        let drafts = draftScope.drafts(for: session.currentRuntimeBinding())
        for page in ThreadListDestination.opening(chat) {
            next.append(ThreadRoute(page: page, drafts: drafts))
        }
        stack.wrappedValue = next
    }

    @ViewBuilder
    private func threadPage(_ route: ThreadRoute, in stack: Binding<NavigationPath>) -> some View {
        if route.drafts.runtime == session.currentRuntimeBinding() {
            switch route.page {
            case let .chat(chat):
                ChatView(chat: chat, drafts: route.drafts) { page in
                    stack.wrappedValue.append(page)
                }
            case let .list(owner):
                ThreadListPage(owner: owner) { selected in
                    guard route.drafts.runtime == session.currentRuntimeBinding() else { return }
                    stack.wrappedValue.append(ThreadRoute(page: .chat(selected), drafts: route.drafts))
                }
            }
        }
    }

    private func resetNavigation() {
        path = NavigationPath()
        detailPath = NavigationPath()
    }

    private func homeRail(updates: [ChatUpdate]) -> some View {
        NeedsYouCount(board: session.boardModel, updates: updates) { count in
            AutomationsNeedYou(problems: session.automationProblems) { needYou in
                HomeRail(
                    tab: $tab,
                    inboxCount: count,
                    automationsNeedYou: needYou,
                    updates: updates,
                    openUpdates: { Haptics.selection(); showingUpdates = true },
                    openSearch: { Haptics.selection(); show(HomeRoute.search) },
                    route: { show($0) },
                    new: startNew
                )
            }
        }
    }

    private var homeStack: some View {
        let _ = busyFleetPass("home")
        return NavigationStack(path: $path) {
            CoveredHome(covered: !path.isEmpty) {
                let _ = busyFleetPass("homeColumn")
                // Read once per render. The island, the pill (twice: the
                // bar lays out both of its widths) and every row's
                // waiting hand all start from the same approvals, and
                // each walk of them visits every thread.
                let approvals = session.state.pendingApprovals
                let updates = busyFleetMeasured("updates") { session.state.updates(detail: activity, pendingApprovals: approvals) }
                homeColumn(updates: updates, waiting: waitingChats(approvals))
            }
            .equatable()
            .background(SeiraWall())
            .toolbar(.hidden, for: .navigationBar)
            .navigationDestination(for: ThreadRoute.self) { threadPage($0, in: $path) }
            .navigationDestination(for: HomeRoute.self) { route in
                routePage(route).environment(\.returnToChats, { resetNavigation() })
                    .environment(\.openChat, { show($0) })
            }
            .onValueChange(of: session.currentRuntimeBinding()) { _ in
                resetNavigation()
                managingThreads = nil
                changingLook = nil
            }
            .onValueChange(of: departmentDeleteAccess) { current in
                guard let target = confirmingDepartmentDeletion,
                      !DepartmentDeletionAccess.keepsDialog(for: target.access, current: current) else { return }
                confirmingDepartmentDeletion = nil
            }
            .confirmationDialog(
                Text("Delete \(confirmingDepartmentDeletion?.name ?? "") department?"),
                isPresented: Binding(
                    get: { confirmingDepartmentDeletion != nil },
                    set: { if !$0 { confirmingDepartmentDeletion = nil } }
                ),
                titleVisibility: .visible,
                presenting: confirmingDepartmentDeletion
            ) { target in
                Button("Delete department", role: .destructive) { deleteDepartment(target) }
                Button("Cancel", role: .cancel) {}
            } message: { _ in
                Text("Any bots and group chats in this department move outside it and keep their conversations. The department and its shared instructions are deleted. This cannot be undone.")
            }
            .onValueChange(of: router.briefingRequest) { _ in
                resetNavigation()
                show(HomeRoute.briefing)
            }
            .onValueChange(of: session.notificationChat) { chat in
                guard let chat else { return }
                show(chat, replacingStack: true)
                session.consumeNotificationChat()
            }
            .onValueChange(of: session.pendingChat) { chat in
                guard let chat else { return }
                show(chat)
                session.consumePendingChat()
            }
            .task {
                if let chat = session.notificationChat {
                    show(chat, replacingStack: true)
                    session.consumeNotificationChat()
                }
                if let chat = session.pendingChat {
                    show(chat)
                    session.consumePendingChat()
                }
            }
#if DEBUG
            // Preview-only routes let the screenshot harness reach screens
            // that normally require a paired computer and a tap.
            .task {
                if ProcessInfo.processInfo.arguments.contains("-open-new-section") {
                    showingNewSection = true
                }
                if ProcessInfo.processInfo.arguments.contains("-open-walkie") {
                    showingWalkie = true
                }
                if ProcessInfo.processInfo.arguments.contains("-open-first"),
                   path.isEmpty,
                   let first = rosterSummaries(previews: false).first(where: { if case .bot = $0.chat { return true } else { return false } }) {
                    show(first.chat)
                }
                // On the 1x display of a CI Mac, XCUITest clicks did not reach the Mac Catalyst app
                // (Xcode 27.1), so the Mac screenshot test opens its screens with these arguments.
                let arguments = ProcessInfo.processInfo.arguments
                func value(after flag: String) -> String? {
                    guard let index = arguments.firstIndex(of: flag), arguments.indices.contains(index + 1) else { return nil }
                    return arguments[index + 1]
                }
                if let threadId = value(after: "-open-thread"), path.isEmpty,
                   let chat = session.state.chat(forThread: threadId) {
                    show(chat)
                }
                if let botId = value(after: "-open-change-look"), let bot = session.state.bot(botId) {
                    changingLook = bot
                }
            }
#endif
            .sheet(item: $changingLook) { bot in
                ChangeLookSheet(bot: bot)
                    .environmentObject(session)
            }
            .sheet(isPresented: $showingUpdates) {
                UpdatesSheet { chat in
                    showingUpdates = false
                    show(chat)
                }
            }
            .sheet(isPresented: $showingNewChat) {
                NewChatSheet(
                    chief: homeChief,
                    openBot: { openBot($0) },
                    newChatWithChief: { newChat() },
                    openGroup: { show(Chat.room($0)) },
                    newSection: { openNewSection() },
                    templates: { show(HomeRoute.templates) },
                    importing: { show(HomeRoute.importExport) },
                    walkie: { Haptics.selection(); showingWalkie = true },
                    walkieDisabled: liveCall.machine.isActive
                )
                .environmentObject(session)
            }
            .fullScreenCover(isPresented: $showingWalkie) {
                WalkieView { chat in
                    showingWalkie = false
                    show(chat)
                }
                .environmentObject(session)
            }
            .sheet(isPresented: $showingNewGroup) {
                NewGroupSheet { room in
                    showingNewGroup = false
                    show(Chat.room(room))
                }
            }
            .sheet(isPresented: $showingNewSection) {
                NewSectionSheet()
            }
            .sheet(isPresented: $showingNewBot) {
                NewBotForm(picksDepartment: true) { bot in
                    showingNewBot = false
                    openBot(bot)
                }
                .environmentObject(session)
            }
            .sheet(isPresented: $showingNewRoutine) {
                RoutineEditorView(routine: nil) {
                    await MainActor.run { tab = .automations }
                }
                .environmentObject(session)
            }
            .sheet(item: $addingBotsTo) { target in
                AddBotsSheet(department: target.name)
                    .environmentObject(session)
            }
            .sheet(item: $newBotIn) { target in
                NewBotForm { assignNewBot($0, to: target.name) }
                    .environmentObject(session)
            }
            .sheet(item: $renamingDepartment) { target in
                RenameDepartmentSheet(department: target.name)
                    .environmentObject(session)
            }
            .sheet(item: $managingThreads) { chat in
                TaskManagerView(chat: chat) { threadId in
                    guard let bot = session.state.bot(forThread: threadId) else { return }
                    managingThreads = nil
                    show(Chat.bot(bot))
                }
            }
            .alert(
                Text("\(unplacedBot?.bot.name ?? "") was made, but is not in \(unplacedBot?.department ?? "")."),
                isPresented: Binding(
                    get: { unplacedBot != nil },
                    set: { if !$0 { unplacedBot = nil } }
                ),
                presenting: unplacedBot
            ) { target in
                Button("Try again") {
                    Task { await placeNewBot(target.bot, in: target.department) }
                }
                Button("Not now", role: .cancel) { openBot(target.bot) }
            }
        }
    }

    /// The home under a pushed page. Nobody sees it, so it skips the
    /// session's publishes until the stack is back at the home.
    private struct CoveredHome<Content: View>: View, Equatable {
        let covered: Bool
        @ViewBuilder let content: () -> Content

        static func == (lhs: Self, rhs: Self) -> Bool { lhs.covered && rhs.covered }

        var body: some View { content() }
    }

    // MARK: - Scroll

    private func homeColumn(updates: [ChatUpdate], waiting: Set<String>) -> some View {
        VStack(spacing: 0) {
            HomeTopBar(
                workspaces: session.workspacePicker,
                openWorkspaces: { showingWorkspaces = true },
                route: { show($0) },
                new: startNew,
                showsActions: duoForm == .none,
                openPlanUsage: { showingPlanUsage = true }
            )
            WorkspaceStrip(
                model: session.workspacePicker,
                computerID: session.connection?.id,
                live: session.status == .live,
                showingSheet: $showingWorkspaces,
                showsChip: false
            )
            StatusBanner()
            LiveCallBanner { target in
                if let bot = session.state.bot(target.botId)?.projected(forThread: target.threadId) {
                    show(Chat.bot(bot))
                }
            }
            tabContent(updates: updates, waiting: waiting)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                .safeAreaInset(edge: .bottom, spacing: 0) {
                    if duoForm == .none { bottomBar(updates: updates) }
                }
        }
        .frame(maxWidth: CompanionLayout.rosterWidth, maxHeight: .infinity, alignment: .top)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .modifier(HomeLiveCallDisclosure(bot: $disclosingLiveCall, start: startLiveCall))
        .modifier(DepartmentPauseDialogs(model: departmentPause, covered: !path.isEmpty))
        .modifier(PlanUsageSupport(trigger: "home", showingSheet: $showingPlanUsage))
    }

    @ViewBuilder
    private func bottomBar(updates: [ChatUpdate]) -> some View {
        if barMinimized {
            minimizedBar(updates: updates)
        } else {
            fullBar(updates: updates)
        }
    }

    private func minimizedBar(updates: [ChatUpdate]) -> some View {
        HStack(spacing: 10) {
            Button {
                withSeiraAnimation(SeiraMotion.base) { barMinimized = false }
            } label: {
                SeiraGlyph(icon: tab.icon, size: 23, filled: true)
                    .foregroundStyle(Color.seiraAccFg)
                    .frame(width: 52, height: 52)
                    .contentShape(Circle())
            }
            .buttonStyle(.plain)
            .glassCapsule()
            .accessibilityLabel(Text(tab.title))
            .accessibilityHint(Text("Shows the tabs"))
            .accessibilityAddTraits(.isSelected)
            .accessibilityIdentifier("tab-\(tab.rawValue)")
            if !updates.isEmpty {
                UpdatesPill(updates: updates) {
                    Haptics.selection()
                    showingUpdates = true
                }
                .frame(height: 52)
            } else {
                Spacer(minLength: 0)
            }
            GlassIconButton(icon: .search, size: 52, glyph: 24) {
                Haptics.selection()
                show(HomeRoute.search)
            }
            .accessibilityLabel("Search chats and bots")
            .accessibilityIdentifier("home-search")
        }
        .frame(maxWidth: 440)
        .padding(.horizontal, HomeRowMetrics.side)
        .padding(.top, 8)
        .padding(.bottom, 4)
        .frame(maxWidth: .infinity)
        .transition(.opacity.combined(with: .scale(scale: 0.96, anchor: .bottom)))
    }

    private func rosterScrolled(to offset: CGFloat) {
        guard duoForm == .none, path.isEmpty, let minimize = scrollTracker.move(to: offset), minimize != barMinimized else { return }
        withSeiraAnimation(SeiraMotion.base) { barMinimized = minimize }
    }

    private func fullBar(updates: [ChatUpdate]) -> some View {
        VStack(spacing: 0) {
            if !updates.isEmpty {
                UpdatesPill(updates: updates) {
                    Haptics.selection()
                    showingUpdates = true
                }
                .frame(height: 52)
                .frame(maxWidth: 440)
                .padding(.horizontal, HomeRowMetrics.side)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }
            NeedsYouCount(board: session.boardModel, updates: updates) { count in
                AutomationsNeedYou(problems: session.automationProblems) { needYou in
                    HomeTabBar(
                        tab: $tab,
                        inboxCount: count,
                        automationsNeedYou: needYou,
                        openSearch: { Haptics.selection(); show(HomeRoute.search) }
                    )
                }
            }
        }
        .seiraAnimation(SeiraMotion.base, value: updates.isEmpty)
    }

    @ViewBuilder
    private func tabContent(updates: [ChatUpdate], waiting: Set<String>) -> some View {
        switch tab {
        case .chats:
            rosterScroll(waiting: waiting)
        case .inbox:
            InboxTab(
                board: session.boardModel, todos: session.todoModel, open: { show($0) }, openGoal: { show(HomeRoute.boardGoal($0)) },
                openBriefing: { show(HomeRoute.briefing) }
            )
        case .automations:
            AutomationsTab(workflows: session.workflowsModel)
        }
    }

    @ViewBuilder
    private func routePage(_ route: HomeRoute) -> some View {
        switch route {
        case .search: SearchPage { show($0) }
        case .settings: SettingsView()
        case .teamMap: TeamMapPage()
        case .estates: EstatesPage()
        case let .teamFiles(path): TeamFilesPage(path: path).id(path)
        case .departmentMemory: DepartmentMemoryPage()
        case .computers: ComputersPage()
        case .botProfiles: BotProfilesPage()
        case .briefing: BriefingPage()
        case .connectedApps: ConnectedAppsView()
        case .usage: UsageView()
        case let .automations(calendar): AutomationsTab(workflows: session.workflowsModel, showsCalendar: calendar).seiraPageChrome()
        case .templates:
            TemplatesPage { bot in
                resetNavigation()
                show(Chat.bot(session.state.bot(bot.id) ?? bot))
            }
        case let .workflow(id): WorkflowPage(workflowId: id, runtime: session.currentRuntimeBinding()).id(id)
        case let .workflowRun(id): WorkflowRunPage(runId: id, runtime: session.currentRuntimeBinding()).id(id)
        case let .boardGoal(id): BoardGoalPage(goalId: id, board: session.boardModel).id(id)
        case .importExport: ImportExportView()
        case .archivedBots: ArchivedBotsPage(runtime: session.currentRuntimeBinding())
        case let .botProfile(botId):
            BotProfilePage(botId: botId, onDeleted: { resetNavigation() }, onMessage: {
                if let bot = session.state.bot(botId) { show(Chat.bot(bot)) }
            }, onOpenChat: { show(Chat.bot($0)) })
        }
    }

    /// What one pass over the list needs. Worked out once, then each line
    /// reads from it: no line walks the state again.
    private struct HomeContext {
        let state: CompanionState
        let items: [HomeItem]
        let waiting: Set<String>
        let byBot: [String: ChatSummary]
        let today: Date
        let queued: Set<String>
        let held: Set<String>
        let compact: Bool
    }

    private func homeContext(waiting: Set<String>) -> HomeContext {
        let state = session.state
        let layout = HomeLayoutRules.layout(state, advanced: advancedMode, department: nil)
        let folded = FoldRules.decode(foldedGroups)
        let items = HomeItems.build(
            layout: layout, folded: folded, advanced: advancedMode, expandedBots: expandedBots, waiting: waiting
        )
        var byBot: [String: ChatSummary] = [:]
        if advancedMode {
            for summary in rosterSummaries(previews: density == .comfortable) {
                if case let .bot(bot) = summary.chat, byBot[bot.id] == nil { byBot[bot.id] = summary }
            }
        }
        return HomeContext(
            state: state,
            items: items,
            waiting: waiting,
            byBot: byBot,
            today: RosterDay.today,
            queued: state.queuedThreadIds,
            held: Set(state.pendingQueued.compactMap { $0.value.isEmpty ? nil : $0.key }),
            compact: density == .compact
        )
    }

    private func rosterScroll(waiting: Set<String>) -> some View {
        let home = busyFleetMeasured("roster") { homeContext(waiting: waiting) }
        return ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                GeometryReader { proxy in
                    Color.clear.preference(key: RosterOffsetKey.self, value: proxy.frame(in: .named("roster")).minY)
                }
                .frame(height: 0)
                HomeTitle(text: "Chats")
                if let copy = session.state.savedCopy {
                    SavedChats(copy: copy, syncing: !isOffline) { chat in
                        Haptics.selection()
                        openedSavedChat = OpenedSavedChat(owner: copy.owner, chat: chat)
                    }
                } else {
                    ForEach(home.items) { item in
                        itemView(item, home: home)
                    }
                }
            }
            .padding(.top, Self.listTopInset)
            .padding(.bottom, Self.listBottomMargin)
        }
        .coordinateSpace(name: "roster")
        .onPreferenceChange(RosterOffsetKey.self) { rosterScrolled(to: $0) }
        .refreshable { await session.refresh() }
        .accessibilityIdentifier("roster-list")
        .overlay { emptyState() }
        .modifier(SavedChatPresenter(opened: $openedSavedChat) { show($0) })
    }

    private var isOffline: Bool {
        if case .offline = session.status { return true }
        return false
    }

    @ViewBuilder
    private func emptyState() -> some View {
        if session.state.savedCopy == nil, rosterIsEmpty() {
            if isOffline {
                SeiraEmptyState(
                    icon: "Icons3D/offline",
                    title: "You are offline",
                    message: "Check your internet connection. Seira picks up where you left off."
                )
            } else if session.state.answered {
                SeiraEmptyState(
                    icon: "Icons3D/empty-chats",
                    title: "No bots",
                    message: "Bots you create on your computer show up here."
                )
            }
        }
    }

    // MARK: - Home top

    /// The Chief of Staff, or the first Chief when none sits outside a section.
    private var homeChief: Bot? {
        let state = session.state
        return state.unsectionedChief ?? state.bots.first { $0.hidden != true && $0.chiefOfStaff == true }
    }

    private func startNew(_ action: HomeNewAction) {
        Haptics.selection()
        switch action {
        case .chat: showingNewChat = true
        case .bot: showingNewBot = true
        case .group: showingNewGroup = true
        case .routine: showingNewRoutine = true
        case .department: openNewSection()
        case .templates: show(HomeRoute.templates)
        case .importing: show(HomeRoute.importExport)
        }
    }

    private func openBot(_ bot: Bot) {
        Haptics.selection()
        show(session.threadSelection.restoringThread(.bot(bot), connectionID: session.connection?.id))
    }

    private func talkTo(_ bot: Bot) {
        Haptics.selection()
        if LiveCallDisclosure().isDue {
            disclosingLiveCall = bot
        } else {
            startLiveCall(bot)
        }
    }

    private func startLiveCall(_ bot: Bot) {
        liveCall.start(bot: bot)
        liveCall.presentScreen()
    }

    private func newChat() {
        guard let chief = homeChief, creatingThreads.insert(chief.id).inserted else { return }
        Haptics.selection()
        Task {
            defer { creatingThreads.remove(chief.id) }
            if let created = await session.createRosterThread(for: chief) {
                Haptics.success()
                show(Chat.bot(created))
            }
        }
    }

    // MARK: - Groups


    @ViewBuilder
    private func itemView(_ item: HomeItem, home: HomeContext) -> some View {
        switch item {
        case let .header(group, open, foldable, waiting):
            groupHeader(group, open: open, foldable: foldable, waiting: waiting)
        case let .tiles(_, bots):
            tileRow(bots, home: home)
        case let .advancedBot(bot, _, highlighted):
            advancedRow(bot, highlighted: highlighted, home: home)
        case let .threads(bot):
            threadTree(bot, queued: home.queued, held: home.held)
        case let .room(room, _):
            roomRow(room, home: home)
        case let .emptyDepartment(name, advanced):
            emptyDepartment(name, advanced: advanced)
        }
    }

    private func groupHeader(_ group: HomeGroup, open: Bool, foldable: Bool, waiting: Int) -> some View {
        let folded: Bool? = foldable ? !open : nil
        let toggle = { toggleGroup(group.key, keys: HomeLayoutRules.layout(session.state, advanced: advancedMode, department: nil).keys) }
        return groupHeaderContent(group, folded: folded, toggle: toggle, waiting: waiting)
            .padding(.top, 6)
    }

    @ViewBuilder
    private func groupHeaderContent(
        _ group: HomeGroup, folded: Bool?, toggle: @escaping () -> Void, waiting: Int
    ) -> some View {
        switch group.kind {
        case .bots:
            HomeGroupHeader(title: String(localized: "Bots"), folded: folded, toggle: toggle) {
                EmptyView()
            }
        case .department:
            let name = group.name ?? ""
            let target = HomeDepartmentTarget(name: name)
            let deleteAccess = departmentDeleteAccess
            HomeGroupHeader(title: name, folded: folded, toggle: toggle, waiting: waiting) {
                DepartmentMenuButton(
                    department: name,
                    addBots: { Haptics.selection(); addingBotsTo = target },
                    newBot: { Haptics.selection(); newBotIn = target },
                    rename: session.canAdminister && session.pairedWithServer && session.status == .live
                        ? { Haptics.selection(); renamingDepartment = target }
                        : nil,
                    pause: departmentPause.row(name, session: session),
                    delete: departmentDeleteAction(name, access: deleteAccess)
                )
                if advancedMode {
                    HomeGroupIconButton(icon: .plus, label: Text("Add or remove bots in \(name)")) {
                        Haptics.selection()
                        addingBotsTo = target
                    }
                }
            }
        case .groups:
            HomeGroupHeader(title: String(localized: "Group chats"), folded: folded, toggle: toggle) {
                HomeGroupIconButton(icon: .plus, label: Text("New group")) {
                    Haptics.selection()
                    showingNewGroup = true
                }
                .accessibilityIdentifier("new-group")
            }
        }
    }

    @ViewBuilder
    private func emptyDepartment(_ name: String, advanced: Bool) -> some View {
        if advanced {
            Text("No bots in this department.")
                .font(.seira(13, relativeTo: .footnote))
                .foregroundStyle(Color.seiraInk3)
                .padding(.horizontal, HomeRowMetrics.side)
                .padding(.bottom, 8)
        } else {
            Button {
                Haptics.selection()
                addingBotsTo = HomeDepartmentTarget(name: name)
            } label: {
                Text("Add bots")
                    .font(.seira(14, .medium, relativeTo: .subheadline))
                    .foregroundStyle(Color.seiraAccent)
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .padding(.horizontal, HomeRowMetrics.side)
            .accessibilityIdentifier("empty-add-bots.\(name)")
        }
    }

    /// One row of up to four tiles; a short last row keeps the tiles' width.
    private func tileRow(_ bots: [Bot], home: HomeContext) -> some View {
        HStack(alignment: .top, spacing: 6) {
            ForEach(bots) { bot in
                let dot = HomeDotRules.of(bot, bot.rosterStatus(hasPendingCard: home.waiting.contains(bot.id)))
                Button { openBot(bot) } label: {
                    BotTile(bot: bot, dot: dot).equatable()
                }
                .buttonStyle(SeiraPressStyle())
                .accessibilityIdentifier("chat-row.\(bot.id)")
                .contextMenu { botMenu(bot) }
            }
            ForEach(0 ..< max(0, HomeLayoutRules.tileColumns - bots.count), id: \.self) { _ in
                Color.clear.frame(maxWidth: .infinity, minHeight: 1)
            }
        }
        .padding(.horizontal, HomeRowMetrics.side)
        .padding(.bottom, 14)
    }

    @ViewBuilder
    private func botMenu(_ bot: Bot) -> some View {
        Button { openBot(bot) } label: { Label { Text("Open chat") } icon: { SeiraIcon.chat.menuImage() } }
        Button { show(HomeRoute.botProfile(bot.id)) } label: { Label { Text("Profile") } icon: { SeiraIcon.user.menuImage() } }
        if !liveCall.machine.isActive, liveCall.machine.allowsStart(onThread: bot.threadId),
           session.state.liveCall?.isRunning != true {
            Button { talkTo(bot) } label: { Label { Text("Talk") } icon: { SeiraIcon.phone.menuImage() } }
        }
        Button { newThread(for: bot) } label: { Label { Text("New thread") } icon: { SeiraIcon.compose.menuImage() } }
        Button { togglePin(bot) } label: {
            Label { Text(BotActionRules.isPinned(bot) ? "Unpin" : "Pin") } icon: { SeiraIcon.pin.menuImage() }
        }
        Button { changingLook = bot } label: { Label("Change look", systemImage: "face.smiling") }
    }

    private func newThread(for bot: Bot) {
        guard creatingThreads.insert(bot.id).inserted else { return }
        Haptics.selection()
        Task {
            defer { creatingThreads.remove(bot.id) }
            if let created = await session.createRosterThread(for: bot) {
                Haptics.success()
                show(Chat.bot(created))
            }
        }
    }

    private func togglePin(_ bot: Bot) {
        let pin = !BotActionRules.isPinned(bot)
        Task {
            if await session.setBotFlags(botId: bot.id, pinned: pin) { Haptics.success() }
        }
    }

    private func advancedRow(_ bot: Bot, highlighted: Bool, home: HomeContext) -> some View {
        let summary = home.byBot[bot.id]
        return AdvancedBotRow(
            bot: bot,
            preview: summary?.preview ?? "",
            at: summary?.lastActivity ?? 0,
            today: home.today,
            mood: CharacterMood.forChat(.bot(bot), in: home.state),
            waiting: home.waiting.contains(bot.id),
            expanded: expandedBots.contains(bot.id),
            highlighted: highlighted,
            compact: home.compact,
            toggle: {
                Haptics.selection()
                withSeiraAnimation(SeiraMotion.base) {
                    if expandedBots.contains(bot.id) { expandedBots.remove(bot.id) } else { expandedBots.insert(bot.id) }
                }
            },
            open: { openBot(bot) }
        )
        .equatable()
        .contextMenu { botMenu(bot) }
    }


    private func toggleGroup(_ key: String, keys: Set<String>) {
        Haptics.selection()
        let folded = FoldRules.decode(foldedGroups)
        let next = FoldRules.prune(FoldRules.toggle(folded, key), keys)
        withSeiraAnimation(SeiraMotion.base) { foldedGroups = FoldRules.encode(next) }
    }

    private func assignNewBot(_ bot: Bot, to department: String) {
        newBotIn = nil
        Task { await placeNewBot(bot, in: department) }
    }

    /// The bot exists; only its place can fail. Retrying sends the place again, never a second bot.
    private func placeNewBot(_ bot: Bot, in department: String) async {
        if await session.assignSection(name: department, botIds: [bot.id], reportsError: false) == nil {
            Haptics.notification(.error)
            unplacedBot = UnplacedBot(bot: bot, department: department)
        } else {
            openBot(bot)
        }
    }

    // MARK: - Rooms

    private func roomRow(_ room: Room, home: HomeContext) -> some View {
        Button { show(Chat.room(room)) } label: {
            HomeRoomRow(
                room: room,
                members: members(of: room),
                lastActivity: home.state.lastVisibleMessage(forThread: room.threadId)?.at ?? 0,
                today: home.today,
                waiting: home.waiting.contains(room.id),
                compact: advancedMode && home.compact
            )
            .equatable()
        }
        .buttonStyle(HomeRowButtonStyle())
        .accessibilityIdentifier("chat-row.\(room.id)")
    }

    private func threadTree(_ bot: Bot, queued: Set<String>, held: Set<String>) -> some View {
        BotThreadTree(
            bot: bot,
            expandedBots: $expandedBots,
            collapsedFolders: $collapsedFolders,
            creatingThreads: $creatingThreads,
            queuedThreadIds: queued,
            heldThreadIds: held,
            session: session,
            open: { chat in show(chat) },
            manage: { chat in managingThreads = chat }
        )
        .equatable()
    }

    private func openNewSection() {
        Haptics.selection()
        showingNewSection = true
    }

    /// The access a department deletion may use now. Nil when the pairing is not live or has no admin scope.
    private var departmentDeleteAccess: AccessBinding? {
        DepartmentDeletionAccess.current(canDelete: session.canDeleteDepartment, binding: session.accessBinding())
    }

    private func departmentDeleteAction(_ name: String, access: AccessBinding?) -> (() -> Void)? {
        guard !name.isEmpty, let access, !pendingDepartmentDeletions.isPending(for: access) else { return nil }
        return {
            guard session.canDeleteDepartment, session.isServing(access) else { return }
            Haptics.selection()
            confirmingDepartmentDeletion = DepartmentDeletion(name: name, access: access)
        }
    }

    private func deleteDepartment(_ target: DepartmentDeletion) {
        guard session.canDeleteDepartment, session.isServing(target.access),
              let request = pendingDepartmentDeletions.begin(for: target.access) else { return }
        Task {
            defer { pendingDepartmentDeletions.finish(request, for: target.access) }
            if await session.deleteSection(name: target.name, expected: target.access),
               session.isServing(target.access) {
                Haptics.success()
            }
        }
    }

    // MARK: - Data

    /// The reader's activity level, which the roster preview folds by.
    private var activity: ActivityDetail { ActivityDetail(rawValue: activityDetail) ?? .phoneDefault }

    /// How much each Advanced row says, from Settings.
    private var density: RosterDensity { RosterDensity(stored: rosterDensity) }

    /// Every chat in roster order, as `chatSummaries` lists them. With
    /// previews, each line comes from `previewCache`, which folds a thread
    /// again only once it has changed; without, the cache lets go of what
    /// it holds.
    private func rosterSummaries(previews: Bool) -> [ChatSummary] {
        let state = session.state
        let all = state.chatSummaries(activity: activity, previews: false)
        guard previews else {
            previewCache.removeAll()
            return all
        }
        previewCache.keepOnly(Set(all.map(\.chat.threadId)))
        return all.map { summary in
            ChatSummary(
                chat: summary.chat,
                preview: previewCache.preview(forThread: summary.chat.threadId, in: state, detail: activity),
                lastActivity: summary.lastActivity,
                pinned: summary.pinned
            )
        }
    }

    private func waitingChats(_ approvals: [(threadId: String, message: Message)]) -> Set<String> {
        Set(approvals.compactMap { session.state.chat(forThread: $0.threadId)?.id })
    }

    private func members(of room: Room) -> [Bot] {
        room.memberIds.compactMap { session.state.bot($0) }
    }

    private func rosterIsEmpty() -> Bool {
        session.state.bots.allSatisfy { $0.hidden == true } && session.state.rooms.isEmpty
    }
}

/// A bot that was made for a department but could not be placed there.
private struct UnplacedBot: Identifiable {
    let bot: Bot
    let department: String
    var id: String { bot.id }
}

/// The floating pill: who is doing what right now, at a glance.
struct UpdatesPill: View {
    let updates: [ChatUpdate]
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 8) {
                if !updates.isEmpty {
                    HeadStack(colors: Array(updates.prefix(3).map(\.chat.color)))
                }
                VStack(alignment: .leading, spacing: 1) {
                    headline
                        .font(.seira(14, .semibold, relativeTo: .subheadline))
                        .foregroundStyle(updates.isEmpty ? Color.seiraInk3 : Color.seiraInk)
                        .lineLimit(1)

                    subline
                        .font(.seira(12, relativeTo: .caption))
                        .foregroundStyle(Color.seiraInk3)
                        .lineLimit(1)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.up")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(Color.seiraInk3)
            }
            .padding(.leading, updates.isEmpty ? 18 : 7)
            .padding(.trailing, 14)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .glassCapsule()
        .accessibilityLabel("Updates")
        .accessibilityIdentifier("updates-button")
    }

    @ViewBuilder private var headline: some View {
        HStack(spacing: 4) {
            if let first = updates.first {
                switch first.kind {
                case .needsYou:
                    Image(systemName: "hand.raised.fill")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(Color.seiraWarning)
                    Text("\(first.chat.name) needs you")
                case .working:
                    Text("\(first.chat.name) is working")
                case .toReview:
                    Text("\(first.chat.name) has an update")
                }
            } else {
                Text("All quiet")
            }
        }
    }

    private var subline: Text {
        guard let first = updates.first else { return Text("Nothing needs you") }
        let rest = updates.count - 1
        if rest == 0 { return Text(verbatim: first.line.isEmpty ? " " : first.line) }
        return rest == 1 ? Text("1 more update") : Text("\(rest) more updates")
    }
}

/// Up to three heads overlapping, the way a group of faces reads at a glance.
struct HeadStack: View {
    let colors: [String]
    var size: CGFloat = 28
    var overlap: CGFloat = 12

    var body: some View {
        HStack(spacing: -overlap) {
            ForEach(Array(colors.enumerated()), id: \.offset) { _, color in
                SeiraAvatarHead(look: SeiraLook(hair: "seira", color: color), size: size)
                    .background(Circle().fill(SeiraIdentity.plate(hex: color)))
                    .padding(2)
                    .background(Circle().fill(Color(uiColor: .systemBackground)))
            }
        }
    }
}

/// Connection state, shown only when it is not "fine".
struct StatusBanner: View {
    @EnvironmentObject private var session: Session

    var body: some View {
        let _ = busyFleetPass("status")
        Group {
            switch session.status {
            case .live, .unpaired:
                EmptyView()
            case .connecting:
                banner(Text("Connecting…"), systemImage: "arrow.triangle.2.circlepath", tint: .seiraInk2)
            case let .offline(reason):
                banner(Text(verbatim: reason), systemImage: "wifi.slash", tint: .seiraWarningText)
            case .unauthorized:
                banner(
                    session.computerNotVerified
                        ? Text("Couldn't verify your computer. Pair again from your computer's Settings.")
                        : Text("This device was unpaired on the computer."),
                    systemImage: "lock.slash",
                    tint: .seiraDangerText
                )
            }
        }
        .seiraAnimation(SeiraMotion.base, value: session.status)
    }

    private func banner(_ text: Text, systemImage: String, tint: Color) -> some View {
        Label { text } icon: { Image(systemName: systemImage) }
            .font(.seira(13, relativeTo: .footnote))
            .foregroundStyle(tint)
            .padding(.horizontal, 12)
            .padding(.vertical, 6)
            .glassCapsule(interactive: false)
            .padding(.bottom, 8)
    }
}

struct SearchHitRow: View {
    let hit: SearchHit

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: hit.role == .user ? "person.fill" : "bubble.left.fill")
                .foregroundStyle(Color.seiraInk3)
                .frame(width: 26, height: 26)
                .background(Circle().fill(Color.seiraTint))

            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    Text(hit.name)
                        .font(.seira(15, .semibold, relativeTo: .body))
                        .foregroundStyle(Color.seiraInk)
                    if let task = hit.task, !task.isEmpty {
                        Text(task)
                            .font(.seira(12, relativeTo: .caption))
                            .foregroundStyle(Color.seiraInk3)
                    }
                    Spacer()
                    Text(RelativeStamp.list(hit.at))
                        .font(.seira(12, relativeTo: .caption))
                        .monospacedDigit()
                        .foregroundStyle(Color.seiraInk3)
                }
                Text(hit.snippet)
                    .font(.seira(13, relativeTo: .subheadline))
                    .foregroundStyle(Color.seiraInk2)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)
            }
        }
        .padding(.vertical, 10)
        .contentShape(Rectangle())
    }
}

/// Timestamps the way a messaging app writes them.
enum RelativeStamp {
    /// Roster: time today, weekday this week, date beyond that.
    static func list(_ at: Double) -> String {
        guard at > 0 else { return "" }
        let date = Date(timeIntervalSince1970: at / 1000)
        let calendar = Calendar.current
        if calendar.isDateInToday(date) {
            return date.formatted(date: .omitted, time: .shortened)
        }
        if calendar.isDateInYesterday(date) { return "Yesterday" }
        if let week = calendar.date(byAdding: .day, value: -6, to: Date()), date > week {
            return date.formatted(.dateTime.weekday(.wide))
        }
        return date.formatted(.dateTime.day().month(.abbreviated))
    }

    /// In a transcript: enough to place a gap in the conversation.
    static func separator(_ date: Date) -> String {
        let calendar = Calendar.current
        let time = date.formatted(date: .omitted, time: .shortened)
        if calendar.isDateInToday(date) { return "Today \(time)" }
        if calendar.isDateInYesterday(date) { return "Yesterday \(time)" }
        return "\(date.formatted(.dateTime.day().month(.abbreviated))) \(time)"
    }
}

private struct RosterOffsetKey: PreferenceKey {
    static var defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = nextValue() }
}

/// Where the list was, kept outside SwiftUI state so a scroll redraws nothing until the bar should change.
private final class RosterScrollTracker {
    private var last: CGFloat = 0

    /// true to fold the bar, false to open it, nil to leave it: down past 60 points folds, up or near the top opens.
    func move(to offset: CGFloat) -> Bool? {
        let delta = offset - last
        guard abs(delta) >= 5 else { return nil }
        last = offset
        // A jump this large is the list being laid out again, after a pushed page or a refresh, not a scroll.
        guard abs(delta) < 240 else { return nil }
        if delta < 0, offset < -60 { return true }
        if delta > 4 || offset > -30 { return false }
        return nil
    }
}
