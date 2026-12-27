import CompanionCore
import SwiftUI

/// One goal of the Board: its parts as rows, the ones that need the person first.
struct BoardGoalPage: View {
    /// A change starts a new read of the Board.
    private struct Read: Equatable {
        let binding: AccessBinding?
        let status: Session.Status
    }

    let goalId: String
    @ObservedObject var board: BoardModel

    @EnvironmentObject private var session: Session
    @State private var redo: BoardRedo?

    var body: some View {
        let shown = board.state(for: session.accessBinding())
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 12) {
                if let problem = shown.problem {
                    BoardProblemCard(problem: problem) { Task { await reload(byPerson: true) } }
                }
                if let goal = shown.goal(goalId) {
                    header(goal, on: shown)
                    ForEach(shown.parts(of: goalId), id: \.place) { part in
                        BoardCardPanel(
                            card: part, detail: part.words, moves: board.moves(for: session.accessBinding()),
                            move: { redo = session.startBoardMove($0) },
                            open: { target in Task { await session.openNotification(target, onTop: true) } }
                        )
                    }
                } else if shown.cards != nil || shown.isUnavailable {
                    gone
                } else if shown.problem == nil {
                    ProgressView()
                        .frame(maxWidth: .infinity)
                        .padding(.top, 60)
                }
            }
            .padding(.vertical, 12)
        }
        .navigationTitle(Text("Board"))
        .seiraPageChrome()
        .refreshable { await reload(byPerson: true) }
        .task(id: Read(binding: session.accessBinding(), status: session.status)) {
            guard session.status != .connecting else { return }
            await reload()
        }
        .modifier(BoardRedoAlert(redo: $redo))
    }

    private func reload(byPerson: Bool = false) async {
        await session.refreshBoard(byPerson: byPerson)
        await session.checkBoardMoves()
    }

    private func header(_ goal: BoardCard, on shown: BoardState) -> some View {
        let tint: Color = goal.column == .needsYou ? .seiraAccFg : .seiraInk2
        return VStack(alignment: .leading, spacing: 4) {
            (goal.title.isEmpty ? Text("Untitled thread") : Text(verbatim: goal.title))
                .font(.seira(22, .semibold, relativeTo: .title2))
                .foregroundStyle(Color.seiraInk)
                .accessibilityAddTraits(.isHeader)
            BoardGoalSummary.text(goal, on: shown)
                .font(.seira(15, relativeTo: .body))
                .foregroundStyle(tint)
                .accessibilityIdentifier("board-goal-summary")
        }
        .padding(.horizontal, HomeRowMetrics.side + 2)
    }

    private var gone: some View {
        Text("This goal is no longer on the Board.")
            .font(.seira(15, relativeTo: .body))
            .foregroundStyle(Color.seiraInk2)
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 34)
            .padding(.horizontal, 16)
            .inboxPanel()
            .padding(.horizontal, HomeRowMetrics.side)
            .accessibilityIdentifier("board-goal-gone")
    }
}
