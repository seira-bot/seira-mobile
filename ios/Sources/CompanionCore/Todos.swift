import Combine
import Foundation

/// One new todo for one bot. The computer takes no other field from a phone.
public struct TodoDraft: Equatable, Sendable {
    public var title: String
    public var botId: String
    public var note: String

    public init(title: String, botId: String, note: String = "") {
        self.title = title
        self.botId = botId
        self.note = note
    }

    fileprivate func trimmed() -> TodoDraft {
        TodoDraft(title: Todos.trimmed(title), botId: botId, note: Todos.trimmed(note))
    }
}

/// The rules of a new todo.
public enum Todos {
    /// The limits of the server, in UTF-16 units after a trim.
    public static let titleLimit = 120
    public static let noteLimit = 2_000

    /// The bots that the person may give work to, the Chief first.
    public static func bots(_ all: [Bot]) -> [Bot] {
        let open = all.filter {
            $0.hidden != true && ($0.movedTo == nil || $0.movedTo == .null)
                && $0.yourAccess != "none" && $0.yourAccess != "view"
        }
        return open.filter { $0.chiefOfStaff == true } + open.filter { $0.chiefOfStaff != true }
    }

    /// The bot a new todo starts with: the Chief, else the bot used last, else the first one of `bots`.
    public static func defaultBot(_ bots: [Bot], lastUsed: String?) -> Bot? {
        bots.first { $0.chiefOfStaff == true } ?? bots.first { $0.id == lastUsed } ?? bots.first
    }

    public static func canAdd(title: String, note: String) -> Bool {
        !trimmed(title).isEmpty && length(title) <= titleLimit && length(note) <= noteLimit
    }

    /// How long the server finds a text.
    public static func length(_ text: String) -> Int { trimmed(text).utf16.count }

    fileprivate static func trimmed(_ text: String) -> String { text.trimmingCharacters(in: .whitespacesAndNewlines) }
}

/// How far a new todo is.
public enum TodoAdd: Equatable, Sendable {
    case idle
    case sending
    case added
    /// The computer added nothing. `reason` holds its own words, when it sent any.
    case refused(reason: String?)
    /// The request never left the phone, or no computer took the connection.
    case offline
    /// The computer is older than the route, and added nothing.
    case noRoute
    /// The answer was lost, and the Board that was read after it does not have the todo.
    case notAdded
    /// The answer was lost, and so was the Board: the todo may be there. Sending it again could add it twice.
    /// `known` holds the todos that the Board had before.
    case unclear(TodoDraft, known: Set<String>)

    /// Whether a new request cannot repeat one that may have worked.
    public var canSend: Bool {
        switch self {
        case .idle, .refused, .offline, .noRoute, .notAdded: return true
        case .sending, .added, .unclear: return false
        }
    }

    /// What a failed request says about the todo; nil when the computer may have added it.
    init?(error: Error) {
        if ConnectionAdvice.provablyUndeliveredRequest(error) {
            self = .offline
            return
        }
        guard let error = error as? APIError, case let .status(code, message) = error else { return nil }
        if error.lacksRoute {
            self = .noRoute
        } else if (400..<500).contains(code), code != 408 {
            let words = Todos.trimmed(message ?? "")
            self = .refused(reason: words.isEmpty ? nil : words)
        } else {
            return nil
        }
    }
}

extension BoardState {
    public var todoIds: Set<String> { Set((cards ?? []).filter(\.isTodo).map(\.id)) }
}

extension BoardCard {
    /// Whether this card shows `draft`. The Board leaves Markdown signs out of a title, so only letters and digits count.
    func isFor(_ draft: TodoDraft) -> Bool {
        func words(_ text: String) -> String { text.filter { $0.isLetter || $0.isNumber } }
        func signs(_ text: String) -> String { text.filter { !$0.isWhitespace && !"*_`#>".contains($0) } }
        let wanted = words(draft.title)
        return isTodo && botId == draft.botId
            && (wanted.isEmpty ? signs(title) == signs(draft.title) : words(title) == wanted)
    }
}

extension CompanionClient {
    /// The server has no retry key: the same request sent twice adds two todos.
    public func addTodo(_ draft: TodoDraft) async throws {
        var todo = ["title": draft.title, "botId": draft.botId]
        if !draft.note.isEmpty { todo["note"] = draft.note }
        let request: URLRequest
        do {
            request = try makeRequest("POST", "/api/todos", body: ["todos": [todo]])
        } catch {
            // An encrypted session that is closed: nothing left the phone.
            throw URLError(.cannotConnectToHost)
        }
        // A sign-in page of a proxy also answers 200, so only the new todo in the answer counts.
        let body = try JSONSerialization.jsonObject(with: await sendOnce(request)) as? [String: Any]
        guard let added = body?["todos"] as? [Any], !added.isEmpty else { throw URLError(.cannotParseResponse) }
    }

    /// Asks to add no todo. A computer with the route answers 400 and adds nothing.
    public func askTodoRoute() async throws {
        try await send(try makeRequest("POST", "/api/todos", body: [:]))
    }
}

/// The new todo on its way to the computer the app serves. It is bound to one access binding at a time, and an answer
/// that arrives after a change of computer or access is dropped.
@MainActor
public final class TodoModel: ObservableObject {
    @Published private var offered = false
    @Published private var progress = TodoAdd.idle

    private var bound: AccessBinding?
    private var asked = false

    public init() {}

    /// Whether the computer said that this phone may add todos.
    public func isOffered(for binding: AccessBinding?) -> Bool {
        binding != nil && binding == bound && offered
    }

    public func add(for binding: AccessBinding?) -> TodoAdd {
        binding != nil && binding == bound ? progress : .idle
    }

    /// Lets the next check ask again. What the computer said before stays until then.
    public func forgetCheck() {
        asked = false
    }

    /// Asks once whether this phone may add todos. A check that got no clear answer is asked again.
    public func check(
        for binding: AccessBinding?,
        current: @MainActor () -> AccessBinding?,
        ask: @MainActor () async throws -> Void
    ) async {
        guard let binding else { return }
        bind(binding)
        guard !asked else { return }
        asked = true
        var answer: Bool?
        do {
            try await ask()
        } catch let error as APIError {
            if case let .status(code, _) = error {
                // A 403 without the words of a missing route is a person who may not add todos on this computer.
                if error.lacksRoute || code == 403 { answer = false }
                if code == 400 { answer = true }
            }
        } catch {}
        guard bound == binding else { return }
        if let answer, current() == binding {
            offered = answer
        } else {
            asked = false
        }
    }

    /// Sends one todo once, then reads the Board again. `known` holds the todos the Board has now. A call while one is
    /// on its way does nothing.
    public func add(
        _ draft: TodoDraft,
        for binding: AccessBinding?,
        known: Set<String>,
        current: @MainActor () -> AccessBinding?,
        send: @MainActor (TodoDraft) async throws -> Void,
        readBoard: @MainActor () async -> BoardView?
    ) async {
        guard let binding, current() == binding else { return }
        bind(binding)
        guard progress.canSend else { return }
        progress = .sending
        let sent = draft.trimmed()
        var ended: TodoAdd?
        do {
            try await send(sent)
            ended = .added
        } catch {
            ended = TodoAdd(error: error)
        }
        guard bound == binding, current() == binding else { return }
        guard let answer = ended else {
            await settle(sent, for: binding, known: known, current: current, readBoard: readBoard)
            return
        }
        if answer == .noRoute { offered = false }
        progress = answer
        if answer == .added { _ = await readBoard() }
    }

    /// Looks on the Board for the todo whose answer was lost.
    public func checkLost(
        for binding: AccessBinding?,
        current: @MainActor () -> AccessBinding?,
        readBoard: @MainActor () async -> BoardView?
    ) async {
        guard let binding, bound == binding, current() == binding, case let .unclear(draft, known) = progress else { return }
        progress = .sending
        await settle(draft, for: binding, known: known, current: current, readBoard: readBoard)
    }

    /// Forgets how the last todo ended. One that is on its way stays, and so does one that may be on the Board: a new
    /// sheet shows it again until the Board was read.
    public func forgetAdd() {
        switch progress {
        case .sending, .unclear: break
        case .idle, .added, .refused, .offline, .noRoute, .notAdded: progress = .idle
        }
    }

    private func settle(
        _ draft: TodoDraft,
        for binding: AccessBinding,
        known: Set<String>,
        current: @MainActor () -> AccessBinding?,
        readBoard: @MainActor () async -> BoardView?
    ) async {
        let read = await readBoard()
        guard bound == binding, current() == binding else { return }
        guard let view = read else {
            progress = .unclear(draft, known: known)
            return
        }
        progress = view.cards.contains { !known.contains($0.id) && $0.isFor(draft) } ? .added : .notAdded
    }

    private func bind(_ binding: AccessBinding) {
        guard bound != binding else { return }
        bound = binding
        offered = false
        progress = .idle
        asked = false
    }
}
