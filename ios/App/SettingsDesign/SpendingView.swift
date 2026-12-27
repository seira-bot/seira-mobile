import CompanionCore
import SwiftUI

/// The totals of the desktop's Spending page, to read only: the computer changes budgets and limits. As on the
/// desktop, only an owner or an admin has it, and only in Advanced mode.
struct SpendingView: View {
    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @AppStorage(PrefKey.advancedMode) private var advancedMode = false
    @State private var period = SpendingPeriod.month
    @State private var loaded: Loaded?
    @State private var attempt = 0

    private struct Loaded {
        let connectionId: String
        let period: SpendingPeriod
        let load: Session.SpendingLoad
    }

    private struct Request: Equatable {
        /// Nil while the page may not show.
        let connectionId: String?
        let live: Bool
        let period: SpendingPeriod
        let attempt: Int
    }

    private var allowed: Bool { advancedMode && session.canAdminister }

    private var request: Request {
        Request(
            connectionId: allowed ? session.connection?.id : nil, live: session.status == .live,
            period: period, attempt: attempt
        )
    }

    /// A late answer of another period or computer never shows under the one that is chosen now.
    private var current: Session.SpendingLoad? {
        guard let loaded, loaded.connectionId == session.connection?.id, loaded.period == period else { return nil }
        return loaded.load
    }

    var body: some View {
        List {
            if allowed { content }
        }
        .navigationTitle("Spending")
        .seiraPageChrome()
        .task(id: request) { await load(request) }
        .task(id: allowed) { if !allowed { dismiss() } }
    }

    @ViewBuilder private var content: some View {
        if current == .unavailable {
            Section {
                Text("This computer does not send its spending. Update Seira on the computer to see it.")
            }
        } else {
            Section {
                Text("Budgets and limits are changed on the computer.")
                    .foregroundStyle(Color.seiraInk2)
                    .listRowBackground(Color.clear)
            }
            Section {
                Picker("Period", selection: $period) {
                    ForEach(SpendingPeriod.allCases, id: \.self) { Text($0.label).tag($0) }
                }
                .pickerStyle(.menu)
                .accessibilityIdentifier("spending-period")
            }
            switch current {
            case let .report(report)?:
                SpendingRows(report: report)
            case .failed?:
                Section {
                    Label("Spending could not be loaded.", systemImage: "exclamationmark.triangle")
                        .foregroundStyle(Color.seiraWarningText)
                    Button("Try again") { attempt += 1 }
                }
            default:
                Section { HStack { Spacer(); ProgressView(); Spacer() } }
            }
        }
    }

    private func load(_ request: Request) async {
        guard let connectionId = request.connectionId else { return }
        var hasReport = false
        if case .report? = current { hasReport = true } else { loaded = nil }
        let load = await session.loadSpending(request.period)
        guard !Task.isCancelled, connectionId == session.connection?.id else { return }
        // A phone that lost its connection keeps the numbers that it has.
        if case .report = load {} else if hasReport { return }
        loaded = Loaded(connectionId: connectionId, period: request.period, load: load)
    }
}

private struct SpendingRows: View {
    let report: SpendingReport
    @Environment(\.locale) private var locale

    var body: some View {
        Section {
            ReadOnlySettingRow(title: "Cost", value: Text(verbatim: cost(report.costUsd)))
            ReadOnlySettingRow(
                title: "Tokens", value: Text(verbatim: SpendingReport.tokens(report.tokens, locale: locale))
            )
        } header: {
            Text("Summary")
        } footer: {
            notes
        }
        if let budget = report.budget {
            Section("Monthly spend limit") {
                ReadOnlySettingRow(title: budget.label, value: spent(budget))
            }
        }
        if !report.bots.isEmpty {
            Section("Bot") { rows(report.bots) }
        }
        if !report.models.isEmpty {
            Section("Model") { rows(report.models) }
        }
    }

    private var notes: some View {
        VStack(alignment: .leading, spacing: 8) {
            if report.turns == 0 { Text("Nothing spent in this period.") }
            if report.notBilledUsd > 0 {
                let part = cost(report.notBilledUsd)
                Text("\(part) of this is estimated, not billed: it ran on an AI signed in with a subscription.")
            }
            if report.unpricedTurns > 0 {
                let count = String(report.unpricedTurns)
                Text("Turns counted at $0 because their model has no price: \(count). The total leaves them out.")
            }
        }
    }

    private func rows(_ shares: [SpendingShare]) -> some View {
        ForEach(Array(shares.enumerated()), id: \.offset) { _, share in
            LabeledContent {
                Text(verbatim: used(share))
            } label: {
                if share.privateBot { Text("Private bot") } else { Text(verbatim: share.name) }
            }
        }
    }

    private func used(_ share: SpendingShare) -> String {
        let tokens = SpendingReport.tokens(share.tokens, locale: locale)
        guard let usd = share.costUsd, usd > 0 else { return tokens }
        return "\(tokens) · \(cost(usd))"
    }

    private func spent(_ budget: SpendingBudget) -> Text {
        let spent = cost(budget.spentUsd)
        let limit = cost(budget.monthlyUsd)
        let percent = SpendingReport.percent(budget.percent, locale: locale)
        return Text("\(spent) of \(limit) (\(percent))")
    }

    private func cost(_ usd: Double?) -> String { SpendingReport.cost(usd, locale: locale) }
}

private extension SpendingPeriod {
    var label: LocalizedStringKey {
        switch self {
        case .today: return "Today"
        case .week: return "Last 7 days"
        case .month: return "This month"
        case .lastMonth: return "Last month"
        case .days30: return "Last 30 days"
        }
    }
}

private extension SpendingBudget {
    var label: LocalizedStringKey {
        if reached { return "Limit reached: new turns are refused" }
        return nearing ? "Nearing the limit" : "Within the limit"
    }
}
