import CompanionCore
import SwiftUI

/// The floating chat header: back, the bot pill, and the round actions.
struct ChatHeaderBar: View {
    let chat: Chat
    let faceBot: Bot?
    let unread: Int
    let hidesFace: Bool
    /// The line under the name: the bot's role and what it is doing, or a group's members.
    let status: String
    let onBack: () -> Void
    let onProfile: () -> Void
    let onComputer: () -> Void
    let menuItems: [ChatMenuItem]
    let onMenu: (ChatMenuItem) -> Void

    /// The bot's screen opens from the menu, as on the design; the bar keeps Back, the bot and the menu.
    private var showsComputer: Bool { false }

    /// Room each side keeps for its round buttons, so the pill stays centred on the screen.
    private var sideReserve: CGFloat { showsComputer ? 46 * 2 + 8 + 8 : 46 + 8 }

    var body: some View {
        ZStack {
            HStack(spacing: 8) {
                backButton
                Spacer(minLength: 0)
                actions
            }
            pill
                .padding(.horizontal, sideReserve)
        }
        .padding(.horizontal, 16)
        .padding(.top, 4)
        .padding(.bottom, 8)
        .frame(maxWidth: CompanionLayout.headerWidth)
        .frame(maxWidth: .infinity)
    }

    private var backButton: some View {
        Button(action: onBack) {
            HStack(spacing: 4) {
                SeiraGlyph(icon: .back, size: 22, weight: 2.2)
                if unread > 0 { unreadBadge }
            }
            .foregroundStyle(Color.seiraInk)
            .padding(.leading, 12)
            .padding(.trailing, unread > 0 ? 8 : 12)
            .frame(minWidth: 46, minHeight: 46)
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .glassCapsule()
        .accessibilityLabel("Back")
    }

    private var unreadBadge: some View {
        Text("\(unread)")
            .font(.seira(13, .semibold, relativeTo: .subheadline))
            .padding(.horizontal, 7)
            .frame(minWidth: 22, minHeight: 22)
            .background(Capsule().fill(Color.seiraControl))
    }

    @ViewBuilder private var pill: some View {
        if case .bot = chat {
            Button(action: onProfile) { pillBody }
                .buttonStyle(.plain)
                .accessibilityLabel("Open \(chat.name) settings")
                .accessibilityHint("Changes this bot's model, profile, notifications, and voice")
        } else {
            pillBody
                .accessibilityElement()
                .accessibilityLabel(roomLabel)
                .accessibilityIdentifier("header-room")
        }
    }

    private var roomLabel: String {
        if case let .room(room) = chat { return String(localized: "\(room.name), \(room.memberIds.count) bots") }
        return chat.name
    }

    private var pillBody: some View {
        HStack(spacing: 10) {
            face
            VStack(alignment: .leading, spacing: 1) {
                Text(chat.name)
                    .font(.seira(15.5, .semibold))
                    .foregroundStyle(Color.seiraInk)
                    .lineLimit(1)
                if !status.isEmpty {
                    HStack(spacing: 5) {
                        if chat.busy { StatusDot(color: .seiraSuccess, size: 6) }
                        Text(verbatim: status)
                            .font(.seira(12.5, .medium, relativeTo: .caption2))
                            .foregroundStyle(Color.seiraInk2)
                            .lineLimit(1)
                    }
                }
            }
        }
        .padding(.leading, 6)
        .padding(.trailing, 18)
        .frame(height: 52)
        .contentShape(Capsule())
        .glassCapsule()
    }

    @ViewBuilder private var face: some View {
        Group {
            if let faceBot {
                SeiraAvatar(bot: faceBot, size: 40)
            } else {
                SeiraInitials(text: String(chat.name.prefix(1)).uppercased(), size: 40, style: .tint)
            }
        }
        .opacity(hidesFace ? 0 : 1)
        .accessibilityHidden(true)
    }

    private var actions: some View {
        HStack(spacing: 8) {
            if showsComputer { computerButton }
            menuButton
        }
    }

    private var menuButton: some View {
        ChatMenuButton(
            conversation: chat.conversationID, threadTitle: chat.threadTitle,
            items: menuItems, onMenu: onMenu
        )
        .equatable()
    }

    private var computerButton: some View {
        roundButton("display", action: onComputer)
            .accessibilityLabel("Watch \(chat.name)'s computer")
    }

    private func roundButton(_ symbol: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 17, weight: .medium))
                .foregroundStyle(Color.seiraInk)
                .frame(width: 46, height: 46)
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .glassCapsule()
    }
}

/// On iOS 26.5 every rebuild of an open `Menu` animates into the open menu,
/// and a streaming fleet redraws the chat many times a second. The menu
/// redraws only when what it lists changes.
private struct ChatMenuButton: View, Equatable {
    let conversation: String
    let threadTitle: String
    let items: [ChatMenuItem]
    let onMenu: (ChatMenuItem) -> Void

    static func == (lhs: Self, rhs: Self) -> Bool {
        lhs.conversation == rhs.conversation && lhs.threadTitle == rhs.threadTitle && lhs.items == rhs.items
    }

    var body: some View {
        Menu {
            ForEach(items, id: \.self) { item in
                Button { onMenu(item) } label: { Label { Text(title(of: item)) } icon: { Image.design(symbol(of: item)) } }
                    .accessibilityIdentifier("menu-\(item.rawValue)")
            }
        } label: {
            SeiraGlyph(icon: .more, size: 22)
                .foregroundStyle(Color.seiraInk)
                .frame(width: 46, height: 46)
                .contentShape(Circle())
        }
        .glassCapsule()
        .accessibilityLabel("More")
        .accessibilityValue(Text(verbatim: threadTitle))
        .accessibilityIdentifier("chat-menu")
    }

    private func title(of item: ChatMenuItem) -> LocalizedStringKey {
        switch item {
        case .find: return "Find in conversation"
        case .newThread: return "New thread"
        case .allThreads: return "All threads"
        case .model: return "Model"
        case .members: return "Members"
        case .botScreen: return "Bot screen"
        case .share: return "Share"
        case .rename: return "Rename"
        case .copyMarkdown: return "Copy as Markdown"
        case .downloadMarkdown: return "Download .md"
        case .activity: return "Activity"
        }
    }

    private func symbol(of item: ChatMenuItem) -> String {
        switch item {
        case .find: return "magnifyingglass"
        case .newThread: return "plus.square.on.square"
        case .allThreads: return "square.stack"
        case .model: return "cpu"
        case .members: return "person.2"
        case .botScreen: return "display"
        case .share: return "square.and.arrow.up"
        case .rename: return "pencil"
        case .copyMarkdown: return "doc.on.doc"
        case .downloadMarkdown: return "arrow.down.doc"
        case .activity: return "clock"
        }
    }
}
