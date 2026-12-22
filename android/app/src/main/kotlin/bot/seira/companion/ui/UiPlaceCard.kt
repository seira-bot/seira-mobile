package bot.seira.companion.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.Bot
import bot.seira.companion.core.Chat
import bot.seira.companion.core.Message
import bot.seira.companion.ui.profile.ProfileTab
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.theme.SeiraType

internal const val UI_PLACE_CARD_TAG = "ui-place-card"
internal const val UI_PLACE_OPEN_TAG = "ui-place-open"

/** Opens a screen of this app from a place card. Null where the transcript has no navigation: the card has no button. */
internal val LocalUiPlaceOpener = compositionLocalOf<((Destination) -> Unit)?> { null }

/** The words of a place card. [steps] are the clicks in the desktop and web app. */
internal data class UiPlaceCopy(val title: String, val position: String? = null, val steps: List<String> = emptyList())

internal object UiPlaceRules {
    private const val SETTINGS_PREFIX = "Settings → "
    private const val CLICKS = ". Clicks: "

    fun drawsCard(message: Message): Boolean =
        message.role == Message.Role.BOT && message.uiPlace != null && !message.text.isNullOrBlank()

    /**
     * The server writes one of two fixed forms, "Settings → AI." or "Board: sidebar, a row under Inbox. Clicks: A → B.".
     * Any other text stays as it came.
     */
    fun copy(text: String): UiPlaceCopy {
        val raw = text.trim()
        if (raw.startsWith(SETTINGS_PREFIX)) return UiPlaceCopy(raw.removeSuffix("."))
        val clicks = raw.lastIndexOf(CLICKS)
        val label = raw.indexOf(": ")
        if (label <= 0 || clicks <= label) return UiPlaceCopy(raw)
        return UiPlaceCopy(
            title = raw.substring(0, label),
            position = raw.substring(label + 2, clicks),
            steps = raw.substring(clicks + CLICKS.length).removeSuffix(".").split(" → "),
        )
    }

    /**
     * The screen of this app for a place id, or null when this app has none, this pairing may not open it, or the id is
     * unknown. [botId] is the bot of the open chat, null in a room.
     */
    fun destination(id: String?, botId: String?, canAdminister: Boolean, advancedMode: Boolean): Destination? = when (id) {
        "sidebar.search" -> Destination.Search
        "sidebar.automations", "automations.page", "automations.list" -> Destination.Routines
        "automations.calendar" -> Destination.Calendar
        "sidebar.apps", "apps.panel", "apps.connected" -> Destination.ConnectedApps.takeIf { canAdminister }
        "sidebar.published-apps" -> Destination.PublishedApps.takeIf { advancedMode }
        "sidebar.settings", "page:appearance", "light-dark", "text-size", "language", "notifications" -> Destination.Settings
        "chat.bot-name", "panel.tab-activity" -> profile(botId, ProfileTab.ACTIVITY)
        "panel.settings" -> profile(botId, ProfileTab.SETTINGS)
        "panel.tab-library" -> profile(botId, ProfileTab.LIBRARY)
        "panel.tab-computer" -> profile(botId, ProfileTab.COMPUTER)
        "chat.screen" -> botId?.let { Destination.Computer(it) }
        else -> null
    }

    private fun profile(botId: String?, tab: ProfileTab): Destination? = botId?.let { Destination.BotProfile(it, tab.key) }
}

/** A place of the app that a bot pointed at: where it is, and Open when this app has that screen. */
@Composable
internal fun UiPlaceCard(chat: Chat, message: Message, startsRun: Boolean, replyBot: Bot?) {
    val environment = LocalCompanion.current
    val connection by environment.session.connection.collectAsState()
    val advancedMode by environment.chatPreferences.advancedMode.collectAsState()
    val opener = LocalUiPlaceOpener.current
    val colors = Seira.colors
    val copy = remember(message.text) { UiPlaceRules.copy(message.text.orEmpty()) }
    val destination = UiPlaceRules.destination(
        id = message.uiPlace?.id,
        botId = (chat as? Chat.BotChat)?.bot?.id,
        canAdminister = connection?.canAdminister == true,
        advancedMode = advancedMode,
    )
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (startsRun) {
            ReplyHeader(
                bot = replyBot,
                name = message.from?.name ?: replyBot?.name ?: chat.name,
                colorName = message.from?.color ?: replyBot?.color,
                at = message.at,
            )
        }
        Surface(
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().testTag(UI_PLACE_CARD_TAG),
            shape = RoundedCornerShape(16.dp),
            color = colors.tint,
            border = BorderStroke(1.dp, colors.hairline),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        imageVector = SeiraIcons.MapPin,
                        contentDescription = null,
                        tint = colors.ink2,
                        modifier = Modifier.padding(top = 2.dp).size(18.dp),
                    )
                    Text(copy.title, style = SeiraType.title3, color = colors.ink)
                }
                if (destination != null && opener != null) {
                    Button(
                        onClick = { opener(destination) },
                        modifier = Modifier.testTag(UI_PLACE_OPEN_TAG),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                    ) { Text(stringResource(R.string.mobile_open_cf9b7706)) }
                } else {
                    copy.position?.let { Text(it, style = SeiraType.body, color = colors.ink2) }
                    copy.steps.forEachIndexed { index, step ->
                        Text("${index + 1}. $step", style = SeiraType.body, color = colors.ink)
                    }
                }
            }
        }
    }
}
