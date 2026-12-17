import CompanionCore
import SwiftUI

struct ThreadListPage: View {
    let owner: Chat
    let open: (Chat) -> Void
    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @AppStorage(PrefKey.activityDetail) private var activityDetail = ActivityDetail.phoneDefault.rawValue
    @State private var previews = RosterPreviewCache()
    @State private var filter = ThreadFilter.active
    @State private var visible = false
    @State private var managing = false
    @State private var managedThread: String?
    @State private var request: Task<Void, Never>?
    @State private var error: LocalizedStringKey?

    private var current: Chat? {
        switch owner {
        case let .bot(bot):
            return session.state.bot(bot.id).map(Chat.bot)
        case let .room(room):
            return session.state.rooms.first { $0.id == room.id && $0.dm != true && $0.tasks != nil }.map(Chat.room)
        }
    }

    var body: some View {
        ZStack {
            SeiraWall()
            if visible, let chat = current {
                content(chat)
            }
        }
        .toolbar(.hidden, for: .navigationBar)
        .navigationBarBackButtonHidden(true)
        .background(SwipeBackBridge())
        .onAppear {
            guard current != nil else { dismiss(); return }
            visible = true
        }
        .onValueChange(of: visible && current == nil) { removed in
            if removed { dismiss() }
        }
        .onDisappear {
            visible = false
            request?.cancel()
            request = nil
            previews.removeAll()
        }
        .sheet(isPresented: $managing, onDismiss: openManagedThread) {
            if let chat = current {
                TaskManagerView(chat: chat) { managedThread = $0 }
            }
        }
    }

    private func content(_ chat: Chat) -> some View {
        let tasks = chat.listedThreads
        let rows = tasks.filter(filter.includes)
        let locked = roomLocked(chat)
        let detail = ActivityDetail(rawValue: activityDetail) ?? .phoneDefault
        return VStack(spacing: 12) {
            HStack(spacing: 10) {
                GlassIconButton(icon: .back) { dismiss() }
                    .accessibilityLabel("Back")
                    .accessibilityIdentifier("thread-list-back")
                Text(verbatim: chat.name)
                    .font(.seira(19, .semibold, relativeTo: .headline))
                    .foregroundStyle(Color.seiraInk)
                    .lineLimit(1)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityAddTraits(.isHeader)
                if request != nil { ProgressView() }
                GlassIconButton(icon: .more) { managing = true }
                    .accessibilityLabel("Manage threads")
                    .accessibilityIdentifier("thread-list-manage")
                    .disabled(request != nil)
                GlassIconButton(icon: .plus) { perform(nil) }
                    .accessibilityLabel("New thread")
                    .accessibilityIdentifier("thread-list-new")
                    .disabled(request != nil || locked)
            }
            .padding(.horizontal, HomeRowMetrics.side)
            .padding(.top, 4)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(ThreadFilter.allCases, id: \.self) { option in
                        chip(option, count: tasks.lazy.filter(option.includes).count)
                    }
                }
                .padding(.horizontal, HomeRowMetrics.side)
            }
            if let error {
                Text(error)
                    .foregroundStyle(Color.seiraDangerText)
                    .padding(.horizontal)
                    .accessibilityIdentifier("thread-list-error")
            }
            if rows.isEmpty {
                Text("No threads in this filter.")
                    .foregroundStyle(Color.seiraInk2)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    LazyVStack(spacing: 0) {
                        ForEach(rows, id: \.threadId) { task in
                            Button { perform(task.threadId) } label: {
                                ThreadListRow(task: task, preview: previews.preview(
                                    forThread: task.threadId, in: session.state, detail: detail
                                ))
                            }
                            .buttonStyle(.plain)
                            .accessibilityIdentifier("thread-list-row.\(task.threadId)")
                            .disabled(request != nil || (locked && task.threadId != chat.threadId))
                            Divider()
                        }
                    }
                    .padding(.horizontal, HomeRowMetrics.side)
                }
                .id(filter)
            }
        }
    }

    private func chip(_ option: ThreadFilter, count: Int) -> some View {
        let selected = option == filter
        return Button {
            Haptics.selection()
            filter = option
        } label: {
            HStack(spacing: 6) {
                Text(option.label)
                Text(verbatim: "\(count)").monospacedDigit()
            }
            .font(.seira(14.5, .medium, relativeTo: .subheadline))
            .foregroundStyle(selected ? Color.seiraOnInv : Color.seiraFg)
            .padding(.horizontal, 15)
            .frame(minHeight: 40)
            .background(selected ? Color.seiraInv : Color.seiraS2, in: Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityIdentifier("thread-filter.\(option.rawValue)")
    }

    private func roomLocked(_ chat: Chat) -> Bool {
        !chat.isBot && (chat.canStop || session.state.pendingApprovals.contains { $0.threadId == chat.threadId })
    }

    private func openManagedThread() {
        defer { managedThread = nil }
        if let managedThread, let selected = owner.selectingThread(managedThread, in: session.state) {
            open(selected)
        }
    }

    private func perform(_ id: String?) {
        guard request == nil, visible, let owner = current else { return }
        error = nil
        if let id, owner.isBot || id == owner.threadId {
            guard let selected = owner.localThread(id, in: session.state) else {
                error = "Could not open the thread. Try again."
                return
            }
            open(selected)
            return
        }
        let runtime = session.currentRuntimeBinding()
        guard session.isCurrent(runtime) else {
            error = id == nil ? "Could not create the thread. Try again." : "Could not open the thread. Try again."
            return
        }
        request = Task { @MainActor in
            defer { request = nil }
            guard !Task.isCancelled, session.isCurrent(runtime), let chat = current else { return }
            let chosen = await session.selectOrCreateThread(id, in: chat)
            guard !Task.isCancelled, visible, session.isCurrent(runtime) else { return }
            guard let selected = chosen else {
                error = id == nil ? "Could not create the thread. Try again." : "Could not open the thread. Try again."
                return
            }
            open(selected)
        }
    }
}

private extension ThreadFilter {
    var label: LocalizedStringKey {
        switch self {
        case .active: "Active"
        case .waiting: "Waiting on me"
        case .done: "Done"
        }
    }
}

private struct ThreadListRow: View {
    let task: BotTask
    let preview: String

    private var badge: (label: LocalizedStringKey, color: Color)? {
        switch ThreadStatus(task) {
        case .waiting: ("Waiting on you", .seiraWarningText)
        case .working: ("Working", .seiraSuccess)
        case .failed: ("Failed", .seiraDangerText)
        case .idle: nil
        }
    }

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Circle()
                .fill(badge?.color ?? (task.unread == true ? Color.seiraAcc : Color.seiraInk3))
                .frame(width: 8, height: 8)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 5) {
                HStack(alignment: .firstTextBaseline) {
                    if task.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Text("Untitled thread")
                    } else {
                        Text(verbatim: task.displayTitle)
                    }
                    Spacer(minLength: 4)
                    if task.listStamp > 0 {
                        Text(verbatim: RelativeStamp.list(task.listStamp))
                            .font(.seira(12, relativeTo: .caption))
                            .foregroundStyle(Color.seiraInk3)
                    }
                }
                .font(.seira(16, task.unread == true ? .semibold : .medium, relativeTo: .body))
                .foregroundStyle(Color.seiraInk)
                .lineLimit(1)
                if !preview.isEmpty {
                    Text(verbatim: preview)
                        .font(.seira(14, relativeTo: .subheadline))
                        .foregroundStyle(Color.seiraInk2)
                        .lineLimit(1)
                }
                if let badge {
                    Text(badge.label)
                        .font(.seira(12, .semibold, relativeTo: .caption))
                        .foregroundStyle(badge.color)
                        .padding(.horizontal, 9)
                        .padding(.vertical, 4)
                        .background(badge.color.opacity(0.12), in: Capsule())
                }
            }
        }
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity, minHeight: 54, alignment: .leading)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}
