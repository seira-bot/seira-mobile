package bot.seira.companion.ui.home.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.seira.companion.R
import bot.seira.companion.core.SavedChat
import bot.seira.companion.core.SavedCopy
import bot.seira.companion.core.SavedMessage
import bot.seira.companion.core.SavedRow
import bot.seira.companion.core.SavedRowStatus
import bot.seira.companion.ui.BotPalette
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraType

/** The chat list of [copy] until the computer answers. Only the row of the saved chat opens; no row acts on anything. */
internal fun LazyListScope.savedChats(copy: SavedCopy, syncing: Boolean, startPadding: Dp, onOpenChat: () -> Unit) {
    if (syncing) {
        item(key = "saved-syncing") {
            Text(
                text = stringResource(R.string.home2_syncing),
                style = SeiraType.callout,
                color = Seira.colors.ink3,
                modifier = Modifier.padding(horizontal = startPadding, vertical = 6.dp).testTag("saved-syncing"),
            )
        }
    }
    copy.sections.forEachIndexed { index, section ->
        section.name?.let { name ->
            item(key = "saved-section-$index") {
                Text(
                    text = name,
                    style = SeiraType.headline,
                    color = Seira.colors.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(start = startPadding, end = 16.dp, top = 12.dp, bottom = 4.dp)
                        .semantics { heading() },
                )
            }
        }
        items(section.rows, key = { "saved-row-${it.id}" }) { row ->
            SavedChatRow(row, startPadding, onOpen = onOpenChat.takeIf { copy.chat?.ownerId == row.id })
        }
    }
}

@Composable
private fun SavedChatRow(row: SavedRow, startPadding: Dp, onOpen: (() -> Unit)?) {
    val colors = Seira.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onOpen == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onOpen))
            .heightIn(min = 56.dp)
            .padding(start = startPadding, end = 16.dp)
            .testTag("saved-row.${row.id}"),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(36.dp).clip(CircleShape).background(tint(row.color).copy(alpha = 0.18f)),
        ) {
            Text(
                text = initial(row.name),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = row.name,
                style = SeiraType.bodyMedium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val status = when (row.status) {
                SavedRowStatus.WAITING -> stringResource(R.string.home2_waiting)
                SavedRowStatus.WORKING -> stringResource(R.string.home2_working)
                SavedRowStatus.IDLE -> null
            }
            if (status != null) {
                Text(
                    text = status,
                    style = SeiraType.callout,
                    color = if (row.status == SavedRowStatus.WAITING) colors.warningText else colors.ink3,
                )
            }
        }
        if (row.unread) {
            val unread = stringResource(R.string.mobile_unread_07b032b5)
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(colors.accent)
                    .semantics { contentDescription = unread },
            )
        }
    }
}

/** The text of the last open chat. There is no composer: nothing can be sent before the computer answers. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SavedChatSheet(chat: SavedChat, onDismiss: () -> Unit) {
    val colors = Seira.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.sheet,
        tonalElevation = 0.dp,
        modifier = Modifier.testTag("saved-chat"),
    ) {
        Text(
            text = chat.name,
            style = SeiraType.title3,
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 20.dp).semantics { heading() },
        )
        Text(
            text = stringResource(R.string.home2_saved_chat_note),
            style = SeiraType.callout,
            color = colors.ink3,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 8.dp),
        )
        LazyColumn(
            state = rememberLazyListState(initialFirstVisibleItemIndex = (chat.messages.size - 1).coerceAtLeast(0)),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxWidth().testTag("saved-chat-messages"),
        ) {
            items(chat.messages, key = SavedMessage::id) { message ->
                Column {
                    Text(
                        text = if (message.mine) stringResource(R.string.chat2_reply_you) else message.name,
                        style = SeiraType.callout,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink2,
                    )
                    Text(text = message.text, style = SeiraType.body, color = colors.ink)
                }
            }
        }
    }
}

private fun tint(color: String?): Color = Color(color?.let(BotPalette::argb) ?: BotPalette.FALLBACK)

private fun initial(name: String): String =
    name.trim().takeIf { it.isNotEmpty() }?.let { String(Character.toChars(it.codePointAt(0))).uppercase() }.orEmpty()
