import SwiftUI

/// One thing the "Add to chat" sheet can do, shown as a row.
struct AddToChatAction: Identifiable {
    let id: String
    let systemImage: String
    let title: LocalizedStringKey
    let subtitle: LocalizedStringKey
    var destructive = false
    var disabled = false
    var disabledReason: LocalizedStringKey? = nil
    var icon3D: String? = nil
    /// The row tells a value that this phone cannot change. It is no button and is not greyed out.
    var readOnly = false
    let run: () -> Void
}

/// One of the three square tiles at the top of the sheet.
struct AddToChatTile: Identifiable {
    let id: String
    let systemImage: String
    let title: LocalizedStringKey
    var disabled = false
    var disabledReason: LocalizedStringKey? = nil
    var icon3D: String? = nil
    let run: () -> Void
}

/// What the composer's + opens: a scrim and a sheet that rises from the
/// bottom. A tap on the scrim, the close button or a swipe down puts it away.
struct AddToChatSheet: View {
    let tiles: [AddToChatTile]
    /// Advanced mode's composer tools: Work until done, Teach a task, Works on, Before it acts,
    /// Call mode.
    /// Then Formatting, in every mode.
    let tools: [AddToChatAction]
    let featured: [AddToChatAction]
    let more: [AddToChatAction]
    let onClose: () -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @GestureState private var drag: CGFloat = 0
    @AccessibilityFocusState private var titleFocused: Bool

    var body: some View {
        GeometryReader { proxy in
            ZStack(alignment: .bottom) {
                Color.seiraScrim
                    .ignoresSafeArea()
                    .onTapGesture(perform: onClose)
                    .accessibilityHidden(true)
                    .transition(.opacity)
                sheet(maxHeight: proxy.size.height * 0.88)
                    .transition(reduceMotion ? .opacity : .move(edge: .bottom).combined(with: .opacity))
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
        }
    }

    private func sheet(maxHeight: CGFloat) -> some View {
        VStack(spacing: 14) {
            header
            ScrollView {
                VStack(spacing: 14) {
                    tileRow
                    rowCard(tools)
                    rowCard(featured)
                    rowCard(more)
                }
            }
            .accessibilityIdentifier("chat-add-actions")
            .frame(maxHeight: maxHeight - 90)
        }
        .padding(.top, 8)
        .padding(.horizontal, 16)
        .padding(.bottom, 20)
        .frame(maxWidth: CompanionLayout.chatWidth)
        .glassSheet(cornerRadius: 44)
        .padding(8)
        .offset(y: reduceMotion ? 0 : max(0, drag))
        .accessibilityElement(children: .contain)
        .accessibilityAddTraits(.isModal)
        .accessibilityAction(.escape, onClose)
        .onAppear { titleFocused = true }
    }

    private var header: some View {
        VStack(spacing: 6) {
            Capsule()
                .fill(Color.seiraGrabber)
                .frame(width: 36, height: 5)
            HStack {
                Text("Add to chat")
                    .font(.seiraDisplay(24, relativeTo: .title2))
                    .tracking(-0.5)
                    .foregroundStyle(Color.seiraInk)
                    .accessibilityAddTraits(.isHeader)
                    .accessibilityFocused($titleFocused)
                Spacer(minLength: 8)
                closeButton
            }
        }
        .contentShape(Rectangle())
        .gesture(dismissDrag)
    }

    private var dismissDrag: some Gesture {
        DragGesture()
            .updating($drag) { value, state, _ in state = value.translation.height }
            .onEnded { value in
                if value.translation.height > 60 || value.predictedEndTranslation.height > 160 { onClose() }
            }
    }

    private var closeButton: some View {
        Button(action: onClose) {
            Image(systemName: "xmark")
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(Color.seiraInk2)
                .frame(width: 44, height: 44)
                .background(Circle().fill(Color.seiraS3))
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .padding(.trailing, -6)
        .accessibilityLabel("Close")
    }

    private var tileRow: some View {
        VStack(spacing: 8) {
            HStack(spacing: 10) {
                ForEach(tiles) { tile in
                    SheetTile(tile: tile, onClose: onClose)
                }
            }
            if let reason = tiles.first(where: { $0.disabled && $0.disabledReason != nil })?.disabledReason {
                Text(reason)
                    .font(.seira(13, .regular, relativeTo: .subheadline))
                    .foregroundStyle(Color.seiraInk2)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
    }

    @ViewBuilder private func rowCard(_ actions: [AddToChatAction]) -> some View {
        if !actions.isEmpty {
            VStack(spacing: 0) {
                ForEach(Array(actions.enumerated()), id: \.element.id) { index, action in
                    if index > 0 {
                        Color.seiraChatHairline.frame(height: 1)
                            .padding(.leading, action.icon3D == nil ? 52 : 72)
                    }
                    SheetRow(action: action, onClose: onClose)
                }
            }
            .seiraCard(radius: 22)
        }
    }
}

private struct SheetTile: View {
    let tile: AddToChatTile
    let onClose: () -> Void
    @State private var taps = 0

    @ViewBuilder private var tileIcon: some View {
        if let icon = tile.icon3D {
            SheetIcon3D(name: icon)
        } else {
            Image(systemName: tile.systemImage)
                .font(.system(size: 22, weight: .regular))
        }
    }

    var body: some View {
        Button {
            taps += 1
            onClose()
            tile.run()
        } label: {
            VStack(spacing: 8) {
                tileIcon
                Text(tile.title)
                    .font(.seira(13, .medium, relativeTo: .subheadline))
            }
            .foregroundStyle(Color.seiraInk)
            .frame(maxWidth: .infinity)
            .frame(height: 88)
            .seiraCard(radius: 20)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(tile.disabled)
        .opacity(tile.disabled ? 0.45 : 1)
        .accessibilityHint(tile.disabled ? (tile.disabledReason.map { Text($0) } ?? Text(verbatim: "")) : Text(verbatim: ""))
        .feedback(.selection, trigger: taps)
    }
}

private struct SheetRow: View {
    let action: AddToChatAction
    let onClose: () -> Void
    @State private var taps = 0

    private var ink: Color { action.destructive ? Color.seiraDangerText : Color.seiraInk }

    @ViewBuilder private var rowIcon: some View {
        if let icon = action.icon3D {
            SheetIcon3D(name: icon)
        } else {
            Image(systemName: action.systemImage)
                .font(.system(size: 20, weight: .regular))
                .foregroundStyle(ink)
                .frame(width: 24)
        }
    }

    private var label: some View {
        HStack(spacing: 14) {
            rowIcon
            VStack(alignment: .leading, spacing: 1) {
                Text(action.title)
                    .font(.seira(15, .medium))
                    .foregroundStyle(ink)
                Text(action.disabled ? (action.disabledReason ?? action.subtitle) : action.subtitle)
                    .font(.seira(12, .regular, relativeTo: .caption))
                    .foregroundStyle(Color.seiraInk3)
                    .lineLimit(2)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 14)
        .frame(minHeight: 56)
        .contentShape(Rectangle())
    }

    var body: some View {
        if action.readOnly {
            label
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("chat-add.\(action.id)")
        } else {
            button
        }
    }

    private var button: some View {
        Button {
            taps += 1
            onClose()
            action.run()
        } label: {
            label
        }
        .buttonStyle(.plain)
        .disabled(action.disabled)
        .opacity(action.disabled ? 0.45 : 1)
        .accessibilityIdentifier("chat-add.\(action.id)")
        .feedback(.selection, trigger: taps)
    }
}

private struct SheetIcon3D: View {
    let name: String

    var body: some View {
        Image(name)
            .resizable()
            .scaledToFit()
            .frame(width: 44, height: 44)
            .accessibilityHidden(true)
    }
}
