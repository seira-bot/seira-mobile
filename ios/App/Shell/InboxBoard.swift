import CompanionCore
import SwiftUI

/// The Board in the Inbox: every column with its cards. Its parts are rows of the list around it.
struct InboxBoard: View {
    let board: BoardState
    let needs: NeedsYou
    let moves: BoardMoves
    let retry: () -> Void
    let move: (BoardCard) -> Void
    let openGoal: (BoardCard) -> Void
    let open: (Chat) -> Void

    @EnvironmentObject private var session: Session

    var body: some View {
        if let problem = board.problem {
            BoardProblemCard(problem: problem, retry: retry)
        }
        if board.isEmpty, needs.chatsOffBoard.isEmpty {
            Text("Work you hand to bots shows up here.")
                .font(.seira(15, relativeTo: .body))
                .foregroundStyle(Color.seiraInk2)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 34)
                .padding(.horizontal, 16)
                .inboxPanel()
                .padding(.horizontal, HomeRowMetrics.side)
        } else if board.cards != nil {
            ForEach(BoardColumn.allCases, id: \.self) { column in
                let cards = board.cards(in: column).filter { !needs.isAnswered($0) }
                let chats = column == .needsYou ? needs.chatsOffBoard : []
                header(column, count: column == .needsYou ? needs.count : board.count(in: column))
                ForEach(chats) { chatRow($0) }
                if cards.isEmpty, chats.isEmpty {
                    Text("Nothing here")
                        .font(.seira(14, relativeTo: .subheadline))
                        .foregroundStyle(Color.seiraInk3)
                        .padding(.horizontal, HomeRowMetrics.side + 2)
                } else {
                    ForEach(cards, id: \.place) { card in
                        if card.isGoal {
                            goalRow(card)
                        } else {
                            BoardCardPanel(card: card, detail: card.detail, moves: moves, move: move) { target in
                                Task { await session.openNotification(target) }
                            }
                        }
                    }
                }
            }
        }
    }

    private func header(_ column: BoardColumn, count: Int) -> some View {
        HStack(spacing: 8) {
            Text(Self.title(column))
                .font(.seira(19, .semibold, relativeTo: .title3))
                .foregroundStyle(Color.seiraInk)
            Text(verbatim: "\(count)")
                .font(.seira(15, .medium, relativeTo: .body))
                .foregroundStyle(Color.seiraInk3)
        }
        .padding(.horizontal, HomeRowMetrics.side + 2)
        .padding(.top, 10)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
    }

    private static func title(_ column: BoardColumn) -> LocalizedStringKey {
        switch column {
        case .todo: "To do"
        case .working: "Working"
        case .needsYou: "Needs you"
        case .done: "Done"
        }
    }

    private func chatRow(_ update: ChatUpdate) -> some View {
        Button { open(update.chat) } label: {
            InboxRow(title: update.chat.name, line: update.line) {
                ChatAvatarView(
                    chat: update.chat, size: 40,
                    state: CharacterMood.forChat(update.chat, in: session.state),
                    members: session.state.members(of: update.chat)
                )
            }
        }
        .buttonStyle(.plain)
        .inboxPanel()
        .padding(.horizontal, HomeRowMetrics.side)
        .accessibilityIdentifier("board-chat.\(update.chat.id)")
    }

    private func goalRow(_ goal: BoardCard) -> some View {
        Button { openGoal(goal) } label: {
            BoardCardRow(
                card: goal, bot: session.state.bot(goal.botId), opens: true,
                summary: BoardGoalSummary.text(goal, on: board)
            )
        }
        .buttonStyle(.plain)
        .inboxPanel()
        .padding(.horizontal, HomeRowMetrics.side)
        .accessibilityIdentifier("board-goal.\(goal.id)")
    }
}

/// "2 of 3 done · 1 needs you".
enum BoardGoalSummary {
    static func text(_ goal: BoardCard, on board: BoardState) -> Text {
        let progress = board.progress(of: goal)
        let asking = board.needsYou(in: goal.id)
        var text = Text("\(progress.done) of \(progress.total) done")
        if asking > 0 { text = text + Text(verbatim: " · ") + Text("\(asking) need you") }
        // A goal works between two hand-offs too, when every part so far is done.
        if goal.column == .working, progress.done == progress.total {
            text = text + Text(verbatim: " · ") + Text("Working")
        }
        return text
    }
}

/// One piece of work with its menu. A tap opens its conversation.
struct BoardCardPanel: View {
    let card: BoardCard
    let detail: String?
    let moves: BoardMoves
    let move: (BoardCard) -> Void
    let open: (NotificationTarget) -> Void

    @EnvironmentObject private var session: Session

    var body: some View {
        HStack(spacing: 0) {
            content
            if let column = moves.target(of: card) {
                BoardMoveMenu(card: card, column: column) { move(card) }
                    .disabled(moves.isMoving(card))
                    .padding(.trailing, 6)
            }
        }
        .inboxPanel()
        .padding(.horizontal, HomeRowMetrics.side)
    }

    @ViewBuilder private var content: some View {
        if let target = card.target(in: session.state) {
            Button { open(target) } label: { row(opens: true) }
                .buttonStyle(.plain)
        } else {
            row(opens: false)
                .accessibilityElement(children: .combine)
        }
    }

    private func row(opens: Bool) -> some View {
        BoardCardRow(
            card: card, bot: session.state.bot(card.botId), opens: opens,
            closer: card.closerName(in: session.state), failure: moves.failure(of: card), detail: detail
        )
    }
}

struct BoardProblemCard: View {
    let problem: BoardState.Problem
    let retry: () -> Void

    var body: some View {
        VStack(spacing: 10) {
            Text(Self.text(problem))
                .font(.seira(15, relativeTo: .body))
                .foregroundStyle(Color.seiraInk2)
                .multilineTextAlignment(.center)
            Button(action: retry) {
                Text("Try again")
                    .font(.seira(14, .semibold, relativeTo: .subheadline))
                    .foregroundStyle(Color.seiraFg)
                    .padding(.horizontal, 14)
                    .frame(minHeight: 44)
                    .background(Color.seiraS2, in: Capsule())
                    .contentShape(Capsule())
            }
            .buttonStyle(.plain)
        }
        .frame(maxWidth: .infinity)
        .padding(16)
        .inboxPanel()
        .padding(.horizontal, HomeRowMetrics.side)
    }

    private static func text(_ problem: BoardState.Problem) -> LocalizedStringKey {
        switch problem {
        case .refused: "This phone has no permission to see the Board."
        case .failed: "Couldn't load the Board."
        }
    }
}

/// A finished todo that waits for the person's word, with the computer it is on.
struct BoardRedo {
    let card: BoardCard
    let binding: AccessBinding?
}

/// A finished todo loses its result when it goes back to To do, so the person confirms first.
struct BoardRedoAlert: ViewModifier {
    @Binding var redo: BoardRedo?
    @EnvironmentObject private var session: Session

    func body(content: Content) -> some View {
        content
            .onValueChange(of: session.accessBinding()) { _ in redo = nil }
            .alert(
                "Do this work again?",
                isPresented: Binding(get: { redo != nil }, set: { if !$0 { redo = nil } }),
                presenting: redo
            ) { redo in
                Button("Do it again", role: .destructive) {
                    Task { await session.moveBoardCard(redo.card, for: redo.binding) }
                }
                Button("Cancel", role: .cancel) {}
            } message: { _ in
                Text("The result is cleared, and the bot does the work again.")
            }
    }
}

extension Session {
    /// Moves a card, or returns the question to ask first.
    func startBoardMove(_ card: BoardCard) -> BoardRedo? {
        let binding = accessBinding()
        if card.move == .todo { return BoardRedo(card: card, binding: binding) }
        Task { await moveBoardCard(card, for: binding) }
        return nil
    }
}

extension BoardCard {
    struct Place: Hashable {
        let id: String
        let column: BoardColumn
    }

    /// The identity of a row. With the card id alone, the lazy stack keeps showing the old row after a card changes
    /// its column.
    var place: Place { Place(id: id, column: column) }
}

private struct BoardMoveMenu: View {
    let card: BoardCard
    let column: BoardColumn
    let move: () -> Void

    var body: some View {
        Menu {
            Button(action: move) { Text(action) }
        } label: {
            Image(systemName: "ellipsis")
                .foregroundStyle(Color.seiraInk2)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .accessibilityLabel(label)
        .accessibilityIdentifier("board-move.\(card.id)")
    }

    private var action: LocalizedStringKey {
        switch column {
        case .working: "Start now"
        case .todo: "Move to To do"
        case .needsYou, .done: "Move to Done"
        }
    }

    private var label: Text {
        let title = card.title.isEmpty ? String(localized: "Untitled thread") : card.title
        return Text("Move \(title)")
    }
}

private struct BoardCardRow: View {
    let card: BoardCard
    let bot: Bot?
    let opens: Bool
    var closer: String?
    var failure: BoardMoves.Failure?
    /// The text under the state.
    var detail: String?
    /// Replaces the bot and the state, for a goal.
    var summary: Text?

    var body: some View {
        HStack(spacing: 13) {
            face
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                title
                    .font(.seira(16.5, .medium, relativeTo: .body))
                    .foregroundStyle(Color.seiraInk)
                    .lineLimit(2)
                (summary ?? line)
                    .font(.seira(13.5, relativeTo: .caption))
                    .foregroundStyle(lineTint)
                    .lineLimit(2)
                if let detail {
                    Text(verbatim: detail)
                        .font(.seira(13.5, relativeTo: .caption))
                        .foregroundStyle(Color.seiraInk2)
                        .lineLimit(3)
                }
                if let failure {
                    Text(verbatim: Self.text(failure))
                        .font(.seira(13.5, relativeTo: .caption))
                        .foregroundStyle(Color.seiraDangerText)
                }
            }
            .multilineTextAlignment(.leading)
            Spacer(minLength: 0)
            Text(verbatim: RelativeStamp.list(card.updatedAt))
                .font(.seira(12, relativeTo: .caption))
                .foregroundStyle(Color.seiraInk3)
            if opens {
                SeiraGlyph(icon: .right, size: 16, weight: 2.2)
                    .foregroundStyle(Color.seiraInk3)
                    .accessibilityHidden(true)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .frame(minHeight: 60)
        .contentShape(Rectangle())
        .onValueChange(of: failure) { failure in
            guard let failure else { return }
            UIAccessibility.post(notification: .announcement, argument: Self.text(failure))
        }
    }

    private static func text(_ failure: BoardMoves.Failure) -> String {
        guard let reason = failure.reason else { return String(localized: "Couldn't move this card.") }
        return String(localized: "Couldn't move this card: \(reason)")
    }

    @ViewBuilder private var face: some View {
        if let bot {
            SeiraAvatar(bot: bot, size: 40)
        } else {
            Image(systemName: "circle.dashed")
                .font(.system(size: 20, weight: .medium))
                .foregroundStyle(Color.seiraInk3)
                .frame(width: 40, height: 40)
                .background(Color.seiraS2, in: Circle())
        }
    }

    private var title: Text {
        card.title.isEmpty ? Text("Untitled thread") : Text(verbatim: card.title)
    }

    /// The bot and what the card waits for, for example "Scout · Waiting on you".
    private var line: Text {
        var parts: [Text] = []
        if let bot { parts.append(Text(verbatim: bot.name)) }
        if let closer {
            parts.append(Text("Closed by \(closer)"))
        } else if card.isStuck {
            parts.append(Text("No progress for a while"))
        } else if let state = card.state {
            parts.append(Text(Self.label(state)))
        }
        guard let first = parts.first else { return Text(verbatim: "") }
        return parts.dropFirst().reduce(first) { $0 + Text(verbatim: " · ") + $1 }
    }

    private var lineTint: Color {
        card.column == .needsYou ? .seiraAccFg : .seiraInk2
    }

    private static func label(_ state: BoardCardState) -> LocalizedStringKey {
        switch state {
        case .queued: "Queued"
        case .running: "Working"
        case .waitingTeammate: "Waiting for a teammate"
        case .needsInput: "Asked you something"
        case .waitingOnYou: "Waiting on you"
        case .failed: "Ran into a problem"
        case .completed: "Finished"
        case .closed: "Closed"
        case .open: "Waiting for a bot"
        case .scheduled: "Scheduled"
        case .unassigned: "Needs a bot"
        }
    }
}
