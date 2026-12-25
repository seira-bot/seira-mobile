import CompanionCore
import SwiftUI

/// The workflows of the computer, under the routines on Automations.
struct WorkflowsGroup: View {
    let state: WorkflowsState
    let routines: [Routine]
    let retry: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Workflows")
                .font(.seira(15, .semibold, relativeTo: .subheadline))
                .foregroundStyle(Color.seiraInk2)
                .padding(.horizontal, 6)
                .accessibilityAddTraits(.isHeader)
                .accessibilityIdentifier("workflows-header")
            switch state.problem {
            case .refused?:
                notice("This phone has no permission to see workflows.", id: "workflows-not-allowed")
            case .failed?:
                notice("Couldn't load your workflows. Check that you're online and try again.", id: "workflows-failed")
            case nil:
                EmptyView()
            }
            if state.isEmpty {
                message("You have no workflows yet. Make one in Seira on your computer.")
                    .accessibilityIdentifier("workflows-empty")
                    .padding(16)
                    .inboxPanel()
            } else if let workflows = state.workflows {
                rows(workflows)
            }
        }
    }

    private func message(_ text: LocalizedStringKey) -> some View {
        Text(text)
            .font(.seira(15, relativeTo: .body))
            .foregroundStyle(Color.seiraInk2)
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
    }

    private func notice(_ text: LocalizedStringKey, id: String) -> some View {
        VStack(spacing: 10) {
            message(text).accessibilityIdentifier(id)
            Button(action: retry) {
                Text("Try again")
                    .font(.seira(14, .semibold, relativeTo: .subheadline))
                    .foregroundStyle(Color.seiraFg)
                    .padding(.horizontal, 14)
                    .frame(minHeight: 44)
                    .background(Color.seiraS2, in: Capsule())
                    .contentShape(Capsule())
            }
            .buttonStyle(.plain)
        }
        .padding(16)
        .inboxPanel()
    }

    private func rows(_ workflows: [Workflow]) -> some View {
        VStack(spacing: 0) {
            ForEach(Array(workflows.enumerated()), id: \.element.id) { index, workflow in
                if index > 0 {
                    Rectangle().fill(Color.seiraLine).frame(height: 0.5).padding(.leading, 16)
                }
                NavigationLink(value: HomeRoute.workflow(workflow.id)) { label(workflow) }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("workflow-row-\(workflow.id)")
            }
        }
        .inboxPanel()
    }

    private func label(_ workflow: Workflow) -> some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: workflow.name)
                    .font(.seira(16.5, .medium, relativeTo: .body))
                    .foregroundStyle(Color.seiraInk)
                Text(verbatim: WorkflowRules.usedByText(workflow, routines))
                    .font(.seira(13.5, relativeTo: .caption))
                    .foregroundStyle(Color.seiraInk2)
            }
            .multilineTextAlignment(.leading)
            Spacer(minLength: 0)
            SeiraGlyph(icon: .right, size: 16, weight: 2.2)
                .foregroundStyle(Color.seiraInk3)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .frame(minHeight: 66)
        .contentShape(Rectangle())
    }
}
