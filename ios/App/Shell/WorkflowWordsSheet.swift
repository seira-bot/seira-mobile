import CompanionCore
import SwiftUI

/// The words of one workflow step. It closes once the computer has them, and stays open with the text when it does not.
struct WorkflowWordsSheet: View {
    let runtime: RuntimeBinding
    /// Runs after each save, with the version of the workflow that is now loaded.
    let onAnswer: (WorkflowWordsEdit) -> Void

    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @State private var edit: WorkflowWordsEdit
    @State private var saving = false
    @FocusState private var textFocused: Bool
    private let step: WorkflowStep?

    init(edit: WorkflowWordsEdit, runtime: RuntimeBinding, onAnswer: @escaping (WorkflowWordsEdit) -> Void) {
        self.runtime = runtime
        self.onAnswer = onAnswer
        self.step = edit.step
        _edit = State(initialValue: edit)
    }

    private var isPost: Bool { step?.knownKind == .post }

    private var label: LocalizedStringKey {
        switch step?.knownKind {
        case .check: return "Question"
        case .post: return "Message"
        default: return "What to do"
        }
    }

    private var title: String {
        if let step, step.knownKind == .bot {
            return WorkflowRules.stepTitle(step) { session.state.bot($0)?.name }
        }
        return WorkflowRules.kindText(step?.knownKind)
    }

    var body: some View {
        NavigationStack {
            Form {
                wordsSection
                if let problem = edit.problem {
                    Section {
                        Text(verbatim: WorkflowRules.wordsProblemText(problem))
                            .foregroundStyle(Color.seiraBad)
                            .accessibilityIdentifier("workflow-words-problem")
                    }
                }
                if let newer = edit.newerWords {
                    Section("On the computer now") {
                        Text(verbatim: newer)
                            .foregroundStyle(Color.seiraInk2)
                            .textSelection(.enabled)
                            .accessibilityIdentifier("workflow-words-newer")
                    }
                }
            }
            .navigationTitle(Text(verbatim: title))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }.disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) { saveButton }
            }
        }
        .interactiveDismissDisabled(saving || edit.isChanged)
        .onAppear { textFocused = true }
    }

    private var wordsSection: some View {
        Section {
            TextField(label, text: $edit.text, prompt: Text(verbatim: ""), axis: .vertical)
                .lineLimit(4...)
                .focused($textFocused)
                .disabled(saving)
                .accessibilityIdentifier("workflow-words-text")
        } header: {
            Text(label)
        } footer: {
            if let step, edit.length > step.wordsLimit {
                Text(verbatim: "\(edit.length)/\(step.wordsLimit)")
                    .foregroundStyle(Color.seiraBad)
            } else if isPost {
                Text("Leave it blank to post the result of the step before it.")
            }
        }
    }

    @ViewBuilder private var saveButton: some View {
        if saving {
            ProgressView().accessibilityLabel(Text("Saving…"))
        } else {
            Button("Save") { save() }
                .disabled(!edit.canSave)
                .accessibilityIdentifier("workflow-words-save")
        }
    }

    private func save() {
        saving = true
        Task {
            let ended = await session.saveWorkflowWords(edit, on: runtime)
            edit = ended
            saving = false
            onAnswer(ended)
            if ended.isSaved {
                Haptics.success()
                dismiss()
            } else if let problem = ended.problem {
                Haptics.notification(.error)
                UIAccessibility.post(notification: .announcement, argument: WorkflowRules.wordsProblemText(problem))
            }
        }
    }
}
