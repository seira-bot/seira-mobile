import CompanionCore
import SwiftUI

struct NewChatSheet: View {
    let chief: Bot?
    let openBot: (Bot) -> Void
    let newChatWithChief: () -> Void
    let openGroup: (Room) -> Void
    let newSection: () -> Void
    let templates: () -> Void
    let importing: () -> Void
    let walkie: () -> Void
    let walkieDisabled: Bool

    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @AppStorage(PrefKey.advancedMode) private var advancedMode = false
    @State private var showingNewGroup = false
    @State private var showingNewBot = false

    private var bots: [Bot] { session.state.bots.filter { $0.hidden != true } }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    if chief != nil {
                        row("New chat with Seira", symbol: "square.and.pencil") {
                            dismiss()
                            newChatWithChief()
                        }
                    }
                    row("New group", symbol: "person.2") { showingNewGroup = true }
                    if session.canAdminister {
                        row("New bot", symbol: "plus.circle") { showingNewBot = true }
                        if !bots.isEmpty {
                            row("New section", symbol: "folder.badge.plus") {
                                dismiss()
                                newSection()
                            }
                        }
                        if advancedMode {
                            row("Templates", symbol: "doc") {
                                dismiss()
                                templates()
                            }
                            .accessibilityIdentifier("new-chat-templates")
                            row("Import", symbol: "arrow.left.arrow.right") {
                                dismiss()
                                importing()
                            }
                            .accessibilityIdentifier("new-chat-import")
                        }
                    }
                    if !walkieDisabled {
                        row("Walkie", symbol: "waveform") {
                            dismiss()
                            walkie()
                        }
                    }
                }
                if !bots.isEmpty {
                    Section("Chat with a bot") {
                        ForEach(bots) { bot in
                            Button {
                                dismiss()
                                openBot(bot)
                            } label: {
                                HStack(spacing: 12) {
                                    SeiraAvatar(bot: bot, size: 36)
                                    Text(verbatim: bot.name).foregroundStyle(Color.seiraInk)
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle("New chat")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
            .sheet(isPresented: $showingNewGroup) {
                NewGroupSheet { room in
                    showingNewGroup = false
                    dismiss()
                    openGroup(room)
                }
            }
            .sheet(isPresented: $showingNewBot) {
                NewBotForm { bot in
                    showingNewBot = false
                    dismiss()
                    openBot(bot)
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    private func row(_ title: LocalizedStringKey, symbol: String, action: @escaping () -> Void) -> some View {
        Button {
            Haptics.selection()
            action()
        } label: {
            Label(title, systemImage: symbol).foregroundStyle(Color.seiraInk)
        }
    }
}

/// Asks who the bot is. Nothing is created until the person taps Create bot.
struct NewBotForm: View {
    /// Offers the departments as chips; off where the caller already knows the department.
    var picksDepartment = false
    let created: (Bot) -> Void

    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @State private var draft = NewBotDraft()
    @State private var creating = false
    @State private var department: String?

    private var departments: [String] { session.state.sidebarSections.map(\.name) }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Name", text: $draft.name, prompt: Text(verbatim: "Nova"))
                        .autocorrectionDisabled()
                    TextField("What should it do?", text: $draft.job, axis: .vertical)
                        .lineLimit(3...6)
                } footer: {
                    Text("The bot is created after you tap Create.")
                }
                if picksDepartment, !departments.isEmpty {
                    Section("Department") {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                departmentChip(nil)
                                ForEach(departments, id: \.self) { departmentChip($0) }
                            }
                            .padding(.vertical, 4)
                        }
                    }
                }
                Section {
                    Button { create() } label: {
                        Text("Create bot")
                            .font(.seira(17, .semibold, relativeTo: .body))
                            .foregroundStyle(Color.seiraOnAcc)
                            .frame(maxWidth: .infinity, minHeight: 54)
                            .background(Color.seiraAcc, in: Capsule())
                    }
                    .buttonStyle(.plain)
                    .disabled(!draft.canCreate || creating)
                    .opacity(draft.canCreate ? 1 : 0.5)
                }
                .listRowBackground(Color.clear)
                .listRowInsets(EdgeInsets())
            }
            .navigationTitle("New bot")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
        }
        .presentationDetents([.large])
    }

    private func departmentChip(_ name: String?) -> some View {
        let chosen = department == name
        return Button {
            Haptics.selection()
            department = name
        } label: {
            Group {
                if let name { Text(verbatim: name) } else { Text("None") }
            }
            .font(.seira(14.5, .medium, relativeTo: .subheadline))
            .foregroundStyle(chosen ? Color.seiraOnInv : Color.seiraFg)
            .padding(.horizontal, 15)
            .frame(minHeight: 38)
            .background(chosen ? Color.seiraInv : Color.seiraS2, in: Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(chosen ? .isSelected : [])
    }

    private func create() {
        guard draft.canCreate, !creating else { return }
        creating = true
        let spec = draft.spec
        Task {
            let bot = await session.createBot(spec)
            creating = false
            if let bot {
                Haptics.success()
                if picksDepartment, let department {
                    _ = await session.assignSection(name: department, botIds: [bot.id], reportsError: false)
                }
                created(bot)
            }
        }
    }
}
