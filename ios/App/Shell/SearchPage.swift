import CompanionCore
import SwiftUI

struct SearchPage: View {
    let open: (Chat) -> Void

    @EnvironmentObject private var session: Session
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var filter = HomeSearchFilter.all
    @State private var hits: [SearchHit] = []
    @State private var routines: [Routine] = []
    @State private var searching = false
    @FocusState private var focused: Bool

    private var bots: [Bot] {
        filter.showsBots ? HomeSearch.bots(session.state.bots, query: query) : []
    }

    private var rooms: [Room] {
        filter.showsGroups ? HomeSearch.rooms(session.state.rooms, query: query) : []
    }

    private var matchedRoutines: [Routine] {
        filter.showsRoutines ? HomeSearch.routines(routines, query: query) : []
    }

    private var shownHits: [SearchHit] { filter.showsMessages ? hits : [] }

    private var isEmpty: Bool {
        bots.isEmpty && rooms.isEmpty && matchedRoutines.isEmpty && shownHits.isEmpty
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                GlassIconButton(icon: .back, size: 46) { dismiss() }
                    .accessibilityLabel("Back")
                Spacer()
            }
            .padding(.horizontal, HomeRowMetrics.side)
            .padding(.top, 4)
            HomeTitle(text: "Search")
            chips
            results
        }
        .safeAreaInset(edge: .bottom, spacing: 0) { field }
        .background(SeiraWall())
        .toolbar(.hidden, for: .navigationBar)
        .background(SwipeBackBridge())
        .onAppear { focused = true }
        .task { routines = await session.loadRoutines().routines }
        .task(id: query) { await runSearch() }
    }

    private var field: some View {
        HStack(spacing: 8) {
            SeiraGlyph(icon: .search, size: 22).foregroundStyle(Color.seiraDim)
            TextField("Search chats and bots", text: $query)
                .font(.seira(17, relativeTo: .body))
                .accessibilityIdentifier("Search")
                .focused($focused)
                .submitLabel(.search)
                .autocorrectionDisabled()
            if !query.isEmpty {
                Button { query = "" } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(Color.seiraDim)
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel("Clear")
            }
        }
        .padding(.leading, 18)
        .padding(.trailing, 4)
        .frame(minHeight: 52)
        .glassCapsule(interactive: false)
        .padding(.horizontal, HomeRowMetrics.side)
        .padding(.top, 8)
        .padding(.bottom, 6)
    }

    private var chips: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                chip(.all, "All")
                chip(.bots, "Bots")
                chip(.groups, "Groups")
                chip(.messages, "Messages")
                chip(.routines, "Routines")
            }
            .padding(.horizontal, HomeRowMetrics.side)
        }
        .padding(.bottom, 12)
    }

    private func chip(_ value: HomeSearchFilter, _ title: LocalizedStringKey) -> some View {
        let selected = filter == value
        let fill: Color = selected ? .seiraInv : .seiraS2
        let ink: Color = selected ? .seiraOnInv : .seiraFg
        return Button {
            Haptics.selection()
            filter = value
        } label: {
            Text(title)
                .font(.seira(14.5, .medium, relativeTo: .subheadline))
                .foregroundStyle(ink)
                .padding(.horizontal, 15)
                .frame(minHeight: 38)
                .background(fill, in: Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    @ViewBuilder private var results: some View {
        if HomeSearch.normalized(query).isEmpty {
            Text("Type to search your messages.")
                .font(.seira(15, relativeTo: .body))
                .foregroundStyle(Color.seiraInk3)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, HomeRowMetrics.side + 2)
                .padding(.top, 8)
            Spacer()
        } else if isEmpty && !searching {
            EmptyStateView(
                "Nothing matches",
                systemImage: "magnifyingglass",
                description: Text("Try another word.")
            )
        } else {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    botSection
                    roomSection
                    messageSection
                    routineSection
                }
                .padding(.bottom, 16)
            }
        }
    }

    @ViewBuilder private var botSection: some View {
        if !bots.isEmpty {
            SearchGroup(title: "Bots") {
                ForEach(bots) { bot in
                    Button { open(.bot(bot)) } label: { nameRow(bot.name, bot.title, bot: bot) }
                        .buttonStyle(HomeRowButtonStyle())
                }
            }
        }
    }

    @ViewBuilder private var roomSection: some View {
        if !rooms.isEmpty {
            SearchGroup(title: "Groups") {
                ForEach(rooms) { room in
                    Button { open(.room(room)) } label: { nameRow(room.name, "", bot: nil) }
                        .buttonStyle(HomeRowButtonStyle())
                }
            }
        }
    }

    @ViewBuilder private var routineSection: some View {
        if !matchedRoutines.isEmpty {
            SearchGroup(title: "Routines") {
                ForEach(matchedRoutines) { routine in
                    nameRow(routine.name, routine.schedule.summary, bot: session.state.bot(routine.botId))
                }
            }
        }
    }

    @ViewBuilder private var messageSection: some View {
        if !shownHits.isEmpty {
            SearchGroup(title: "Messages") {
                ForEach(shownHits) { hit in
                    Button {
                        Task {
                            if let chat = await session.open(hit) { open(chat) }
                        }
                    } label: {
                        SearchHitRow(hit: hit).padding(.horizontal, 16)
                    }
                    .buttonStyle(HomeRowButtonStyle())
                }
            }
        }
    }

    private func nameRow(_ title: String, _ subtitle: String, bot: Bot?) -> some View {
        HStack(spacing: 12) {
            if let bot {
                SeiraAvatar(bot: bot, size: 40)
            } else {
                Image(systemName: "person.2.fill")
                    .foregroundStyle(Color.seiraDim)
                    .frame(width: 40, height: 40)
                    .background(Color.seiraS1, in: Circle())
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: title)
                    .font(.seira(16, .medium, relativeTo: .body))
                    .foregroundStyle(Color.seiraInk)
                if !subtitle.isEmpty {
                    Text(verbatim: subtitle)
                        .font(.seira(13, relativeTo: .caption))
                        .foregroundStyle(Color.seiraInk2)
                        .lineLimit(1)
                }
            }
            Spacer(minLength: 0)
            SeiraGlyph(icon: .right, size: 16, weight: 2.2)
                .foregroundStyle(Color.seiraInk3)
        }
        .padding(.horizontal, 16)
        .frame(minHeight: 58)
        .contentShape(Rectangle())
    }

    private func runSearch() async {
        let expected = query
        guard HomeSearch.normalized(expected).count >= 2 else {
            hits = []
            searching = false
            return
        }
        searching = true
        try? await Task.sleep(for: .milliseconds(250))
        guard !Task.isCancelled, query == expected else { return }
        let found = await session.search(expected)
        guard !Task.isCancelled, query == expected else { return }
        hits = found
        searching = false
    }
}

/// One kind of result: a quiet title over a grouped panel.
private struct SearchGroup<Content: View>: View {
    let title: LocalizedStringKey
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title)
                .font(.seira(15, .semibold, relativeTo: .subheadline))
                .foregroundStyle(Color.seiraInk2)
                .padding(.horizontal, 6)
                .accessibilityAddTraits(.isHeader)
            VStack(spacing: 0, content: content)
                .background(Color.seiraPanel, in: RoundedRectangle(cornerRadius: 28, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 28, style: .continuous).strokeBorder(Color.seiraLine, lineWidth: 0.5))
                .clipShape(RoundedRectangle(cornerRadius: 28, style: .continuous))
        }
        .padding(.horizontal, HomeRowMetrics.side)
        .padding(.bottom, 16)
    }
}
