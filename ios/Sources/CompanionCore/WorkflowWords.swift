import Foundation

/// The rules of a change to the words of a workflow step.
public enum WorkflowWords {
    /// The last release whose computer takes no such change from a phone.
    static let lastVersionWithout = "0.1.246"

    /// False only for a version that is known to lack the route. A computer that tells no version says it at the first
    /// save.
    public static func mayBeTaken(byVersion version: String?) -> Bool {
        AnnouncementRules.compare(version, lastVersionWithout).map { $0 > 0 } ?? true
    }
}

extension WorkflowStep {
    /// The text that a phone may change: what a bot does, the question of a check, or the message of a post. Nil for
    /// every other kind.
    public var words: String? {
        switch knownKind {
        case .bot: return instruction ?? ""
        case .check: return question ?? ""
        case .post: return text ?? ""
        case .input, .rule, .wait, .note, nil: return nil
        }
    }

    /// The limit of the server for `words`, in UTF-16 units.
    public var wordsLimit: Int { knownKind == .check ? 2_000 : 20_000 }

    /// Whether the server takes this step without words. A post without them sends the result of the step before it.
    var needsWords: Bool { knownKind != .post }
}

/// The body of a change (`WorkflowWordsInput` of the server's phone protocol).
public struct WorkflowWordsChange: Encodable, Equatable, Sendable {
    public struct Step: Encodable, Equatable, Sendable {
        public var id: String
        public var text: String
    }

    /// The `updatedAt` of the workflow that the person read.
    public var updatedAt: Double
    public var steps: [Step]
}

/// How one request to change words ended.
public enum WorkflowWordsOutcome: Equatable, Sendable {
    case saved(Workflow)
    /// The workflow is newer than the one the person read.
    case changed
    case gone
    /// `reason` holds the computer's own words, when it sent any.
    case refused(reason: String?)
    /// The computer is older than the route.
    case noRoute
    /// No clear answer: the computer may have saved the change.
    case failed

    public init(error: Error) {
        guard let error = error as? APIError, case let .status(code, message) = error else {
            self = .failed
            return
        }
        if error.lacksRoute {
            self = .noRoute
            return
        }
        let words = message?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        switch code {
        case 409: self = .changed
        // A gateway also answers 404, without the words of the computer.
        case 404: self = words.isEmpty ? .failed : .gone
        case 408: self = .failed
        case 400..<500: self = .refused(reason: words.isEmpty ? nil : words)
        default: self = .failed
        }
    }
}

extension CompanionClient {
    public func changeWorkflowWords(id: String, _ change: WorkflowWordsChange) async throws -> Workflow {
        guard Self.validRouteID(id) else { throw APIError.badURL }
        let request = try makeRequest("PATCH", "/api/workflows/\(id)/words", encodedBody: change)
        // A sign-in page of a proxy also answers 200, so only a workflow in the answer counts.
        return try JSONDecoder().decode(WorkflowResponse.self, from: await sendOnce(request)).workflow
    }
}

/// The new words of one step, from the first letter until the computer has them. The person's text stays through every
/// failure.
public struct WorkflowWordsEdit: Equatable, Identifiable, Sendable {
    public enum Problem: Equatable, Sendable {
        /// The workflow changed in the meantime. The new version is loaded, and the next save replaces its words.
        case changed
        /// The workflow changed in the meantime, and the new version could not be read.
        case changedUnread
        /// The new version has no such step.
        case stepGone
        case gone
        case refused(reason: String?)
        case noRoute
        case failed
    }

    public let stepId: String
    private let kind: String
    /// The version that the next save is based on.
    public private(set) var workflow: Workflow
    public var text: String
    public private(set) var problem: Problem?
    public private(set) var isSaved = false
    /// The words that the step got on the computer while the person wrote, if any.
    public private(set) var newerWords: String?

    public var id: String { stepId }

    /// Nil for a step whose words a phone may not change.
    public init?(stepId: String, in workflow: Workflow) {
        guard let step = workflow.graph.step(stepId), let words = step.words else { return nil }
        self.stepId = stepId
        self.kind = step.kind
        self.workflow = workflow
        self.text = words
    }

    /// Nil when the loaded version has no such step.
    public var step: WorkflowStep? {
        workflow.graph.step(stepId).flatMap { $0.kind == kind ? $0 : nil }
    }

    public var isChanged: Bool { step?.words != text }

    /// How long the server finds the text.
    public var length: Int { text.utf16.count }

    public var canSave: Bool {
        guard let step, isChanged, length <= step.wordsLimit else { return false }
        if step.needsWords, text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return false }
        return problem != .gone && problem != .noRoute
    }

    /// Sends the text once. When the workflow changed in the meantime, reads the new version and sends nothing more.
    @MainActor
    public func saved(
        send: @MainActor (WorkflowWordsChange) async -> WorkflowWordsOutcome,
        read: @MainActor () async -> WorkflowRead<Workflow>
    ) async -> WorkflowWordsEdit {
        guard canSave else { return self }
        var next = self
        next.problem = nil
        let change = WorkflowWordsChange(
            updatedAt: workflow.updatedAt, steps: [WorkflowWordsChange.Step(id: stepId, text: text)]
        )
        switch await send(change) {
        case let .saved(workflow):
            next.workflow = workflow
            next.isSaved = true
        case .changed:
            let latest = await read()
            next.take(latest)
        case .gone:
            next.problem = .gone
        case let .refused(reason):
            next.problem = .refused(reason: reason)
        case .noRoute:
            next.problem = .noRoute
        case .failed:
            next.problem = .failed
        }
        return next
    }

    private mutating func take(_ read: WorkflowRead<Workflow>) {
        switch read {
        case let .found(latest):
            let before = step?.words
            workflow = latest
            guard let now = step?.words else {
                problem = .stepGone
                return
            }
            if now == text {
                // An earlier save arrived, and only its answer was lost.
                isSaved = true
            } else {
                if now != before { newerWords = now }
                problem = .changed
            }
        case .gone:
            problem = .gone
        case .refused, .failed:
            problem = .changedUnread
        }
    }
}
