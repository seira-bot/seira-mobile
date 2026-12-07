import CompanionCore
import SwiftUI

enum CompactPhase: Equatable {
    case idle, working, done, failed
}

/// The Advanced mode chips above the field. Scrolls sideways when they do not fit.
struct ComposerToolChips: View {
    let tools: [ComposerTool]
    let contextPercent: Int?
    /// The approval-mode chip, first in the row.
    var leading: AnyView? = nil
    let onTool: (ComposerTool) -> Void

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                if let leading { leading }
                ForEach(tools, id: \.self) { tool in
                    Button {
                        Haptics.selection()
                        onTool(tool)
                    } label: {
                        Text(title(tool))
                            .font(.seira(14.5, .medium, relativeTo: .subheadline))
                            .foregroundStyle(Color.seiraInk)
                            .padding(.horizontal, 15)
                            .frame(minHeight: 38)
                            .contentShape(Capsule())
                    }
                    .buttonStyle(.plain)
                    .glassCapsule()
                    .accessibilityLabel(accessibilityLabel(tool))
                    .accessibilityIdentifier("composer-tool-\(tool.rawValue)")
                }
            }
            .padding(.horizontal, 4)
        }
    }

    private func title(_ tool: ComposerTool) -> String {
        switch tool {
        case .teach: return String(localized: "Teach")
        case .goal: return String(localized: "Goal")
        case .context: return String(localized: "Context \(contextPercent ?? 0)%")
        }
    }

    private func accessibilityLabel(_ tool: ComposerTool) -> String {
        switch tool {
        case .teach: return String(localized: "Teach a new skill")
        case .goal: return String(localized: "Set a goal")
        case .context: return String(localized: "Context, \(contextPercent ?? 0) percent used. Tap for details.")
        }
    }
}

/// How full the conversation is, with the one action that frees room.
struct ContextSheet: View {
    let meter: ContextMeter
    let phase: CompactPhase
    let canCompact: Bool
    let onCompact: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text("Context")
                    .font(.seira(20, .semibold, relativeTo: .title3))
                    .foregroundStyle(Color.seiraInk)
                bar
                Text("\(ChatAdvanced.compactCount(meter.tokens)) of \(ChatAdvanced.compactCount(meter.window)) tokens used")
                    .font(.seira(15, .regular, relativeTo: .subheadline))
                    .foregroundStyle(Color.seiraInk2)
                Button(action: onCompact) {
                    HStack(spacing: 8) {
                        if phase == .working { ProgressView() }
                        Text(buttonTitle)
                            .font(.seira(15, .semibold))
                    }
                    .frame(maxWidth: .infinity)
                }
                .buttonStyle(SeiraControlButtonStyle(height: 48))
                .disabled(!canCompact || phase == .working || phase == .done)
                .accessibilityIdentifier("context-compact")
                if !canCompact && phase == .idle {
                    Text("Wait until the reply ends.")
                        .font(.seira(13, .regular, relativeTo: .footnote))
                        .foregroundStyle(Color.seiraInk2)
                }
                if phase == .failed {
                    Text("Could not compact this conversation. Try again.")
                        .font(.seira(13, .regular, relativeTo: .footnote))
                        .foregroundStyle(Color.seiraWarningText)
                }
            }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Color.seiraBg)
        .presentationDetents([.medium, .large])
        .accessibilityIdentifier("context-sheet")
    }

    private var buttonTitle: LocalizedStringKey {
        switch phase {
        case .working: return "Compacting…"
        case .done: return "Summary started"
        default: return "Compact context"
        }
    }

    private var bar: some View {
        GeometryReader { proxy in
            ZStack(alignment: .leading) {
                Capsule().fill(Color.seiraControl)
                Capsule()
                    .fill(Color.seiraPrimary)
                    .frame(width: proxy.size.width * CGFloat(meter.percent) / 100)
                    .animation(reduceMotion ? nil : .easeOut(duration: 0.25), value: meter.percent)
            }
        }
        .frame(height: 10)
        .accessibilityElement()
        .accessibilityLabel("\(meter.percent) percent used")
    }
}
