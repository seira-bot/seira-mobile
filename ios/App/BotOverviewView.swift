import CompanionCore
import SwiftUI

/// A read-only summary of one bot: who it is, what it does, what it can
/// reach, what it won't do, and its recent activity. No settings and no
/// transcript live here — this mirrors the paired-safe `BotOverview` payload
/// exactly. Shell copied from `ConnectedAppsView`.
struct BotOverviewView: View {
    let bot: Bot
    /// The Advanced-mode parts; nil draws the plain overview.
    var extras: OverviewExtras? = nil

    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @State private var overview: BotOverview?
    @State private var loading = false
    @State private var failed = false
    @State private var prompt: SystemPromptPreview?
    @State private var promptFailed = false
    @State private var promptOpen = false

    var body: some View {
        List {
            if let overview {
                if let extras {
                    setupIdeas(overview.setup, extras: extras)
                }

                Section("Who") {
                    Text(overview.who.name).font(.headline)
                    if !overview.who.title.isEmpty {
                        Text(overview.who.title)
                    }
                    if !overview.who.blurb.isEmpty {
                        Text(overview.who.blurb)
                    }
                    if !overview.who.soulLead.isEmpty {
                        Text(overview.who.soulLead)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                        if extras != nil {
                            Button("Read all") { openSection("soul") }
                                .accessibilityIdentifier("overview-read-all")
                        }
                    }
                }

                Section("Does") {
                    if overview.does.isEmpty {
                        Text("Nothing scheduled or learned yet.")
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(Array(overview.does.enumerated()), id: \.offset) { _, line in
                            Label(line, systemImage: "calendar.badge.clock")
                        }
                    }
                }

                Section("Can reach") {
                    ForEach(Array(overview.reaches.enumerated()), id: \.offset) { _, line in
                        Label(line, systemImage: "network")
                    }
                }

                if let grants = overview.grants {
                    Section("App tools") {
                        if grants.isEmpty {
                            // The record exists but grants nothing: stronger
                            // than "no apps connected", and worth its own line.
                            Text("No tools granted on any connected app.")
                                .foregroundStyle(.secondary)
                        } else {
                            ForEach(grants, id: \.slug) { grant in
                                HStack {
                                    Text(grant.slug)
                                    Spacer()
                                    Text(toolsLabel(grant))
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                }

                Section("Won't") {
                    ForEach(Array(overview.wont.enumerated()), id: \.offset) { _, line in
                        Label(line, systemImage: "hand.raised")
                    }
                }

                if extras != nil {
                    promptPreview
                }

                Section("Recent changes") {
                    if overview.recent.isEmpty {
                        Text("No changes recorded yet.")
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(Array(overview.recent.enumerated()), id: \.offset) { _, change in
                            VStack(alignment: .leading, spacing: 2) {
                                Text(change.summary)
                                Text(Date(timeIntervalSince1970: change.at / 1_000).formatted(date: .abbreviated, time: .shortened))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                    if extras != nil {
                        NavigationLink("View all") {
                            BotHistoryView(bot: bot, onRestored: extras?.onRestored ?? { _ in })
                        }
                        .accessibilityIdentifier("overview-view-all")
                    }
                }
            } else if failed {
                Section {
                    EmptyStateView("Couldn't load", systemImage: "wifi.exclamationmark")
                }
            }
        }
        .navigationTitle("What \(bot.name) does")
        .overlay { if loading && overview == nil { ProgressView() } }
        .task(id: session.connection?.id) {
            overview = nil
            failed = false
            await load()
        }
        .task(id: session.connection?.id) {
            prompt = nil
            promptFailed = false
            guard extras != nil else { return }
            await loadPrompt()
        }
        .refreshable { await load() }
    }

    @ViewBuilder
    private func setupIdeas(_ setup: [BotSetupStep], extras: OverviewExtras) -> some View {
        let remaining = OverviewExtrasRules.remaining(setup)
        if !remaining.isEmpty {
            Section {
                Text("Optional ways to customize this bot. You can start chatting now.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                ForEach(remaining, id: \.id) { step in
                    setupRow(step)
                }
                if let onSetup = extras.onSetup {
                    Button("Set up with the bot") {
                        dismiss()
                        onSetup()
                    }
                    .accessibilityIdentifier("overview-setup-with-bot")
                    Text("It asks a few questions and helps you set up.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            } header: {
                Text("Setup ideas")
            }
            .accessibilityIdentifier("overview-setup-ideas")
        }
    }

    @ViewBuilder
    private func setupRow(_ step: BotSetupStep) -> some View {
        let label = HStack(spacing: 10) {
            Image(systemName: "circle")
                .font(.footnote)
                .foregroundStyle(.tertiary)
                .accessibilityHidden(true)
            setupLabel(step)
                .foregroundStyle(Color.primary)
            Spacer()
            if step.section != nil {
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.tertiary)
                    .accessibilityHidden(true)
            }
        }
        if let section = step.section {
            Button { openSection(section) } label: { label }
                .accessibilityIdentifier("overview-setup-\(step.id)")
        } else {
            label
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("overview-setup-\(step.id)")
        }
    }

    /// The phone's own words for a known step; any other step keeps the computer's label.
    private func setupLabel(_ step: BotSetupStep) -> Text {
        switch step.id {
        case "identity": Text("Give it a name and a role")
        case "soul": Text("Write its standing instructions")
        case "folder": Text("Choose a working folder")
        case "apps": Text("Connect the apps it needs")
        case "schedule": Text("Add a schedule or a trigger")
        default: Text(verbatim: step.label)
        }
    }

    private var promptPreview: some View {
        Section {
            DisclosureGroup(isExpanded: $promptOpen) {
                if let prompt {
                    ForEach(Array(prompt.sections.enumerated()), id: \.offset) { _, section in
                        PromptSectionRow(section: section)
                    }
                    if !prompt.note.isEmpty {
                        Text(verbatim: prompt.note)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                } else if promptFailed {
                    Text("Couldn't load the prompt preview.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                } else {
                    Text("Loading…")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            } label: {
                promptTitle
                    .font(.headline)
            }
            .accessibilityIdentifier("overview-prompt-preview")
        }
    }

    private var promptTitle: Text {
        if let prompt {
            return Text("Prompt preview · \(prompt.totalBytes.formatted()) bytes ≈ \(prompt.approxTokens.formatted()) tokens")
        }
        return Text("Prompt preview")
    }

    /// Goes back to the profile page that holds `section`.
    private func openSection(_ section: String) {
        dismiss()
        extras?.onOpenSection(section)
    }

    private func loadPrompt() async {
        let connectionID = session.connection?.id
        let loaded = await session.systemPrompt(for: bot)
        guard !Task.isCancelled, session.connection?.id == connectionID else { return }
        prompt = loaded
        promptFailed = loaded == nil
    }

    private func load() async {
        let connectionID = session.connection?.id
        loading = true
        defer {
            if !Task.isCancelled, session.connection?.id == connectionID { loading = false }
        }
        let loaded = await session.botOverview(for: bot)
        guard !Task.isCancelled, session.connection?.id == connectionID else { return }
        if let loaded {
            overview = loaded
            failed = false
        } else {
            failed = true
        }
    }

    /// The same three summaries the desktop grant editor shows: every tool,
    /// an exact list, or none. Read-only here — grants are assigned on the
    /// computer, never from a paired phone.
    private func toolsLabel(_ grant: BotOverviewGrant) -> String {
        switch grant.level {
        case .all: "All tools"
        case .partial: grant.toolCount == 1 ? "1 tool" : "\(grant.toolCount) tools"
        case .none: "No tools"
        }
    }
}

/// What the overview needs from the screen that shows it in Advanced mode.
struct OverviewExtras {
    /// Opens the profile page for a setup step: identity, soul, access or routines.
    let onOpenSection: (String) -> Void
    /// Nil when the bot cannot take a setup turn now.
    let onSetup: (() -> Void)?
    /// Called with the bot an undo put back, so the screen can refresh what it is editing.
    let onRestored: (Bot) -> Void
}

/// One part of the prompt preview: its name and size, and its text when opened.
private struct PromptSectionRow: View {
    let section: SystemPromptPreview.Section

    @State private var open = false

    var body: some View {
        DisclosureGroup(isExpanded: $open) {
            ScrollView {
                Text(verbatim: section.text)
                    .font(.system(.caption, design: .monospaced))
                    .textSelection(.enabled)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .frame(maxHeight: 240)
        } label: {
            HStack {
                Text(verbatim: section.label)
                Spacer()
                Text("\(section.bytes.formatted()) bytes")
                    .foregroundStyle(.secondary)
            }
            .font(.subheadline)
        }
        .accessibilityIdentifier("overview-prompt-section-\(section.id)")
    }
}
