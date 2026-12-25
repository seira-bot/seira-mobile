import CompanionCore
import SwiftUI

/// What Seira announced, newest first. Looking at the loaded page marks its
/// cards as read on this phone.
struct AnnouncementsView: View {
    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @AppStorage(PrefKey.language) private var language = AppLanguage.system.rawValue
    @AppStorage(PrefKey.announcementsRead) private var announcementsRead = ""
    @State private var cards: [Announcement]?
    @State private var failed = false

    var body: some View {
        List {
            if failed {
                Section {
                    Label("Announcements could not be loaded.", systemImage: "exclamationmark.triangle")
                        .foregroundStyle(Color.seiraWarningText)
                    Button("Try again") { Task { await load() } }
                }
            } else if cards == nil {
                Section { HStack { Spacer(); ProgressView(); Spacer() } }
            } else if cards?.isEmpty == true {
                Section {
                    EmptyStateView(String(localized: "Nothing has been announced here yet."), systemImage: "megaphone")
                }
            }
            ForEach(cards ?? []) { card in
                Section { AnnouncementCardView(card: card) }
            }
        }
        .navigationTitle("Announcements")
        .seiraPageChrome()
        .navigationBarTitleDisplayMode(.inline)
        .task { await load() }
    }

    private func load() async {
        failed = false
        let connectionId = session.connection?.id
        let loaded = await session.loadAnnouncements(language: AppLanguage.resolved(language).tag)
        guard !Task.isCancelled else { return }
        switch loaded {
        case let .cards(current):
            cards = current
            guard let connectionId else { return }
            let mark = AnnouncementRules.readMark(current, now: Date())
            announcementsRead = AnnouncementReadMarks.setting(mark, for: connectionId, in: announcementsRead)
        case .unavailable:
            dismiss()
        case .failed:
            failed = true
        }
    }
}

struct AnnouncementCardView: View {
    let card: Announcement
    @Environment(\.openURL) private var openURL

    private var symbol: String {
        switch card.kind {
        case .sponsor: return "sparkles"
        case .product: return "megaphone"
        case .tip: return "lightbulb"
        }
    }

    /// The desktop dates a card in UTC too, so both show the same day.
    private var date: Text {
        var style = Date.FormatStyle.dateTime.year().month().day()
        style.timeZone = .gmt
        return Text(card.at, format: style)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                Image(systemName: symbol).accessibilityHidden(true)
                if let label = card.label {
                    Text(verbatim: label) + Text(verbatim: " · ") + date
                } else {
                    date
                }
            }
            .font(.footnote)
            .foregroundStyle(.secondary)
            Text(verbatim: card.title).font(.headline)
            Text(verbatim: card.body)
        }
        .padding(.vertical, 4)
        ForEach(card.links, id: \.self) { link in
            Button {
                openURL(link.url)
            } label: {
                Text(verbatim: link.label)
            }
        }
    }
}
