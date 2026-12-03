import CompanionCore
import SwiftUI

/// The morning deck of the paired computer, one decision card at a time.
struct BriefingPage: View {
    @EnvironmentObject private var session: Session
    @EnvironmentObject private var briefing: BriefingStore
    @Environment(\.openURL) private var openURL
    @State private var loaded = false
    @State private var busy = false
    @State private var failed = false
    @State private var attempt = 0
    @State private var undo: PendingUndo?

    struct PendingUndo: Equatable, Identifiable {
        let id = UUID()
        let cardId: String
        let skipped: Bool
    }

    var body: some View {
        BriefingDeck(
            view: briefing.view,
            loaded: loaded,
            busy: busy,
            failed: failed,
            attempt: attempt,
            onSkip: { decide($0, .skip) },
            onLater: { decide($0, .later) },
            onPrimary: primary,
            onOpenBrief: { if let home = briefing.view?.home { session.openChat(threadId: home.threadId) } }
        )
        .background(Color.seiraApp.ignoresSafeArea())
        .navigationTitle(Text("Your morning"))
        .navigationBarTitleDisplayMode(.inline)
        .overlay(alignment: .bottom) { undoBar }
        .task {
            await briefing.refresh()
            loaded = true
        }
        .task(id: undo?.id) {
            guard let pending = undo else { return }
            try? await Task.sleep(nanoseconds: UInt64(BriefingRules.undoWindow * 1_000_000_000))
            if undo?.id == pending.id { undo = nil }
        }
    }

    @ViewBuilder
    private var undoBar: some View {
        if let pending = undo {
            HStack {
                Text(pending.skipped ? LocalizedStringKey("Skipped") : LocalizedStringKey("Moved to the next brief"))
                    .font(.seira(14, relativeTo: .callout))
                    .foregroundStyle(Color.seiraInk)
                Spacer(minLength: 12)
                Button("Undo") { revert(pending) }
                    .font(.seira(14, .semibold, relativeTo: .callout))
                    .foregroundStyle(Color.seiraInk)
                    .frame(minWidth: 44, minHeight: 44)
                    .accessibilityIdentifier("briefing-undo")
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 4)
            .seiraCard(radius: 16)
            .padding(16)
            .transition(.opacity)
        }
    }

    private func primary(_ card: BriefingCard) {
        switch BriefingRules.primary(card) {
        case .accept:
            decide(card, .accept)
        case .openChat(let thread):
            session.openChat(threadId: thread.threadId)
            attempt += 1
        case .openPage(let url):
            openURL(url)
            attempt += 1
        case .nothing:
            attempt += 1
        }
    }

    private func decide(_ card: BriefingCard, _ action: BriefingAction) {
        guard !busy else { return }
        busy = true
        failed = false
        Task {
            let result = await briefing.perform(card.id, action)
            switch result {
            case .success(let answer):
                switch action {
                case .skip: undo = PendingUndo(cardId: card.id, skipped: true)
                case .later: undo = PendingUndo(cardId: card.id, skipped: false)
                default: undo = nil
                }
                if action == .accept, let open = answer.open { session.openChat(threadId: open.threadId) }
            case .failure:
                failed = true
            }
            attempt += 1
            busy = false
        }
    }

    private func revert(_ pending: PendingUndo) {
        undo = nil
        busy = true
        Task {
            _ = await briefing.perform(pending.cardId, .undo)
            attempt += 1
            busy = false
        }
    }
}
