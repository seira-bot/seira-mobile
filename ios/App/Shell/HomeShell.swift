import CompanionCore
import SwiftUI

enum HomeTab: String, CaseIterable, Hashable {
    case chats, inbox, automations

    var title: LocalizedStringKey {
        switch self {
        case .chats: "Chats"
        case .inbox: "Inbox"
        case .automations: "Automations"
        }
    }

    var symbol: String {
        switch self {
        case .chats: "bubble.left.and.bubble.right"
        case .inbox: "tray"
        case .automations: "clock.arrow.circlepath"
        }
    }

    var icon: SeiraIcon {
        switch self {
        case .chats: .chat
        case .inbox: .inbox
        case .automations: .clock
        }
    }
}

enum HomeRoute: Hashable {
    case search
    case settings
    case teamMap
    case estates
    case departmentMemory
    case computers
    case botProfiles
    case briefing
    case connectedApps
    case usage
    case templates
    case importExport
    case archivedBots
    case automations(calendar: Bool)
    case botProfile(String)
    /// A folder of a Team Cloud's files; "" is the top.
    case teamFiles(path: String)
    case workflow(String)
    case workflowRun(String)
    /// A goal of the Board, by the id of its card.
    case boardGoal(String)
}

/// What the + in the home bar can make.
enum HomeNewAction: Hashable {
    case chat, bot, group, routine, department, templates, importing
}

/// The floating bar over every home tab: the computer and its pages on the left, new things and Settings on the right.
struct HomeTopBar: View {
    @Environment(\.openURL) private var openURL
    @EnvironmentObject private var session: Session
    @ObservedObject var workspaces: WorkspacePickerModel
    let openWorkspaces: () -> Void
    let route: (HomeRoute) -> Void
    let new: (HomeNewAction) -> Void
    /// On iPhone Duo the + and Settings move to the rail.
    var showsActions = true
    var openPlanUsage: () -> Void = {}
    @ObservedObject private var planUsage = PlanUsageStore.shared

    @AppStorage(PrefKey.advancedMode) private var advancedMode = false
    /// The computer last seen to be a Team Cloud, which is what has team files.
    @State private var teamFilesComputer: String?

    private var live: Bool { session.status == .live }

    /// Archived bots, counted only when the menu offers them: Advanced mode, admin pairing.
    private var archivedCount: Int {
        advancedMode && session.canArchiveBots ? ArchivedBots.of(session.state.bots).count : 0
    }

    private var workspaceName: String? {
        guard workspaces.state.visible, let current = workspaces.state.current else { return nil }
        return WorkspacePicker.name(current) ?? String(localized: "Unnamed workspace")
    }

    var body: some View {
        HStack(spacing: 10) {
            computerMenu
            Spacer(minLength: 0)
            if showsActions { HomeActionsCapsule(vertical: false, route: route, new: new) }
        }
        .padding(.horizontal, HomeRowMetrics.side)
        .padding(.top, 4)
        .frame(minHeight: 56)
        .task(id: "\(session.connection?.id ?? "")|\(live)") { await lookForTeamFiles() }
    }

    private var computerMenu: some View {
        Menu {
            Section("Computers") {
                ForEach(session.connections) { computer in
                    Button {
                        if computer.id != session.connection?.id { session.switchComputer(to: computer.id) }
                    } label: {
                        if computer.id == session.connection?.id {
                            Label { Text(verbatim: computer.name) } icon: { SeiraIcon.check.menuImage() }
                        } else {
                            Label { Text(verbatim: computer.name) } icon: { SeiraIcon.laptop.menuImage() }
                        }
                    }
                }
                Button { session.beginPairing() } label: { Label { Text("Pair a computer") } icon: { SeiraIcon.plus.menuImage() } }
            }
            Section("Workspace") {
                if let workspaceName {
                    Button(action: openWorkspaces) {
                        Label { Text(verbatim: workspaceName) } icon: { SeiraIcon.layers.menuImage() }
                    }
                }
                Button { route(.teamMap) } label: { Label { Text("Team map") } icon: { SeiraIcon.map.menuImage() } }
                teamFilesItem
                estatesItem
                if session.canAdminister {
                    Button { route(.departmentMemory) } label: { Label { Text("Department memory") } icon: { SeiraIcon.book.menuImage() } }
                }
                Button { route(.computers) } label: { Label { Text("Computers") } icon: { SeiraIcon.monitor.menuImage() } }
                Button { route(.botProfiles) } label: { Label { Text("Bot profiles") } icon: { SeiraIcon.users.menuImage() } }
                if session.canAdminister {
                    Button { route(.connectedApps) } label: { Label { Text("Connected apps") } icon: { SeiraIcon.plug.menuImage() } }
                    if planRings.isEmpty {
                        Button { route(.usage) } label: { Label { Text("AI usage") } icon: { SeiraIcon.gauge.menuImage() } }
                    }
                }
                if archivedCount > 0 {
                    Button { route(.archivedBots) } label: {
                        Label { Text("Archived bots") + Text(verbatim: " · \(archivedCount)") } icon: { SeiraIcon.inbox.menuImage() }
                    }
                    .accessibilityIdentifier("menu-archived-bots")
                }
            }
            planUsageSection
            Section {
                Button {
                    HomeLinks.requestFeature { openURL($0) }
                } label: {
                    Label("Request a feature", systemImage: "lightbulb")
                }
                .accessibilityLabel("Request a feature. Opens the Ideas page on GitHub in your browser.")
                .accessibilityIdentifier("home-menu-feature-request")
            }
        } label: {
            HStack(spacing: 9) {
                Circle()
                    .fill(live ? Color.seiraOk : Color.seiraInk3)
                    .frame(width: 8, height: 8)
                    .shadow(color: live ? Color.seiraOk.opacity(0.6) : .clear, radius: 4)
                Text(verbatim: session.connection?.name ?? String(localized: "Not connected"))
                    .font(.seira(15, .semibold, relativeTo: .subheadline))
                    .foregroundStyle(Color.seiraInk)
                    .lineLimit(1)
                SeiraGlyph(icon: .downc, size: 14, weight: 2.4)
                    .foregroundStyle(Color.seiraInk2)
            }
            .padding(.horizontal, 16)
            .frame(height: 46)
            .contentShape(Capsule())
        }
        .buttonStyle(SeiraPressStyle(scale: 1.1))
        .glassCapsule()
        .accessibilityLabel(Text("Computer and workspace"))
        .accessibilityIdentifier("home-menu")
    }

    @ViewBuilder private var teamFilesItem: some View {
        if let teamFilesComputer, teamFilesComputer == session.connection?.id {
            Button { route(.teamFiles(path: "")) } label: { Label { Text("Files") } icon: { SeiraIcon.folder.menuImage() } }
                .accessibilityIdentifier("home-menu-team-files")
        }
    }

    private func lookForTeamFiles() async {
        guard live, let id = session.connection?.id, let config = await session.configStatus() else { return }
        teamFilesComputer = config.team == nil ? nil : id
    }

    @ViewBuilder private var estatesItem: some View {
        if advancedMode {
            Button { route(.estates) } label: { Label { Text("Estates") } icon: { SeiraIcon.globe.menuImage() } }
                .accessibilityIdentifier("home-menu-estates")
        }
    }

    private var planRings: [PlanRing] { planUsage.rings(for: session) }

    /// One row per plan in place of the AI usage row. A tap opens the bars.
    @ViewBuilder private var planUsageSection: some View {
        let rings = planRings
        if !rings.isEmpty {
            Section("AI usage") {
                ForEach(rings, id: \.engine) { ring in
                    Button(action: openPlanUsage) {
                        Label {
                            Text(verbatim: ring.name)
                            Text(verbatim: PlanUsageText.detail(ring))
                        } icon: {
                            ring.menuImage()
                        }
                    }
                    .accessibilityIdentifier("home-menu-plan-usage.\(ring.engine)")
                }
            }
        }
    }
}

/// The + menu and the Settings button on one glass capsule, across in the home bar or down in the Duo rail.
struct HomeActionsCapsule: View {
    @EnvironmentObject private var session: Session
    @AppStorage(PrefKey.advancedMode) private var advancedMode = false
    let vertical: Bool
    let route: (HomeRoute) -> Void
    let new: (HomeNewAction) -> Void

    var body: some View {
        let layout = vertical ? AnyLayout(VStackLayout(spacing: 0)) : AnyLayout(HStackLayout(spacing: 0))
        return layout {
            Menu {
                Button { new(.chat) } label: { Label { Text("New chat") } icon: { SeiraIcon.compose.menuImage() } }
                Button { new(.bot) } label: { Label { Text("New bot") } icon: { SeiraIcon.user.menuImage() } }
                Button { new(.group) } label: { Label { Text("New group") } icon: { SeiraIcon.users.menuImage() } }
                Button { new(.routine) } label: { Label { Text("New routine") } icon: { SeiraIcon.clock.menuImage() } }
                if session.canAdminister {
                    Divider()
                    Button { new(.department) } label: { Label { Text("New department") } icon: { SeiraIcon.folder.menuImage() } }
                    if advancedMode {
                        Button { new(.templates) } label: { Label { Text("Templates") } icon: { SeiraIcon.file.menuImage() } }
                        Button { new(.importing) } label: { Label { Text("Import") } icon: { SeiraIcon.swap.menuImage() } }
                    }
                }
            } label: {
                glyph(.plus)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("New"))
            .accessibilityIdentifier("home-new-chat")
            Button { route(.settings) } label: { glyph(.user) }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("Settings"))
                .accessibilityIdentifier("home-profile")
        }
        .padding(3)
        .glassCapsule()
    }

    private func glyph(_ icon: SeiraIcon) -> some View {
        SeiraGlyph(icon: icon, size: 22)
            .foregroundStyle(Color.seiraInk)
            .frame(width: vertical ? 42 : 44, height: vertical ? 44 : 40)
            .contentShape(Capsule())
    }
}

/// A home tab's title, under the floating bar.
struct HomeTitle: View {
    let text: LocalizedStringKey

    var body: some View {
        Text(text)
            .font(.seiraDisplay(34))
            .tracking(-0.9)
            .foregroundStyle(Color.seiraInk)
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, HomeRowMetrics.side + 2)
            .padding(.top, 4)
            .padding(.bottom, 10)
            .accessibilityAddTraits(.isHeader)
    }
}

/// The floating tab bar of the home screen, with search beside it. A drag
/// along the bar moves the selection with the finger and commits on release.
struct HomeTabBar: View {
    @Binding var tab: HomeTab
    let inboxCount: Int
    let automationsNeedYou: Bool
    let openSearch: () -> Void

    @GestureState private var lensX: CGFloat?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static let height: CGFloat = 64
    private static let inset: CGFloat = 4

    var body: some View {
        HStack(spacing: 10) {
            tabs
            GlassIconButton(icon: .search, size: Self.height, glyph: 26, action: openSearch)
                .accessibilityLabel("Search chats and bots")
                .accessibilityIdentifier("home-search")
        }
        .frame(maxWidth: 440)
        .padding(.horizontal, 20)
        .padding(.top, 8)
        .padding(.bottom, 4)
        .frame(maxWidth: .infinity)
    }

    private var tabs: some View {
        GeometryReader { proxy in
            let cell = (proxy.size.width - Self.inset * 2) / CGFloat(HomeTab.allCases.count)
            let shown = highlighted(cell: cell)
            ZStack(alignment: .leading) {
                HomeTabLens(lifted: lensX != nil)
                    .frame(width: cell, height: Self.height - Self.inset * 2)
                    .offset(x: lensX ?? Self.inset + cell * CGFloat(index(of: tab)))
                items(shown: shown)
            }
            .frame(width: proxy.size.width, height: Self.height)
            .contentShape(Capsule())
            .highPriorityGesture(drag(cell: cell))
            .animation(motion, value: lensX)
            .animation(motion, value: tab)
            .onValueChange(of: shown) { _ in Haptics.selection() }
        }
        .frame(height: Self.height)
        .glassCapsule(interactive: false)
    }

    private func items(shown: HomeTab) -> some View {
        HStack(spacing: 0) {
            ForEach(HomeTab.allCases, id: \.self) { item in
                Button { tab = item } label: {
                    label(for: item, selected: item == shown)
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("tab-\(item.rawValue)")
                .accessibilityAddTraits(tab == item ? .isSelected : [])
                .accessibilityValue(AutomationsDot.spoken(item, needsYou: automationsNeedYou))
            }
        }
        .padding(.horizontal, Self.inset)
    }

    private var motion: Animation? {
        reduceMotion ? nil : .spring(response: 0.34, dampingFraction: 0.74)
    }

    private func index(of item: HomeTab) -> Int {
        HomeTab.allCases.firstIndex(of: item) ?? 0
    }

    private func clampedX(_ location: CGFloat, cell: CGFloat) -> CGFloat {
        let last = Self.inset + cell * CGFloat(HomeTab.allCases.count - 1)
        return min(max(location - cell / 2, Self.inset), last)
    }

    private func item(at x: CGFloat, cell: CGFloat) -> HomeTab {
        guard cell > 0 else { return tab }
        let index = Int(((x - Self.inset) / cell).rounded())
        return HomeTab.allCases[min(max(index, 0), HomeTab.allCases.count - 1)]
    }

    private func highlighted(cell: CGFloat) -> HomeTab {
        guard let lensX else { return tab }
        return item(at: lensX, cell: cell)
    }

    private func drag(cell: CGFloat) -> some Gesture {
        DragGesture(minimumDistance: 8)
            .updating($lensX) { value, state, _ in
                state = clampedX(value.location.x, cell: cell)
            }
            .onEnded { value in
                tab = item(at: clampedX(value.location.x, cell: cell), cell: cell)
            }
    }

    private func label(for item: HomeTab, selected: Bool) -> some View {
        let tint: Color = selected ? .seiraAccFg : .seiraInk
        let scale: CGFloat = selected && lensX != nil ? 1.17 : 1
        return VStack(spacing: 2) {
            ZStack(alignment: .topTrailing) {
                SeiraGlyph(icon: item.icon, size: 25, filled: selected)
                    .frame(height: 26)
                if item == .inbox, inboxCount > 0 { badge }
                if item == .automations, automationsNeedYou { AutomationsDot().offset(x: 4, y: -1) }
            }
            Text(item.title)
                .font(.seira(11, .semibold, relativeTo: .caption2))
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .dynamicTypeSize(...DynamicTypeSize.xxLarge)
        }
        .foregroundStyle(tint)
        .scaleEffect(scale)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .contentShape(Rectangle())
    }

    private var badge: some View {
        Text(verbatim: inboxCount > 99 ? "99+" : "\(inboxCount)")
            .font(.system(size: 12, weight: .bold))
            .foregroundStyle(Color.seiraOnAcc)
            .padding(.horizontal, 5)
            .frame(minWidth: 19, minHeight: 19)
            .background(Color.seiraAcc, in: Capsule())
            .offset(x: 12, y: -4)
            .accessibilityLabel("\(inboxCount) waiting")
    }
}

/// The selection of the tab bar. It grows while a finger drags it.
private struct HomeTabLens: View {
    let lifted: Bool

    var body: some View {
        Capsule()
            .fill(Color.seiraInk.opacity(lifted ? 0.06 : 0.10))
            .modifier(HomeTabLensGlass(lifted: lifted))
            .scaleEffect(x: lifted ? 1.16 : 1, y: lifted ? 1.34 : 1)
            .accessibilityHidden(true)
    }
}

private struct HomeTabLensGlass: ViewModifier {
    let lifted: Bool

    func body(content: Content) -> some View {
        if #available(iOS 26.0, *) {
            content.glassEffect(lifted ? .clear : .identity, in: Capsule())
        } else {
            content.overlay(Capsule().strokeBorder(Color.seiraLine2, lineWidth: lifted ? 1 : 0))
        }
    }
}
