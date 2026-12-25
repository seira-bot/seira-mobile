import Combine
import Foundation

public enum WorkflowStepKind: String, Sendable {
    case input
    case rule
    case bot
    case check
    case wait
    case post
    case note
}

/// One step of a workflow. A kind this build does not know keeps its raw name, so the step still has its place.
public struct WorkflowStep: Decodable, Equatable, Identifiable, Sendable {
    /// The bot id that stands for the bot whose run started the workflow.
    public static let runBot = "@run"

    public var id: String
    public var kind: String
    public var botId: String?
    public var instruction: String?
    public var question: String?
    public var minutes: Int?
    public var text: String?
    public var destination: String?
    public var field: String?
    public var `operator`: String?
    public var value: JSONValue?

    public var knownKind: WorkflowStepKind? { WorkflowStepKind(rawValue: kind) }

    /// The value a rule compares with, as text. Nil for a list or an object.
    public var valueText: String? {
        switch value {
        case let .string(text): text
        case let .bool(flag): flag ? "true" : "false"
        case let .number(number): Int64(exactly: number).map { String($0) } ?? String(number)
        case .null, .array, .object, nil: nil
        }
    }
}

public struct WorkflowConnection: Decodable, Equatable, Sendable {
    public var id: String
    public var from: String
    public var to: String
    public var branch: String?
}

/// The steps of a workflow and the way they connect. A step or connection this build cannot read is left out.
public struct WorkflowGraph: Decodable, Equatable, Sendable {
    public var steps: [WorkflowStep]
    public var connections: [WorkflowConnection]

    public init(steps: [WorkflowStep] = [], connections: [WorkflowConnection] = []) {
        self.steps = steps
        self.connections = connections
    }

    private enum CodingKeys: String, CodingKey { case steps, connections }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        steps = try container.readableIfPresent(WorkflowStep.self, forKey: .steps)
        connections = try container.readableIfPresent(WorkflowConnection.self, forKey: .connections)
    }

    public func step(_ id: String?) -> WorkflowStep? {
        steps.first { $0.id == id }
    }

    /// The steps in the order they run: from each first step along its connections. The computer orders them alike.
    public var ordered: [WorkflowStep] {
        let runnable = steps.filter { $0.knownKind != .note }
        var order: [WorkflowStep] = []
        var seen: Set<String> = []

        func visit(_ first: WorkflowStep) {
            var open = [first]
            while let step = open.popLast() {
                guard seen.insert(step.id).inserted else { continue }
                order.append(step)
                let next = connections.filter { $0.from == step.id }
                let yesFirst = next.filter { $0.branch != "no" } + next.filter { $0.branch == "no" }
                // The last one in opens first, so the No branch goes in before the Yes branch.
                for connection in yesFirst.reversed() {
                    if let target = runnable.first(where: { $0.id == connection.to }) { open.append(target) }
                }
            }
        }

        for step in runnable where !connections.contains(where: { $0.to == step.id }) { visit(step) }
        // A step in a ring has no first step. It still shows.
        for step in runnable { visit(step) }
        return order
    }

    public var notes: [WorkflowStep] { steps.filter { $0.knownKind == .note } }
}

public struct Workflow: Decodable, Equatable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var graph: WorkflowGraph
    /// Set on a workflow that Seira itself ships and starts.
    public var builtIn: String?
    public var createdAt: Double
    public var updatedAt: Double

    private enum CodingKeys: String, CodingKey { case id, name, builtIn, createdAt, updatedAt }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        id = try container.decode(String.self, forKey: .id)
        name = try container.decode(String.self, forKey: .name)
        graph = try WorkflowGraph(from: decoder)
        builtIn = try container.decodeIfPresent(String.self, forKey: .builtIn)
        createdAt = try container.decodeIfPresent(Double.self, forKey: .createdAt) ?? 0
        updatedAt = try container.decodeIfPresent(Double.self, forKey: .updatedAt) ?? 0
    }

    /// The routines that run this workflow. A workflow starts only from one of them.
    public func routines(in routines: [Routine]) -> [Routine] {
        routines.filter { $0.workflowId == id }
    }
}

public enum WorkflowRunStatus: String, Sendable {
    case active
    case completed
    case failed
    case stopped
}

public enum WorkflowStepStatus: String, Sendable {
    case waiting
    case running
    case done
    case failed
    case skipped
    case notRun = "not_run"
}

/// What one step did in one run.
public struct WorkflowStepRun: Decodable, Equatable, Sendable {
    public var stepId: String
    public var status: String
    public var botId: String?
    public var threadId: String?
    public var output: String?
    public var outputClipped: Bool
    public var answer: String?
    public var error: String?
    public var errorCode: String?
    /// What a waiting step waits for: `time`, `bot` or `person`.
    public var waitingFor: String?
    public var resumeAt: Double?
    /// Whether the result came from the run this one started again from.
    public var carried: Bool
    public var startedAt: Double?
    public var finishedAt: Double?

    public var knownStatus: WorkflowStepStatus? { WorkflowStepStatus(rawValue: status) }

    private enum CodingKeys: String, CodingKey {
        case stepId, status, botId, threadId, output, outputClipped, answer, error, errorCode, waitingFor, resumeAt
        case carried, startedAt, finishedAt
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        stepId = try container.decode(String.self, forKey: .stepId)
        status = try container.decode(String.self, forKey: .status)
        botId = try container.decodeIfPresent(String.self, forKey: .botId)
        threadId = try container.decodeIfPresent(String.self, forKey: .threadId)
        output = try container.decodeIfPresent(String.self, forKey: .output)
        outputClipped = try container.decodeIfPresent(Bool.self, forKey: .outputClipped) ?? false
        answer = try container.decodeIfPresent(String.self, forKey: .answer)
        error = try container.decodeIfPresent(String.self, forKey: .error)
        errorCode = try container.decodeIfPresent(String.self, forKey: .errorCode)
        waitingFor = try container.decodeIfPresent(String.self, forKey: .waitingFor)
        resumeAt = try container.decodeIfPresent(Double.self, forKey: .resumeAt)
        carried = try container.decodeIfPresent(Bool.self, forKey: .carried) ?? false
        startedAt = try container.decodeIfPresent(Double.self, forKey: .startedAt)
        finishedAt = try container.decodeIfPresent(Double.self, forKey: .finishedAt)
    }
}

public struct WorkflowRunStart: Decodable, Equatable, Sendable {
    public var kind: String
    public var id: String?
}

/// One run of a workflow. The list of runs leaves out the graph; one run carries the graph it ran with.
public struct WorkflowRun: Decodable, Equatable, Identifiable, Sendable {
    public var runId: String
    public var workflowId: String
    public var routineId: String?
    public var workflowName: String
    public var status: String
    public var graph: WorkflowGraph?
    public var currentStepId: String?
    public var fromRunId: String?
    public var start: WorkflowRunStart?
    public var stepRuns: [WorkflowStepRun]
    public var createdAt: Double
    public var updatedAt: Double

    public var id: String { runId }
    public var knownStatus: WorkflowRunStatus? { WorkflowRunStatus(rawValue: status) }
    public var isActive: Bool { knownStatus == .active }
    public var failedStepId: String? { stepRuns.first { $0.knownStatus == .failed }?.stepId }

    private enum CodingKeys: String, CodingKey {
        case runId, workflowId, routineId, workflowName, status, graph, currentStepId, fromRunId, start, stepRuns
        case createdAt, updatedAt
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        runId = try container.decode(String.self, forKey: .runId)
        workflowId = try container.decode(String.self, forKey: .workflowId)
        routineId = try container.decodeIfPresent(String.self, forKey: .routineId)
        workflowName = try container.decodeIfPresent(String.self, forKey: .workflowName) ?? ""
        status = try container.decode(String.self, forKey: .status)
        graph = try container.decodeIfPresent(WorkflowGraph.self, forKey: .graph)
        currentStepId = try container.decodeIfPresent(String.self, forKey: .currentStepId)
        fromRunId = try container.decodeIfPresent(String.self, forKey: .fromRunId)
        start = try container.decodeIfPresent(WorkflowRunStart.self, forKey: .start)
        stepRuns = try container.readableIfPresent(WorkflowStepRun.self, forKey: .stepRuns)
        createdAt = try container.decodeIfPresent(Double.self, forKey: .createdAt) ?? 0
        updatedAt = try container.decodeIfPresent(Double.self, forKey: .updatedAt) ?? 0
    }

    public func stepRun(_ stepId: String) -> WorkflowStepRun? {
        stepRuns.first { $0.stepId == stepId }
    }

    /// The computer starts a run again only from a failed step of an ended run, and never one that belongs to the
    /// review of another run.
    public func canRunAgain(from stepId: String) -> Bool {
        guard let knownStatus, knownStatus != .active, start?.kind != "run" else { return false }
        return stepRun(stepId)?.knownStatus == .failed
    }
}

private extension KeyedDecodingContainer {
    /// A list without the entries this build cannot read. Something that is not a list is still an error.
    func readable<Element: Decodable>(_: Element.Type, forKey key: Key) throws -> [Element] {
        try decode([Lossy<Element>].self, forKey: key).compactMap(\.value)
    }

    func readableIfPresent<Element: Decodable>(_: Element.Type, forKey key: Key) throws -> [Element] {
        try decodeIfPresent([Lossy<Element>].self, forKey: key)?.compactMap(\.value) ?? []
    }
}

private struct WorkflowsResponse: Decodable {
    let workflows: [Workflow]

    enum CodingKeys: String, CodingKey { case workflows }

    init(from decoder: Decoder) throws {
        workflows = try decoder.container(keyedBy: CodingKeys.self).readable(Workflow.self, forKey: .workflows)
    }
}

private struct WorkflowResponse: Decodable {
    let workflow: Workflow
}

private struct WorkflowRunsResponse: Decodable {
    let runs: [WorkflowRun]

    enum CodingKeys: String, CodingKey { case runs }

    init(from decoder: Decoder) throws {
        runs = try decoder.container(keyedBy: CodingKeys.self).readable(WorkflowRun.self, forKey: .runs)
    }
}

private struct WorkflowRunResponse: Decodable {
    let run: WorkflowRun
}

extension CompanionClient {
    public func workflows() async throws -> [Workflow] {
        try await send(try makeRequest("GET", "/api/workflows"), as: WorkflowsResponse.self).workflows
    }

    public func workflow(id: String) async throws -> Workflow {
        guard Self.validRouteID(id) else { throw APIError.badURL }
        return try await send(try makeRequest("GET", "/api/workflows/\(id)"), as: WorkflowResponse.self).workflow
    }

    /// The runs of one workflow, newest first.
    public func workflowRuns(id: String) async throws -> [WorkflowRun] {
        guard Self.validRouteID(id) else { throw APIError.badURL }
        return try await send(try makeRequest("GET", "/api/workflows/\(id)/runs"), as: WorkflowRunsResponse.self).runs
    }

    public func workflowRun(id: String) async throws -> WorkflowRun {
        guard Self.validRouteID(id) else { throw APIError.badURL }
        return try await send(try makeRequest("GET", "/api/workflow-runs/\(id)"), as: WorkflowRunResponse.self).run
    }

    /// Starts a new run from one failed step. The new run keeps the results of the steps before it.
    public func runWorkflowStepAgain(runId: String, stepId: String) async throws -> RoutineRun {
        guard Self.validRouteID(runId), Self.validRouteID(stepId) else { throw APIError.badURL }
        let request = try makeRequest("POST", "/api/workflow-runs/\(runId)/steps/\(stepId)/run-again")
        return try await send(request, as: RoutineRunResponse.self).run
    }
}

/// How one read of the list of workflows ended.
public enum WorkflowsAnswer: Equatable, Sendable {
    case view([Workflow])
    /// This computer has no workflows for phones.
    case unavailable
    case refused
    case failed

    /// A server without the route answers as one without the Board does.
    public init(error: Error) {
        switch BoardAnswer(error: error) {
        case .unavailable: self = .unavailable
        case .refused: self = .refused
        case .view, .failed: self = .failed
        }
    }
}

/// What Automations shows of the workflows.
public struct WorkflowsState: Equatable, Sendable {
    public enum Problem: Equatable, Sendable {
        case refused, failed
    }

    /// Nil until the computer sent a list.
    public private(set) var workflows: [Workflow]?
    public private(set) var problem: Problem?
    private var unavailable = false

    public init() {}

    /// Whether Automations offers the group: from the first answer on, unless the computer has no workflows route.
    public var isOffered: Bool { workflows != nil || problem != nil }
    public var isEmpty: Bool { workflows?.isEmpty == true }

    /// A failed read keeps the last list, and does not bring back a group that the computer said it does not have.
    public mutating func take(_ answer: WorkflowsAnswer) {
        switch answer {
        case let .view(list):
            workflows = list
            problem = nil
            unavailable = false
        case .unavailable:
            workflows = nil
            problem = nil
            unavailable = true
        case .refused:
            workflows = nil
            problem = .refused
            unavailable = false
        case .failed:
            if !unavailable { problem = .failed }
        }
    }
}

/// How one read of a workflow, its runs or one run ended.
public enum WorkflowRead<Value: Equatable & Sendable>: Equatable, Sendable {
    case found(Value)
    case gone
    case refused
    case failed

    public init(error: Error) {
        guard case let .status(code, _)? = error as? APIError else {
            self = .failed
            return
        }
        switch code {
        case 404: self = .gone
        case 403: self = .refused
        default: self = .failed
        }
    }

    public var value: Value? {
        if case let .found(value) = self { value } else { nil }
    }

    /// A failed read keeps what the page last showed.
    public func orLast(_ last: WorkflowRead?) -> WorkflowRead {
        guard self == .failed, let last, last.value != nil else { return self }
        return last
    }
}

/// How asking for a failed step to run again ended.
public enum WorkflowAgainOutcome: Equatable, Sendable {
    case started(RoutineRun)
    /// The computer says the step cannot run again now, with its reason.
    case conflict(String?)
    case gone
    case refused
    case failed

    public init(error: Error) {
        guard case let .status(code, message)? = error as? APIError else {
            self = .failed
            return
        }
        switch code {
        case 409: self = .conflict(message)
        case 404: self = .gone
        case 403: self = .refused
        default: self = .failed
        }
    }
}

/// The workflows of the computer the app serves. Like the Board, it is bound to one access binding at a time, and
/// an answer that arrives after the binding changed is dropped.
@MainActor
public final class WorkflowsModel: ObservableObject {
    @Published private var held = WorkflowsState()

    private var bound: AccessBinding?
    private var started = 0
    private var applied = 0

    public init() {}

    public func state(for binding: AccessBinding?) -> WorkflowsState {
        guard let binding, binding == bound else { return WorkflowsState() }
        return held
    }

    public func refresh(
        for binding: AccessBinding?,
        current: @MainActor () -> AccessBinding?,
        read: @MainActor () async throws -> [Workflow]
    ) async {
        if bound != binding {
            bound = binding
            held = WorkflowsState()
        }
        guard let binding else { return }
        started += 1
        let ticket = started
        let answer: WorkflowsAnswer
        do {
            answer = .view(try await read())
        } catch {
            answer = WorkflowsAnswer(error: error)
        }
        guard !Task.isCancelled, ticket > applied, bound == binding, current() == binding else { return }
        applied = ticket
        held.take(answer)
    }
}
