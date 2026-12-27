import SwiftUI

struct SettingsSectionHeader: View {
    let title: LocalizedStringKey

    var body: some View {
        Text(title)
            .font(.seira(13, .medium, relativeTo: .subheadline))
            .foregroundStyle(Color.seiraInk3)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.top, 28)
            .padding(.horizontal, 4)
            .padding(.bottom, 8)
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isHeader)
    }
}

struct SettingsCard<Content: View>: View {
    @ViewBuilder var content: Content

    var body: some View {
        VStack(spacing: 0) { content }
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color.seiraPanel, in: RoundedRectangle(cornerRadius: 28, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 28, style: .continuous).strokeBorder(Color.seiraLine, lineWidth: 0.5))
            .clipShape(RoundedRectangle(cornerRadius: 28, style: .continuous))
    }
}

struct SettingsDivider: View {
    var body: some View {
        Rectangle()
            .fill(Color.seiraHairline)
            .frame(height: 1)
            .padding(.leading, 50)
            .accessibilityHidden(true)
    }
}

struct SettingsCaption: View {
    let text: Text

    var body: some View {
        text
            .font(.seira(13, .regular, relativeTo: .subheadline))
            .foregroundStyle(Color.seiraInk2)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.top, 8)
            .padding(.horizontal, 4)
    }
}

struct SettingsRowButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .background(configuration.isPressed ? Color.seiraHairline : Color.clear)
            .contentShape(Rectangle())
    }
}

struct SettingsRowIcon: View {
    let symbol: String

    var body: some View {
        DesignSymbol(symbol: symbol, size: 22)
            .foregroundStyle(Color.seiraInk2)
            .accessibilityHidden(true)
    }
}

struct SettingsChevron: View {
    var body: some View {
        SeiraGlyph(icon: .right, size: 16, weight: 2.2)
            .foregroundStyle(Color.seiraInk3)
            .accessibilityHidden(true)
    }
}

struct SettingsLinkLabel: View {
    let symbol: String
    let title: LocalizedStringKey
    var value: Text?
    /// What a dot at the end of the row says to VoiceOver. Nil shows no dot.
    var dot: LocalizedStringKey?

    var body: some View {
        HStack(spacing: 14) {
            SettingsRowIcon(symbol: symbol)
            Text(title)
                .font(.seira(16, .medium))
                .foregroundStyle(Color.seiraInk)
                .frame(maxWidth: .infinity, alignment: .leading)
            valueText
            if let dot {
                Circle()
                    .fill(Color.seiraAccent)
                    .frame(width: 8, height: 8)
                    .accessibilityElement()
                    .accessibilityLabel(Text(dot))
            }
            SettingsChevron()
        }
        .padding(.horizontal, 16)
        .frame(minHeight: 56)
        .contentShape(Rectangle())
    }

    @ViewBuilder private var valueText: some View {
        if let value {
            value
                .font(.seira(15))
                .foregroundStyle(Color.seiraInk2)
        }
    }
}

/// A value in a `List` that the phone shows and only the computer changes.
struct ReadOnlySettingRow: View {
    let title: LocalizedStringKey
    let value: Text

    var body: some View {
        LabeledContent {
            value
        } label: {
            Text(title)
        }
    }
}

struct SettingsMenuRow<Options: View>: View {
    let symbol: String
    let title: LocalizedStringKey
    let value: Text
    @ViewBuilder var options: Options

    var body: some View {
        Menu {
            options
        } label: {
            label
        }
        .buttonStyle(SettingsRowButtonStyle())
    }

    private var label: some View {
        HStack(spacing: 14) {
            SettingsRowIcon(symbol: symbol)
            Text(title)
                .font(.seira(16, .medium))
                .foregroundStyle(Color.seiraInk)
                .frame(maxWidth: .infinity, alignment: .leading)
            value
                .font(.seira(15))
                .foregroundStyle(Color.seiraInk2)
            Image(systemName: "chevron.up.chevron.down")
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(Color.seiraInk3)
                .accessibilityHidden(true)
        }
        .padding(.horizontal, 16)
        .frame(minHeight: 56)
        .contentShape(Rectangle())
    }
}

struct SettingsBackButton: View {
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        Button {
            dismiss()
        } label: {
            SeiraGlyph(icon: .back, size: 22, weight: 2.2)
                .foregroundStyle(Color.seiraInk)
                .frame(width: 44, height: 44)
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .glassCapsule()
        .accessibilityLabel("Back")
    }
}

struct SettingsFooter: View {
    private var version: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
    }

    var body: some View {
        VStack(spacing: 8) {
            SeiraMark(size: 28)
                .accessibilityHidden(true)
            Text(verbatim: "Seira \(version)")
                .font(.seira(13, .regular, relativeTo: .subheadline))
                .foregroundStyle(Color.seiraInk3)
                .monospacedDigit()
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 36)
        .padding(.bottom, 56)
        .accessibilityElement(children: .combine)
    }
}

struct SettingsListChrome: ViewModifier {
    func body(content: Content) -> some View {
        content
            .scrollContentBackground(.hidden)
            .background(SeiraWall())
            .font(.seira(16))
            .tint(Color.seiraInk)
    }
}

extension View {
    func settingsListChrome() -> some View {
        modifier(SettingsListChrome())
    }
}

/// The frame of a pushed page: a round glass Back, the title in the middle, grouped rows on the app's own ground.
struct SeiraPageChrome: ViewModifier {
    func body(content: Content) -> some View {
        content
            .scrollContentBackground(.hidden)
            .background(SeiraWall())
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarBackButtonHidden(true)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) { SettingsBackButton() }
            }
            .toolbarBackground(.hidden, for: .navigationBar)
            .background(SwipeBackBridge())
    }
}

extension View {
    func seiraPageChrome() -> some View { modifier(SeiraPageChrome()) }
}
