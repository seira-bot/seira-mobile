import CompanionCore
import SwiftUI

struct AutomationsTab: View {
    private enum Mode: Hashable { case list, calendar }

    private struct RoutineDraft: Identifiable {
        let id = UUID()
        let prompt: String
        let botId: String
    }

    @EnvironmentObject private var session: Session
    @ObservedObject var workflows: WorkflowsModel
    @State private var mode: Mode
    @State private var routines: [Routine] = []
    @State private var loading = true
    @State private var editing: Routine?
    @State private var creating = false
    @State private var deleting: Routine?
    @State private var asking = false
    @State private var pendingDraft: RoutineDraft?
    @State private var draft: RoutineDraft?
    @State private var acting: Routine?

    init(workflows: WorkflowsModel, showsCalendar: Bool = false) {
        self.workflows = workflows
        _mode = State(initialValue: showsCalendar ? .calendar : .list)
    }

    var body: some View {
        VStack(spacing: 0) {
            HomeTitle(text: "Automations")
            SeiraSegments(selection: $mode, options: [(Mode.list, "List"), (Mode.calendar, "Calendar")])
                .padding(.horizontal, HomeRowMetrics.side)
                .padding(.bottom, 14)
            switch mode {
            case .list: list
            case .calendar: RoutineCalendarView(embedded: true)
            }
        }
        .sheet(isPresented: $asking, onDismiss: {
            draft = pendingDraft
            pendingDraft = nil
        }) {
            WhatShouldHappenSheet { prompt, botId in
                pendingDraft = RoutineDraft(prompt: prompt, botId: botId)
                asking = false
            }
        }
        .sheet(item: $draft) { draft in
            RoutineEditorView(routine: nil, draftPrompt: draft.prompt, draftBotId: draft.botId) { await reload() }
        }
        .sheet(isPresented: $creating) {
            RoutineEditorView(routine: nil) { await reload() }
        }
        .sheet(item: $editing) { routine in
            RoutineEditorView(routine: routine) { await reload() }
        }
        .confirmationDialog(
            Text(verbatim: acting?.name ?? ""),
            isPresented: Binding(get: { acting != nil }, set: { if !$0 { acting = nil } }),
            titleVisibility: .visible,
            presenting: acting
        ) { routine in
            Button("Run now") { Task { await runNow(routine) } }
            Button("Edit") { editing = routine }
            if routine.canToggle() {
                Button(routine.enabled ? LocalizedStringKey("Pause") : LocalizedStringKey("Resume")) { Task { await toggle(routine, enabled: !routine.enabled) } }
            }
            Button("Delete", role: .destructive) { deleting = routine }
            Button("Cancel", role: .cancel) {}
        } message: { routine in
            Text(verbatim: routineLine(routine))
        }
        .confirmationDialog(
            "Delete \(deleting?.name ?? "this routine")?",
            isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }),
            titleVisibility: .visible
        ) {
            Button("Delete routine", role: .destructive) {
                guard let routine = deleting else { return }
                Task {
                    if await session.deleteRoutine(routine) { await reload() }
                    deleting = nil
                }
            }
        } message: {
            Text("Past run receipts remain available.")
        }
        .task { await reload() }
        .task(id: session.status == .live) {
            if session.status == .live { await session.lookAtAutomations() }
        }
    }

    private func routineLine(_ routine: Routine) -> String {
        let who = session.state.bot(routine.botId)?.name
        return [who, routine.schedule.summary].compactMap { $0 }.joined(separator: " · ")
    }

    private var whatShouldHappenEntry: some View {
        Button {
            Haptics.selection()
            asking = true
        } label: {
            Text("What should happen?")
                .font(.seira(15, .medium, relativeTo: .body))
                .foregroundStyle(Color.seiraInk)
                .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
                .padding(.horizontal, 16)
                .overlay(
                    RoundedRectangle(cornerRadius: 22, style: .continuous)
                        .strokeBorder(Color.seiraLine2, style: StrokeStyle(lineWidth: 1, dash: [6, 4]))
                )
                .contentShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
        }
        .buttonStyle(.plain)
        .padding(.horizontal, HomeRowMetrics.side)
        .padding(.bottom, 14)
        .accessibilityIdentifier("automations-what-should-happen")
    }

    private var workflowsState: WorkflowsState { workflows.state(for: session.accessBinding()) }

    private var noRoutines: some View {
        EmptyStateView(
            "No routines",
            systemImage: "calendar.badge.plus",
            description: Text("Schedule recurring or one-time agent work.")
        )
    }

    @ViewBuilder private var list: some View {
        if routines.isEmpty && !loading && !workflowsState.isOffered {
            VStack(spacing: 0) {
                whatShouldHappenEntry
                noRoutines
            }
        } else {
            VStack(spacing: 0) {
                whatShouldHappenEntry
                routineList
            }
        }
    }

    private var routineList: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                if routines.isEmpty && !loading {
                    noRoutines
                } else {
                    routinePanel
                }
                if workflowsState.isOffered {
                    WorkflowsGroup(state: workflowsState, routines: routines) { Task { await session.refreshWorkflows() } }
                }
            }
            .padding(.horizontal, HomeRowMetrics.side)
            .padding(.bottom, 24)
        }
        .refreshable {
            await reload()
            await session.lookAtAutomations()
        }
    }

    private var routinePanel: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Routines")
                .font(.seira(15, .semibold, relativeTo: .subheadline))
                .foregroundStyle(Color.seiraInk2)
                .padding(.horizontal, 6)
                .accessibilityAddTraits(.isHeader)
            VStack(spacing: 0) {
                ForEach(Array(routines.enumerated()), id: \.element.id) { index, routine in
                    if index > 0 {
                        Rectangle().fill(Color.seiraLine).frame(height: 0.5).padding(.leading, 71)
                    }
                    AutomationRow(
                        routine: routine,
                        bot: session.state.bot(routine.botId),
                        line: routineLine(routine),
                        toggle: { enabled in Task { await toggle(routine, enabled: enabled) } },
                        open: { Haptics.selection(); acting = routine },
                        edit: { editing = routine },
                        runNow: { Task { await runNow(routine) } },
                        delete: { deleting = routine }
                    )
                }
            }
            .background(Color.seiraPanel, in: RoundedRectangle(cornerRadius: 28, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 28, style: .continuous).strokeBorder(Color.seiraLine, lineWidth: 0.5))
        }
    }

    private func reload() async {
        loading = true
        let session = session
        async let refreshed: Void = session.refreshWorkflows()
        let loaded = await session.loadRoutines()
        routines = loaded.routines.sorted {
            ($0.nextRunAt ?? .greatestFiniteMagnitude) < ($1.nextRunAt ?? .greatestFiniteMagnitude)
        }
        loading = false
        await refreshed
    }

    private func toggle(_ routine: Routine, enabled: Bool) async {
        guard routine.canToggle() else { return }
        _ = await session.setRoutineEnabled(routine, enabled: enabled)
        await reload()
    }

    private func runNow(_ routine: Routine) async {
        _ = await session.runRoutine(routine)
        await reload()
    }
}

/// Whether Automations needs a look, for a tab bar around `content`.
struct AutomationsNeedYou<Content: View>: View {
    @ObservedObject var problems: AutomationProblemsModel
    @ViewBuilder let content: (Bool) -> Content

    @EnvironmentObject private var session: Session

    var body: some View {
        content(!problems.unseen(for: session.accessBinding()).ofBots(session.state.bots).isEmpty)
    }
}

/// The dot of the Automations tab. The tab itself says it to VoiceOver.
struct AutomationsDot: View {
    static func spoken(_ tab: HomeTab, needsYou: Bool) -> Text {
        tab == .automations && needsYou ? Text("An automation needs attention") : Text(verbatim: "")
    }

    var body: some View {
        Circle()
            .fill(Color.seiraBad)
            .frame(width: 8, height: 8)
            .accessibilityHidden(true)
    }
}

private struct AutomationRow: View {
    let routine: Routine
    let bot: Bot?
    let line: String
    let toggle: (Bool) -> Void
    let open: () -> Void
    let edit: () -> Void
    let runNow: () -> Void
    let delete: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            Button(action: open) { summary }
                .buttonStyle(.plain)
            control
        }
        .padding(.horizontal, 16)
        .frame(minHeight: 66)
        .contextMenu {
            Button(action: runNow) { Label("Run now", systemImage: "play.fill") }
            Button(action: edit) { Label("Edit", systemImage: "pencil") }
            Button(role: .destructive, action: delete) { Label("Delete", systemImage: "trash") }
        }
    }

    private var summary: some View {
        HStack(spacing: 13) {
            if let bot {
                SeiraAvatar(bot: bot, size: 42)
            } else {
                Image(systemName: "calendar.badge.exclamationmark").frame(width: 42, height: 42)
            }
            VStack(alignment: .leading, spacing: 3) {
                Text(verbatim: routine.name)
                    .font(.seira(16.5, .medium, relativeTo: .body))
                    .foregroundStyle(Color.seiraInk)
                    .lineLimit(2)
                Text(verbatim: line)
                    .font(.seira(13.5, relativeTo: .caption))
                    .foregroundStyle(Color.seiraInk2)
                    .lineLimit(2)
            }
            Spacer(minLength: 0)
        }
        .contentShape(Rectangle())
    }

    @ViewBuilder private var control: some View {
        if routine.canToggle() {
            Toggle("Active", isOn: Binding(get: { routine.enabled }, set: toggle))
                .seiraSwitchOnly()
                .accessibilityLabel("Active")
        } else {
            Text("Finished")
                .font(.seira(12, relativeTo: .caption))
                .foregroundStyle(Color.seiraInk3)
        }
    }
}
