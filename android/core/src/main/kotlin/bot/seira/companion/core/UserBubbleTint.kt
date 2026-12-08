package bot.seira.companion.core

import kotlin.math.pow

/** The two RRGGBB stops of the person's own bubble, top then bottom. */
data class UserBubbleFill(val top: Int, val bottom: Int)

/**
 * The person's own bubbles take the colour of the bot in a one-to-one chat
 * when Advanced mode and the switch are both on, as on the desktop. Rooms and
 * webhook bubbles keep the neutral bubble. The Swift port is `UserBubbleTint`.
 */
object UserBubbleTint {
    const val MIN_CONTRAST = 4.5

    /** The bot's palette name, or null when the bubble stays as it is. */
    fun colorName(
        advancedMode: Boolean,
        botColorOn: Boolean,
        isBotChat: Boolean,
        chatColor: String,
        isWebhook: Boolean,
    ): String? {
        if (!advancedMode || !botColorOn || !isBotChat || isWebhook) return null
        return SeiraLookCatalog.color(chatColor)
    }

    /** The fill for a palette name: dark enough that white text keeps [MIN_CONTRAST]. */
    fun fill(colorName: String): UserBubbleFill {
        val hex = SeiraLookCatalog.colorHex.getValue(SeiraLookCatalog.color(colorName))
        val base = hex.removePrefix("#").toInt(16)
        var permille = 0
        while (permille < MAX_DARKEN && contrastWithWhite(darken(base, permille)) < MIN_CONTRAST) {
            permille += DARKEN_STEP
        }
        val top = darken(base, permille)
        return UserBubbleFill(top = top, bottom = darken(top, BOTTOM_SHADE))
    }

    fun contrastWithWhite(rgb: Int): Double = 1.05 / (luminance(rgb) + 0.05)

    private fun darken(rgb: Int, permille: Int): Int {
        fun channel(shift: Int): Int = (((rgb shr shift) and 0xFF) * (1000 - permille)) / 1000
        return (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun luminance(rgb: Int): Double {
        fun linear(shift: Int): Double {
            val value = ((rgb shr shift) and 0xFF) / 255.0
            return if (value <= 0.03928) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
    }

    private const val DARKEN_STEP = 20
    private const val MAX_DARKEN = 900
    private const val BOTTOM_SHADE = 180
}
