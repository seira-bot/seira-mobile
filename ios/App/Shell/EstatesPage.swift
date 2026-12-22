import CompanionCore
import SwiftUI

/// Everything the person's bots put online, with a way to open, ask about or delete each.
struct EstatesPage: View {
    @EnvironmentObject private var session: Session
    @Environment(\.openURL) private var openURL
    @Environment(\.openChat) private var openChat
    @State private var estates = EstatesState()
    @State private var attempt = 0
    @State private var copiedId: String?
    @State private var confirming: PublishedApp?
    @State private var deleting = Set<String>()

    var body: some View {
        List { content }
            .navigationTitle("Estates")
            .seiraPageChrome()
            .overlay { if estates.isLoading { ProgressView() } }
            .task(id: attempt) { await load() }
            .alert(
                Text("Delete “\(confirming?.title ?? "")”?"),
                isPresented: Binding(get: { confirming != nil }, set: { if !$0 { confirming = nil } }),
                presenting: confirming
            ) { app in
                Button("Delete", role: .destructive) { Task { await delete(app) } }
                Button("Cancel", role: .cancel) {}
            } message: { _ in
                Text("Its link will stop working for everyone. This can't be undone.")
            }
    }

    @ViewBuilder private var content: some View {
        if let list = estates.list {
            if let included = list.included {
                Text("\(included.used) of \(included.max) apps included in your plan")
                    .font(.callout)
                    .foregroundStyle(Color.seiraInk2)
                    .listRowBackground(Color.clear)
                    .accessibilityIdentifier("estates-included")
            }
            if list.apps.isEmpty {
                EmptyStateView(
                    String(localized: "No Estates yet"),
                    systemImage: "globe",
                    description: Text("Sites, apps and pages your bots put online show up here, each with its own link. Ask a bot to build a site or app and publish it.")
                )
                .listRowBackground(Color.clear)
            } else {
                ForEach(list.apps) { app in card(app) }
            }
        } else if estates.failed {
            Section {
                Text("Your Estates couldn't be loaded.")
                    .foregroundStyle(Color.seiraInk2)
                Button("Try again") { attempt += 1 }
            }
        }
    }

    private func card(_ app: PublishedApp) -> some View {
        Section {
            EstateHeader(app: app)
            if let url = EstatesRules.openURL(app) { linkRows(app, url: url) }
            askRow(app)
            if let url = EstatesRules.manageURL(app) {
                Button("Manage on Netlify") { openURL(url) }
                    .accessibilityIdentifier("estate-manage-\(app.id)")
            }
            if app.canDelete { deleteRow(app) }
            if let reason = estates.refusals[app.id] {
                Text(Self.refusalText(reason))
                    .font(.callout)
                    .foregroundStyle(Color.seiraBad)
                    .accessibilityIdentifier("estate-problem-\(app.id)")
            }
        }
    }

    @ViewBuilder
    private func linkRows(_ app: PublishedApp, url: URL) -> some View {
        Button("Open (action)") { openURL(url) }
            .accessibilityIdentifier("estate-open-\(app.id)")
        Button {
            PlatformBridge.copyToPasteboard(app.url)
            copiedId = app.id
        } label: {
            Text(copiedId == app.id ? LocalizedStringKey("Copied") : LocalizedStringKey("Copy link"))
        }
        .accessibilityIdentifier("estate-copy-\(app.id)")
    }

    @ViewBuilder
    private func askRow(_ app: PublishedApp) -> some View {
        if let openChat, let chat = EstatesRules.chat(for: app, in: session.state) {
            let owner = app.bot?.name ?? ""
            Button("Ask \(owner.isEmpty ? chat.name : owner) to change it") { openChat(chat) }
                .accessibilityIdentifier("estate-ask-\(app.id)")
        }
    }

    private func deleteRow(_ app: PublishedApp) -> some View {
        Button("Delete", role: .destructive) {
            estates.clearRefusal(of: app.id)
            confirming = app
        }
        .disabled(deleting.contains(app.id))
        .accessibilityIdentifier("estate-delete-\(app.id)")
    }

    private func load() async {
        estates.startLoading()
        let answer = await session.publishedApps()
        guard !Task.isCancelled else { return }
        estates.take(answer)
    }

    private func delete(_ app: PublishedApp) async {
        guard deleting.insert(app.id).inserted else { return }
        let result = await session.deletePublishedApp(id: app.id)
        deleting.remove(app.id)
        estates.take(result, for: app.id)
        if result == .deleted { attempt += 1 }
    }

    private static func refusalText(_ reason: String) -> LocalizedStringKey {
        switch reason {
        case "forbidden": "This app isn't yours to delete."
        case "no_token": "This app can't be deleted from here: there is no saved Netlify token to use. Delete it on Netlify instead."
        case "token_refused": "This app can't be deleted from here: Netlify refused the saved token. Delete it on Netlify instead."
        default: "This app couldn't be deleted. Try again."
        }
    }
}

/// The name of one app, its bot and time, and where it is hosted and who can open it.
private struct EstateHeader: View {
    let app: PublishedApp

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(verbatim: app.title)
                .font(.headline)
                .foregroundStyle(Color.seiraInk)
                .lineLimit(2)
            if let line = Self.joined(facts) {
                line
                    .font(.callout)
                    .foregroundStyle(Color.seiraInk2)
            }
            if let line = Self.joined(labels) {
                line
                    .font(.caption)
                    .foregroundStyle(Color.seiraInk2)
            }
        }
        .accessibilityElement(children: .combine)
    }

    private var facts: [Text] {
        var parts: [Text] = []
        if let name = app.bot?.name, !name.isEmpty { parts.append(Text(verbatim: name)) }
        if app.publishedAt > 0 {
            let published = Date(timeIntervalSince1970: app.publishedAt / 1000)
            parts.append(Text(published, format: .relative(presentation: .named)))
        }
        return parts
    }

    private var labels: [Text] {
        var parts: [Text] = []
        if let source = Self.source(app.source) { parts.append(Text(source)) }
        if let status = Self.status(app.status) {
            parts.append(Text(status).foregroundColor(Color.seiraBad))
        } else if let access = Self.access(app.access) {
            parts.append(Text(access))
        }
        return parts
    }

    private static func joined(_ parts: [Text]) -> Text? {
        guard let first = parts.first else { return nil }
        return parts.dropFirst().reduce(first) { $0 + Text(verbatim: " · ") + $1 }
    }

    private static func source(_ source: String) -> LocalizedStringKey? {
        switch source {
        case "included": return "Included hosting"
        case "netlify": return "Your Netlify"
        case "page": return "Seira page"
        default: return nil
        }
    }

    private static func status(_ status: String?) -> LocalizedStringKey? {
        switch status {
        case "taken_down": return "Taken down"
        case "not_live": return "Not online yet"
        default: return nil
        }
    }

    private static func access(_ access: String) -> LocalizedStringKey? {
        switch access {
        case "public": return "Public"
        case "netlify-team": return "Only your Netlify team"
        case "link": return "Anyone with the link"
        default: return nil
        }
    }
}
