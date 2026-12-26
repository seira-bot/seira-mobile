import CompanionCore
import SwiftUI

/// The decisions as a stack of cards, one in front. A swipe never answers: right asks to confirm the
/// main answer (seira-bot/seira#602), left only puts the card off. The confirmation shows the request
/// itself and holds only for that request on the runtime it was shown for.
struct DecisionDeck: View {
    let decisions: [ChatUpdate]
    let open: (ChatUpdate) -> Void

    /// An answer that did not arrive: what the person chose, and why it failed.
    private struct Unsent {
        let choice: String
        let reason: String
    }

    @EnvironmentObject private var session: Session
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var dragX: CGFloat = 0
    @State private var confirming: ChatUpdate?
    @State private var confirmingRuntime: RuntimeBinding?
    @State private var sending: String?
    @State private var unsent: [String: Unsent] = [:]

    private static let threshold: CGFloat = 110

    var body: some View {
        let cards = InboxLogic.stack(decisions, later: session.laterAsks, unsent: Set(unsent.keys))
        let putOff = decisions.count - cards.count
        VStack(spacing: 10) {
            if let front = cards.first {
                ZStack(alignment: .top) {
                    ForEach(Array(cards.prefix(3).enumerated().reversed()), id: \.element.askID) { index, update in
                        card(update, index: index)
                    }
                }
                .padding(.bottom, CGFloat(min(cards.count, 3) - 1) * 12)
                hint(front, position: putOff + 1)
            } else {
                allLater
            }
            if putOff > 0 { tray(putOff) }
        }
        .padding(.horizontal, HomeRowMetrics.side)
        .confirmationDialog(
            Text(confirmTitle),
            isPresented: Binding(get: { confirming != nil }, set: { if !$0 { endConfirming() } }),
            titleVisibility: .visible,
            presenting: confirming
        ) { update in
            if case let .options(_, primary?) = InboxLogic.action(for: update.card) {
                Button { confirm(update, primary) } label: { Text(verbatim: primary) }
            }
            Button("Open in chat") { open(update) }
            Button("Cancel", role: .cancel) {}
        } message: { update in
            Text(verbatim: Self.request(update))
        }
        // The confirmation belongs to one request on one runtime: it closes when either goes away.
        .onValueChange(of: session.runtimeGeneration) { _ in endConfirming() }
        .onValueChange(of: decisions.compactMap { $0.card?.requestId }) { pending in
            guard let id = confirming?.card?.requestId, !pending.contains(id) else { return }
            endConfirming()
        }
    }

    /// What the person is asked to approve, as the card says it: its title, what it does, the card's line and the tool.
    static func request(_ update: ChatUpdate) -> String {
        let card = update.card
        var shown: [String] = []
        for part in [card?.title, card?.subtitle, update.line, card?.tool] {
            let text = part?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if !text.isEmpty, !shown.contains(text) { shown.append(text) }
        }
        return shown.joined(separator: "\n")
    }

    private func beginConfirming(_ update: ChatUpdate) {
        confirmingRuntime = session.currentRuntimeBinding()
        confirming = update
    }

    private func endConfirming() {
        confirming = nil
        confirmingRuntime = nil
    }

    /// Sends the answer only if the same request still waits, on the runtime the confirmation was shown for. The
    /// session checks both again when the request goes out.
    private func confirm(_ update: ChatUpdate, _ choice: String) {
        let runtime = confirmingRuntime
        endConfirming()
        guard let runtime, session.isCurrent(runtime),
              let requestId = update.card?.requestId,
              let current = decisions.first(where: { $0.card?.requestId == requestId }) else {
            Haptics.notification(.error)
            return
        }
        answer(current, choice, confirmedFor: runtime)
    }

    private var confirmTitle: String {
        guard let confirming else { return "" }
        return String(localized: "Answer \(confirming.chat.name)?")
    }

    private func card(_ update: ChatUpdate, index: Int) -> some View {
        let front = index == 0
        let failure = unsent[update.askID]
        return DecisionCard(
            update: update,
            sending: sending == update.askID,
            failure: failure?.reason,
            answer: { answer(update, $0) },
            retry: { if let failure { answer(update, failure.choice) } },
            later: { putOff(update) },
            open: { open(update) }
        )
        .disabled(sending != nil)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(front ? "decision-card" : "decision-card-behind")
        .allowsHitTesting(front)
        .accessibilityHidden(!front)
        .scaleEffect(1 - CGFloat(index) * 0.05, anchor: .top)
        .offset(y: CGFloat(index) * 12)
        .opacity(front ? 1 : 0.75 - Double(index) * 0.2)
        .offset(x: front ? dragX : 0)
        .rotationEffect(.degrees(front ? Double(dragX / 28) : 0), anchor: .bottom)
        .simultaneousGesture(swipe(update))
        .accessibilityAction(named: Text("Later")) { putOff(update) }
    }

    private func swipe(_ update: ChatUpdate) -> some Gesture {
        DragGesture(minimumDistance: 24)
            .onChanged { value in
                guard sending == nil, abs(value.translation.width) > abs(value.translation.height) else { return }
                dragX = value.translation.width
            }
            .onEnded { value in
                // A scroll that drifts sideways moves no card, so it must not act either.
                let x = dragX == 0 ? 0 : value.translation.width
                if x > Self.threshold {
                    Haptics.selection()
                    if case .options(_, _?) = InboxLogic.action(for: update.card) {
                        beginConfirming(update)
                    } else {
                        open(update)
                    }
                } else if x < -Self.threshold {
                    putOff(update)
                }
                withAnimation(reduceMotion ? nil : .spring(response: 0.42, dampingFraction: 0.72)) { dragX = 0 }
            }
    }

    private func putOff(_ update: ChatUpdate) {
        Haptics.selection()
        withAnimation(reduceMotion ? nil : .spring(response: 0.42, dampingFraction: 0.8)) {
            session.laterAsks.removeAll { $0 == update.askID }
            session.laterAsks.append(update.askID)
        }
    }

    private func hint(_ front: ChatUpdate, position: Int) -> some View {
        HStack {
            Text(verbatim: "← ") + Text("Later")
            Spacer(minLength: 8)
            if decisions.count > 1 {
                Text("\(position) of \(decisions.count)")
                Spacer(minLength: 8)
            }
            rightLabel(front) + Text(verbatim: " →")
        }
        .font(.seira(13, relativeTo: .caption))
        .foregroundStyle(Color.seiraInk3)
        .padding(.horizontal, 6)
        .accessibilityHidden(true)
    }

    private func rightLabel(_ update: ChatUpdate) -> Text {
        if case let .options(_, primary?) = InboxLogic.action(for: update.card) { return Text(verbatim: primary) }
        return update.card == nil ? Text("Open in chat") : Text("Answer")
    }

    private var allLater: some View {
        VStack(spacing: 6) {
            Text("You put everything off")
                .font(.seira(17, .semibold, relativeTo: .headline))
                .foregroundStyle(Color.seiraInk)
            Text("These cards wait here until you answer them.")
                .font(.seira(14, relativeTo: .subheadline))
                .foregroundStyle(Color.seiraInk2)
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(.vertical, 26)
        .padding(.horizontal, 16)
        .inboxPanel()
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("decision-all-later")
    }

    private func tray(_ count: Int) -> some View {
        HStack {
            Text("Later · \(count) waiting")
                .font(.seira(14, relativeTo: .subheadline))
                .foregroundStyle(Color.seiraInk2)
            Spacer(minLength: 8)
            Button {
                withAnimation(reduceMotion ? nil : .spring(response: 0.42, dampingFraction: 0.8)) {
                    session.laterAsks.removeAll()
                }
            } label: {
                Text("Show")
                    .font(.seira(14, .semibold, relativeTo: .subheadline))
                    .foregroundStyle(Color.seiraInk)
                    .padding(.horizontal, 10)
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("decision-later-show")
        }
        .padding(.leading, 16)
        .padding(.trailing, 6)
        .background(Color.seiraS2, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func answer(_ update: ChatUpdate, _ choice: String, confirmedFor runtime: RuntimeBinding? = nil) {
        guard let card = update.card, sending == nil else { return }
        let id = update.askID
        Haptics.selection()
        sending = id
        unsent[id] = nil
        Task {
            let result = await send(card, choice, to: update.chat, confirmedFor: runtime)
            // The next card takes this place: a second tap must not land on its buttons.
            if result.isTaken { try? await Task.sleep(nanoseconds: 500_000_000) }
            sending = nil
            switch result {
            case .taken(closed: true):
                session.actionError = String(localized: "That request was already closed, so your answer was not used.")
            case .taken(closed: false):
                break
            case let .failed(reason):
                unsent[id] = Unsent(choice: choice, reason: reason)
                Haptics.notification(.error)
            case .notSent:
                Haptics.notification(.error)
            }
        }
    }

    private func send(
        _ card: OptionCard, _ choice: String, to chat: Chat, confirmedFor runtime: RuntimeBinding?
    ) async -> AskResult {
        guard case .pick = InboxLogic.action(for: card), let requestId = card.requestId else {
            return await session.answer(
                chat: chat, card: card, choice: choice, rememberingPermission: false, confirmedFor: runtime, quietly: true
            )
        }
        return await session.answer(
            threadId: chat.threadId,
            requestId: requestId,
            choice: InboxLogic.reply(to: card, picking: choice),
            isPermission: false,
            confirmedFor: runtime,
            quietly: true
        )
    }
}

private struct DecisionCard: View {
    let update: ChatUpdate
    let sending: Bool
    let failure: String?
    let answer: (String) -> Void
    let retry: () -> Void
    let later: () -> Void
    let open: () -> Void

    @EnvironmentObject private var session: Session

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .top, spacing: 12) {
                ChatAvatarView(
                    chat: update.chat, size: 40,
                    state: CharacterMood.forChat(update.chat, in: session.state),
                    members: session.state.members(of: update.chat)
                )
                VStack(alignment: .leading, spacing: 3) {
                    Text(verbatim: update.chat.name)
                        .font(.seira(16, .semibold, relativeTo: .body))
                        .foregroundStyle(Color.seiraInk)
                    Text(verbatim: update.line.isEmpty ? " " : update.line)
                        .font(.seira(14, relativeTo: .subheadline))
                        .foregroundStyle(Color.seiraInk2)
                        .lineLimit(4)
                }
                Spacer(minLength: 0)
            }
            if let failure { unsentRow(failure) }
            if sending {
                HStack(spacing: 8) {
                    ProgressView()
                    Text("Sending…")
                        .font(.seira(14, relativeTo: .subheadline))
                        .foregroundStyle(Color.seiraInk2)
                }
                .frame(minHeight: 44)
            } else {
                actions
            }
        }
        .padding(18)
        .background(Color.seiraS1, in: RoundedRectangle(cornerRadius: 30, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 30, style: .continuous).strokeBorder(Color.seiraLine, lineWidth: 0.5))
        .shadow(color: .black.opacity(0.18), radius: 18, y: 8)
    }

    private func unsentRow(_ reason: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("Your answer was not sent")
                .font(.seira(14, .semibold, relativeTo: .subheadline))
                .foregroundStyle(Color.seiraInk)
            Text(verbatim: reason)
                .font(.seira(13, relativeTo: .caption))
                .foregroundStyle(Color.seiraInk2)
                .lineLimit(3)
            pill(Text("Try again"), primary: true, action: retry)
                .padding(.top, 4)
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.seiraS2, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("decision-failed")
    }

    private var actions: some View {
        VStack(alignment: .leading, spacing: 8) {
            switch InboxLogic.action(for: update.card) {
            case let .options(labels, primary):
                ForEach(labels, id: \.self) { label in
                    pill(Text(verbatim: label), primary: failure == nil && label == primary) { answer(label) }
                }
                pill(Text("Open in chat"), primary: false, action: open)
            case let .pick(options):
                ForEach(options, id: \.self) { option in
                    pill(Text(verbatim: option.label), primary: false) { answer(option.label) }
                    if let detail = option.detail, !detail.isEmpty {
                        Text(verbatim: detail)
                            .font(.seira(13, relativeTo: .caption))
                            .foregroundStyle(Color.seiraInk2)
                            .padding(.horizontal, 14)
                    }
                }
                pill(Text("Open in chat"), primary: false, action: open)
            case .answerInChat:
                pill(update.card == nil ? Text("Open in chat") : Text("Answer in chat"), primary: true, action: open)
            }
            pill(Text("Later"), primary: false, action: later)
        }
    }

    private func pill(_ label: Text, primary: Bool, action: @escaping () -> Void) -> some View {
        let fill: Color = primary ? .seiraAcc : .seiraS2
        let ink: Color = primary ? .seiraOnAcc : .seiraFg
        return Button(action: action) {
            label
                .font(.seira(14, .semibold, relativeTo: .subheadline))
                .foregroundStyle(ink)
                .padding(.horizontal, 14)
                .frame(minHeight: 44)
                .background(fill, in: Capsule())
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}
