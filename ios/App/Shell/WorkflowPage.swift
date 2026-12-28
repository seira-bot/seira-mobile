import CompanionCore
import SwiftUI

/// Why a workflow page has nothing to show, with a way to try again.
struct WorkflowNotice: View {
    let text: LocalizedStringKey
    let id: String
    var retry: (() -> Void)?

    var body: some View {
        Section {
            Text(text)
                .foregroundStyle(Color.seiraInk2)
                .accessibilityIdentifier(id)
            if let retry {
                Button("Try again", action: retry)
            }
        }
    }
}

/// One workflow: the routines that run it, its steps and its runs. Only the words of a step can change here.
struct WorkflowPage: View {
    static let activeRefresh = Duration.seconds(5)

    let workflowId: String
    @EnvironmentObject private var session: Session
    @State private var runtime: RuntimeBinding
    @State private var workflow: WorkflowRead<Workflow>?
    @State private var runs: WorkflowRead<[WorkflowRun]>?
    @State private var routines: [Routine]?
    @State private var starting = false
    @State private var startFailed = false
    @State private var offersWords = false
    @State private var editing: WorkflowWordsEdit?
    /// The last save may have reached the computer, or the workflow is gone: read it again when the sheet closes.
    @State private var rereadAfterEdit = false

    init(workflowId: String, runtime: RuntimeBinding) {
        self.workflowId = workflowId
        _runtime = State(initialValue: runtime)
    }

    private var working: Bool { runs?.value?.contains(where: \.isActive) ?? false }

    var body: some View {
        List { content }
            .navigationTitle(Text(verbatim: workflow?.value?.name ?? String(localized: "Workflows")))
            .seiraPageChrome()
            .overlay { if workflow == nil { ProgressView() } }
            .refreshable { await load() }
            .sheet(item: $editing, onDismiss: rereadIfNeeded) { edit in
                WorkflowWordsSheet(edit: edit, runtime: runtime) { ended in
                    if ended.problem == .noRoute { offersWords = false }
                    rereadAfterEdit = ended.problem == .gone || ended.problem == .failed || ended.problem == .changedUnread
                    if ended.workflow.updatedAt > workflow?.value?.updatedAt ?? 0 { workflow = .found(ended.workflow) }
                }
            }
            .task { await load() }
            .task(id: working) {
                while working, (try? await Task.sleep(for: Self.activeRefresh)) != nil {
                    await loadRuns()
                }
            }
    }

    @ViewBuilder private var content: some View {
        switch workflow {
        case nil:
            EmptyView()
        case .gone?:
            WorkflowNotice(text: "This workflow is gone. It may have been deleted on the computer.", id: "workflow-gone")
        case .refused?:
            WorkflowNotice(text: "This phone has no permission to see workflows.", id: "workflow-refused", retry: retry)
        case .failed?:
            WorkflowNotice(
                text: "Couldn't load your workflows. Check that you're online and try again.",
                id: "workflow-failed", retry: retry
            )
        case let .found(workflow)?:
            startSection(workflow)
            stepsSection(workflow)
            runsContent(workflow)
        }
    }

    private func startSection(_ workflow: Workflow) -> some View {
        let used = workflow.routines(in: routines ?? [])
        return Section {
            if used.isEmpty, routines != nil || workflow.builtIn != nil {
                Text(verbatim: WorkflowRules.usedByText(workflow, []))
                    .foregroundStyle(Color.seiraInk2)
            }
            ForEach(used) { routine in
                HStack(spacing: 12) {
                    Text(verbatim: routine.name).foregroundStyle(Color.seiraInk)
                    Spacer(minLength: 0)
                    Button("Run now") { start(routine) }
                        .buttonStyle(.bordered)
                        .disabled(starting)
                        .accessibilityIdentifier("workflow-start-\(routine.id)")
                }
            }
            if startFailed {
                Text("Couldn't start the run. Try again.")
                    .foregroundStyle(Color.seiraBad)
                    .accessibilityIdentifier("workflow-start-failed")
            }
        }
    }

    private func stepsSection(_ workflow: Workflow) -> some View {
        let steps = workflow.graph.ordered + workflow.graph.notes
        let canChange = offersWords && steps.contains { $0.words != nil }
        return Section {
            ForEach(steps) { step in
                if canChange, step.words != nil {
                    editableRow(step, in: workflow)
                } else {
                    stepRow(step, in: workflow.graph)
                }
            }
        } header: {
            Text("Steps")
        } footer: {
            Text(canChange
                ? "Everything else in this workflow can be changed on the computer."
                : "This workflow can be changed on the computer.")
                .accessibilityIdentifier("workflow-on-computer")
        }
    }

    private func editableRow(_ step: WorkflowStep, in workflow: Workflow) -> some View {
        Button { editing = WorkflowWordsEdit(stepId: step.id, in: workflow) } label: {
            HStack(spacing: 12) {
                stepText(step, in: workflow.graph)
                Spacer(minLength: 0)
                Image(systemName: "pencil")
                    .foregroundStyle(Color.seiraInk2)
                    .accessibilityLabel(Text("Edit"))
            }
            .multilineTextAlignment(.leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("workflow-step-\(step.id)")
    }

    private func stepRow(_ step: WorkflowStep, in graph: WorkflowGraph) -> some View {
        stepText(step, in: graph)
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("workflow-step-\(step.id)")
    }

    private func stepText(_ step: WorkflowStep, in graph: WorkflowGraph) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(verbatim: WorkflowRules.stepTitle(step, botName)).foregroundStyle(Color.seiraInk)
            Text(verbatim: details(step, in: graph))
                .font(.footnote)
                .foregroundStyle(Color.seiraInk2)
        }
    }

    private func details(_ step: WorkflowStep, in graph: WorkflowGraph) -> String {
        var lines = [WorkflowRules.kindText(step.knownKind)]
        let instruction = (step.instruction ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if step.knownKind == .bot, !instruction.isEmpty { lines.append(instruction) }
        let message = WorkflowRules.shortened(step.text)
        if step.knownKind == .post, step.destination != nil, !message.isEmpty { lines.append(message) }
        for connection in graph.connections where connection.from == step.id {
            guard let next = graph.step(connection.to) else { continue }
            let title = WorkflowRules.stepTitle(next, botName)
            switch connection.branch {
            case "yes": lines.append("\(String(localized: "Yes")) → \(title)")
            case "no": lines.append("\(String(localized: "No")) → \(title)")
            default: break
            }
        }
        return lines.joined(separator: "\n")
    }

    @ViewBuilder
    private func runsContent(_ workflow: Workflow) -> some View {
        switch runs {
        case nil:
            EmptyView()
        case let .found(runs)?:
            Section("Runs") {
                if runs.isEmpty {
                    Text("No runs yet")
                        .foregroundStyle(Color.seiraInk2)
                        .accessibilityIdentifier("workflow-no-runs")
                }
                ForEach(runs) { runRow($0, graph: workflow.graph) }
            }
        case .refused?:
            WorkflowNotice(text: "This phone has no permission to see workflows.", id: "workflow-runs-refused", retry: retry)
        case .gone?, .failed?:
            WorkflowNotice(
                text: "Couldn't load the runs. Check that you're online and try again.",
                id: "workflow-runs-failed", retry: retry
            )
        }
    }

    private func runRow(_ run: WorkflowRun, graph: WorkflowGraph) -> some View {
        NavigationLink(value: HomeRoute.workflowRun(run.runId)) {
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: WorkflowRules.timeText(run.createdAt)).foregroundStyle(Color.seiraInk)
                if let status = WorkflowRules.runStatusText(run, graph: graph, botName) {
                    Text(verbatim: status)
                        .font(.footnote)
                        .foregroundStyle(WorkflowRules.runStatusColor(run))
                }
            }
        }
        .accessibilityIdentifier("workflow-run-\(run.runId)")
    }

    private func botName(_ id: String) -> String? { session.state.bot(id)?.name }

    private func retry() { Task { await load() } }

    private func rereadIfNeeded() {
        guard rereadAfterEdit else { return }
        rereadAfterEdit = false
        retry()
    }

    private func load() async {
        let session = session
        let binding = runtime
        async let offered = session.offersWorkflowWords(on: binding)
        let found = await session.workflow(workflowId, on: runtime)
        guard !Task.isCancelled else { return }
        workflow = found.orLast(workflow)
        await loadRuns()
        if let read = await session.workflowRoutines(on: runtime), !Task.isCancelled { routines = read }
        let offers = await offered
        if !Task.isCancelled { offersWords = offers }
    }

    private func loadRuns() async {
        let read = await session.workflowRuns(workflowId, on: runtime)
        if !Task.isCancelled { runs = read.orLast(runs) }
    }

    private func start(_ routine: Routine) {
        starting = true
        Task {
            startFailed = !(await session.startWorkflow(routine, on: runtime))
            await loadRuns()
            starting = false
        }
    }
}
