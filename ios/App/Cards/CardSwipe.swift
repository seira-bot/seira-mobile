import CompanionCore
import SwiftUI

enum CardSwipeSide: Equatable {
    case allow
    case deny
}

/// The rules of the swipe on an approval card.
enum CardSwipe {
    static let threshold: CGFloat = 0.35
    static let edgeGuard: CGFloat = 24
    private static let flingDistance: CGFloat = 32
    private static let flingReach: CGFloat = 0.7

    /// In order of preference: "Allow once" wins over a plain "Allow".
    private static let allowLabels = ["allow once", "allow", "approve", "yes"]
    private static let denyLabels = ["deny", "no", "reject", "decline"]

    /// Security: a swipe is for a plain permission only. A card that sends something out, or that the computer held
    /// for a reason other than the provider's own question, keeps its explicit buttons.
    static func isSwipeable(_ card: OptionCard) -> Bool {
        card.isPending
            && Glance.isPlainPermission(card)
            && (card.held == nil || card.heldCode == "approval.held.native")
            && choice(.allow, in: card) != nil
            && choice(.deny, in: card) != nil
    }

    /// The card's own option for a side. Security: "Always allow" and labels outside these lists never match.
    static func choice(_ side: CardSwipeSide, in card: OptionCard) -> String? {
        let labels = side == .allow ? allowLabels : denyLabels
        let behavior = side == .allow ? "allow" : "deny"
        for label in labels {
            let match = card.options.first {
                $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == label
            }
            if let match, card.responseBehavior(for: match) == behavior { return match }
        }
        return nil
    }

    /// Whether the card follows the finger. A vertical drag belongs to the transcript, the left edge to Back.
    static func follows(_ translation: CGSize, startX: CGFloat, following: Bool) -> Bool {
        guard startX >= edgeGuard else { return false }
        return following || abs(translation.width) > abs(translation.height)
    }

    /// The side a finished drag asks for. `predicted` is where the drag would end by its speed, so a fling back over
    /// the card is a change of mind.
    static func verdict(_ translation: CGSize, predicted: CGFloat, width: CGFloat) -> CardSwipeSide? {
        let travel = translation.width
        guard width > 0, travel != 0, abs(travel) > abs(translation.height) else { return nil }
        let reach = travel > 0 ? predicted : -predicted
        let far = abs(travel) >= width * threshold && reach >= width * threshold
        let flung = abs(travel) >= flingDistance && reach >= width * flingReach
        guard far || flung else { return nil }
        return travel > 0 ? .allow : .deny
    }

    static func progress(_ travel: CGFloat, width: CGFloat) -> CGFloat {
        width <= 0 ? 0 : min(1, abs(travel) / (width * threshold))
    }
}

/// A side the person swiped to and has not confirmed yet.
struct ArmedCardAnswer: Equatable {
    let side: CardSwipeSide
    let choice: String
    /// Security: the whole card as it was shown. If any part of it changes, the confirmation is void.
    let card: OptionCard
    let runtime: RuntimeBinding

    init?(_ side: CardSwipeSide, card: OptionCard, runtime: RuntimeBinding) {
        guard CardSwipe.isSwipeable(card), let choice = CardSwipe.choice(side, in: card) else { return nil }
        self.side = side
        self.choice = choice
        self.card = card
        self.runtime = runtime
    }
}

/// Moves a card with the finger and reports the side. The card always springs back: a swipe decides nothing.
struct CardSwipeFrame: ViewModifier {
    private struct Settling: Equatable {
        var swiping: Bool
        var following: Bool
    }

    let enabled: Bool
    /// True from the first movement until shortly after the release. A button under the finger still fires on
    /// release, so the card ignores its buttons while this is true.
    @Binding var swiping: Bool
    let onDecision: (CardSwipeSide) -> Void

    @GestureState private var travel: CGFloat
    @State private var width: CGFloat = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    init(enabled: Bool, swiping: Binding<Bool>, onDecision: @escaping (CardSwipeSide) -> Void) {
        self.enabled = enabled
        _swiping = swiping
        self.onDecision = onDecision
        _travel = GestureState(initialValue: 0, reset: { _, transaction in
            transaction.animation = SeiraMotion.animation(
                SeiraMotion.base, reduceMotion: UIAccessibility.isReduceMotionEnabled)
        })
    }

    func body(content: Content) -> some View {
        content
            .overlay(alignment: travel > 0 ? .topLeading : .topTrailing) {
                CardSwipeHint(side: travel > 0 ? .allow : .deny, progress: progress)
            }
            .background(measure)
            .rotationEffect(.degrees(tilt))
            .offset(x: reduceMotion ? 0 : travel)
            .opacity(reduceMotion ? 1 - Double(progress) * 0.3 : 1)
            .simultaneousGesture(drag, including: enabled ? .all : .subviews)
            .onValueChange(of: progress >= 1) { past in
                if past { Haptics.selection() }
            }
            .task(id: Settling(swiping: swiping, following: travel != 0)) {
                guard swiping, travel == 0 else { return }
                try? await Task.sleep(nanoseconds: 300_000_000)
                if !Task.isCancelled { swiping = false }
            }
    }

    private var progress: CGFloat { CardSwipe.progress(travel, width: width) }

    private var tilt: Double {
        reduceMotion || width <= 0 ? 0 : Double(travel / width) * 6
    }

    private var measure: some View {
        GeometryReader { proxy in
            Color.clear.onValueChange(of: proxy.size.width, initial: true) { width = $0 }
        }
    }

    private var drag: some Gesture {
        DragGesture(minimumDistance: 12, coordinateSpace: .global)
            .updating($travel) { value, travel, _ in
                if CardSwipe.follows(value.translation, startX: value.startLocation.x, following: travel != 0) {
                    travel = value.translation.width
                }
            }
            .onChanged { value in
                if !swiping, CardSwipe.follows(value.translation, startX: value.startLocation.x, following: false) {
                    swiping = true
                }
            }
            .onEnded { value in
                guard enabled, value.startLocation.x >= CardSwipe.edgeGuard else { return }
                let predicted = value.predictedEndTranslation.width
                if let side = CardSwipe.verdict(value.translation, predicted: predicted, width: width) {
                    onDecision(side)
                }
            }
    }
}

private struct CardSwipeHint: View {
    let side: CardSwipeSide
    let progress: CGFloat

    var body: some View {
        if progress > 0 {
            let tint: Color = side == .allow ? .seiraOk : .seiraInk2
            HStack(spacing: 6) {
                Image(systemName: side == .allow ? "checkmark" : "xmark")
                    .font(.system(size: 14, weight: .semibold))
                side.title
                    .font(.seira(14, .semibold, relativeTo: .callout))
            }
            .foregroundStyle(tint)
            .padding(.horizontal, 12)
            .frame(minHeight: 32)
            .background(Color.seiraS1, in: Capsule())
            .padding(10)
            .opacity(Double(progress))
            .accessibilityHidden(true)
        }
    }
}

extension CardSwipeSide {
    var title: Text {
        switch self {
        case .allow: return Text("Allow once")
        case .deny: return Text("Deny")
        }
    }

    fileprivate var prompt: Text {
        switch self {
        case .allow: return Text("Allow this request?")
        case .deny: return Text("Deny this request?")
        }
    }
}

/// The swipe for VoiceOver: the same two sides as actions, which also ask first.
struct CardSwipeActions: ViewModifier {
    let enabled: Bool
    let onDecision: (CardSwipeSide) -> Void

    func body(content: Content) -> some View {
        content.accessibilityActions {
            if enabled {
                Button { onDecision(.allow) } label: { CardSwipeSide.allow.title }
                Button { onDecision(.deny) } label: { CardSwipeSide.deny.title }
            }
        }
    }
}

/// The question a swipe opens on the card, in place of its buttons.
struct CardSwipeConfirmRow: View {
    let side: CardSwipeSide
    let busy: Bool
    let onConfirm: () -> Void
    let onCancel: () -> Void
    @AccessibilityFocusState private var promptFocused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            side.prompt
                .font(.seira(15, .semibold))
                .foregroundStyle(Color.seiraInk)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityFocused($promptFocused)
                .accessibilityIdentifier("approval-swipe-prompt")
            HStack(spacing: 8) {
                Button(action: onCancel) {
                    Text("Cancel")
                        .font(.seira(15, .semibold))
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(SeiraControlButtonStyle(height: 44))
                .accessibilityIdentifier("approval-swipe-cancel")
                Button(action: onConfirm) {
                    Text("Confirm")
                        .font(.seira(15, .semibold))
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(SeiraPrimaryButtonStyle(height: 44))
                .accessibilityIdentifier("approval-swipe-confirm")
            }
            .disabled(busy)
        }
        .onAppear { promptFocused = true }
    }
}
