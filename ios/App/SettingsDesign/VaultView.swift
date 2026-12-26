import CompanionCore
import SwiftUI

/// The names in the desktop's Vault, to read only: the computer changes it. As on the desktop, only an owner or an
/// admin has it, and only in Advanced mode. The answer lives in this page alone and goes away with it.
struct VaultView: View {
    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @AppStorage(PrefKey.advancedMode) private var advancedMode = false
    @State private var loaded: Loaded?
    @State private var attempt = 0

    private struct Loaded {
        let connectionId: String
        let workspaceEpoch: Int
        let load: Session.VaultLoad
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
    private var current: Session.VaultLoad? {
        guard let loaded, loaded.connectionId == session.connection?.id,
              loaded.workspaceEpoch == session.workspaceEpoch
        else { return nil }
        return loaded.load
    }

    var body: some View {
        List {
            if allowed { content }
        }
        .navigationTitle("Vault")
        .seiraPageChrome()
        .task(id: request) { await load(request) }
        .task(id: allowed) { if !allowed { dismiss() } }
    }

    @ViewBuilder private var content: some View {
        if current == .unavailable {
            Section {
                Text("This computer does not send the names in its Vault. Update Seira on the computer to see them.")
            }
        } else {
            Section {
                Text("The Vault is changed on the computer. Passwords and secrets are never sent to this phone.")
                    .foregroundStyle(Color.seiraInk2)
                    .listRowBackground(Color.clear)
            }
            switch current {
            case let .names(names)?:
                VaultRows(names: names, bots: session.state.bots)
            case .failed?:
                Section {
                    Label("The Vault could not be loaded.", systemImage: "exclamationmark.triangle")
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
        var hasNames = false
        if case .names? = current { hasNames = true } else { loaded = nil }
        let load = await session.loadVaultNames()
        guard !Task.isCancelled, connectionId == session.connection?.id,
              request.workspaceEpoch == session.workspaceEpoch
        else { return }
        // A phone that lost its connection keeps the names while the page is open. A computer that is connected and
        // refuses or fails takes them away: this pairing may have lost its rights.
        if case .names = load {} else if hasNames && !request.live { return }
        loaded = Loaded(connectionId: connectionId, workspaceEpoch: request.workspaceEpoch, load: load)
    }
}

private struct VaultRows: View {
    let names: VaultNames
    let bots: [Bot]

    // The computer sends each list as it stores it; the desktop sorts by name.
    private var logins: [VaultLogin] {
        names.logins.sorted { $0.site.localizedCaseInsensitiveCompare($1.site) == .orderedAscending }
    }

    private var secrets: [VaultSecret] {
        names.secrets.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    }

    var body: some View {
        if names.isEmpty {
            Section { Text("Nothing saved yet.") }
        }
        if !names.logins.isEmpty {
            Section("Logins") {
                ForEach(Array(logins.enumerated()), id: \.offset) { _, login in
                    LabeledContent {
                        VStack(alignment: .trailing) {
                            whoMayUse(login.bots)
                            if login.hasTwoFactorKey { Text("2FA key") }
                        }
                    } label: {
                        Text(verbatim: login.site)
                    }
                    .accessibilityElement(children: .combine)
                }
            }
        }
        if !names.secrets.isEmpty {
            Section("Keys & secrets") {
                ForEach(Array(secrets.enumerated()), id: \.offset) { _, secret in
                    LabeledContent {
                        whoMayUse(secret.bots)
                    } label: {
                        Text(verbatim: secret.name)
                    }
                    .accessibilityElement(children: .combine)
                }
            }
        }
        if names.onePassword || names.bitwarden {
            Section("Password manager") {
                if names.onePassword { manager("1Password") }
                if names.bitwarden { manager("Bitwarden") }
            }
        }
    }

    private func manager(_ name: String) -> some View {
        LabeledContent {
            Text("Connected")
        } label: {
            Text(verbatim: name)
        }
    }

    /// An id that this phone has no bot for is left out: such a bot is deleted, or the computer does not show it here.
    @ViewBuilder private func whoMayUse(_ who: VaultBots) -> some View {
        switch who {
        case .all:
            Text("All bots")
        case .unknown:
            EmptyView()
        case let .only(ids):
            let known = ids.compactMap { id in bots.first { $0.id == id }?.name }
            if !known.isEmpty {
                Text(verbatim: known.joined(separator: ", "))
            } else if ids.isEmpty {
                Text("No bots")
            } else {
                Text("No bot that this phone shows")
            }
        }
    }
}
