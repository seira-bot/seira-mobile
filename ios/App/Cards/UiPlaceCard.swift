import CompanionCore
import SwiftUI

/// A place of the app that a bot pointed at: what it is, where it is, the
/// clicks on the computer, and Open when this app has that screen.
struct UiPlaceCard: View {
    let copy: UiPlaceCopy
    /// Nil where this app has no such screen or this phone may not open it.
    var open: (() -> Void)? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            heading
            if let position = copy.position {
                Text(verbatim: position)
                    .font(.seira(14, relativeTo: .subheadline))
                    .foregroundStyle(Color.seiraInk2)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if !copy.steps.isEmpty { steps }
            if let open {
                Button {
                    Haptics.selection()
                    open()
                } label: {
                    Text("Open (action)")
                }
                .buttonStyle(SeiraPrimaryButtonStyle(height: 44))
                .accessibilityIdentifier("ui-place-open")
            }
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.seiraPanel, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 22, style: .continuous)
                .strokeBorder(Color.seiraLine, lineWidth: 0.5)
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("ui-place-card")
    }

    private var heading: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Image(systemName: "mappin.and.ellipse")
                .font(.seira(15, .semibold, relativeTo: .body))
                .foregroundStyle(Color.seiraInk2)
                .accessibilityHidden(true)
            Text(verbatim: copy.title)
                .font(.seira(16.5, .semibold, relativeTo: .body))
                .foregroundStyle(Color.seiraInk)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private var steps: some View {
        VStack(alignment: .leading, spacing: 6) {
            ForEach(Array(copy.steps.enumerated()), id: \.offset) { index, step in
                Text(verbatim: "\(index + 1). \(step)")
                    .font(.seira(15, relativeTo: .body))
                    .foregroundStyle(Color.seiraInk)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}
