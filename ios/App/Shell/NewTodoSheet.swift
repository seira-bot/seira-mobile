import CompanionCore
import SwiftUI

/// A new todo for the Board. It closes once the computer has the todo, and stays open with the text when it does not.
struct NewTodoSheet: View {
    @ObservedObject var todos: TodoModel
    /// The computer that the sheet was opened for.
    let binding: AccessBinding?

    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @State private var title = ""
    @State private var note = ""
    @State private var chosenId = ""
    @State private var picking = false
    /// The bot of the todo that was sent last.
    @State private var sentTo: String?
    @FocusState private var titleFocused: Bool

    private var bots: [Bot] { Todos.bots(session.state.bots) }
    private var chosen: Bot? {
        bots.first { $0.id == chosenId } ?? Todos.defaultBot(bots, lastUsed: session.lastTodoBot)
    }
    private var add: TodoAdd { todos.add(for: binding) }

    var body: some View {
        NavigationStack {
            form
                .background(Color.seiraSheet)
                .navigationTitle("Add a todo")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Cancel") { dismiss() }.disabled(add == .sending)
                    }
                }
                .navigationDestination(isPresented: $picking) {
                    WhoDoesItList(bots: bots, selectedId: chosen?.id) { bot in
                        Haptics.selection()
                        chosenId = bot.id
                        picking = false
                    }
                }
        }
        .presentationDetents([.large])
        .interactiveDismissDisabled(add == .sending)
        .onAppear {
            if case let .unclear(draft, _) = add { show(draft) } else { titleFocused = true }
        }
        .onDisappear { todos.forgetAdd() }
        .onValueChange(of: session.accessBinding()) { current in
            if current != binding { dismiss() }
        }
        .onValueChange(of: add) { add in
            if case let .unclear(draft, _) = add, title.isEmpty { show(draft) }
            if add == .added {
                Haptics.success()
                if let sentTo { session.lastTodoBot = sentTo }
                dismiss()
            } else if let problem = add.problem {
                Haptics.notification(.error)
                UIAccessibility.post(notification: .announcement, argument: problem)
            }
        }
    }

    /// Shows a todo that may be on the Board already.
    private func show(_ draft: TodoDraft) {
        title = draft.title
        note = draft.note
        chosenId = draft.botId
        sentTo = draft.botId
    }

    private var form: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                if let chosen {
                    WhoDoesItRow(bot: chosen, identifier: "new-todo-bot") { picking = true }
                        .disabled(!add.canSend)
                }
                field("What should the bot do?", length: Todos.length(title), limit: Todos.titleLimit) {
                    TextField("What should the bot do?", text: $title, prompt: Text(verbatim: ""))
                        .focused($titleFocused)
                        .accessibilityIdentifier("new-todo-title")
                }
                field("Note (optional)", length: Todos.length(note), limit: Todos.noteLimit) {
                    TextField("Note (optional)", text: $note, prompt: Text(verbatim: ""), axis: .vertical)
                        .lineLimit(3...8)
                        .accessibilityIdentifier("new-todo-note")
                }
                if let problem = add.problem {
                    Text(verbatim: problem)
                        .font(.seira(14, relativeTo: .subheadline))
                        .foregroundStyle(Color.seiraDangerText)
                        .accessibilityIdentifier("new-todo-problem")
                }
                action
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
        }
    }

    /// A field with its name above it, and the count of a text that is too long, such as 130/120.
    private func field<Input: View>(
        _ label: LocalizedStringKey, length: Int, limit: Int, @ViewBuilder input: () -> Input
    ) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(label)
                    .foregroundStyle(Color.seiraInk2)
                    .accessibilityHidden(true)
                Spacer(minLength: 8)
                if length > limit {
                    Text(verbatim: "\(length)/\(limit)")
                        .foregroundStyle(Color.seiraDangerText)
                }
            }
            .font(.seira(13, .medium, relativeTo: .caption))
            input()
                .disabled(!add.canSend)
                .padding(12)
                .background(Color.seiraS1, in: RoundedRectangle(cornerRadius: 14))
                .overlay(RoundedRectangle(cornerRadius: 14).stroke(Color.seiraHairline))
        }
    }

    @ViewBuilder private var action: some View {
        if case .unclear = add {
            Button("Check the Board") {
                Haptics.selection()
                session.checkLostTodo(for: binding)
            }
            .buttonStyle(SeiraPrimaryButtonStyle())
            .accessibilityIdentifier("new-todo-check")
        } else {
            let ready = add.canSend && chosen != nil && Todos.canAdd(title: title, note: note)
            Button {
                guard let chosen else { return }
                Haptics.selection()
                sentTo = chosen.id
                session.addTodo(TodoDraft(title: title, botId: chosen.id, note: note), for: binding)
            } label: {
                if add == .sending {
                    ProgressView().tint(Color.seiraOnPrimary).accessibilityLabel(Text("Adding the todo"))
                } else {
                    Text("Add")
                }
            }
            .buttonStyle(SeiraPrimaryButtonStyle())
            .disabled(!ready)
            .opacity(ready || add == .sending ? 1 : 0.4)
            .accessibilityIdentifier("new-todo-add")
        }
    }
}

extension TodoAdd {
    /// Why the todo is not on the Board, or nil when nothing went wrong.
    var problem: String? {
        switch self {
        case .idle, .sending, .added: return nil
        case let .refused(reason: reason?): return String(localized: "Couldn't add this todo: \(reason)")
        case .refused(reason: nil): return String(localized: "Couldn't add this todo.")
        case .offline:
            let reason = String(localized: "This computer is offline.")
            return String(localized: "Couldn't add this todo: \(reason)")
        case .noRoute: return String(localized: "This computer can't take a todo from a phone yet. Update Seira on it.")
        case .notAdded: return String(localized: "The computer didn't answer, and the todo is not on the Board. Try again.")
        case .unclear:
            return String(localized: "The computer didn't answer. The todo may already be on the Board, so check the Board first.")
        }
    }
}
