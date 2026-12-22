import CompanionCore
import SwiftUI
import UIKit

/// One burst in its chat: a preview with Run, Edit and Cancel, then a progress
/// card with Show tasks, Retry failed and Cancel all.
struct BurstCardView: View {
    private enum Sheet: String, Identifiable {
        case tasks, edit
        var id: String { rawValue }
    }

    let card: BurstCard
    let actions: TranscriptActions
    @StateObject private var runner = BurstActionRunner(
        fallback: String(localized: "That didn't work. Try again in a moment.")
    )
    @State private var sheet: Sheet?
    /// Opened once the tasks sheet has gone: one presentation at a time.
    @State private var chosenThread: ThreadRef?

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            title
            if card.isPreview { plan } else { progress }
            if let error = runner.state.error { BurstErrorText(text: error) }
            buttons
        }
        .padding(16)
        .frame(maxWidth: 520, alignment: .leading)
        .background(Color.seiraPanel, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 22, style: .continuous)
                .strokeBorder(Color.seiraLine, lineWidth: 0.5)
        )
        .accessibilityElement(children: .contain)
        .accessibilityLabel(Text("Burst: \(headline)"))
        .accessibilityIdentifier("burst-card")
        .task(id: card.burstId) { await actions.checkBurstRoute(card.burstId) }
        .onValueChange(of: runner.state.error) { error in
            guard let error else { return }
            UIAccessibility.post(notification: .announcement, argument: error)
        }
        .sheet(item: $sheet, onDismiss: { openChosenThread() }) { shown in
            switch shown {
            case .tasks:
                BurstTasksSheet(card: card, actions: actions) { chosenThread = $0 }
            case .edit:
                BurstEditSheet(burstId: card.burstId, runner: runner, actions: actions)
            }
        }
    }

    private var title: some View {
        HStack(spacing: 8) {
            if card.isActive {
                ProgressView()
                    .controlSize(.small)
                    .accessibilityHidden(true)
            }
            Text("Burst: \(card.shortTask)")
                .font(.seira(16, .semibold, relativeTo: .body))
                .foregroundStyle(Color.seiraInk)
                .lineLimit(2)
        }
    }

    // MARK: Preview

    @ViewBuilder
    private var plan: some View {
        detail(Text("\(card.total) tasks · \(card.modelName) · \(card.parallel) at once · about \(card.estimateMinutes) min"))
        if !sampleLine.isEmpty { detail(Text(verbatim: sampleLine)).lineLimit(2) }
        if let limit = card.taskLimit {
            detail(Text("\(card.total) of the \(card.requested) tasks will run: this plan runs up to \(limit) per burst."))
        }
    }

    private var sampleLine: String {
        var names = card.sample
        let more = card.total - card.sample.count
        if more > 0 { names.append(String(localized: "+\(more) more")) }
        return names.joined(separator: " · ")
    }

    // MARK: Progress

    @ViewBuilder
    private var progress: some View {
        Text(verbatim: headline)
            .font(.seira(15, .medium, relativeTo: .subheadline))
            .foregroundStyle(Color.seiraInk)
        if !countsLine.isEmpty { detail(Text(verbatim: countsLine)) }
        if let notFinished { detail(Text(verbatim: notFinished)).lineLimit(2) }
    }

    private var headline: String {
        let done = String(localized: "\(card.count("done")) of \(card.total) done")
        switch card.phase {
        case "merging": return String(localized: "Writing one result…")
        case "done": return String(localized: "Done") + " · " + done
        case "cancelled": return String(localized: "Cancelled")
        default: return done
        }
    }

    private var countsLine: String {
        BurstRules.countParts(card).map { part -> String in
            switch part.status {
            case "running": return String(localized: "\(part.count) running")
            case "queued": return String(localized: "\(part.count) waiting")
            default: return String(localized: "\(part.count) failed")
            }
        }
        .joined(separator: " · ")
    }

    private var notFinished: String? {
        let names = (card.failed ?? []).map(\.title).filter { !$0.isEmpty }.joined(separator: ", ")
        guard !names.isEmpty else { return nil }
        if let more = card.failedMore, more > 0 {
            return String(localized: "Not finished: \(names), and \(more) more")
        }
        return String(localized: "Not finished: \(names)")
    }

    private func detail(_ text: Text) -> some View {
        text
            .font(.seira(13, relativeTo: .footnote))
            .foregroundStyle(Color.seiraInk2)
            .fixedSize(horizontal: false, vertical: true)
    }

    // MARK: Buttons

    private var buttons: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 8) { buttonRow }
            VStack(alignment: .leading, spacing: 8) { buttonRow }
        }
        .padding(.top, 4)
    }

    @ViewBuilder
    private var buttonRow: some View {
        if card.isPreview {
            pressButton("Run", action: .run, filled: true)
            BurstButton(title: "Edit", enabled: idle) {
                runner.clearError()
                sheet = .edit
            }
            pressButton("Cancel", action: .cancel)
        } else {
            BurstButton(title: "Show tasks") { sheet = .tasks }
            if card.canRetry { pressButton("Retry failed", action: .retry) }
            if card.isActive { pressButton("Cancel all", action: .cancel) }
        }
    }

    private var idle: Bool { !runner.state.busy }

    private func pressButton(
        _ title: LocalizedStringKey, action: BurstAction, filled: Bool = false
    ) -> some View {
        BurstButton(title: title, filled: filled, enabled: idle) {
            Task { await runner.press(action) { await actions.burstAction(card.burstId, action: $0) } }
        }
    }

    private func openChosenThread() {
        guard let thread = chosenThread else { return }
        chosenThread = nil
        actions.openThread(thread)
    }
}

private struct BurstButton: View {
    let title: LocalizedStringKey
    var filled = false
    var enabled = true
    let act: () -> Void

    var body: some View {
        let ink: Color = filled ? .seiraOnPrimary : .seiraInk
        let fill: Color = filled ? .seiraPrimary : .seiraControl
        Button {
            Haptics.selection()
            act()
        } label: {
            Text(title)
                .font(.seira(14, .medium, relativeTo: .subheadline))
                .lineLimit(1)
                .foregroundStyle(ink)
                .padding(.horizontal, 14)
                .frame(minHeight: 44)
                .background(fill, in: Capsule())
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.5)
    }
}

private struct BurstErrorText: View {
    let text: String

    var body: some View {
        Text(verbatim: text)
            .font(.seira(13, relativeTo: .footnote))
            .foregroundStyle(Color.seiraDangerText)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// The parts of a burst. The list is read again each time the card's counts move.
private struct BurstTasksSheet: View {
    private struct Moment: Equatable {
        let phase: String
        let counts: [String: Int]
    }

    let card: BurstCard
    let actions: TranscriptActions
    let choose: (ThreadRef) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var rows: [BurstChildRow]?
    @State private var failed = false

    var body: some View {
        NavigationStack {
            content
                .navigationTitle("Tasks")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Done") { dismiss() }
                    }
                }
        }
        .presentationDetents([.medium, .large])
        .task(id: Moment(phase: card.phase, counts: card.counts)) { await load() }
    }

    @ViewBuilder
    private var content: some View {
        if let rows {
            List(rows) { row in
                BurstTaskRow(row: row, open: opener(row))
            }
        } else {
            BurstSheetWait(failed: failed)
        }
    }

    private func opener(_ row: BurstChildRow) -> (() -> Void)? {
        guard let thread = row.thread(botId: card.botId) else { return nil }
        return {
            Haptics.selection()
            choose(thread)
            dismiss()
        }
    }

    @MainActor
    private func load() async {
        let next = await actions.burstView(card.burstId)
        guard !Task.isCancelled else { return }
        if let next { rows = next.children }
        failed = next == nil
    }
}

private struct BurstSheetWait: View {
    let failed: Bool

    var body: some View {
        Group {
            if failed {
                BurstErrorText(text: String(localized: "That didn't work. Try again in a moment."))
            } else {
                ProgressView()
            }
        }
        .padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

private struct BurstTaskRow: View {
    let row: BurstChildRow
    /// Nil until the part has a conversation.
    let open: (() -> Void)?

    var body: some View {
        if let open {
            Button(action: open) { line }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("Open the conversation: \(row.title)"))
                .accessibilityValue(Text(verbatim: status))
        } else {
            line.accessibilityElement(children: .combine)
        }
    }

    private var line: some View {
        HStack(spacing: 10) {
            icon.frame(width: 18, height: 18)
            Text(verbatim: row.title)
                .font(.seira(15, relativeTo: .body))
                .foregroundStyle(Color.seiraInk)
                .lineLimit(2)
            Spacer(minLength: 8)
            Text(verbatim: status)
                .font(.seira(13, relativeTo: .footnote))
                .foregroundStyle(tint)
        }
        .frame(minHeight: 44)
        .contentShape(Rectangle())
    }

    @ViewBuilder
    private var icon: some View {
        if row.status == "running" {
            ProgressView()
                .controlSize(.small)
                .accessibilityHidden(true)
        } else {
            Image(systemName: symbol)
                .foregroundStyle(tint)
                .accessibilityHidden(true)
        }
    }

    private var symbol: String {
        switch row.status {
        case "done": return "checkmark.circle.fill"
        case "failed", "cancelled": return "xmark"
        default: return "info.circle"
        }
    }

    private var tint: Color {
        switch row.status {
        case "done": return .seiraSuccess
        case "failed": return .seiraDangerText
        case "running": return .seiraAccentText
        default: return .seiraInk2
        }
    }

    private var status: String {
        switch row.status {
        case "queued": return String(localized: "Waiting")
        case "running": return String(localized: "Running")
        case "done": return String(localized: "Done")
        case "failed": return String(localized: "Failed")
        case "cancelled": return String(localized: "Cancelled")
        default: return row.status
        }
    }
}

/// Changes the plan of a preview. A failed save keeps the sheet and its text.
private struct BurstEditSheet: View {
    let burstId: String
    @ObservedObject var runner: BurstActionRunner
    let actions: TranscriptActions
    @Environment(\.dismiss) private var dismiss
    @State private var plan: BurstView?
    @State private var failed = false
    @State private var instructions = ""
    @State private var items = ""

    private var busy: Bool { runner.state.busy }
    private var canSave: Bool {
        plan != nil && BurstRules.canSave(BurstRules.parseItems(items), busy: busy)
    }

    var body: some View {
        NavigationStack {
            content
                .navigationTitle("Edit burst")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Back") { dismiss() }
                            .disabled(busy)
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Save") { save() }
                            .disabled(!canSave)
                    }
                }
        }
        .interactiveDismissDisabled(busy)
        .task { await load() }
    }

    @ViewBuilder
    private var content: some View {
        if plan == nil {
            BurstSheetWait(failed: failed)
        } else {
            Form {
                if let error = runner.state.error {
                    Section { BurstErrorText(text: error) }
                }
                Section("Instructions every task gets") {
                    TextEditor(text: $instructions)
                        .frame(minHeight: 96)
                        .accessibilityLabel(Text("Instructions every task gets"))
                }
                Section("One task per line") {
                    TextEditor(text: $items)
                        .frame(minHeight: 180)
                        .accessibilityLabel(Text("One task per line"))
                }
            }
        }
    }

    @MainActor
    private func load() async {
        guard plan == nil else { return }
        let next = await actions.burstView(burstId)
        guard !Task.isCancelled, plan == nil else { return }
        if let next {
            instructions = next.instructions
            items = BurstRules.itemsText(next.items)
            plan = next
        }
        failed = next == nil
    }

    private func save() {
        guard let plan, canSave else { return }
        Haptics.selection()
        let edit = BurstRules.edit(instructions: instructions, itemsText: items, of: plan)
        Task {
            let saved = await runner.press(.edit(edit)) { await actions.burstAction(burstId, action: $0) }
            if saved { dismiss() }
        }
    }
}
