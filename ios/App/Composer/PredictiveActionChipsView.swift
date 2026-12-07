import SwiftUI

public struct ActionChipItem: Identifiable {
    /// A stable id, not a fresh UUID per instance: the row is rebuilt from
    /// stored chips on every render, and identity that changes each time
    /// makes SwiftUI re-insert every chip instead of leaving them be.
    public let id: String
    public let title: String
    public let icon: String
    public let prompt: String
    /// A tap puts the prompt in the composer instead of sending it: the chip does not show the whole text.
    public let fillsComposer: Bool

    public init(id: String = UUID().uuidString, title: String, icon: String, prompt: String, fillsComposer: Bool = false) {
        self.id = id
        self.title = title
        self.icon = icon
        self.prompt = prompt
        self.fillsComposer = fillsComposer
    }
}

public struct PredictiveActionChipsView: View {
    public let chips: [ActionChipItem]
    public let accentColor: Color
    public let onSelectChip: (ActionChipItem) -> Void
    
    @Environment(\.colorScheme) private var colorScheme
    
    public static let defaultChips: [ActionChipItem] = [
        ActionChipItem(title: "Show diff", icon: "arrow.triangle.pull", prompt: "Show latest git diff"),
        ActionChipItem(title: "Run tests", icon: "checkmark.seal", prompt: "Run all automated tests"),
        ActionChipItem(title: "Explain steps", icon: "text.bubble", prompt: "Explain the changes in detail"),
        ActionChipItem(title: "What's next?", icon: "sparkles", prompt: "What should we do next?")
    ]
    
    public init(
        chips: [ActionChipItem] = PredictiveActionChipsView.defaultChips,
        accentColor: Color = .purple,
        onSelectChip: @escaping (ActionChipItem) -> Void
    ) {
        self.chips = chips
        self.accentColor = accentColor
        self.onSelectChip = onSelectChip
    }
    
    public var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                ForEach(chips) { chip in
                    Button {
                        onSelectChip(chip)
                        Haptics.selection()
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: chip.icon)
                                .font(.system(size: 10, weight: .bold))
                                .foregroundColor(accentColor)
                            
                            Text(chip.title)
                                .font(.seira(14.5, .medium, relativeTo: .subheadline))
                                .foregroundStyle(Color.seiraInk)
                        }
                        .padding(.horizontal, 15)
                        .frame(minHeight: 38)
                        .contentShape(Capsule())
                    }
                    .buttonStyle(.plain)
                    .glassCapsule()
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 3)
        }
    }
}
