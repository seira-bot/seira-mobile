import CompanionCore
import SwiftUI

/// The "Tasks I could help with" card as a deck: the top task can be swiped right to Start or left to Hide, and its
/// buttons do the same. Start sends the title as the person's own line. `act` asks the computer and answers false when
/// the ask failed.
struct TaskSuggestionsDeck: View {
    let card: TaskSuggestionsCard
    let enabled: Bool
    let act: (TaskSuggestion, TaskSuggestionAction) async -> Bool

    @State private var busy: Set<String> = []
    @State private var hiddenHere: Set<String> = []
    @State private var failed = false
    /// A top card shown before: the next one rises into place.
    @State private var shownTop = false

    private static let edge: CGFloat = 9
    private static let edgeInset: CGFloat = 10
    private static let maxBehind = 2

    var body: some View {
        if TaskSuggestionDeckRules.drawsAnything(card, hiddenHere: hiddenHere) {
            deck
        }
    }

    private var deck: some View {
        VStack(alignment: .leading, spacing: 10) {
            heading
            topCard
            undoRows
            startedRows
            if failed {
                Text("That didn't work. Try again.")
                    .font(.seira(12, relativeTo: .caption))
                    .foregroundStyle(Color.seiraDangerText)
            }
        }
        .frame(maxWidth: 600, alignment: .leading)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("task-suggestions")
    }

    @ViewBuilder private var heading: some View {
        if let intro = card.intro {
            Text(verbatim: intro).modifier(DeckHeadline())
        } else {
            Text("Tasks I could help with:").modifier(DeckHeadline())
        }
    }

    @ViewBuilder private var topCard: some View {
        let queue = TaskSuggestionDeckRules.deck(card, busy: busy)
        if let top = queue.first {
            let behind = min(queue.count - 1, Self.maxBehind)
            TaskSuggestionSwipeCard(
                entry: top,
                enabled: enabled,
                rises: shownTop,
                onShown: { shownTop = true },
                onStart: { run(top, .start) },
                onHide: { run(top, .hide) }
            )
            .id(top.id)
            .background(alignment: .top) { stack(behind) }
            .padding(.bottom, Self.edge * CGFloat(behind))
        }
    }

    /// The cards still waiting, as edges under the top one.
    private func stack(_ behind: Int) -> some View {
        ZStack {
            ForEach(Array(stride(from: behind, through: 1, by: -1)), id: \.self) { depth in
                let fill: Color = depth == 1 ? .seiraS2 : .seiraS3
                RoundedRectangle(cornerRadius: TaskSuggestionSwipeCard.radius, style: .continuous)
                    .fill(fill)
                    .overlay(
                        RoundedRectangle(cornerRadius: TaskSuggestionSwipeCard.radius, style: .continuous)
                            .strokeBorder(Color.seiraHairline, lineWidth: 1)
                    )
                    .padding(.horizontal, Self.edgeInset * CGFloat(depth))
                    .offset(y: Self.edge * CGFloat(depth))
            }
        }
        .accessibilityHidden(true)
    }

    private var undoRows: some View {
        ForEach(TaskSuggestionDeckRules.undoable(card, hiddenHere: hiddenHere, busy: busy), id: \.id) { entry in
            HStack(spacing: 6) {
                Text("Hidden · \(entry.title)")
                    .font(.seira(15, relativeTo: .callout))
                    .foregroundStyle(Color.seiraInk2)
                    .lineLimit(1)
                    .truncationMode(.tail)
                Button("Undo") { run(entry, .show) }
                    .font(.seira(15, .semibold, relativeTo: .callout))
                    .foregroundStyle(Color.seiraAccentText)
                    .buttonStyle(.plain)
                    .disabled(!enabled)
                    .frame(minHeight: 44)
                    .accessibilityIdentifier("task-suggestion-undo")
            }
        }
    }

    private var startedRows: some View {
        ForEach(TaskSuggestionDeckRules.started(card), id: \.id) { entry in
            HStack(spacing: 6) {
                Image(systemName: "checkmark")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(Color.seiraSuccess)
                    .accessibilityHidden(true)
                Text("Started · \(entry.title)")
                    .font(.seira(15, relativeTo: .callout))
                    .foregroundStyle(Color.seiraInk2)
                    .lineLimit(2)
            }
        }
    }

    private func run(_ entry: TaskSuggestion, _ action: TaskSuggestionAction) {
        guard enabled, !busy.contains(entry.id) else { return }
        failed = false
        busy.insert(entry.id)
        Task { @MainActor in
            let done = await act(entry, action)
            busy.remove(entry.id)
            guard done else {
                failed = true
                return
            }
            hiddenHere = TaskSuggestionDeckRules.hiddenHere(hiddenHere, after: action, on: entry.id)
        }
    }
}

private struct DeckHeadline: ViewModifier {
    func body(content: Content) -> some View {
        content
            .font(.seira(17, .semibold, relativeTo: .headline))
            .foregroundStyle(Color.seiraInk)
            .accessibilityAddTraits(.isHeader)
    }
}

/// One suggestion that follows a horizontal drag. A release past a third of the width decides: right starts the task,
/// left hides it. A drag that starts at the screen edge belongs to the back gesture.
private struct TaskSuggestionSwipeCard: View {
    let entry: TaskSuggestion
    let enabled: Bool
    let onShown: () -> Void
    let onStart: () -> Void
    let onHide: () -> Void

    static let radius: CGFloat = 22
    private static let edgeGuard: CGFloat = 24
    private static let threshold: CGFloat = 0.35
    private static let riseFrom: CGFloat = 0.955

    @State private var travel: CGFloat = 0
    @State private var width: CGFloat = 0
    @State private var leaving = false
    @State private var ignored = false
    @State private var pastThreshold = false
    @State private var risen: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    init(
        entry: TaskSuggestion,
        enabled: Bool,
        rises: Bool,
        onShown: @escaping () -> Void,
        onStart: @escaping () -> Void,
        onHide: @escaping () -> Void
    ) {
        self.entry = entry
        self.enabled = enabled
        self.onShown = onShown
        self.onStart = onStart
        self.onHide = onHide
        _risen = State(initialValue: !rises)
    }

    var body: some View {
        content
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color.seiraS1, in: RoundedRectangle(cornerRadius: Self.radius, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: Self.radius, style: .continuous)
                    .strokeBorder(Color.seiraHairline, lineWidth: 1)
            )
            .overlay(alignment: travel > 0 ? .topLeading : .topTrailing) { hint }
            .background(GeometryReader { proxy in Color.clear.onAppear { width = proxy.size.width } })
            .scaleEffect(risen || reduceMotion ? 1 : Self.riseFrom)
            .rotationEffect(.degrees(reduceMotion || width == 0 ? 0 : Double(travel / width) * 6))
            .offset(x: reduceMotion ? 0 : travel)
            .opacity(reduceMotion ? 1 - Double(min(1, abs(travel) / max(width, 1))) * 0.5 : 1)
            .simultaneousGesture(drag, including: enabled ? .all : .subviews)
            .accessibilityElement(children: .contain)
            .accessibilityAction(named: Text("Start")) { if enabled { onStart() } }
            .accessibilityAction(named: Text("Hide")) { if enabled { onHide() } }
            .onAppear {
                onShown()
                if !risen { withSeiraAnimation(SeiraMotion.slow) { risen = true } }
            }
    }

    private var content: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .top, spacing: 12) {
                Image(systemName: Self.symbol(entry.icon))
                    .font(.system(size: 16, weight: .medium))
                    .foregroundStyle(Color.seiraAccentText)
                    .frame(width: 36, height: 36)
                    .background(Color.seiraAccSoft, in: Circle())
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: entry.title)
                        .font(.seira(17, .semibold, relativeTo: .headline))
                        .foregroundStyle(Color.seiraInk)
                        .fixedSize(horizontal: false, vertical: true)
                    if let description = entry.description {
                        Text(verbatim: description)
                            .font(.seira(15, relativeTo: .callout))
                            .foregroundStyle(Color.seiraInk2)
                            .lineLimit(4)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            buttons
        }
    }

    private var buttons: some View {
        HStack(spacing: 8) {
            Spacer(minLength: 0)
            Button { onHide() } label: { Text("Hide") }
                .buttonStyle(SeiraControlButtonStyle())
                .disabled(!enabled)
                .accessibilityIdentifier("task-suggestion-hide")
            Button {
                Haptics.impact()
                onStart()
            } label: {
                Text("Start").padding(.horizontal, 20)
            }
            .buttonStyle(SeiraPrimaryButtonStyle(height: 44))
            .fixedSize()
            .disabled(!enabled)
            .accessibilityIdentifier("task-suggestion-start")
        }
    }

    private var progress: CGFloat {
        width <= 0 ? 0 : min(1, abs(travel) / (width * Self.threshold))
    }

    @ViewBuilder private var hint: some View {
        if progress > 0 {
            let starting = travel > 0
            let tint: Color = starting ? .seiraOk : .seiraInk2
            HStack(spacing: 6) {
                Image(systemName: starting ? "play.fill" : "eye.slash")
                    .font(.system(size: 14, weight: .semibold))
                Group {
                    if starting { Text("Start") } else { Text("Hide") }
                }
                .font(.seira(14, .semibold, relativeTo: .callout))
            }
            .foregroundStyle(tint)
            .padding(14)
            .opacity(Double(progress))
            .accessibilityHidden(true)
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
                let past = width > 0 && abs(value.translation.width) >= width * Self.threshold
                if past != pastThreshold {
                    pastThreshold = past
                    if past { Haptics.selection() }
                }
            }
            .onEnded { value in
                defer {
                    ignored = false
                    pastThreshold = false
                }
                guard !leaving, !ignored else { return }
                let distance = value.translation.width
                let flung = abs(value.predictedEndTranslation.width) >= width * 0.7 && abs(distance) >= 32
                let decided = abs(distance) >= width * Self.threshold || flung
                guard decided, distance != 0 else {
                    withSeiraAnimation(SeiraMotion.base) { travel = 0 }
                    return
                }
                leaving = true
                let right = distance > 0
                withSeiraAnimation(SeiraMotion.base) { travel = (right ? 1 : -1) * width * 1.25 }
                DispatchQueue.main.asyncAfter(deadline: .now() + (reduceMotion ? 0.12 : SeiraMotion.base)) {
                    if TaskSuggestionDeckRules.action(swipedRight: right) == .start { onStart() } else { onHide() }
                }
            }
    }

    /// The server sends one name from `TaskSuggestions.icons`; anything else is already the default, a light bulb.
    private static func symbol(_ name: String) -> String {
        switch name {
        case "mail": return "envelope"
        case "calendar": return "calendar"
        case "document": return "doc.text"
        case "search": return "magnifyingglass"
        case "chart": return "chart.bar"
        case "reminder": return "clock"
        case "message": return "message"
        case "task": return "checkmark"
        default: return "lightbulb"
        }
    }
}
