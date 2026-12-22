import CompanionCore
import SwiftUI

/// The message a reply quotes.
struct ReplyTarget: Equatable {
    let id: String
    let text: String
    let who: String
}

/// The quote above the composer, with a way to drop it.
struct ReplyStrip: View {
    let target: ReplyTarget
    let onClear: () -> Void

    var body: some View {
        HStack(spacing: 10) {
            Rectangle().fill(Color.seiraAcc).frame(width: 3)
            VStack(alignment: .leading, spacing: 2) {
                Text("Replying to \(target.who)")
                    .font(.seira(12, .semibold, relativeTo: .caption))
                    .foregroundStyle(Color.seiraMut)
                Text(verbatim: ReplyQuote.firstLine(target.text))
                    .font(.seira(14, relativeTo: .subheadline))
                    .foregroundStyle(Color.seiraFg)
                    .lineLimit(1)
            }
            Spacer(minLength: 0)
            Button(action: onClear) {
                Image(systemName: "xmark.circle.fill")
                    .font(.system(size: 20))
                    .foregroundStyle(Color.seiraMut)
                    .frame(width: 44, height: 44)
            }
            .accessibilityLabel("Cancel reply")
        }
        .padding(.leading, 16)
        .frame(maxWidth: CompanionLayout.chatWidth)
        .frame(maxWidth: .infinity)
        .accessibilityIdentifier("reply-strip")
    }
}

/// The quote over a message that answers another one. A tap goes to the original.
struct MessageQuote: View {
    let target: ReplyTarget
    let open: () -> Void

    var body: some View {
        Button(action: open) {
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: target.who)
                    .font(.seira(12, .semibold, relativeTo: .caption))
                    .foregroundStyle(Color.seiraAccentText)
                Text(verbatim: ReplyQuote.firstLine(target.text))
                    .font(.seira(13, relativeTo: .footnote))
                    .foregroundStyle(Color.seiraInk2)
            }
            .lineLimit(1)
            .padding(.horizontal, 12)
            .padding(.vertical, 6)
            .frame(minHeight: 44)
            .overlay { RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Color.seiraLine) }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .frame(maxWidth: 300, alignment: .trailing)
        .accessibilityIdentifier("message-quote-\(target.id)")
    }
}

/// A centred day label between messages.
struct DaySeparator: View {
    let label: DayLabel

    private var text: String {
        switch label.kind {
        case .today: return String(localized: "Today")
        case .yesterday: return String(localized: "Yesterday")
        case .date: return label.date.formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated))
        }
    }

    var body: some View {
        Text(verbatim: text)
            .font(.seira(13, .medium, relativeTo: .caption))
            .foregroundStyle(Color.seiraDim)
            .frame(maxWidth: .infinity)
            .padding(.top, 10)
            .accessibilityAddTraits(.isHeader)
    }
}

/// The bots in a group chat.
struct RoomMembersSheet: View {
    let room: Room
    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List(room.memberIds.compactMap { session.state.bot($0) }) { bot in
                HStack(spacing: 12) {
                    SeiraAvatar(bot: bot, size: 36)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(verbatim: bot.name).font(.headline)
                        if !bot.title.isEmpty {
                            Text(verbatim: bot.title).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }
            }
            .navigationTitle("Members")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
            }
        }
    }
}
