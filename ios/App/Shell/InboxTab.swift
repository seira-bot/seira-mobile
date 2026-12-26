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
        let needs = NeedsYou(updates: all, board: shown, moreAsks: session.state.moreAsks())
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
            let onBoard = showsBoard
            await reloadBoard(byPerson: true)
            if !onBoard {
                await session.loadOpenAsks()
                await reload()
                await reloadDecided()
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
            DecisionDeck(decisions: session.state.decisions()) { openAsk($0) }
        }
        work(needs.cards)
        if !decided.isEmpty && decidedBinding == session.accessBinding() {
            decidedList
        }
        news(reviews: reviews, finished: finished)
    }

    /// Opens the chat of a card, on the message that holds it.
    private func openAsk(_ ask: ChatUpdate) {
        Task {
            let chat = await session.chatToOpen(for: ask)
            open(chat)
            if let messageId = ask.messageId { session.focusAsk(messageId, inThread: chat.threadId) }
        }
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
        content(NeedsYou(
            updates: updates,
            board: board.state(for: session.accessBinding()),
            moreAsks: session.state.moreAsks()
        ).count)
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
