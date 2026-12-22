import Foundation

/// What the Estates page (`GET /api/published-apps`) decides without drawing anything.
public enum EstatesRules {
    /// The address to open, or nil for an app that is not online.
    public static func openURL(_ app: PublishedApp) -> URL? {
        app.status == nil ? webAddress(app.url) : nil
    }

    public static func manageURL(_ app: PublishedApp) -> URL? {
        app.manageUrl.flatMap(webAddress)
    }

    /// Where the bot's chat about this app opens: the conversation it was published in when the bot still has it, else
    /// the room that holds that conversation, else the bot's own chat. Nil when the bot is gone.
    public static func chat(for app: PublishedApp, in state: CompanionState) -> Chat? {
        let bot = app.bot.flatMap { state.bot($0.id) }
        if let thread = app.threadId, !thread.isEmpty {
            if let selected = bot?.projected(forThread: thread) { return .bot(selected) }
            let room = state.rooms.first { room in
                room.threadId == thread || room.tasks?.contains { $0.threadId == thread } == true
            }
            if let room { return .room(room) }
        }
        return bot.map { Chat.bot($0) }
    }

    /// Security: only a plain https address leaves the app for the browser.
    private static func webAddress(_ text: String) -> URL? {
        guard let url = URL(string: text), url.scheme?.lowercased() == "https",
              url.host?.isEmpty == false, url.user == nil, url.password == nil else { return nil }
        return url
    }
}

/// What the Estates page shows.
public struct EstatesState: Equatable, Sendable {
    /// Nil until the computer sent a list.
    public private(set) var list: PublishedAppsList?
    /// No list came: the read failed, or this computer does not offer one.
    public private(set) var failed = false
    /// Why the computer did not delete an app, by app id.
    public private(set) var refusals: [String: String] = [:]

    public init() {}

    public var isLoading: Bool { list == nil && !failed }

    public mutating func startLoading() { failed = false }

    /// The answer of one read, nil when it failed. A failed read keeps the last list.
    public mutating func take(_ answer: PublishedAppsList?) {
        if let answer { list = answer }
        failed = list == nil
    }

    public mutating func take(_ result: PublishedAppDeleteResult, for id: String) {
        switch result {
        case .deleted:
            refusals[id] = nil
            list?.apps.removeAll { $0.id == id }
        case let .refused(reason, _):
            refusals[id] = reason
        }
    }

    public mutating func clearRefusal(of id: String) { refusals[id] = nil }
}
