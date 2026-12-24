import CompanionCore
import SwiftUI

/// The chat list of a saved copy until the computer answers. Only the row of the saved chat opens; no row acts on
/// anything.
struct SavedChats: View {
    let copy: SavedCopy
    let syncing: Bool
    let open: (SavedChat) -> Void

    var body: some View {
        if syncing {
            Text("Syncing…")
                .font(.seira(13, relativeTo: .caption))
                .foregroundStyle(Color.seiraInk3)
                .padding(.horizontal, HomeRowMetrics.side)
                .padding(.vertical, 6)
                .accessibilityIdentifier("saved-syncing")
        }
        ForEach(Array(copy.sections.enumerated()), id: \.offset) { _, section in
            if let name = section.name {
                HomeGroupHeader(title: name, folded: nil, trailing: { EmptyView() })
            }
            ForEach(section.rows) { row in
                rowView(row)
            }
        }
    }

    @ViewBuilder
    private func rowView(_ row: SavedRow) -> some View {
        if let chat = copy.chat, chat.ownerId == row.id {
            Button { open(chat) } label: { SavedChatRow(row: row) }
                .buttonStyle(HomeRowButtonStyle())
                .accessibilityIdentifier("saved-row.\(row.id)")
        } else {
            SavedChatRow(row: row)
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("saved-row.\(row.id)")
        }
    }
}

private struct SavedChatRow: View {
    let row: SavedRow

    var body: some View {
        HStack(spacing: HomeRowMetrics.gap) {
            face
            HomeRowLabels(
                title: row.name,
                unread: row.unread,
                stamp: "",
                detail: detail,
                detailWaiting: row.status == .waiting,
                compact: true
            )
        }
        .padding(.horizontal, HomeRowMetrics.side)
        .frame(minHeight: HomeRowMetrics.compactHeight)
        .contentShape(Rectangle())
    }

    private var detail: String {
        switch row.status {
        case .waiting: return String(localized: "Waiting")
        case .working: return String(localized: "Working")
        case .idle: return ""
        }
    }

    private var face: some View {
        let tint = SeiraPalette.color(row.color ?? "").opacity(0.18)
        let initial = row.name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(1).uppercased()
        return Text(verbatim: initial)
            .font(.system(size: 17, weight: .semibold))
            .foregroundStyle(Color.seiraInk)
            .frame(width: HomeRowMetrics.avatar, height: HomeRowMetrics.avatar)
            .background(tint, in: Circle())
            .accessibilityHidden(true)
    }
}

/// A saved chat the person opened, and whose it is.
struct OpenedSavedChat: Identifiable {
    let owner: SavedCopyOwner
    let chat: SavedChat

    var id: String { chat.threadId }
}

/// Shows the opened saved chat. It closes as soon as its copy is gone, and the live chat takes its place when the same
/// computer and workspace answered.
struct SavedChatPresenter: ViewModifier {
    @EnvironmentObject private var session: Session
    @Binding var opened: OpenedSavedChat?
    let show: (Chat) -> Void

    func body(content: Content) -> some View {
        content
            .sheet(item: $opened) { SavedChatSheet(chat: $0.chat) }
            .onValueChange(of: session.state.savedCopy?.owner) { owner in
                guard let closing = opened, closing.owner != owner else { return }
                opened = nil
                if let chat = liveChat(for: closing) { show(chat) }
            }
    }

    private func liveChat(for closing: OpenedSavedChat) -> Chat? {
        let state = session.state
        guard state.answered, session.connection?.id == closing.owner.connectionId,
              state.servedFor?.environmentId == closing.owner.environmentId else { return nil }
        let threadId = closing.chat.threadId
        if let bot = state.bot(forThread: threadId) {
            return bot.hidden == true ? nil : .bot(bot)
        }
        let room = state.rooms.first { room in
            room.threadId == threadId || room.tasks?.contains { $0.threadId == threadId } == true
        }
        return room.map { .room($0) }
    }
}

/// The text of the last open chat. There is no composer: nothing can be sent before the computer answers.
private struct SavedChatSheet: View {
    let chat: SavedChat

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(verbatim: chat.name)
                .font(.seira(19, .semibold, relativeTo: .title3))
                .foregroundStyle(Color.seiraInk)
                .lineLimit(1)
                .padding(.top, 22)
                .accessibilityAddTraits(.isHeader)
            Text("Saved on this phone. You can write when your computer answers.")
                .font(.seira(13, relativeTo: .caption))
                .foregroundStyle(Color.seiraInk3)
                .padding(.top, 2)
                .padding(.bottom, 8)
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 14) {
                    ForEach(chat.messages) { message in
                        SavedMessageRow(message: message)
                    }
                }
                .padding(.bottom, 24)
            }
            .scrollAnchorCompat(.bottom)
        }
        .padding(.horizontal, HomeRowMetrics.side)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("saved-chat")
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
        .sheetChromeCompat()
    }
}

private struct SavedMessageRow: View {
    let message: SavedMessage

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            sender
                .font(.seira(13, .semibold, relativeTo: .caption))
                .foregroundStyle(Color.seiraInk2)
            Text(verbatim: message.text)
                .font(.seira(16, relativeTo: .body))
                .foregroundStyle(Color.seiraInk)
                .textSelection(.enabled)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    private var sender: Text {
        message.mine ? Text("You") : Text(verbatim: message.name)
    }
}
