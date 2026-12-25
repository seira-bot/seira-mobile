import Combine
import Foundation

/// A failed or missed run that nobody has looked at. `botId` is the bot of its automation.
public struct UnseenProblemRun: Equatable, Sendable {
    public let id: String
    public let botId: String

    public init(id: String, botId: String) {
        self.id = id
        self.botId = botId
    }

    /// The problem runs with no `seenAt` whose automation is still listed. A run of a deleted one never asks for
    /// attention.
    public static func of(routines: [Routine], runs: [RoutineRun]) -> [UnseenProblemRun] {
        let botOf = Dictionary(routines.map { ($0.id, $0.botId) }, uniquingKeysWith: { _, last in last })
        var known = Set<String>()
        return runs.compactMap { run -> UnseenProblemRun? in
            guard run.isProblem, run.seenAt == nil, let botId = botOf[run.routineId], known.insert(run.id).inserted
            else { return nil }
            return UnseenProblemRun(id: run.id, botId: botId)
        }
    }
}

extension RoutineRun {
    public var isProblem: Bool { status == "failed" || status == "missed" }
}

extension Array where Element == UnseenProblemRun {
    /// The runs of an automation whose bot still exists, the rule of the desktop's dot.
    public func ofBots(_ bots: [Bot]) -> [UnseenProblemRun] {
        let known = Set(bots.map(\.id))
        return filter { known.contains($0.botId) }
    }
}

extension Frame {
    /// Whether an automation or one of its runs can have changed.
    public var changesAutomations: Bool {
        guard case let .unknown(kind) = self else { return false }
        return kind == "routine" || kind == "routine.run" || kind == "routine.deleted"
    }
}

/// The unseen problem runs of the computer the app serves, and what this phone already marked as seen. It is bound to
/// one access binding at a time, as `BoardModel` is.
@MainActor
public final class AutomationProblemsModel: ObservableObject {
    public struct Read: Equatable, Sendable {
        let binding: AccessBinding?
        let number: Int
    }

    @Published private var held: [UnseenProblemRun] = []

    private var bound: AccessBinding?
    private var started = 0
    private var applied = 0
    private var sending: Set<String> = []
    /// A marked run, with the number of the last read that can still carry it as unseen.
    private var marked: [String: Int] = [:]

    public init() {}

    public func unseen(for binding: AccessBinding?) -> [UnseenProblemRun] {
        guard let binding, binding == bound else { return [] }
        return held
    }

    public func startRead(for binding: AccessBinding?) -> Read {
        if bound != binding {
            bound = binding
            applied = started
            sending = []
            marked = [:]
            if !held.isEmpty { held = [] }
        }
        started += 1
        return Read(binding: binding, number: started)
    }

    /// Takes what `read` got, unless a newer read ended first or the app serves something else now.
    public func finish(_ read: Read, routines: [Routine], runs: [RoutineRun], current: AccessBinding?) {
        guard let binding = read.binding, binding == bound, binding == current, read.number > applied else { return }
        applied = read.number
        marked = marked.filter { $0.value >= read.number }
        let next = UnseenProblemRun.of(routines: routines, runs: runs).filter { marked[$0.id] == nil }
        if next != held { held = next }
    }

    /// Sends each unseen run of `bots` once. A run whose call failed stays unseen. When the computer does not answer,
    /// the rest waits for the next time.
    public func markSeen(
        for binding: AccessBinding?,
        bots: [Bot],
        current: @MainActor () -> AccessBinding?,
        send: @MainActor (String) async throws -> Void
    ) async {
        for run in unseen(for: binding).ofBots(bots) {
            guard !Task.isCancelled, bound == binding, current() == binding else { return }
            guard held.contains(run), sending.insert(run.id).inserted else { continue }
            var seen = false
            var answered = true
            do {
                try await send(run.id)
                seen = true
            } catch let error as APIError {
                if case .status = error { answered = !error.isUnauthorized } else { answered = false }
            } catch {
                answered = false
            }
            guard bound == binding else { return }
            sending.remove(run.id)
            if seen {
                marked[run.id] = started
                held.removeAll { $0.id == run.id }
            }
            guard answered else { return }
        }
    }
}
