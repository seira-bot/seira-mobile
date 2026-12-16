import CompanionCore
import SwiftUI

enum CompactPhase: Equatable {
    case idle, working, done, failed
}

/// The Advanced mode chips above the field. Scrolls sideways when they do not fit.
struct ComposerToolChips: View {
    let tools: [ComposerTool]
    let contextPercent: Int?
    /// The approval-mode chip, first in the row.
    var leading: AnyView? = nil
    let onTool: (ComposerTool) -> Void

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                if let leading { leading }
                ForEach(tools, id: \.self) { tool in
                    Button {
                        Haptics.selection()
                        onTool(tool)
                    } label: {
                        Text(title(tool))
                            .font(.seira(14.5, .medium, relativeTo: .subheadline))
                            .foregroundStyle(Color.seiraInk)
                            .padding(.horizontal, 15)
                            .frame(minHeight: 38)
                            .contentShape(Capsule())
                    }
                    .buttonStyle(.plain)
                    .glassCapsule()
                    .accessibilityLabel(accessibilityLabel(tool))
                    .accessibilityIdentifier("composer-tool-\(tool.rawValue)")
                }
            }
            .padding(.horizontal, 4)
        }
    }

    private func title(_ tool: ComposerTool) -> String {
        switch tool {
        case .teach: return String(localized: "Teach")
        case .goal: return String(localized: "Goal")
        case .context: return String(localized: "Context \(contextPercent ?? 0)%")
        }
    }

    private func accessibilityLabel(_ tool: ComposerTool) -> String {
        switch tool {
        case .teach: return String(localized: "Teach a new skill")
        case .goal: return String(localized: "Set a goal")
        case .context: return String(localized: "Context, \(contextPercent ?? 0) percent used. Tap for details.")
        }
    }
}

struct ContextSelection: Identifiable {
    let id = UUID()
    let botId: String
    let threadId: String
    let meter: ContextMeter
    let binding: AccessBinding
}

struct ContextSheet: View {
    let selection: ContextSelection
    @ObservedObject var session: Session
    let isSelected: () -> Bool

    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var report: ContextReport?
    @State private var loadedFor: ContextTarget?
    @State private var confirmation: ContextTarget?
    @State private var operation: Task<Void, Never>?
    @State private var phase = CompactPhase.idle
    @State private var freshFailed = false

    private var target: ContextTarget? {
        session.contextTarget(botId: selection.botId, threadId: selection.threadId, binding: selection.binding)
    }

    private func meter(for current: ContextTarget?) -> ContextMeter? {
        if current?.compacted == true { return nil }
        if let breakdown = report?.breakdown, let percent = breakdown.percent, loadedFor == current {
            return ContextMeter(percent: percent, tokens: breakdown.tokens, window: breakdown.window)
        }
        guard let bot = session.state.bot(selection.botId)?.projected(forThread: selection.threadId) else {
            return selection.meter
        }
        return ChatAdvanced.contextMeter(ChatAdvanced.currentTask(bot)) ?? selection.meter
    }

    var body: some View {
        let current = target
        let meter = self.meter(for: current)
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                HStack {
                    Text("Context")
                    Spacer()
                    if let meter { Text(verbatim: "\(meter.percent)%").monospacedDigit() }
                }
                .font(.seira(20, .semibold, relativeTo: .title3))
                .foregroundStyle(Color.seiraInk)
                if let meter {
                    bar(meter)
                    Text("\(ChatAdvanced.compactCount(meter.tokens)) of \(ChatAdvanced.compactCount(meter.window)) tokens used")
                        .font(.seira(15, .regular, relativeTo: .subheadline))
                        .foregroundStyle(Color.seiraInk2)
                }
                if let current, !current.compacted, loadedFor == current, let breakdown = report?.breakdown {
                    ContextRows(breakdown: breakdown)
                }
                actions(for: current)
            }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Color.seiraBg)
        .presentationDetents([.medium, .large])
        .accessibilityIdentifier("context-sheet")
        .task(id: current) {
            confirmation = nil
            report = nil
            loadedFor = nil
            guard let current, isSelected(), operation == nil else { return }
            let answer = await session.contextReport(for: current, binding: selection.binding)
            guard !Task.isCancelled, isSelected(), current == target else { return }
            report = answer
            loadedFor = current
        }
        .onValueChange(of: session.accessBinding()) { access in
            if access != selection.binding { dismiss() }
        }
        .onDisappear { operation?.cancel() }
        .alert("Start fresh", isPresented: Binding(
            get: { confirmation != nil },
            set: { if !$0 { confirmation = nil } }
        ), presenting: confirmation) { selected in
            Button("Cancel", role: .cancel) {}
            Button("Start fresh", role: .destructive) { perform(.startFresh, for: selected) }
                .disabled(current != selected || !selected.confirmsLeaf(report?.leafId) || operation != nil)
        } message: { _ in
            Text("Starts a new session for this chat. Every message stays visible, and the bot's instructions, skills and memory don't change.")
        }
    }

    @ViewBuilder
    private func actions(for current: ContextTarget?) -> some View {
        Button {
            if let current { perform(.compact, for: current) }
        } label: {
            HStack(spacing: 8) {
                if phase == .working { ProgressView() }
                Text(buttonTitle).font(.seira(15, .semibold))
            }
            .frame(maxWidth: .infinity)
        }
        .buttonStyle(SeiraControlButtonStyle(height: 48))
        .disabled(current?.canCompact != true || operation != nil)
        .accessibilityIdentifier("context-compact")
        if let current, loadedFor == current, current.confirmsLeaf(report?.leafId) {
            Button("Start fresh") { confirmation = current }
                .frame(maxWidth: .infinity, minHeight: 44)
                .disabled(!current.canStartFresh || operation != nil)
                .accessibilityIdentifier("context-start-fresh")
        }
        if current?.busy == true, phase == .idle {
            Text("Wait until the reply ends.").font(.footnote).foregroundStyle(Color.seiraInk2)
        }
        if phase == .failed {
            Text("Could not compact this conversation. Try again.").font(.footnote).foregroundStyle(Color.seiraWarningText)
        }
        if operation != nil, phase == .idle { ProgressView() }
        if freshFailed {
            Text("Something went wrong").font(.footnote).foregroundStyle(Color.seiraWarningText)
        }
    }

    private func perform(_ action: ContextAction, for selected: ContextTarget) {
        guard operation == nil, isSelected(), target == selected else { return }
        let leafId = report?.leafId
        if action == .startFresh, loadedFor != selected || !selected.confirmsLeaf(leafId) { return }
        phase = action == .compact ? .working : .idle
        freshFailed = false
        operation = Task { @MainActor in
            guard !Task.isCancelled, isSelected() else { return }
            let accepted = await session.performContextAction(action, for: selected, binding: selection.binding, leafId: leafId)
            guard !Task.isCancelled, isSelected(), session.isServing(selection.binding) else { return }
            guard accepted else {
                if action == .compact { phase = .failed } else { freshFailed = true }
                operation = nil
                return
            }
            Haptics.notification(.success)
            if action == .compact {
                phase = .done
                try? await Task.sleep(nanoseconds: 900_000_000)
            }
            if !Task.isCancelled, isSelected() { dismiss() }
        }
    }

    private var buttonTitle: LocalizedStringKey {
        switch phase {
        case .working: return "Compacting…"
        case .done: return "Summary started"
        default: return "Compact context"
        }
    }

    private func bar(_ meter: ContextMeter) -> some View {
        GeometryReader { proxy in
            ZStack(alignment: .leading) {
                Capsule().fill(Color.seiraControl)
                Capsule()
                    .fill(Color.seiraPrimary)
                    .frame(width: proxy.size.width * CGFloat(min(100, meter.percent)) / 100)
                    .animation(reduceMotion ? nil : .easeOut(duration: 0.25), value: meter.percent)
            }
        }
        .frame(height: 10)
        .accessibilityElement()
        .accessibilityLabel("\(meter.percent) percent used")
    }
}

private struct ContextRows: View {
    let breakdown: ContextBreakdown

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            ForEach(breakdown.rows) { row in
                HStack(alignment: .firstTextBaseline) {
                    Text(label(row.id))
                    Spacer(minLength: 8)
                    Text(verbatim: "\(row.tokens.formatted()) · \(row.percent.formatted())%")
                        .monospacedDigit()
                        .foregroundStyle(Color.seiraInk2)
                }
                .accessibilityElement(children: .combine)
            }
            if breakdown.autoCompact == true {
                Text("The provider compacts this conversation automatically.")
                    .font(.footnote)
                    .foregroundStyle(Color.seiraInk2)
            }
        }
        .font(.subheadline)
    }

    private func label(_ id: ContextRowID) -> LocalizedStringKey {
        switch id {
        case .systemPrompt: return "System prompt"
        case .memoryFiles: return "Memory files"
        case .tools: return "Tools"
        case .skills: return "Skills and subagents"
        case .toolCalls: return "Tool calls and results"
        case .messages: return "Messages"
        case .other: return "Other"
        case .reserved: return "Reserved for compacting"
        case .free: return "Free space"
        }
    }
}
