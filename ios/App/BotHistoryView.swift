import CompanionCore
import SwiftUI

/// The bot's change history, newest first, with "Undo this change" for
/// instructions changes. The phone twin of the desktop History section.
struct BotHistoryView: View {
    let bot: Bot
    var onRestored: (Bot) -> Void = { _ in }

    @EnvironmentObject private var session: Session
    @State private var history: BotHistory?
    @State private var loading = true
    @State private var rollingBack = false
    @State private var target: BotHistoryRow?

    var body: some View {
        List {
            if let history {
                if history.rows.isEmpty {
                    Text("No changes recorded yet.")
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(BotHistoryRules.sorted(history.rows), id: \.id) { row in
                        rowView(row)
                    }
                }
            } else if loading {
                Text("Loading…")
                    .foregroundStyle(.secondary)
            } else {
                Text("Couldn't load history.")
                    .foregroundStyle(.secondary)
            }
        }
        .navigationTitle("Recent changes")
        .task(id: session.connection?.id) { await load() }
        .refreshable { await load() }
        .confirmationDialog(
            "Restore previous instructions?",
            isPresented: Binding(get: { target != nil }, set: { if !$0 { target = nil } }),
            titleVisibility: .visible,
            presenting: target
        ) { row in
            Button("Restore instructions") { restore(row) }
                .accessibilityIdentifier("history-restore-confirm")
            Button("Cancel", role: .cancel) {}
        } message: { _ in
            Text("Replaces the current instructions with the version before this change. The current version stays in History.")
        }
    }

    private func rowView(_ row: BotHistoryRow) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .top, spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: row.summary)
                    Text(verbatim: stamp(row))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                if BotHistoryRules.canUndo(row, canAdminister: session.canAdminister && history?.revision != nil) {
                    Button("Undo this change") {
                        if history?.revision != nil { target = row }
                    }
                    .font(.footnote)
                    .buttonStyle(.borderless)
                    .disabled(rollingBack)
                    .accessibilityIdentifier("history-undo-\(row.id)")
                }
            }
            if BotHistoryRules.showsReason(row) {
                Group {
                    if let reason = row.restoreUnavailableReason {
                        Text(verbatim: reason)
                    } else {
                        Text("The exact previous instructions are unavailable, so this change cannot be undone.")
                    }
                }
                .font(.caption)
                .foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 2)
        .accessibilityIdentifier("history-row-\(row.id)")
    }

    private func stamp(_ row: BotHistoryRow) -> String {
        let when = Date(timeIntervalSince1970: row.at / 1_000).formatted(date: .abbreviated, time: .shortened)
        return "\(when) · \(String(localized: "\(row.actor) via \(row.via)"))"
    }

    private func load() async {
        let connectionID = session.connection?.id
        loading = true
        let loaded = await session.botHistory(for: bot)
        guard !Task.isCancelled, session.connection?.id == connectionID else { return }
        if loaded != nil || history == nil { history = loaded }
        loading = false
    }

    private func restore(_ row: BotHistoryRow) {
        target = nil
        guard let revision = history?.revision else { return }
        rollingBack = true
        Task {
            if let restored = await session.rollbackHistory(for: bot, rowId: row.id, expectedRevision: revision) {
                onRestored(restored)
            }
            await load()
            rollingBack = false
        }
    }
}
