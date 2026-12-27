import CompanionCore
import SwiftUI

/// The phones that are paired with the computer and the ways in that are on, to read only: the computer pairs and
/// removes phones. It shows in Advanced mode. The answer lives in this page alone and goes away with it.
struct PhoneDevicesView: View {
    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @AppStorage(PrefKey.advancedMode) private var advancedMode = false
    @State private var loaded: Loaded?
    @State private var attempt = 0

    private struct Loaded {
        let connectionId: String
        let load: Session.PairedPhonesLoad
        let at: Date
    }

    private struct Request: Equatable {
        /// Nil while the page may not show.
        let connectionId: String?
        let live: Bool
        let attempt: Int
    }

    private var allowed: Bool { advancedMode && session.connection != nil }

    private var request: Request {
        Request(connectionId: allowed ? session.connection?.id : nil, live: session.status == .live, attempt: attempt)
    }

    /// The answer of another computer never shows under the one that is connected now.
    private var current: Loaded? {
        guard let loaded, loaded.connectionId == session.connection?.id else { return nil }
        return loaded
    }

    var body: some View {
        List {
            if allowed { content }
        }
        .navigationTitle("Phone & devices")
        .seiraPageChrome()
        .task(id: request) { await load(request) }
        .task(id: allowed) { if !allowed { dismiss() } }
    }

    @ViewBuilder private var content: some View {
        if current?.load == .unavailable {
            Section {
                Text("This computer does not send its paired phones. Update Seira on the computer to see them. If they still do not show, pair this phone again.")
            }
        } else {
            Section {
                Text("Phones are paired and removed on the computer, in Settings → Phone & devices.")
                    .foregroundStyle(Color.seiraInk2)
                    .listRowBackground(Color.clear)
            }
            switch current?.load {
            case let .phones(list)?:
                PhoneRows(list: list, now: current?.at ?? Date(), seesEveryPhone: session.canAdminister)
            case .failed?:
                Section {
                    Label("The paired phones could not be loaded.", systemImage: "exclamationmark.triangle")
                        .foregroundStyle(Color.seiraWarningText)
                    Button("Try again") { attempt += 1 }
                }
            default:
                Section { HStack { Spacer(); ProgressView(); Spacer() } }
            }
        }
    }

    private func load(_ request: Request) async {
        guard let connectionId = request.connectionId else {
            loaded = nil
            return
        }
        var hasPhones = false
        if case .phones? = current?.load { hasPhones = true } else { loaded = nil }
        let load = await session.loadPairedPhones()
        guard !Task.isCancelled, connectionId == session.connection?.id else { return }
        // A phone that lost its connection keeps the list while the page is open. A computer that is connected and
        // refuses or fails takes it away: this pairing may have ended.
        if case .phones = load {} else if hasPhones && !request.live { return }
        loaded = Loaded(connectionId: connectionId, load: load, at: Date())
    }
}

private struct PhoneRows: View {
    let list: PairedPhones
    let now: Date
    let seesEveryPhone: Bool

    var body: some View {
        Section {
            ForEach(Array(list.phones.enumerated()), id: \.offset) { _, phone in
                LabeledContent {
                    VStack(alignment: .trailing) {
                        if phone.isThisPhone { Text("This phone") }
                        if let seen = phone.lastSeenAt { lastSeen(seen) }
                    }
                } label: {
                    Text(verbatim: phone.name)
                }
                .accessibilityElement(children: .combine)
            }
        } header: {
            Text("Paired phones")
        } footer: {
            if !seesEveryPhone && list.phones.count == 1 { Text("This phone has no permission to see the other paired phones.") }
        }
        if let ways = list.ways {
            Section("How your phone reaches this computer") {
                if let on = ways.sameWifi { way(Text("Same Wi-Fi"), on: on) }
                if let on = ways.anywhere { way(Text("Anywhere"), on: on) }
            }
        }
    }

    /// A clock of the computer that runs ahead never gives a time to come.
    private func lastSeen(_ milliseconds: Double) -> Text {
        let seen = min(Date(timeIntervalSince1970: milliseconds / 1000), now)
        return Text("Last seen \(seen, format: .relative(presentation: .named))")
    }

    private func way(_ name: Text, on: Bool) -> some View {
        LabeledContent {
            on ? Text("Turned on") : Text("Turned off")
        } label: {
            name
        }
    }
}
