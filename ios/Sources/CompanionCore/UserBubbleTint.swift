import Foundation

/// The two RRGGBB stops of the person's own bubble, top then bottom.
public struct UserBubbleFill: Equatable, Sendable {
    public let top: UInt32
    public let bottom: UInt32
}

/// The person's own bubbles take the colour of the bot in a one-to-one chat
/// when Advanced mode and the switch are both on, as on the desktop. Rooms and
/// webhook bubbles keep the neutral bubble. The Kotlin port is `UserBubbleTint`.
public enum UserBubbleTint {
    public static let minContrast = 4.5

    /// The bot's palette name, or nil when the bubble stays as it is.
    public static func colorName(
        advancedMode: Bool,
        botColorOn: Bool,
        isBotChat: Bool,
        chatColor: String,
        isWebhook: Bool
    ) -> String? {
        guard advancedMode, botColorOn, isBotChat, !isWebhook else { return nil }
        return SeiraLookCatalog.color(chatColor)
    }

    /// The fill for a palette name: dark enough that white text keeps `minContrast`.
    public static func fill(colorName: String) -> UserBubbleFill {
        let hex = SeiraLookCatalog.colorHex[SeiraLookCatalog.color(colorName)] ?? "#8E8E93"
        let base = UInt32(hex.dropFirst(), radix: 16) ?? 0x8E8E93
        var permille: UInt32 = 0
        while permille < maxDarken, contrastWithWhite(darken(base, permille)) < minContrast {
            permille += darkenStep
        }
        let top = darken(base, permille)
        return UserBubbleFill(top: top, bottom: darken(top, bottomShade))
    }

    public static func contrastWithWhite(_ rgb: UInt32) -> Double {
        1.05 / (luminance(rgb) + 0.05)
    }

    private static func darken(_ rgb: UInt32, _ permille: UInt32) -> UInt32 {
        func channel(_ shift: UInt32) -> UInt32 { (((rgb >> shift) & 0xFF) * (1000 - permille)) / 1000 }
        return (channel(16) << 16) | (channel(8) << 8) | channel(0)
    }

    private static func luminance(_ rgb: UInt32) -> Double {
        func linear(_ shift: UInt32) -> Double {
            let value = Double((rgb >> shift) & 0xFF) / 255.0
            return value <= 0.03928 ? value / 12.92 : pow((value + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
    }

    private static let darkenStep: UInt32 = 20
    private static let maxDarken: UInt32 = 900
    private static let bottomShade: UInt32 = 180
}

/// What the Appearance page of Settings shows. Advanced mode adds the bot
/// colour switch, the text size and the note about the computer.
public enum AppearanceRow: Equatable, Sendable {
    case theme
    case botColorBubbles
    case textSize
    case computerNote

    public static func rows(advancedMode: Bool) -> [AppearanceRow] {
        advancedMode ? [.theme, .botColorBubbles, .textSize, .computerNote] : [.theme]
    }
}
