import Foundation

public enum ThreadStatus: Equatable, Sendable {
    case waiting, working, failed, idle

    public init(_ task: BotTask) {
        switch task.activity {
        case "waiting-on-you": self = .waiting
        case "failed", "error", "blocked": self = .failed
        default: self = task.isWorking ? .working : .idle
        }
    }
}

public enum ThreadFilter: String, CaseIterable, Sendable {
    case active, waiting, done

    public func includes(_ task: BotTask) -> Bool {
        let status = ThreadStatus(task)
        let finished = (task.isClosed || task.isArchived) && status != .waiting && status != .working
        switch self {
        case .active: return !finished
        case .waiting: return status == .waiting
        case .done: return finished
        }
    }
}

public enum ThreadListDestination: Hashable, Sendable {
    case list(Chat)
    case chat(Chat)

    public static func opening(_ chat: Chat) -> [Self] {
        chat.supportsTasks ? [.list(chat), .chat(chat)] : [.chat(chat)]
    }
}

private extension Bot {
    var threadsForList: [BotTask] { tasks == nil ? [legacyThread] : visibleTasks }
}

extension Chat {
    public var listedThreads: [BotTask] {
        switch self {
        case let .bot(bot):
            return threadsInListOrder(bot.threadsForList)
        case let .room(room):
            return supportsTasks ? threadsInListOrder(room.tasks ?? []) : []
        }
    }

    public func localThread(_ id: String, in state: CompanionState) -> Chat? {
        guard let selected = selectingThread(id, in: state) else { return nil }
        switch selected {
        case let .bot(bot):
            guard let live = state.bot(bot.id),
                  live.threadsForList.contains(where: { $0.threadId == id }) else { return nil }
        case .room:
            guard selected.supportsTasks else { return nil }
        }
        return selected
    }

    public func selectingThread(_ id: String, in state: CompanionState) -> Chat? {
        switch self {
        case let .bot(bot):
            guard let live = state.bot(bot.id), let projected = live.projected(forThread: id) else { return nil }
            return .bot(projected)
        case let .room(room):
            guard let live = state.rooms.first(where: { $0.id == room.id && $0.threadId == id }) else { return nil }
            return .room(live)
        }
    }
}

extension NotificationTarget {
    /// Room approvals identify the asking bot. Only the paired computer can establish thread ownership.
    public func listedOwner(in state: CompanionState) -> Chat? {
        if let room = state.rooms.first(where: { room in
            room.threadId == threadId || (room.dm != true && room.tasks?.contains { $0.threadId == threadId } == true)
        }) {
            return .room(room)
        }
        guard let bot = state.bot(botId),
              bot.threadsForList.contains(where: { $0.threadId == threadId }) else { return nil }
        return .bot(bot)
    }
}
