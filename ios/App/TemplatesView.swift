import CompanionCore
import SwiftUI

/// The community templates, as in the desktop + menu. A row loads its template and opens the details with Add team.
struct TemplatesPage: View {
    /// Opens the chat of the first new bot.
    let openBot: (Bot) -> Void

    @EnvironmentObject private var session: Session
    @Environment(\.returnToChats) private var returnToChats
    @State private var catalog: TeamCatalog?
    @State private var failed = false
    @State private var attempt = 0
    @State private var search = ""
    @State private var loadingSlug: String?
    @State private var picked: PickedTemplate?
    @State private var error: String?

    private struct PickedTemplate {
        let entry: TeamCatalogEntry
        let manifest: JSONValue
        let preview: TemplatePreview?
    }

    var body: some View {
        List {
            Section {
                Text("Start with a complete playbook or bring your own.")
                    .font(.callout)
                    .foregroundStyle(.secondary)
                if let error { TemplateErrorText(text: error) }
            }
            content
        }
        .navigationTitle("Templates")
        .seiraPageChrome()
        .navigationBarTitleDisplayMode(.inline)
        .searchable(text: $search, prompt: "Search templates")
        .task(id: attempt) { await load() }
        .navigationDestination(isPresented: showingDetails) { details }
    }

    @ViewBuilder
    private var content: some View {
        if let catalog {
            catalogSection(catalog)
        } else if failed {
            Section {
                Text("Couldn’t load the templates.")
                Button("Try again") { attempt += 1 }
            }
        } else {
            Section { ProgressView().frame(maxWidth: .infinity) }
        }
    }

    private func catalogSection(_ catalog: TeamCatalog) -> some View {
        let rows = catalog.teams.filter { entry in
            let copy = TemplateCopy(entry)
            return TemplatesRules.matches(entry, shownName: copy.name, shownSummary: copy.summary, search: search)
        }
        let searching = !search.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        return Section {
            if rows.isEmpty {
                VStack(alignment: .leading, spacing: 3) {
                    Text("No templates found").foregroundStyle(Color.seiraInk)
                    Text("Try a different search.").font(.caption).foregroundStyle(.secondary)
                }
                .accessibilityIdentifier("templates-empty")
            }
            ForEach(rows) { entryRow($0) }
        } header: {
            Text(searching ? LocalizedStringKey("Search results") : LocalizedStringKey("Community templates"))
        }
    }

    private func entryRow(_ entry: TeamCatalogEntry) -> some View {
        let copy = TemplateCopy(entry)
        let label: LocalizedStringKey = loadingSlug == entry.slug ? "Loading" : "Load"
        return Button { open(entry) } label: {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(verbatim: copy.name).font(.headline).foregroundStyle(Color.seiraInk)
                    Text(verbatim: copy.outcome ?? copy.summary).font(.subheadline).foregroundStyle(.secondary)
                    Text(verbatim: TemplateCopy.facts(entry)).font(.caption).foregroundStyle(.secondary)
                }
                Spacer(minLength: 8)
                Text(label).font(.callout).foregroundStyle(Color.seiraAcc)
            }
        }
        .disabled(loadingSlug != nil)
        .accessibilityIdentifier("template-\(entry.slug)")
    }

    private var showingDetails: Binding<Bool> {
        Binding(
            get: { picked != nil },
            set: { if !$0 { picked = nil } }
        )
    }

    @ViewBuilder
    private var details: some View {
        if let picked {
            TemplateDetailsPage(entry: picked.entry, manifest: picked.manifest, preview: picked.preview) { bot in
                if let bot { openBot(bot) } else { returnToChats() }
            }
        }
    }

    private func load() async {
        failed = false
        let loaded = await session.teamCatalog()
        if let loaded { catalog = loaded } else { failed = catalog == nil }
    }

    private func open(_ entry: TeamCatalogEntry) {
        guard loadingSlug == nil else { return }
        Haptics.selection()
        loadingSlug = entry.slug
        error = nil
        Task {
            defer { loadingSlug = nil }
            do {
                let manifest = try await session.libraryTeam(slug: entry.slug)
                picked = PickedTemplate(entry: entry, manifest: manifest, preview: TemplatePreview(manifest: manifest))
            } catch is CancellationError {
            } catch {
                self.error = error.localizedDescription
            }
        }
    }
}

/// What one template brings, as desktop's Details sheet shows it, and Add team.
struct TemplateDetailsPage: View {
    let entry: TeamCatalogEntry
    let manifest: JSONValue
    let preview: TemplatePreview?
    /// Called after the result is read: the first new bot to open, or nil to leave Templates.
    let finish: (Bot?) -> Void

    @EnvironmentObject private var session: Session
    @State private var adding = false
    @State private var error: String?
    @State private var done: Done?

    private struct Done {
        let message: String
        let bot: Bot?
    }

    var body: some View {
        List {
            summarySection
            if let preview { previewSections(preview) } else { countsSection }
            addSection
        }
        .navigationTitle(Text(verbatim: preview?.name ?? TemplateCopy(entry).name))
        .seiraPageChrome()
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(adding)
        .alert(
            Text(verbatim: done?.message ?? ""),
            isPresented: Binding(get: { done != nil }, set: { if !$0 { done = nil } }),
            presenting: done
        ) { result in
            Button("OK") { finish(result.bot) }
        }
    }

    @ViewBuilder
    private var summarySection: some View {
        let summary = preview?.summary ?? TemplateCopy(entry).summary
        if !summary.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            Section { Text(verbatim: summary).foregroundStyle(.secondary) }
        }
    }

    private var countsSection: some View {
        let apps: [String] = entry.requires.isEmpty ? [] : [entry.requires.joined(separator: ", ")]
        let detail = ([String(localized: "\(entry.skills.count) playbook(s)")] + apps).joined(separator: " · ")
        return Section {
            TemplateLine(title: String(localized: "\(entry.members) bot(s)"), detail: detail)
        }
    }

    @ViewBuilder
    private func previewSections(_ preview: TemplatePreview) -> some View {
        botsSection(preview.bots)
        instructionsSection(preview.bots.filter { $0.instructions != nil })
        skillsSection(preview.skills)
        routinesSection(preview.routines)
        appsSection(preview.apps)
        groupChatsSection(preview.groupChats)
        if let brief = preview.brief {
            Section("Department brief") { TemplateLine(title: brief, detail: nil) }
        }
    }

    private func botsSection(_ bots: [TemplatePreview.Member]) -> some View {
        let lead = String(localized: "Chief of Staff")
        return Section {
            ForEach(Array(bots.enumerated()), id: \.offset) { _, bot in
                TemplateLine(title: bot.lead ? "\(bot.name) · \(lead)" : bot.name, detail: bot.title)
            }
        }
    }

    @ViewBuilder
    private func instructionsSection(_ bots: [TemplatePreview.Member]) -> some View {
        if !bots.isEmpty {
            Section("Instructions") {
                ForEach(Array(bots.enumerated()), id: \.offset) { _, bot in
                    TemplateLine(title: bot.name, detail: bot.instructions)
                }
            }
        }
    }

    @ViewBuilder
    private func skillsSection(_ skills: [TemplatePreview.Line]) -> some View {
        if !skills.isEmpty {
            Section("Skills") {
                ForEach(Array(skills.enumerated()), id: \.offset) { _, skill in
                    TemplateLine(title: skill.name, detail: skill.detail)
                }
            }
        }
    }

    @ViewBuilder
    private func routinesSection(_ routines: [TemplatePreview.Routine]) -> some View {
        if !routines.isEmpty {
            Section("Routines (paused)") {
                ForEach(Array(routines.enumerated()), id: \.offset) { _, routine in
                    TemplateLine(title: "\(routine.name) · \(routine.bot)", detail: routine.prompt.isEmpty ? nil : routine.prompt)
                }
            }
        }
    }

    @ViewBuilder
    private func appsSection(_ apps: [TemplatePreview.Line]) -> some View {
        if !apps.isEmpty {
            Section("Apps to connect") {
                ForEach(Array(apps.enumerated()), id: \.offset) { _, app in
                    TemplateLine(title: app.name, detail: app.detail)
                }
            }
        }
    }

    @ViewBuilder
    private func groupChatsSection(_ rooms: [TemplatePreview.GroupChat]) -> some View {
        if !rooms.isEmpty {
            Section("Group chats") {
                ForEach(Array(rooms.enumerated()), id: \.offset) { _, room in
                    TemplateLine(title: room.name, detail: room.members.joined(separator: ", "))
                }
            }
        }
    }

    @ViewBuilder
    private var addSection: some View {
        Section {
            Text("Routines arrive paused. Apps connect with your own accounts.")
                .font(.caption)
                .foregroundStyle(.secondary)
            if let error { TemplateErrorText(text: error) }
        }
        addButtonSection
    }

    private var addButtonSection: some View {
        let label: LocalizedStringKey = adding ? "Importing…" : "Add team"
        return Section {
            Button { add() } label: {
                Text(label)
                    .font(.seira(17, .semibold, relativeTo: .body))
                    .foregroundStyle(Color.seiraOnAcc)
                    .frame(maxWidth: .infinity, minHeight: 54)
                    .background(Color.seiraAcc, in: Capsule())
            }
            .buttonStyle(.plain)
            .disabled(adding)
            .opacity(adding ? 0.5 : 1)
            .accessibilityIdentifier("template-add")
        }
        .listRowBackground(Color.clear)
        .listRowInsets(EdgeInsets())
    }

    private func add() {
        guard !adding else { return }
        adding = true
        error = nil
        Task {
            defer { adding = false }
            do {
                let result = try await session.addTemplate(manifest)
                Haptics.success()
                done = Done(message: TemplateCopy.addedMessage(result), bot: TemplatesRules.firstBot(result))
            } catch is CancellationError {
            } catch {
                self.error = error.localizedDescription
            }
        }
    }
}

private struct TemplateLine: View {
    let title: String
    let detail: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(verbatim: title).foregroundStyle(Color.seiraInk)
            if let detail {
                Text(verbatim: detail).font(.caption).foregroundStyle(.secondary)
            }
        }
    }
}

private struct TemplateErrorText: View {
    let text: String

    var body: some View {
        Text(verbatim: text)
            .font(.callout)
            .foregroundStyle(Color.seiraDangerText)
            .accessibilityIdentifier("templates-error")
    }
}

/// The words a template row shows. Desktop's built-in templates use its translated copy.
private struct TemplateCopy {
    let name: String
    let summary: String
    let outcome: String?

    init(_ entry: TeamCatalogEntry) {
        if let builtIn = Self.builtIn(entry.name) {
            name = builtIn.name
            summary = builtIn.summary
            outcome = entry.outcome == nil ? nil : builtIn.summary
        } else {
            name = entry.name
            summary = entry.summary
            outcome = entry.outcome
        }
    }

    /// "N bot(s) · N playbook(s) · apps".
    static func facts(_ entry: TeamCatalogEntry) -> String {
        var parts = [String(localized: "\(entry.members) bot(s)"), String(localized: "\(entry.skills.count) playbook(s)")]
        if !entry.requires.isEmpty { parts.append(entry.requires.joined(separator: ", ")) }
        return parts.joined(separator: " · ")
    }

    static func addedMessage(_ result: TeamImportResult) -> String {
        var text: String
        switch TemplatesRules.added(result) {
        case let .presets(count): text = String(localized: "Preset bots added to New bot: \(count)")
        case .one: text = String(localized: "1 bot added · existing bots and chats kept")
        case let .many(count): text = String(localized: "\(count) bots added · existing bots and chats kept")
        }
        if result.connections > 0 {
            text += " · " + String(localized: "Connections to finish in Apps → MCP servers: \(result.connections)")
        }
        return text
    }

    /// By the English name the catalog sends; the summary and the outcome are the same text.
    private static func builtIn(_ name: String) -> (name: String, summary: String)? {
        switch name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "seo growth team":
            return (String(localized: "SEO Growth Team"),
                    String(localized: "Find and prioritize the search work most likely to grow qualified traffic."))
        case "engineering team":
            return (String(localized: "Engineering Team"),
                    String(localized: "Take a software change from product intent to a verified release decision."))
        case "100x marketing team":
            return (String(localized: "100x Marketing Team"),
                    String(localized: "Launch one focused campaign and make an evidence-based stop-or-scale decision."))
        case "reddit lead miner":
            return (String(localized: "Reddit Lead Miner"),
                    String(localized: "Surface qualified Reddit leads with evidence and a useful next step each morning."))
        case "competitor watch":
            return (String(localized: "Competitor Watch"),
                    String(localized: "Know which competitor moves deserve a response and which should be ignored."))
        case "inbox follow-up":
            return (String(localized: "Inbox Follow-up"),
                    String(localized: "Recover conversations where your team owes the next step without sending automatically."))
        default:
            return nil
        }
    }
}
