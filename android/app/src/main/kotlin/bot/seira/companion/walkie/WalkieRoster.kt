package bot.seira.companion.walkie

import bot.seira.companion.core.ActivityDetail
import bot.seira.companion.core.Bot
import bot.seira.companion.core.Chat
import bot.seira.companion.core.CompanionState
import bot.seira.companion.ui.ChatUpdate
import bot.seira.companion.ui.UpdateKind
import bot.seira.companion.ui.updates

/** A bot and the most urgent thing about it. A null [status] is an idle bot. */
internal data class WalkieBot(val bot: Bot, val status: UpdateKind?, val line: String)

/** Every visible bot, the most urgent first. It folds the Updates list, so both always agree on who needs the person. */
internal fun CompanionState.walkieRoster(detail: ActivityDetail): List<WalkieBot> {
    val byBot = mutableMapOf<String, ChatUpdate>()
    for (update in updates(detail)) (update.chat as? Chat.BotChat)?.let { byBot.putIfAbsent(it.bot.id, update) }
    return bots.filter { it.hidden != true }
        .map { bot ->
            val update = byBot[bot.id]
            WalkieBot(bot, update?.kind, update?.line ?: bot.description.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim())
        }
        .sortedBy { it.status?.ordinal ?: Int.MAX_VALUE }
}
