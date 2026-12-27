import CompanionCore
import SwiftUI
import UIKit

/// "Bot actions": small things to do with one bot, shown in Advanced mode only.
/// Each row changes the screen after the computer answers, never before.
///
/// The department sheet belongs to the screen that holds this section, so
/// the section only raises `moving` and reads back the chosen name.
struct BotActionsSection: View {
    let bot: Bot
    @Binding var moving: Bool
    @Binding var pickedDepartment: String?
    /// Opens the bot's chat on the thread that New thread made.
    var onOpenChat: ((Bot) -> Void)? = nil

    @AppStorage(PrefKey.advancedMode) private var advancedMode = false
    @EnvironmentObject private var session: Session
    @State private var busy = false
    @State private var answer: String?
    @State private var answerFailed = false
    @State private var clearing: Task<Void, Never>?
    @State private var pause: PauseState?
    @State private var confirmingDeleteAll = false
    @State private var confirmingArchive = false
    @State private var archiveRuntime: RuntimeBinding?

    private var pausedHere: Bool { pause?.pausedHere(bot.id) == true }
    private var everyBotPaused: Bool { pause?.everyBotPaused == true }
    private var heldElsewhere: Bool { pause.map { BotActionRules.pauseHeldElsewhere(bot, $0) } == true }

    var body: some View {
        if advancedMode {
            Section {
                ForEach(BotActionRules.visible(
                    for: bot, canAdminister: session.canAdminister, pause: pause, canDuplicate: session.canDuplicateBots
                ).filter {
                    $0 != .archive || session.canArchiveBots
                }, id: \.self) { action in
                    switch action {
                    case .deleteAll: deleteAllRow
                    case .archive: archiveRow
                    default: row(action)
                    }
                }
            } header: {
                Text("Bot actions")
            } footer: {
                Text(verbatim: answer ?? "")
                    .foregroundStyle(answerFailed ? Color.seiraBad : Color.seiraInk2)
                    .frame(minHeight: 20, alignment: .leading)
                    .accessibilityIdentifier("bot-action-answer")
            }
            .task(id: session.canAdminister) {
                if session.canAdminister { pause = await session.loadPauseState() }
            }
            .onValueChange(of: pickedDepartment) { name in
                guard let name else { return }
                pickedDepartment = nil
                change("Moved") { await session.moveToDepartment(botId: bot.id, name: name) }
            }
        }
    }

    private func row(_ action: BotAction) -> some View {
        let note = self.note(for: action)
        let subtitle = note ?? hint(for: action)
        return Button { run(action) } label: {
            VStack(alignment: .leading, spacing: 2) {
                Text(title(for: action))
                    .foregroundStyle(action == .deleteAll ? Color.seiraBad : Color.seiraInk)
                if let subtitle {
                    Text(subtitle)
                        .font(.footnote)
                        .foregroundStyle(Color.seiraInk2)
                }
            }
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .contentShape(Rectangle())
        }
        .disabled(busy || note != nil)
        .accessibilityIdentifier("bot-action-\(String(describing: action))")
    }

    private var deleteAllRow: some View {
        let threads = BotActionRules.deletableThreads(bot)
        return row(.deleteAll)
            .confirmationDialog("Delete all threads (\(threads.count))?", isPresented: $confirmingDeleteAll, titleVisibility: .visible) {
                Button("Delete \(threads.count)", role: .destructive) {
                    deleteAll(threads.map(\.threadId))
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text(verbatim: deleteAllMessage(threads))
            }
    }

    private var archiveRow: some View {
        row(.archive)
            .confirmationDialog("Archive \(bot.name)?", isPresented: $confirmingArchive, titleVisibility: .visible) {
                Button("Archive") {
                    guard let expected = archiveRuntime else { return }
                    archive(expected: expected)
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("\(bot.name) leaves the sidebar, but every conversation is kept. You can restore it any time from Archived bots.")
            }
    }

    private func archive(expected: RuntimeBinding) {
        guard !busy, UserDefaults.standard.bool(forKey: PrefKey.advancedMode) else { return }
        busy = true
        Task {
            let result = await session.setArchived(botId: bot.id, archived: true, expected: expected)
            busy = false
            guard session.isCurrent(expected) else { return }
            switch result {
            case .saved:
                Haptics.success()
                say("\(bot.name) archived", failed: false)
            case .forbidden:
                say("Change this on the computer.", failed: true)
            case .failed:
                say("Could not save. Try again.", failed: true)
            }
        }
    }

    private func deleteAllMessage(_ threads: [BotTask]) -> String {
        let pinnedCount = threads.filter { $0.pinned == true }.count
        var parts = [String(localized: "This permanently removes these conversations and their messages. Generated project files are kept.")]
        if pinnedCount > 0 { parts.append(String(localized: "Pinned threads included: \(pinnedCount).")) }
        if BotActionRules.deleteAllStartsFresh(bot) {
            parts.append(String(localized: "Every thread is selected, so a new empty conversation will be started."))
        }
        return parts.joined(separator: " ")
    }

    /// Why a row is off, or nil when it is on.
    private func note(for action: BotAction) -> LocalizedStringKey? {
        if action == .pause, heldElsewhere { return heldNote }
        if action == .archive {
            switch BotActionRules.archiveBlock(bot, bots: session.state.bots) {
            case .chief: return "Choose another Chief of Staff first"
            case .last: return "Keep at least one active bot"
            case nil: return nil
            }
        }
        return nil
    }

    private func hint(for action: BotAction) -> LocalizedStringKey? {
        action == .sidebar ? "Your helper. Hidden, it keeps working and search still finds it." : nil
    }

    private var heldNote: LocalizedStringKey {
        everyBotPaused ? "Paused with every bot: resume every bot" : "Paused with its department: resume the department"
    }

    private func title(for action: BotAction) -> LocalizedStringKey {
        switch action {
        case .newThread: return "New thread"
        case .duplicate: return "Duplicate"
        case .pause: return pausedHere ? "Resume bot" : "Pause bot"
        case .pauseAll: return everyBotPaused ? "Resume every bot" : "Pause every bot"
        case .pin: return BotActionRules.isPinned(bot) ? "Unpin" : "Pin"
        case .markUnread: return "Mark as unread"
        case .markAllRead: return "Mark all conversations as read"
        case .move: return "Move to department"
        case .copyID: return "Copy conversation ID"
        case .sidebar:
            return BotActionRules.isOffSidebar(bot) ? "Show \(bot.name) in the sidebar" : "Hide from sidebar"
        case .archive: return "Archive"
        case .deleteAll: return "Delete all threads…"
        }
    }

    private func run(_ action: BotAction) {
        switch action {
        case .newThread:
            openNewThread()
        case .duplicate:
            duplicate()
        case .pause:
            setPaused(botId: bot.id, paused: !pausedHere, done: pausedHere ? "Resumed" : "Paused")
        case .pauseAll:
            setPaused(botId: nil, paused: !everyBotPaused, done: everyBotPaused ? "Every bot resumed" : "Every bot paused")
        case .pin:
            let pin = !BotActionRules.isPinned(bot)
            change(pin ? "Pinned" : "Unpinned") { await session.setBotFlags(botId: bot.id, pinned: pin) }
        case .markUnread:
            change("Marked as unread") { await session.setBotFlags(botId: bot.id, unread: true) }
        case .markAllRead:
            change("All read") { await session.markAllRead(botId: bot.id) }
        case .move:
            moving = true
        case .copyID:
            UIPasteboard.general.string = bot.threadId
            Haptics.selection()
            say("Copied", failed: false)
        case .sidebar:
            let hide = !BotActionRules.isOffSidebar(bot)
            let done: String.LocalizationValue = hide
                ? "\(bot.name) is off the sidebar." : "\(bot.name) is in the sidebar."
            change(done) { await session.setSidebarHidden(botId: bot.id, hidden: hide) }
        case .archive:
            archiveRuntime = session.currentRuntimeBinding()
            confirmingArchive = true
        case .deleteAll:
            confirmingDeleteAll = true
        }
    }

    private func openNewThread() {
        guard !busy else { return }
        busy = true
        Task {
            let created = await session.createTask(for: bot, title: nil)
            busy = false
            if let created {
                Haptics.success()
                onOpenChat?(created)
            } else {
                say("Could not save. Try again.", failed: true)
            }
        }
    }

    private func duplicate() {
        guard !busy else { return }
        busy = true
        Task {
            let result = await session.duplicateBot(botId: bot.id)
            busy = false
            switch result {
            case let .made(copy):
                Haptics.success()
                onOpenChat?(copy)
            case let .refused(message):
                announce(message, failed: true)
            case .failed:
                say("Could not save. Try again.", failed: true)
            }
        }
    }

    private func setPaused(botId: String?, paused: Bool, done: String.LocalizationValue) {
        guard !busy else { return }
        busy = true
        Task {
            let next = await session.setPaused(botId: botId, paused: paused)
            busy = false
            if let next {
                pause = next
                Haptics.success()
                say(done, failed: false)
            } else {
                say("Could not save. Try again.", failed: true)
            }
        }
    }

    private func deleteAll(_ threadIds: [String]) {
        guard !busy else { return }
        busy = true
        Task {
            let outcome = await session.deleteThreads(botId: bot.id, threadIds: threadIds)
            busy = false
            if outcome.error == nil { Haptics.success() }
            var parts = [String(localized: "Deleted: \(outcome.deleted).")]
            if outcome.busy > 0 { parts.append(String(localized: "Kept because they are running: \(outcome.busy).")) }
            if outcome.missing > 0 { parts.append(String(localized: "Already gone: \(outcome.missing).")) }
            if let error = outcome.error { parts.append(String(localized: "Stopped early: \(error)")) }
            announce(parts.joined(separator: " "), failed: outcome.error != nil)
        }
    }

    private func change(_ done: String.LocalizationValue, _ call: @escaping () async -> Bool) {
        guard !busy else { return }
        busy = true
        Task {
            let ok = await call()
            busy = false
            if ok {
                Haptics.success()
                say(done, failed: false)
            } else {
                say("Could not save. Try again.", failed: true)
            }
        }
    }

    private func say(_ key: String.LocalizationValue, failed: Bool) {
        announce(String(localized: key), failed: failed)
    }

    private func announce(_ text: String, failed: Bool) {
        answer = text
        answerFailed = failed
        UIAccessibility.post(notification: .announcement, argument: text)
        clearing?.cancel()
        clearing = Task {
            try? await Task.sleep(nanoseconds: 2_500_000_000)
            guard !Task.isCancelled else { return }
            answer = nil
        }
    }
}

/// General, the departments the phone knows, and a way to start a new one.
struct DepartmentSheet: View {
    let bot: Bot
    let departments: [String]
    let onPick: (String) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var naming = false
    @State private var draft = ""

    private var current: String { BotDepartments.current(of: bot) }

    var body: some View {
        NavigationStack {
            List {
                row("", label: Text("General"))
                ForEach(departments, id: \.self) { name in
                    row(name, label: Text(verbatim: name))
                }
                if naming {
                    VStack(alignment: .leading, spacing: 12) {
                        TextField("Department name", text: $draft)
                            .textInputAutocapitalization(.words)
                            .onValueChange(of: draft) { value in
                                if value.count > BotDepartments.maxNameLength {
                                    draft = String(value.prefix(BotDepartments.maxNameLength))
                                }
                            }
                            .accessibilityIdentifier("department-name")
                        Button("Move") {
                            if let name = BotDepartments.cleanName(draft) { onPick(name) }
                        }
                        .buttonStyle(SeiraPrimaryButtonStyle())
                        .disabled(BotDepartments.cleanName(draft) == nil)
                        .opacity(BotDepartments.cleanName(draft) == nil ? 0.4 : 1)
                        .accessibilityIdentifier("department-move")
                    }
                    .padding(.vertical, 4)
                } else {
                    Button { naming = true } label: {
                        Label("New department…", systemImage: "plus")
                            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
            .navigationTitle("Move to department")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    private func row(_ name: String, label: Text) -> some View {
        let isCurrent = BotDepartments.same(current, name)
        return Button {
            Haptics.selection()
            onPick(name)
        } label: {
            HStack {
                label.foregroundStyle(Color.seiraInk)
                Spacer(minLength: 0)
                if isCurrent { Image(systemName: "checkmark").foregroundStyle(Color.seiraInk) }
            }
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isCurrent ? .isSelected : [])
    }
}
