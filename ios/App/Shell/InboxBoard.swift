import CompanionCore
import SwiftUI

/// The Board in the Inbox: every column with its cards, read only. Its parts are rows of the list around it.
struct InboxBoard: View {
    let board: BoardState
    let retry: () -> Void

    @EnvironmentObject private var session: Session

    var body: some View {
        if let problem = board.problem {
            problemCard(problem)
        }
        if board.isEmpty {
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
                let cards = board.cards(in: column)
                header(column, count: cards.count)
                if cards.isEmpty {
                    Text("Nothing here")
                        .font(.seira(14, relativeTo: .subheadline))
                        .foregroundStyle(Color.seiraInk3)
                        .padding(.horizontal, HomeRowMetrics.side + 2)
                } else {
                    ForEach(cards) { row($0) }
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

    @ViewBuilder
    private func row(_ card: BoardCard) -> some View {
        let bot = session.state.bot(card.botId)
        let closer = card.closerName(in: session.state)
        if let target = card.target(in: session.state) {
            Button {
                Task { await session.openNotification(target) }
            } label: {
                BoardCardRow(card: card, bot: bot, closer: closer, opens: true)
            }
            .buttonStyle(.plain)
            .padding(.horizontal, HomeRowMetrics.side)
        } else {
            BoardCardRow(card: card, bot: bot, closer: closer, opens: false)
                .accessibilityElement(children: .combine)
                .padding(.horizontal, HomeRowMetrics.side)
        }
    }

    private func problemCard(_ problem: BoardState.Problem) -> some View {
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

private struct BoardCardRow: View {
    let card: BoardCard
    let bot: Bot?
    let closer: String?
    let opens: Bool

    var body: some View {
        HStack(spacing: 13) {
            face
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                title
                    .font(.seira(16.5, .medium, relativeTo: .body))
                    .foregroundStyle(Color.seiraInk)
                    .lineLimit(2)
                line
                    .font(.seira(13.5, relativeTo: .caption))
                    .foregroundStyle(lineTint)
                    .lineLimit(2)
                if let detail = card.detail {
                    Text(verbatim: detail)
                        .font(.seira(13.5, relativeTo: .caption))
                        .foregroundStyle(Color.seiraInk2)
                        .lineLimit(3)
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
        .inboxPanel()
        .contentShape(RoundedRectangle(cornerRadius: 28, style: .continuous))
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
