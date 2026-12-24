import CompanionCore
import SwiftUI

/// One run of a workflow, step by step. A failed step of an ended run can run again from here.
struct WorkflowRunPage: View {
    private struct Again {
        let stepId: String
        let outcome: WorkflowAgainOutcome
    }

    let runId: String
    @EnvironmentObject private var session: Session
    @State private var runtime: RuntimeBinding
    @State private var run: WorkflowRead<WorkflowRun>?
    @State private var startingAgain = false
    @State private var again: Again?

    init(runId: String, runtime: RuntimeBinding) {
        self.runId = runId
        _runtime = State(initialValue: runtime)
    }

    private var working: Bool { run?.value?.isActive ?? false }

    private var title: String {
        let name = (run?.value?.workflowName ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        return name.isEmpty ? String(localized: "Workflows") : name
    }

    private var startedAgain: Bool {
        if case .started? = again?.outcome { return true }
        return false
    }

    var body: some View {
        List { content }
            .navigationTitle(Text(verbatim: title))
            .seiraPageChrome()
            .overlay { if run == nil { ProgressView() } }
            .refreshable { await load() }
            .task { await load() }
            .task(id: working) {
                while working, (try? await Task.sleep(for: WorkflowPage.activeRefresh)) != nil {
                    await load()
                }
            }
    }

    @ViewBuilder private var content: some View {
        switch run {
        case nil:
            EmptyView()
        case .gone?:
            WorkflowNotice(text: "This run is gone.", id: "workflow-run-gone")
        case .refused?:
            WorkflowNotice(text: "This phone has no permission to see workflows.", id: "workflow-run-refused", retry: retry)
        case .failed?:
            WorkflowNotice(
                text: "Couldn't load this run. Check that you're online and try again.",
                id: "workflow-run-failed", retry: retry
            )
        case let .found(run)?:
            summary(run)
            steps(run)
        }
    }

    private func summary(_ run: WorkflowRun) -> some View {
        Section {
            if let status = WorkflowRules.runStatusText(run, graph: run.graph, botName) {
                Text(verbatim: status)
                    .foregroundStyle(WorkflowRules.runStatusColor(run))
                    .accessibilityIdentifier("workflow-run-status")
            }
            Text("Started \(WorkflowRules.timeText(run.createdAt))")
                .foregroundStyle(Color.seiraInk2)
        }
    }

    @ViewBuilder
    private func steps(_ run: WorkflowRun) -> some View {
        let shown = run.graph?.ordered ?? []
        ForEach(shown) { step in
            Section {
                stepHead(run, step)
                if let stepRun = run.stepRun(step.id) { result(stepRun) }
                actions(run, step)
            } header: {
                if step.id == shown.first?.id { Text("Steps") }
            }
        }
    }

    private func stepHead(_ run: WorkflowRun, _ step: WorkflowStep) -> some View {
        let stepRun = run.stepRun(step.id)
        let failed = stepRun?.knownStatus == .failed
        return VStack(alignment: .leading, spacing: 2) {
            Text(verbatim: WorkflowRules.stepTitle(step, botName)).foregroundStyle(Color.seiraInk)
            if let status = WorkflowRules.stepStatusText(run, step, botName) {
                Text(verbatim: status)
                    .font(.footnote)
                    .foregroundStyle(failed ? Color.seiraBad : Color.seiraInk2)
            }
            if let stepRun, !stepRun.carried, let minutes = WorkflowRules.tookMinutes(stepRun) {
                Text("Took \(WorkflowRules.durationText(minutes))")
                    .font(.footnote)
                    .foregroundStyle(Color.seiraInk3)
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("workflow-run-step-\(step.id)")
    }

    @ViewBuilder
    private func result(_ stepRun: WorkflowStepRun) -> some View {
        if stepRun.knownStatus == .failed, let error = WorkflowRules.stepErrorText(stepRun, botName) {
            Text(verbatim: error).foregroundStyle(Color.seiraInk)
        }
        let output = (stepRun.output ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if !output.isEmpty {
            Text(verbatim: output)
                .foregroundStyle(Color.seiraInk)
                .textSelection(.enabled)
        }
        if stepRun.outputClipped {
            Text("The full result is in the chat.")
                .font(.footnote)
                .foregroundStyle(Color.seiraInk2)
        }
    }

    @ViewBuilder
    private func actions(_ run: WorkflowRun, _ step: WorkflowStep) -> some View {
        if let again, again.stepId == step.id {
            Text(verbatim: WorkflowRules.againText(again.outcome, stepTitle: WorkflowRules.stepTitle(step, botName)))
                .foregroundStyle(startedAgain ? Color.seiraOk : Color.seiraBad)
                .accessibilityIdentifier("workflow-again-result")
        }
        if run.canRunAgain(from: step.id), !startedAgain {
            Button("Run again from here") { runAgain(step) }
                .disabled(startingAgain)
                .accessibilityIdentifier("workflow-again-\(step.id)")
        }
        if let stepRun = run.stepRun(step.id),
           let target = NotificationTarget(botId: stepRun.botId, threadId: stepRun.threadId) {
            Button("Open the chat") { Task { await session.openNotification(target) } }
                .accessibilityIdentifier("workflow-chat-\(step.id)")
        }
    }

    private func botName(_ id: String) -> String? { session.state.bot(id)?.name }

    private func retry() { Task { await load() } }

    private func load() async {
        let read = await session.workflowRun(runId, on: runtime)
        if !Task.isCancelled { run = read.orLast(run) }
    }

    private func runAgain(_ step: WorkflowStep) {
        startingAgain = true
        Task {
            again = Again(stepId: step.id, outcome: await session.runWorkflowStepAgain(runId: runId, stepId: step.id, on: runtime))
            startingAgain = false
        }
    }
}
