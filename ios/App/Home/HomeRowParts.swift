import CompanionCore
import SwiftUI

enum HomeRowMetrics {
    static let minHeight: CGFloat = 66
    static let compactHeight: CGFloat = 56
    static let side: CGFloat = 20
    static let avatar: CGFloat = 46
    static let gap: CGFloat = 13
    static let groupFace: CGFloat = 42
    static let groupFacesWidth: CGFloat = 62
    static let nameInset: CGFloat = side + avatar + gap
}

struct HomeRowButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .background(configuration.isPressed ? Color.seiraTint : Color.clear)
            .animation(Animation.seira(SeiraMotion.fast), value: configuration.isPressed)
    }
}

struct HomeSectionTitle: View {
    let text: Text

    var body: some View {
        text
            .font(.seira(15, .semibold, relativeTo: .body))
            .foregroundStyle(Color.seiraInk)
            .padding(.horizontal, HomeRowMetrics.side)
            .accessibilityAddTraits(.isHeader)
    }
}

struct HomeRoomFaces: View {
    let members: [Bot]

    var body: some View {
        faces
            .frame(width: members.count >= 2 ? HomeRowMetrics.groupFacesWidth : HomeRowMetrics.avatar, height: HomeRowMetrics.avatar)
            .accessibilityHidden(true)
    }

    @ViewBuilder private var faces: some View {
        if members.count >= 2 {
            stacked(members[0], members[1])
        } else if let only = members.first {
            SeiraAvatar(bot: only, size: HomeRowMetrics.avatar)
        } else {
            Image(systemName: "person.2.fill")
                .font(.system(size: 18, weight: .medium))
                .foregroundStyle(Color.seiraInk3)
                .frame(width: HomeRowMetrics.avatar, height: HomeRowMetrics.avatar)
                .background(Color.seiraTint, in: Circle())
        }
    }

    /// Two faces side by side, the second in front with a ring of the page.
    private func stacked(_ first: Bot, _ second: Bot) -> some View {
        ZStack(alignment: .leading) {
            SeiraAvatar(bot: first, size: HomeRowMetrics.groupFace)
            SeiraAvatar(bot: second, size: HomeRowMetrics.groupFace)
                .padding(2.5)
                .background(Color.seiraApp, in: Circle())
                .offset(x: HomeRowMetrics.groupFacesWidth - HomeRowMetrics.groupFace - 2.5)
        }
    }
}

struct HomeRowAvatar: View {
    let chat: Chat
    let members: [Bot]
    var working = false
    var waiting = false

    var body: some View {
        switch chat {
        case let .bot(bot):
            SeiraAvatar(
                bot: bot,
                size: HomeRowMetrics.avatar,
                ring: working ? .working : .none,
                waiting: waiting
            )
            .accessibilityHidden(true)
        case .room:
            HomeRoomFaces(members: members)
        }
    }
}

struct HomeRowLabels: View {
    let title: String
    var showsCrown = false
    let unread: Bool
    let stamp: String
    let detail: String
    var detailWaiting = false
    var working = false
    var spinnerLabel: LocalizedStringKey = "Working"
    /// One line: the line beneath the name shows only when it has something to say.
    var compact = false

    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            titleLine
            if !compact || !detail.isEmpty || unread { detailLine }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder private var titleLine: some View {
        if typeSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 2) {
                titleText.lineLimit(3).fixedSize(horizontal: false, vertical: true)
                trailing
            }
        } else {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                titleText.lineLimit(1).layoutPriority(1)
                Spacer(minLength: 4)
                trailing
            }
        }
    }

    private var titleText: some View {
        HStack(spacing: 6) {
            Text(verbatim: title)
                .font(.seira(16.5, .semibold, relativeTo: .body))
                .foregroundStyle(Color.seiraInk)
            if showsCrown { ChiefBadge() }
        }
    }

    @ViewBuilder private var trailing: some View {
        if working {
            ProgressView()
                .controlSize(.mini)
                .accessibilityLabel(spinnerLabel)
        } else if !stamp.isEmpty {
            Text(verbatim: stamp)
                .font(.seira(13, relativeTo: .caption))
                .monospacedDigit()
                .foregroundStyle(Color.seiraInk3)
                .fixedSize()
        }
    }

    private var detailLine: some View {
        let color: Color = detailWaiting ? .seiraWarningText : .seiraInk2
        return HStack(spacing: 10) {
            Text(verbatim: detail.isEmpty ? " " : detail)
                .font(.seira(14.5, relativeTo: .subheadline))
                .foregroundStyle(color)
                .lineLimit(typeSize.isAccessibilitySize ? 3 : 1)
            Spacer(minLength: 0)
            if unread {
                Circle()
                    .fill(Color.seiraAccent)
                    .frame(width: 8, height: 8)
                    .accessibilityLabel("Unread")
            }
        }
    }
}

/// A group chat in the Chats list. Compact density leaves out the line under its name.
struct HomeRoomRow: View, Equatable {
    let room: Room
    let members: [Bot]
    let lastActivity: Double
    let today: Date
    var waiting = false
    var compact = false

    private var busy: Bool { room.busyBotId != nil }

    private var detail: String {
        if waiting { return String(localized: "Waiting on you") }
        return compact ? "" : Chat.room(room).subtitle
    }

    var body: some View {
        HStack(spacing: HomeRowMetrics.gap) {
            HomeRoomFaces(members: members)
            HomeRowLabels(
                title: room.name,
                unread: room.unread && !busy,
                stamp: busy ? "" : RelativeStamp.list(lastActivity),
                detail: detail,
                detailWaiting: waiting,
                working: busy && !waiting,
                compact: compact
            )
        }
        .padding(.horizontal, HomeRowMetrics.side)
        .frame(minHeight: compact ? HomeRowMetrics.compactHeight : HomeRowMetrics.minHeight)
        .contentShape(Rectangle())
    }
}
