import SwiftUI

/// Two or three choices on one capsule track; the chosen one is a raised capsule that slides between them.
struct SeiraSegments<Value: Hashable>: View {
    @Binding var selection: Value
    let options: [(value: Value, title: LocalizedStringKey)]

    @Namespace private var thumb
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        HStack(spacing: 0) {
            ForEach(options.indices, id: \.self) { index in
                segment(options[index].value, title: options[index].title)
            }
        }
        .padding(3)
        .frame(height: 44)
        .background(Color.seiraS2, in: Capsule())
    }

    private func segment(_ value: Value, title: LocalizedStringKey) -> some View {
        let chosen = selection == value
        return Button {
            Haptics.selection()
            withAnimation(reduceMotion ? nil : .spring(response: 0.35, dampingFraction: 0.82)) { selection = value }
        } label: {
            Text(title)
                .font(.seira(15, .semibold, relativeTo: .subheadline))
                .foregroundStyle(chosen ? Color.seiraInk : Color.seiraInk2)
                .lineLimit(1)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background {
                    if chosen {
                        Capsule()
                            .fill(Color.seiraS1)
                            .overlay(Capsule().strokeBorder(Color.seiraLine2, lineWidth: 0.5))
                            .shadow(color: .black.opacity(0.14), radius: 6, y: 3)
                            .matchedGeometryEffect(id: "thumb", in: thumb)
                    }
                }
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(chosen ? .isSelected : [])
    }
}
