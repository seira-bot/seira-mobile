import CompanionCore
import SwiftUI

/// The deck without its wiring: what is on screen for a deck, a busy call or an empty hand.
/// Every callback gets the `binding` this body rendered with, so a gesture that ends late still acts for the deck
/// it started on.
struct BriefingDeck: View {
    let view: BriefingView?
    let binding: AccessBinding?
    let loaded: Bool
    let busy: Bool
    let failed: Bool
    let attempt: Int
    let onSkip: (BriefingCard, AccessBinding) -> Void
    let onLater: (BriefingCard, AccessBinding) -> Void
    let onPrimary: (BriefingCard, AccessBinding) -> Void
    let onOpenBrief: (BriefingThread, AccessBinding) -> Void

    private var card: BriefingCard? { view?.cards.first }

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    ForEach(view?.summary ?? [], id: \.self) { line in
                        Text(verbatim: line)
                            .font(.seira(13, relativeTo: .footnote))
                            .foregroundStyle(Color.seiraInk2)
                            .lineLimit(2)
                    }
                    content
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
            }
            if let card, let binding {
                buttons(for: card, binding)
            }
        }
    }

    @ViewBuilder
    private var content: some View {
        if let card, let binding {
            BriefingSwipeCard(
                card: card,
                rightLabel: BriefingRules.primaryLabel(card, open: String(localized: "Open")),
                leftLabel: String(localized: "Skip"),
                enabled: !busy,
                onRight: { onPrimary(card, binding) },
                onLeft: { onSkip(card, binding) }
            )
            .id("\(card.id)#\(attempt)#\(binding.identity)")
            if failed {
                Text("That didn't work. Try again.")
                    .font(.seira(13, relativeTo: .footnote))
                    .foregroundStyle(Color.seiraDangerText)
            }
        } else if !loaded {
            ProgressView().frame(maxWidth: .infinity).padding(.top, 48)
        } else {
            VStack(spacing: 16) {
                Text("You're all caught up")
                    .font(.seira(17, .semibold, relativeTo: .headline))
                    .foregroundStyle(Color.seiraInk)
                    .multilineTextAlignment(.center)
                    .accessibilityIdentifier("briefing-done")
                if let home = view?.home, let binding {
                    Button("Open your brief") { onOpenBrief(home, binding) }
                        .buttonStyle(SeiraPrimaryButtonStyle())
                        .accessibilityIdentifier("briefing-open-brief")
                }
            }
            .frame(maxWidth: .infinity)
            .padding(.top, 48)
        }
    }

    private func buttons(for card: BriefingCard, _ binding: AccessBinding) -> some View {
        VStack(spacing: 8) {
            Button { if !busy { onPrimary(card, binding) } } label: {
                Text(verbatim: BriefingRules.primaryLabel(card, open: String(localized: "Open")))
            }
            .buttonStyle(SeiraPrimaryButtonStyle())
            .accessibilityIdentifier("briefing-primary")
            HStack(spacing: 8) {
                Button { if !busy { onSkip(card, binding) } } label: {
                    Text("Skip").frame(maxWidth: .infinity)
                }
                .buttonStyle(SeiraControlButtonStyle())
                .accessibilityIdentifier("briefing-skip")
                Button { if !busy { onLater(card, binding) } } label: {
                    Text("Later").frame(maxWidth: .infinity)
                }
                .buttonStyle(SeiraControlButtonStyle())
                .accessibilityIdentifier("briefing-later")
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
    }
}

/// One card that follows a horizontal drag. A release past a third of the width decides: right runs the main action,
/// left skips. A drag that starts at the screen edge belongs to the back gesture.
private struct BriefingSwipeCard: View {
    let card: BriefingCard
    let rightLabel: String
    let leftLabel: String
    let enabled: Bool
    let onRight: () -> Void
    let onLeft: () -> Void

    @State private var travel: CGFloat = 0
    @State private var width: CGFloat = 0
    @State private var leaving = false
    @State private var ignored = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static let edgeGuard: CGFloat = 24
    private static let threshold: CGFloat = 0.35

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(verbatim: card.title)
                .font(.seira(17, .semibold, relativeTo: .headline))
                .foregroundStyle(Color.seiraInk)
                .lineLimit(3)
                .accessibilityAddTraits(.isHeader)
            if !card.text.isEmpty {
                Text(verbatim: card.text)
                    .font(.seira(15, relativeTo: .body))
                    .foregroundStyle(Color.seiraInk2)
                    .lineLimit(6)
            }
            if let why = card.why, !why.isEmpty {
                Text(verbatim: why)
                    .font(.seira(12, relativeTo: .caption))
                    .foregroundStyle(Color.seiraInk3)
                    .lineLimit(2)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(20)
        .seiraCard(radius: 24)
        .overlay(alignment: travel > 0 ? .topLeading : .topTrailing) { hint }
        .background(GeometryReader { proxy in Color.clear.onAppear { width = proxy.size.width } })
        .rotationEffect(.degrees(reduceMotion || width == 0 ? 0 : Double(travel / width) * 6))
        .offset(x: reduceMotion ? 0 : travel)
        .opacity(reduceMotion ? 1 - Double(min(1, abs(travel) / max(width, 1))) * 0.5 : 1)
        .simultaneousGesture(drag, including: enabled ? .all : .subviews)
        .accessibilityElement(children: .combine)
        .accessibilityAction(named: Text(verbatim: rightLabel)) { if enabled { onRight() } }
        .accessibilityAction(named: Text(verbatim: leftLabel)) { if enabled { onLeft() } }
        .accessibilityIdentifier("briefing-card")
    }

    private var progress: CGFloat {
        width <= 0 ? 0 : min(1, abs(travel) / (width * Self.threshold))
    }

    @ViewBuilder private var hint: some View {
        if progress > 0 {
            Text(verbatim: travel > 0 ? rightLabel : leftLabel)
                .font(.seira(14, .semibold, relativeTo: .callout))
                .foregroundStyle(travel > 0 ? Color.seiraOk : Color.seiraInk2)
                .padding(14)
                .opacity(Double(progress))
        }
    }

    private var drag: some Gesture {
        DragGesture(minimumDistance: 12, coordinateSpace: .global)
            .onChanged { value in
                if value.translation == .zero || (abs(value.translation.width) < abs(value.translation.height) && travel == 0) {
                    return
                }
                if value.startLocation.x < Self.edgeGuard { ignored = true }
                guard !leaving, !ignored else { return }
                travel = value.translation.width
            }
            .onEnded { value in
                defer { ignored = false }
                guard !leaving, !ignored else { return }
                let distance = value.translation.width
                let flung = abs(value.predictedEndTranslation.width) >= width * 0.7 && abs(distance) >= 32
                let decided = abs(distance) >= width * Self.threshold || flung
                guard decided, distance != 0 else {
                    withSeiraAnimation(SeiraMotion.base) { travel = 0 }
                    return
                }
                leaving = true
                Haptics.selection()
                let right = distance > 0
                withSeiraAnimation(SeiraMotion.base) { travel = (right ? 1 : -1) * width * 1.25 }
                DispatchQueue.main.asyncAfter(deadline: .now() + (reduceMotion ? 0.12 : SeiraMotion.base)) {
                    if right { onRight() } else { onLeft() }
                }
            }
    }
}
