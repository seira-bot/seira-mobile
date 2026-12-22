import CompanionCore
import SwiftUI

/// The room thread a pill, a room copy or "Reply in thread" opened.
struct RoomThreadTarget: Identifiable, Hashable {
    let rootId: String
    /// Opened from "Reply in thread": the reply box takes the keyboard at once.
    var focusesReply = false
    var id: String { rootId }
}

/// Under a room line with replies: how many, and the way into its thread.
struct RoomThreadPill: View {
    let rootId: String
    let count: Int
    let open: () -> Void

    var body: some View {
        Button(action: open) {
            Label {
                Text("\(count) replies")
            } icon: {
                Image(systemName: "bubble.left.and.bubble.right")
            }
            .font(.seira(13, .medium, relativeTo: .footnote))
            .foregroundStyle(Color.seiraAccentText)
            .padding(.horizontal, 12)
            .frame(minHeight: 32)
            .background(Color.seiraAccSoft, in: Capsule())
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("room-thread-pill-\(rootId)")
    }
}

/// Under a thread reply the person also sent to the room: the way back to its thread.
struct RoomThreadCopyLink: View {
    let rootId: String
    let open: () -> Void

    var body: some View {
        Button(action: open) {
            Label("Replied in a thread", systemImage: "arrow.turn.down.right")
                .font(.seira(12, relativeTo: .caption))
                .foregroundStyle(Color.seiraInk2)
                .frame(minHeight: 28)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("room-thread-copy-\(rootId)")
    }
}

/// One thread of a room, full screen: the first message pinned at the top,
/// its replies, and a reply box. The lines come from the room's loaded page.
struct RoomThreadView: View {
    let roomId: String
    let target: RoomThreadTarget
    let dismiss: () -> Void
    /// Where the unsent reply lives. It outlives this view, so closing the thread loses nothing.
    let draftKey: String
    @ObservedObject var drafts: ThreadDrafts
    @ObservedObject var draft: ComposerDraft
    @EnvironmentObject private var session: Session
    @FocusState private var replyFocused: Bool

    private var room: Room? { session.state.rooms.first { $0.id == roomId } }

    private var thread: (root: Message?, replies: [Message]) {
        guard let room else { return (nil, []) }
        return RoomThreads.lines(rootId: target.rootId, in: session.state.visibleTranscript(forThread: room.threadId))
    }

    var body: some View {
        let lines = thread
        VStack(spacing: 0) {
            header
            ScrollViewReader { proxy in
                transcript(root: lines.root, replies: lines.replies)
                    .onValueChange(of: lines.replies.last?.id) { last in
                        guard let last else { return }
                        withAnimation { proxy.scrollTo(last, anchor: .bottom) }
                    }
            }
            replyBox(canSend: lines.root != nil)
        }
        .background(SeiraWall())
        .onAppear { if target.focusesReply { replyFocused = true } }
        .accessibilityIdentifier("room-thread-view")
    }

    private var header: some View {
        HStack(spacing: 8) {
            Button(action: dismiss) {
                HStack(spacing: 4) {
                    SeiraGlyph(icon: .back, size: 20, weight: 2.2)
                    Text("Back to room").font(.seira(15, .medium, relativeTo: .body))
                }
                .foregroundStyle(Color.seiraInk)
                .padding(.horizontal, 12)
                .frame(minHeight: 44)
                .contentShape(Capsule())
            }
            .buttonStyle(.plain)
            .glassCapsule()
            .accessibilityIdentifier("room-thread-back")
            Spacer(minLength: 0)
            Text("Thread")
                .font(.seira(16, .semibold, relativeTo: .headline))
                .foregroundStyle(Color.seiraInk)
                .accessibilityAddTraits(.isHeader)
            Spacer(minLength: 0)
            Color.clear.frame(width: 44, height: 44)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
    }

    private func transcript(root: Message?, replies: [Message]) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                pinned(root)
                repliesDivider(replies.count)
                ForEach(replies) { reply in
                    RoomThreadLine(message: reply, roomName: room?.name ?? "").id(reply.id)
                }
            }
            .padding(16)
            .frame(maxWidth: CompanionLayout.chatWidth)
            .frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively)
    }

    @ViewBuilder
    private func pinned(_ root: Message?) -> some View {
        if let root {
            RoomThreadLine(message: root, roomName: room?.name ?? "")
                .padding(12)
                .background(Color.seiraS1, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                .overlay { RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(Color.seiraLine) }
                .accessibilityIdentifier("room-thread-root")
        } else {
            Text("This message is no longer available.")
                .font(.seira(14, relativeTo: .subheadline))
                .foregroundStyle(Color.seiraInk2)
        }
    }

    private func repliesDivider(_ count: Int) -> some View {
        HStack(spacing: 8) {
            Text("\(count) replies")
                .font(.seira(12, .medium, relativeTo: .caption))
                .foregroundStyle(Color.seiraInk3)
            Rectangle().fill(Color.seiraLine).frame(height: 1)
        }
    }

    private func replyBox(canSend: Bool) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            if let error = drafts[draftKey].error {
                Text(verbatim: error)
                    .font(.seira(13, relativeTo: .footnote))
                    .foregroundStyle(Color.seiraDangerText)
            }
            HStack(alignment: .bottom, spacing: 8) {
                replyField(canSend: canSend)
                sendButton(canSend: canSend)
            }
            Toggle("Also send to room", isOn: alsoInRoom)
                .font(.seira(14, relativeTo: .subheadline))
                .foregroundStyle(Color.seiraInk2)
                .tint(Color.seiraAccent)
                .disabled(!canSend)
                .accessibilityIdentifier("room-thread-also-room")
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .frame(maxWidth: CompanionLayout.chatWidth)
        .frame(maxWidth: .infinity)
        .background(Color.seiraBg)
    }

    private func replyField(canSend: Bool) -> some View {
        TextField("Reply…", text: $draft.text, axis: .vertical)
            .lineLimit(1...5)
            .font(.seira(16, relativeTo: .body))
            .focused($replyFocused)
            .disabled(!canSend)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(Color.seiraS1, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
            .accessibilityIdentifier("room-thread-box")
    }

    private func sendButton(canSend: Bool) -> some View {
        let enabled = canSend && !drafts[draftKey].sending && !trimmed.isEmpty
        let fill: Color = enabled ? Color.seiraAccent : Color.seiraS3
        return Button(action: send) {
            Image(systemName: "arrow.up")
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(Color.seiraOnAcc)
                .frame(width: 40, height: 40)
                .background(fill, in: Circle())
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .accessibilityLabel("Send reply")
        .accessibilityIdentifier("room-thread-send")
    }

    private var alsoInRoom: Binding<Bool> {
        Binding(get: { drafts[draftKey].alsoInRoom }, set: { drafts[draftKey].alsoInRoom = $0 })
    }

    private var trimmed: String { draft.text.trimmingCharacters(in: .whitespacesAndNewlines) }

    private func send() {
        let text = trimmed
        guard let room, !text.isEmpty,
              let submission = drafts.beginSend(
                in: draftKey, quoting: false, current: session.currentRuntimeBinding()
              )
        else { return }
        let copy = drafts[draftKey].alsoInRoom
        Task {
            let failure = await session.sendThreadReply(text, in: room, rootId: target.rootId, alsoInRoom: copy)
            drafts.finish(submission, error: failure)
            if failure == nil { Haptics.selection() }
        }
    }
}

/// One line of a thread: who said it, when, and what.
private struct RoomThreadLine: View {
    let message: Message
    let roomName: String

    private var name: String {
        if message.role == .user { return String(localized: "You") }
        return message.from?.name ?? roomName
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Text(verbatim: name)
                    .font(.seira(13, .semibold, relativeTo: .caption))
                    .foregroundStyle(Color.seiraInk2)
                    .lineLimit(1)
                Text(message.date, style: .time)
                    .font(.seira(12, relativeTo: .caption))
                    .foregroundStyle(Color.seiraInk3)
            }
            lineText
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("room-thread-line-\(message.id)")
    }

    @ViewBuilder
    private var lineText: some View {
        let text = message.text ?? ""
        if UiPlaceRules.drawsCard(message) {
            UiPlaceCard(copy: UiPlaceRules.copy(text))
        } else if message.role == .bot {
            MarkdownText(source: text)
        } else {
            Text(verbatim: text)
                .font(.seira(15, relativeTo: .body))
                .foregroundStyle(Color.seiraInk)
                .textSelection(.enabled)
        }
    }
}

/// Shows a room's thread full screen over the room.
struct RoomThreadCover: ViewModifier {
    @Binding var target: RoomThreadTarget?
    /// The room; nil in a bot chat, which has no threads to show.
    let roomId: String?
    let threadId: String
    let drafts: ThreadDrafts
    @EnvironmentObject private var session: Session

    func body(content: Content) -> some View {
        content.fullScreenCover(item: $target) { shown in
            if let roomId {
                let key = ThreadDrafts.key(forRoot: shown.rootId, in: threadId)
                RoomThreadView(
                    roomId: roomId, target: shown, dismiss: { target = nil },
                    draftKey: key, drafts: drafts, draft: drafts.composer(for: key)
                )
                .environmentObject(session)
            }
        }
    }
}
