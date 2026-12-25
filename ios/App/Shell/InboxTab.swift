import CompanionCore
import SwiftUI

struct InboxTab: View {
    private enum Segment: Hashable { case inbox, board }

    /// A change starts a new read of the Board.
    private struct BoardRead: Equatable {
        let binding: AccessBinding?
        let status: Session.Status
        let segment: Segment
    }

    /// A change starts a new read of what was answered.
    private struct DecidedRead: Equatable {
        let binding: AccessBinding?
        let status: Session.Status
        let open: [String]
    }

    /// The computer that a new todo is for.
    private struct NewTodo: Identifiable {
        let id = UUID()
        let binding: AccessBinding?
    }

    @ObservedObject var board: BoardModel
    @ObservedObject var todos: TodoModel
    let open: (Chat) -> Void
    let openGoal: (String) -> Void
    var openBriefing: () -> Void = {}

    @EnvironmentObject private var session: Session
    @EnvironmentObject private var briefing: BriefingStore
    @AppStorage(PrefKey.activityDetail) private var activityDetail = ActivityDetail.phoneDefault.rawValue
    @State private var runs: [RoutineRun] = []
    @State private var segment = Segment.inbox
    @State private var redo: BoardRedo?
    @State private var newTodo: NewTodo?
    @State private var decided: [AnsweredAsk] = []
    /// The computer `decided` was read from, so another one never shows it.
    @State private var decidedBinding: AccessBinding?

    private var updates: [ChatUpdate] {
        session.state.updates(detail: ActivityDetail(rawValue: activityDetail) ?? .phoneDefault)
    }

    var body: some View {
        let shown = board.state(for: session.accessBinding())
        let all = updates
        let needs = NeedsYou(updates: all, board: shown)
        let showsBoard = shown.isOffered && segment == .board
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 12) {
                HStack(alignment: .top, spacing: 0) {
                    HomeTitle(text: "Inbox")
                    if showsBoard, todos.isOffered(for: session.accessBinding()), !Todos.bots(session.state.bots).isEmpty {
                        HomeGroupIconButton(icon: .plus, label: Text("Add a todo")) {
                            Haptics.selection()
                            todos.forgetAdd()
                            newTodo = NewTodo(binding: session.accessBinding())
                        }
                        .accessibilityIdentifier("board-todo-add")
                        .padding(.trailing, HomeRowMetrics.side)
                    }
                }
                if shown.isOffered {
                    SeiraSegments(selection: $segment, options: [(Segment.inbox, "Inbox"), (Segment.board, "Board")])
                        .padding(.horizontal, HomeRowMetrics.side)
                }
                if showsBoard {
                    InboxBoard(
                        board: shown,
                        needs: needs,
                        moves: board.moves(for: session.accessBinding()),
                        retry: { Task { await reloadBoard(byPerson: true) } },
                        move: { move($0) },
                        openGoal: { openGoal($0.id) },
                        open: open
                    )
                } else {
                    inbox(needs, updates: all)
                }
            }
            .padding(.bottom, 12)
        }
        .refreshable {
            if showsBoard {
                await reloadBoard(byPerson: true)
            } else {
                await reload()
                await reloadDecided()
                await reloadBoard(byPerson: true)
            }
        }
        .task { await reload() }
        .task(id: DecidedRead(
            binding: session.accessBinding(),
            status: session.status,
            open: needs.chats.map { "\($0.id)|\($0.line)" }
        )) {
            guard session.status != .connecting else { return }
            await reloadDecided()
        }
        .task(id: BoardRead(binding: session.accessBinding(), status: session.status, segment: segment)) {
            guard session.status != .connecting else { return }
            await reloadBoard()
        }
        .task(id: shown.cards == nil ? nil : session.accessBinding()) {
            // The Board can also load later, by a read that the session starts itself.
            guard shown.cards != nil else { return }
            await session.checkBoardMoves()
            await session.checkTodos()
        }
        .modifier(BoardRedoAlert(redo: $redo))
        .sheet(item: $newTodo) { NewTodoSheet(todos: todos, binding: $0.binding) }
    }

    private func reloadBoard(byPerson: Bool = false) async {
        await session.refreshBoard(byPerson: byPerson)
        await session.checkBoardMoves()
        await session.checkTodos()
    }

    private func move(_ card: BoardCard) {
        redo = session.startBoardMove(card)
    }

    @ViewBuilder
    private func inbox(_ needs: NeedsYou, updates: [ChatUpdate]) -> some View {
        let reviews = updates.filter { $0.kind == .toReview }
        let finished = InboxLogic.finishedRuns(runs.filter { !needs.lists($0) })
        if BriefingRules.showsEntry(briefing.view) {
            briefingEntry
        }
        if needs.isCaughtUp, session.state.answered { quietCard }
        if !needs.chats.isEmpty {
            DecisionDeck(decisions: needs.chats, open: open)
        }
        work(needs.cards)
        if !decided.isEmpty && decidedBinding == session.accessBinding() {
            decidedList
        }
        news(reviews: reviews, finished: finished)
    }

    /// The work of the Board that needs the person, as rows of the list around it.
    private func work(_ cards: [BoardCard]) -> some View {
        let moves = board.moves(for: session.accessBinding())
        return ForEach(cards, id: \.place) { card in
            BoardCardPanel(card: card, detail: card.detail, moves: moves, move: { move($0) }) { target in
                Task { await session.openNotification(target) }
            }
        }
    }

    private func reloadDecided() async {
        let binding = session.accessBinding()
        let result = await session.answeredAsks()
        guard !Task.isCancelled, binding == session.accessBinding() else { return }
        switch result {
        case .loaded(let items):
            decided = items
            decidedBinding = binding
        case .unavailable: decided = []
        case .failed: break
        }
    }

    @ViewBuilder private var decidedList: some View {
        Text("Decided")
            .font(.seira(19, .semibold, relativeTo: .title3))
            .foregroundStyle(Color.seiraInk)
            .padding(.horizontal, HomeRowMetrics.side + 2)
            .padding(.top, 14)
            .accessibilityAddTraits(.isHeader)
        ForEach(decided) { ask in
            decidedRow(ask)
        }
    }

    private func decidedRow(_ ask: AnsweredAsk) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(verbatim: ask.title)
                .font(.seira(16.5, .medium, relativeTo: .body))
                .foregroundStyle(Color.seiraInk)
                .lineLimit(3)
            decidedAnswer(ask)
                .font(.seira(13.5, relativeTo: .caption))
                .foregroundStyle(Color.seiraInk2)
                .lineLimit(3)
            HStack(spacing: 4) {
                if let bot = session.state.bot(ask.botId) {
                    Text(verbatim: bot.name)
                }
                if let name = ask.answeredBy?.name {
                    Text("by \(name)")
                }
            }
            .font(.seira(12.5, relativeTo: .caption))
            .foregroundStyle(Color.seiraInk3)
            .lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, HomeRowMetrics.side + 2)
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
    }

    private func decidedAnswer(_ ask: AnsweredAsk) -> Text {
        if ask.answer == "answer" { return Text(verbatim: ask.text ?? "") }
        let verdict = ask.answer == "allow" ? Text("Allowed") : Text("Denied")
        guard let tool = ask.tool else { return verdict }
        return verdict + Text(verbatim: " · \(tool)")
    }

    private var briefingEntry: some View {
        Button(action: openBriefing) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Your morning")
                        .font(.seira(16, .semibold, relativeTo: .body))
                        .foregroundStyle(Color.seiraInk)
                    Text("A few things need you today.")
                        .font(.seira(13, relativeTo: .caption))
                        .foregroundStyle(Color.seiraInk2)
                        .lineLimit(2)
                }
                Spacer(minLength: 0)
                Text(verbatim: "\(briefing.view?.cards.count ?? 0)")
                    .font(.seira(15, .medium, relativeTo: .body))
                    .foregroundStyle(Color.seiraInk3)
            }
            .padding(16)
            .frame(minHeight: 64)
            .frame(maxWidth: .infinity, alignment: .leading)
            .inboxPanel()
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .padding(.horizontal, HomeRowMetrics.side)
        .accessibilityIdentifier("briefing-entry")
    }

    private var quietCard: some View {
        VStack(spacing: 6) {
            Text("All caught up")
                .font(.seira(19, .semibold, relativeTo: .title3))
                .foregroundStyle(Color.seiraInk)
            Text("Nothing waits for your answer right now.")
                .font(.seira(15, relativeTo: .body))
                .foregroundStyle(Color.seiraInk2)
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(.vertical, 34)
        .padding(.horizontal, 16)
        .inboxPanel()
        .padding(.horizontal, HomeRowMetrics.side)
    }

    @ViewBuilder
    private func news(reviews: [ChatUpdate], finished: [RoutineRun]) -> some View {
        Text("Updates")
            .font(.seira(19, .semibold, relativeTo: .title3))
            .foregroundStyle(Color.seiraInk)
            .padding(.horizontal, HomeRowMetrics.side + 2)
            .padding(.top, 14)
            .accessibilityAddTraits(.isHeader)
        if reviews.isEmpty && finished.isEmpty {
            Text("Finished and failed work shows up here.")
                .font(.seira(14, relativeTo: .subheadline))
                .foregroundStyle(Color.seiraInk3)
                .padding(.horizontal, HomeRowMetrics.side + 2)
        } else {
            VStack(spacing: 0) {
                ForEach(Array(reviews.enumerated()), id: \.element.id) { index, update in
                    if index > 0 { rowDivider }
                    Button { open(update.chat) } label: {
                        InboxRow(title: update.chat.name, line: update.line) {
                            ChatAvatarView(
                                chat: update.chat, size: 40,
                                state: CharacterMood.forChat(update.chat, in: session.state),
                                members: session.state.members(of: update.chat)
                            )
                        }
                    }
                    .buttonStyle(HomeRowButtonStyle())
                }
                ForEach(Array(finished.enumerated()), id: \.element.id) { index, run in
                    if index > 0 || !reviews.isEmpty { rowDivider }
                    Button { openRun(run) } label: {
                        InboxRow(title: run.routineName, line: run.error ?? run.output ?? "") {
                            Image(systemName: run.status.routineStatusSymbol)
                                .font(.system(size: 18, weight: .medium))
                                .foregroundStyle(run.status.routineStatusTint)
                                .frame(width: 40, height: 40)
                                .background(Color.seiraS2, in: Circle())
                        }
                    }
                    .buttonStyle(HomeRowButtonStyle())
                }
            }
            .inboxPanel()
            .padding(.horizontal, HomeRowMetrics.side)
        }
    }

    private var rowDivider: some View {
        Rectangle()
            .fill(Color.seiraLine)
            .frame(height: 0.5)
            .padding(.leading, 69)
    }

    private func openRun(_ run: RoutineRun) {
        guard let threadId = run.threadId,
              let target = NotificationTarget(botId: run.botId, threadId: threadId) else { return }
        Task { await session.openNotification(target) }
    }

    private func reload() async {
        runs = await session.loadRoutines().runs
    }
}

/// A title and a line with a picture before them. A tap on it opens something.
struct InboxRow<Leading: View>: View {
    let title: String
    let line: String
    @ViewBuilder let leading: () -> Leading

    var body: some View {
        HStack(spacing: 13) {
            leading()
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: title)
                    .font(.seira(16.5, .medium, relativeTo: .body))
                    .foregroundStyle(Color.seiraInk)
                    .lineLimit(1)
                if !line.isEmpty {
                    Text(verbatim: line)
                        .font(.seira(13.5, relativeTo: .caption))
                        .foregroundStyle(Color.seiraInk2)
                        .lineLimit(2)
                }
            }
            Spacer(minLength: 0)
            SeiraGlyph(icon: .right, size: 16, weight: 2.2)
                .foregroundStyle(Color.seiraInk3)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
        .frame(minHeight: 60)
        .contentShape(Rectangle())
    }
}

/// Gives the number of things that need the person to its content, and follows the reads of the Board.
struct NeedsYouCount<Content: View>: View {
    @ObservedObject var board: BoardModel
    let updates: [ChatUpdate]
    @ViewBuilder let content: (Int) -> Content

    @EnvironmentObject private var session: Session

    var body: some View {
        content(NeedsYou(updates: updates, board: board.state(for: session.accessBinding())).count)
    }
}

private struct DecisionCard: View {
    let update: ChatUpdate
    let open: (Chat) -> Void

    @EnvironmentObject private var session: Session
    @State private var answering = false

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .top, spacing: 12) {
                ChatAvatarView(
                    chat: update.chat, size: 40,
                    state: CharacterMood.forChat(update.chat, in: session.state),
                    members: session.state.members(of: update.chat)
                )
                VStack(alignment: .leading, spacing: 3) {
                    Text(verbatim: update.chat.name)
                        .font(.seira(16, .semibold, relativeTo: .body))
                        .foregroundStyle(Color.seiraInk)
                    Text(verbatim: update.line.isEmpty ? " " : update.line)
                        .font(.seira(14, relativeTo: .subheadline))
                        .foregroundStyle(Color.seiraInk2)
                        .lineLimit(4)
                }
                Spacer(minLength: 0)
            }
            actions
        }
        .padding(18)
        .background(Color.seiraS1, in: RoundedRectangle(cornerRadius: 30, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 30, style: .continuous).strokeBorder(Color.seiraLine, lineWidth: 0.5))
        .shadow(color: .black.opacity(0.18), radius: 18, y: 8)
    }

    @ViewBuilder private var actions: some View {
        switch InboxLogic.action(for: update.card) {
        case let .options(labels, primary):
            VStack(alignment: .leading, spacing: 8) {
                ForEach(labels, id: \.self) { label in
                    pill(Text(verbatim: label), primary: label == primary) { answer(label) }
                }
                pill(Text("Open in chat"), primary: false) { open(update.chat) }
            }
        case .answerInChat:
            pill(Text("Answer in chat"), primary: true) { open(update.chat) }
        }
    }

    private func pill(_ label: Text, primary: Bool, action: @escaping () -> Void) -> some View {
        let fill: Color = primary ? .seiraAcc : .seiraS2
        let ink: Color = primary ? .seiraOnAcc : .seiraFg
        return Button(action: action) {
            label
                .font(.seira(14, .semibold, relativeTo: .subheadline))
                .foregroundStyle(ink)
                .padding(.horizontal, 14)
                .frame(minHeight: 44)
                .background(fill, in: Capsule())
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .disabled(answering)
    }

    private func answer(_ choice: String) {
        guard let card = update.card, !answering else { return }
        Haptics.selection()
        answering = true
        Task {
            await session.answer(chat: update.chat, card: card, choice: choice, rememberingPermission: false)
            answering = false
        }
    }
}

/// The decisions as a stack of cards, one in front. A swipe never answers: right asks to confirm the
/// main answer (seira-bot/seira#602), left only moves the card to the back of the stack. The confirmation
/// shows the request itself and holds only for that request on the runtime it was shown for.
private struct DecisionDeck: View {
    let decisions: [ChatUpdate]
    let open: (Chat) -> Void

    @EnvironmentObject private var session: Session
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var later: [String] = []
    @State private var dragX: CGFloat = 0
    @State private var confirming: ChatUpdate?
    @State private var confirmingRuntime: RuntimeBinding?

    private static let threshold: CGFloat = 110

    private var deck: [ChatUpdate] {
        let back = later.compactMap { id in decisions.first { $0.id == id } }
        return decisions.filter { !later.contains($0.id) } + back
    }

    var body: some View {
        let cards = deck
        VStack(spacing: 10) {
            ZStack(alignment: .top) {
                ForEach(Array(cards.prefix(3).enumerated().reversed()), id: \.element.id) { index, update in
                    card(update, index: index)
                }
            }
            .padding(.bottom, CGFloat(min(cards.count, 3) - 1) * 12)
            hint(count: cards.count)
        }
        .padding(.horizontal, HomeRowMetrics.side)
        .confirmationDialog(
            Text(confirmTitle),
            isPresented: Binding(get: { confirming != nil }, set: { if !$0 { endConfirming() } }),
            titleVisibility: .visible,
            presenting: confirming
        ) { update in
            if case let .options(_, primary?) = InboxLogic.action(for: update.card) {
                Button { confirm(update, primary) } label: { Text(verbatim: primary) }
            }
            Button("Open in chat") { open(update.chat) }
            Button("Cancel", role: .cancel) {}
        } message: { update in
            Text(verbatim: Self.request(update))
        }
        // The confirmation belongs to one request on one runtime: it closes when either goes away.
        .onValueChange(of: session.runtimeGeneration) { _ in endConfirming() }
        .onValueChange(of: decisions.compactMap { $0.card?.requestId }) { pending in
            guard let id = confirming?.card?.requestId, !pending.contains(id) else { return }
            endConfirming()
        }
    }

    /// What the person is asked to approve, as the card says it: its title, what it does, the card's line and the tool.
    static func request(_ update: ChatUpdate) -> String {
        let card = update.card
        var shown: [String] = []
        for part in [card?.title, card?.subtitle, update.line, card?.tool] {
            let text = part?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if !text.isEmpty, !shown.contains(text) { shown.append(text) }
        }
        return shown.joined(separator: "\n")
    }

    private func beginConfirming(_ update: ChatUpdate) {
        confirmingRuntime = session.currentRuntimeBinding()
        confirming = update
    }

    private func endConfirming() {
        confirming = nil
        confirmingRuntime = nil
    }

    /// Sends the answer only if the same request still waits, on the runtime the confirmation was shown for.
    private func confirm(_ update: ChatUpdate, _ choice: String) {
        let runtime = confirmingRuntime
        endConfirming()
        guard let runtime, session.isCurrent(runtime),
              let requestId = update.card?.requestId,
              let current = decisions.first(where: { $0.card?.requestId == requestId }) else {
            Haptics.notification(.error)
            return
        }
        answer(current, choice, confirmedFor: runtime)
    }

    private var confirmTitle: String {
        guard let confirming else { return "" }
        return String(localized: "Answer \(confirming.chat.name)?")
    }

    private func card(_ update: ChatUpdate, index: Int) -> some View {
        let front = index == 0
        return DecisionCard(update: update, open: open)
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(front ? "decision-card" : "decision-card-behind")
            .allowsHitTesting(front)
            .accessibilityHidden(!front)
            .scaleEffect(1 - CGFloat(index) * 0.05, anchor: .top)
            .offset(y: CGFloat(index) * 12)
            .opacity(front ? 1 : 0.75 - Double(index) * 0.2)
            .offset(x: front ? dragX : 0)
            .rotationEffect(.degrees(front ? Double(dragX / 28) : 0), anchor: .bottom)
            .simultaneousGesture(swipe(update))
            .accessibilityAction(named: Text("Later")) { moveBack(update) }
    }

    private func swipe(_ update: ChatUpdate) -> some Gesture {
        DragGesture(minimumDistance: 24)
            .onChanged { value in
                guard abs(value.translation.width) > abs(value.translation.height) else { return }
                dragX = value.translation.width
            }
            .onEnded { value in
                let x = value.translation.width
                if x > Self.threshold {
                    Haptics.selection()
                    if case .options(_, _?) = InboxLogic.action(for: update.card) {
                        beginConfirming(update)
                    } else {
                        open(update.chat)
                    }
                } else if x < -Self.threshold {
                    moveBack(update)
                }
                withAnimation(reduceMotion ? nil : .spring(response: 0.42, dampingFraction: 0.72)) { dragX = 0 }
            }
    }

    private func moveBack(_ update: ChatUpdate) {
        guard decisions.count > 1 else { return }
        Haptics.selection()
        withAnimation(reduceMotion ? nil : .spring(response: 0.42, dampingFraction: 0.8)) {
            later.removeAll { $0 == update.id }
            later.append(update.id)
        }
    }

    private func hint(count: Int) -> some View {
        HStack {
            Text(verbatim: "← ") + Text("Later")
            Spacer(minLength: 8)
            Text(count == 1 ? "1 waiting" : "\(count) waiting")
            Spacer(minLength: 8)
            Text("Answer") + Text(verbatim: " →")
        }
        .font(.seira(13, relativeTo: .caption))
        .foregroundStyle(Color.seiraInk3)
        .padding(.horizontal, 6)
        .accessibilityHidden(true)
    }

    /// The task carries the runtime the person confirmed. The session checks it again when the request goes out,
    /// against the live pending state of this thread and request, and sends nothing if either has changed since.
    private func answer(_ update: ChatUpdate, _ choice: String, confirmedFor runtime: RuntimeBinding) {
        guard let card = update.card else { return }
        Haptics.selection()
        Task {
            await session.answer(
                chat: update.chat, card: card, choice: choice, rememberingPermission: false, confirmedFor: runtime
            )
        }
    }
}

/// The plain grouped surface of the Inbox: a soft panel with a hairline.
struct InboxPanel: ViewModifier {
    func body(content: Content) -> some View {
        content
            .background(Color.seiraPanel, in: RoundedRectangle(cornerRadius: 28, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 28, style: .continuous).strokeBorder(Color.seiraLine, lineWidth: 0.5))
    }
}

extension View {
    func inboxPanel() -> some View { modifier(InboxPanel()) }
}
