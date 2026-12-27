import CompanionCore
import SwiftUI

/// Who can sign in to the computer, to read only: the computer invites, changes and removes people. Only an owner or an
/// admin has it, and only in Advanced mode. The answer lives in this page alone and goes away with it.
struct PeopleView: View {
    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @AppStorage(PrefKey.advancedMode) private var advancedMode = false
    @State private var loaded: Loaded?
    @State private var attempt = 0

    private struct Loaded {
        let connectionId: String
        let workspaceEpoch: Int
        let load: Session.PeopleLoad
        let at: Date
    }

    private struct Request: Equatable {
        /// Nil while the page may not show.
        let connectionId: String?
        let workspaceEpoch: Int
        let live: Bool
        let attempt: Int
    }

    private var allowed: Bool { advancedMode && session.canAdminister }

    private var request: Request {
        Request(
            connectionId: allowed ? session.connection?.id : nil, workspaceEpoch: session.workspaceEpoch,
            live: session.status == .live, attempt: attempt
        )
    }

    /// The answer of another computer or workspace never shows under the one that is connected now.
    private var current: Loaded? {
        guard let loaded, loaded.connectionId == session.connection?.id,
              loaded.workspaceEpoch == session.workspaceEpoch
        else { return nil }
        return loaded
    }

    var body: some View {
        List {
            if allowed { content }
        }
        .navigationTitle("People")
        .seiraPageChrome()
        .task(id: request) { await load(request) }
        .task(id: allowed) { if !allowed { dismiss() } }
    }

    @ViewBuilder private var content: some View {
        switch current?.load {
        case let .people(summary)?:
            PeopleRows(summary: summary, now: current?.at ?? Date())
        case .unavailable?:
            Section {
                Text("This computer does not send its people. Update Seira on the computer and this app to see them.")
            }
        case .failed?:
            Section {
                Label("The people could not be loaded.", systemImage: "exclamationmark.triangle")
                    .foregroundStyle(Color.seiraWarningText)
                Button("Try again") { attempt += 1 }
            }
        case nil:
            Section { HStack { Spacer(); ProgressView(); Spacer() } }
        }
    }

    private func load(_ request: Request) async {
        guard let connectionId = request.connectionId else {
            loaded = nil
            return
        }
        var hasPeople = false
        if case .people? = current?.load { hasPeople = true } else { loaded = nil }
        let load = await session.loadPeople()
        guard !Task.isCancelled, connectionId == session.connection?.id,
              request.workspaceEpoch == session.workspaceEpoch
        else { return }
        // A phone that lost its connection keeps the list while the page is open. A computer that is connected and
        // refuses or fails takes it away: this pairing may have lost its rights.
        if case .people = load {} else if hasPeople && !request.live { return }
        loaded = Loaded(connectionId: connectionId, workspaceEpoch: request.workspaceEpoch, load: load, at: Date())
    }
}

private struct PeopleRows: View {
    let summary: PeopleSummary
    let now: Date

    var body: some View {
        switch summary.state {
        case .notShared, .myCloud:
            note(Text("Only you can sign in here now, so there is no list of people."))
        case .teamCloud:
            note(Text("The list of people of a Team Cloud is not kept here. Which bots each person can use is set on the computer, in Settings → People."))
        case .managedElsewhere:
            note(Text("Your organization's Admin decides who can sign in. This list only shows who has signed in here."))
            people(title: Text("Signed in here"), empty: Text("Nobody has signed in here yet."))
        case .listed:
            note(Text("People are invited, changed and removed on the computer, in Settings → People. Which bots each person can use is set there too."))
            people(title: Text("Who can sign in"), empty: Text("Nobody is on the list yet."))
        }
    }

    private func note(_ text: Text) -> some View {
        Section {
            text
                .foregroundStyle(Color.seiraInk2)
                .listRowBackground(Color.clear)
        }
    }

    @ViewBuilder private func people(title: Text, empty: Text) -> some View {
        if summary.people.isEmpty {
            Section { empty }
        } else {
            Section {
                ForEach(Array(summary.people.enumerated()), id: \.offset) { _, person in
                    PersonRow(person: person, now: now)
                }
            } header: {
                title
            }
        }
        if let places = summary.places {
            Section("Plan") {
                LabeledContent {
                    if let limit = places.limit {
                        Text("\(places.used) of \(limit)")
                    } else {
                        Text("\(places.used), no limit")
                    }
                } label: {
                    Text("Places used")
                }
            }
        }
    }
}

private struct PersonRow: View {
    let person: PersonEntry
    let now: Date

    var body: some View {
        LabeledContent {
            VStack(alignment: .trailing) {
                role
                if person.domain == nil { presence }
            }
        } label: {
            if let domain = person.domain {
                Text("Everyone at \(domain)")
            } else {
                Text(verbatim: person.entry)
            }
        }
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder private var role: some View {
        switch person.role {
        case .admin?: Text("Admin")
        case .member?: Text("User")
        case nil: EmptyView()
        }
    }

    @ViewBuilder private var presence: some View {
        if let via = person.via { Text("Joined through \(via)") }
        if let seen = person.lastSeenAt { lastSeen(seen) }
        if let devices = person.devices {
            if devices == 0 { Text("Not signed in now") } else { Text("Devices: \(devices)") }
        }
    }

    /// A clock of the computer that runs ahead never gives a time to come.
    private func lastSeen(_ milliseconds: Double) -> Text {
        let seen = min(Date(timeIntervalSince1970: milliseconds / 1000), now)
        return Text("Last seen \(seen, format: .relative(presentation: .named))")
    }
}
