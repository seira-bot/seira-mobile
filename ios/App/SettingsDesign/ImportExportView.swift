import SwiftUI

/// Where the desktop's Import & export page has each import and export. A phone can start none of them: the computer
/// refuses it. As on the desktop, only an owner or an admin has the page, and only in Advanced mode.
struct ImportExportView: View {
    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @AppStorage(PrefKey.advancedMode) private var advancedMode = false

    private var allowed: Bool { advancedMode && session.canAdminister }

    var body: some View {
        List {
            if allowed { content }
        }
        .navigationTitle("Import & export")
        .seiraPageChrome()
        .task(id: allowed) { if !allowed { dismiss() } }
    }

    @ViewBuilder private var content: some View {
        Section {
            Text("To do one of these, open Settings → Import & export in Seira on the computer.")
                .foregroundStyle(Color.seiraInk2)
                .listRowBackground(Color.clear)
        }
        Section("Bring things in") {
            Text("Move from another AI")
            Text("Move from Grok Bot")
            Text("Import backup")
            Text("Move in from another server")
        }
        Section("Take things out") {
            Text("Export full backup")
        }
    }
}
