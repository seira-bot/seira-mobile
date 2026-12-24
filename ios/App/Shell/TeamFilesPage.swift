import CompanionCore
import SwiftUI

/// One folder of a Team Cloud's files: look through folders and open a file. Nothing here changes them.
struct TeamFilesPage: View {
    /// Relative to the team's folder; "" is the top.
    let path: String
    @EnvironmentObject private var session: Session
    @State private var result: TeamFilesResult?
    @State private var attempt = 0
    @State private var opening: String?
    @State private var openFailed = false
    @State private var download: Task<Void, Never>?
    @State private var preview: FilePreviewItem?
    @State private var shown: FilePreviewItem?

    private var title: String {
        path.isEmpty ? String(localized: "Files") : String(path.split(separator: "/").last ?? "")
    }

    var body: some View {
        List { content }
            .navigationTitle(Text(verbatim: title))
            .seiraPageChrome()
            .overlay { if result == nil || opening != nil { ProgressView() } }
            .task(id: attempt) { await load() }
            .onDisappear {
                download?.cancel()
                opening = nil
            }
            .fullScreenCover(item: $preview, onDismiss: {
                shown?.cleanUp()
                shown = nil
            }) { item in
                FilePreviewView(item: item) { preview = nil }
            }
    }

    @ViewBuilder private var content: some View {
        if openFailed {
            Text("Couldn't open that file. Try again.")
                .foregroundStyle(Color.seiraBad)
                .accessibilityIdentifier("team-files-open-failed")
        }
        switch result {
        case nil:
            EmptyView()
        case .forbidden?:
            Text("Your account can't see the team's files.")
                .foregroundStyle(Color.seiraInk2)
                .accessibilityIdentifier("team-files-forbidden")
        case .failed?:
            Section {
                Text("The team's files couldn't be loaded.")
                    .foregroundStyle(Color.seiraInk2)
                Button("Try again") { attempt += 1 }
            }
        case let .loaded(listing)?:
            if listing.entries.isEmpty {
                Text("This folder is empty.")
                    .foregroundStyle(Color.seiraInk2)
                    .accessibilityIdentifier("team-files-empty")
            } else {
                ForEach(TeamFilesRules.sorted(listing.entries)) { file in row(file) }
            }
        }
    }

    @ViewBuilder
    private func row(_ file: TeamFile) -> some View {
        if file.isFolder {
            NavigationLink(value: HomeRoute.teamFiles(path: file.path)) {
                label(file, icon: .folder, detail: Text("Folder"))
            }
            .accessibilityIdentifier("team-file-\(file.path)")
        } else {
            let openable = TeamFilesRules.openable(file)
            Button { open(file) } label: {
                label(
                    file,
                    icon: .file,
                    detail: openable
                        ? Text(verbatim: ByteCountFormatter.string(fromByteCount: Int64(file.size), countStyle: .file))
                        : Text("Larger than 25 MB. Open it on a computer.")
                )
            }
            .disabled(!openable || opening != nil)
            .accessibilityIdentifier("team-file-\(file.path)")
        }
    }

    private func label(_ file: TeamFile, icon: SeiraIcon, detail: Text) -> some View {
        HStack(spacing: 12) {
            SeiraGlyph(icon: icon, size: 20, weight: 2)
                .foregroundStyle(Color.seiraInk2)
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: file.name).foregroundStyle(Color.seiraInk)
                detail.font(.footnote).foregroundStyle(Color.seiraInk2)
            }
        }
    }

    private func load() async {
        result = nil
        let loaded = await session.teamFiles(path: path)
        if !Task.isCancelled { result = loaded }
    }

    private func open(_ file: TeamFile) {
        download?.cancel()
        openFailed = false
        opening = file.path
        download = Task {
            let fetched = await session.prepareTeamFilePreview(path: file.path)
            let item = fetched.flatMap { FilePreviewItem(downloaded: $0) }
            guard !Task.isCancelled else {
                item?.cleanUp()
                return
            }
            opening = nil
            openFailed = item == nil
            shown = item
            preview = item
        }
    }
}
