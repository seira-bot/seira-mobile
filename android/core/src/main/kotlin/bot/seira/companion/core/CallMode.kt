package bot.seira.companion.core

/** Why no new Live call can start from this phone now. */
sealed interface CallModeBlock {
    /** This phone is on a call, or is ending one. */
    data object OnThisPhone : CallModeBlock

    /** Another device is on [call]. The computer runs one call at a time. */
    data class Busy(val call: LiveCallState) : CallModeBlock

    /** The computer has no key for Live calls. A phone cannot set one. */
    data object NeedsKey : CallModeBlock
}

/**
 * The Call mode row of the + sheet and the sheet behind it. A phone has Live calls only, so there is nothing to
 * choose: the row says so, and the sheet says why a call cannot start.
 */
object CallModeRules {
    /** Advanced mode, in a chat with one bot, in a build that has calls. */
    fun shows(chat: Chat, advanced: Boolean, callsEnabled: Boolean = true): Boolean =
        advanced && callsEnabled && chat is Chat.BotChat

    /**
     * [canStart] is the answer of the rule that shows the call button. This only finds the reason for a "no", and a
     * missing key, which the button does not know. [configured] is null until the computer has said it.
     */
    fun block(canStart: Boolean, onThisPhone: Boolean, line: LiveCallState?, configured: Boolean?): CallModeBlock? = when {
        onThisPhone -> CallModeBlock.OnThisPhone
        !canStart && line?.isRunning == true -> CallModeBlock.Busy(line)
        configured == false -> CallModeBlock.NeedsKey
        else -> null
    }
}
