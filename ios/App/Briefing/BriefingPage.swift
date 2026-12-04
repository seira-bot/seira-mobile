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
        let binding: AccessBinding
    }

    var body: some View {
        BriefingDeck(
            view: briefing.view,
            binding: briefing.shownFor,
            loaded: loaded,
            busy: busy,
            failed: failed,
            attempt: attempt,
            onSkip: { decide($0, .skip, for: $1) },
            onLater: { decide($0, .later, for: $1) },
            onPrimary: { primary($0, for: $1) },
            onOpenBrief: { openChat($0.threadId, for: $1) }
        )
        .background(Color.seiraApp.ignoresSafeArea())
        .navigationTitle(Text("Your morning"))
        .navigationBarTitleDisplayMode(.inline)
        .overlay(alignment: .bottom) { undoBar }
        .task {
            await briefing.refresh()
            loaded = true
        }
        .onValueChange(of: briefing.shownFor) { _ in
            undo = nil
            busy = false
            failed = false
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

    private func primary(_ card: BriefingCard, for bound: AccessBinding) {
        switch BriefingRules.primary(card) {
        case .accept:
            decide(card, .accept, for: bound)
        case .openChat(let thread):
            openChat(thread.threadId, for: bound)
            attempt += 1
        case .openPage(let url):
            if briefing.serves(bound) { openURL(url) }
            attempt += 1
        case .nothing:
            attempt += 1
        }
    }

    private func openChat(_ threadId: String, for bound: AccessBinding) {
        guard briefing.serves(bound) else { return }
        session.openChat(threadId: threadId)
    }

    private func decide(_ card: BriefingCard, _ action: BriefingAction, for bound: AccessBinding) {
        guard !busy, briefing.serves(bound) else { return }
        busy = true
        failed = false
        Task {
            let result = await briefing.perform(card.id, action, for: bound)
            guard briefing.serves(bound) else { return }
            switch result {
            case .success(let answer):
                switch action {
                case .skip: undo = PendingUndo(cardId: card.id, skipped: true, binding: bound)
                case .later: undo = PendingUndo(cardId: card.id, skipped: false, binding: bound)
                default: undo = nil
                }
                if action == .accept, let open = answer.open { openChat(open.threadId, for: bound) }
            case .failure:
                failed = true
            }
            attempt += 1
            busy = false
        }
    }

    private func revert(_ pending: PendingUndo) {
        undo = nil
        guard briefing.serves(pending.binding) else { return }
        busy = true
        Task {
            _ = await briefing.perform(pending.cardId, .undo, for: pending.binding)
            guard briefing.serves(pending.binding) else { return }
            attempt += 1
            busy = false
        }
    }
}
