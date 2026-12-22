package bot.seira.companion.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.seira.companion.R
import bot.seira.companion.core.Message
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons

/** The rules of room threads, shared by the room transcript and the thread view. */
internal object RoomThreadRules {
    private val THREAD_LINE_KINDS = setOf(Message.Kind.TEXT, Message.Kind.WIDGET, Message.Kind.APP)

    /** Thread replies on the loaded page, per root: a reply that arrives after the page loaded counts at once. */
    fun loadedReplies(messages: List<Message>): Map<String, Int> {
        val counts = HashMap<String, Int>()
        for (message in messages) {
            val root = message.threadRootId ?: continue
            // The same lines the thread view lists, so the pill and the view agree.
            if (message.kind !in THREAD_LINE_KINDS) continue
            counts[root] = (counts[root] ?: 0) + 1
        }
        return counts
    }

    /** The number on a message's reply pill. The pill shows only above 0. */
    fun pillCount(message: Message, loaded: Map<String, Int>): Int =
        maxOf(message.replyCount ?: 0, loaded[message.id] ?: 0)

    /** The room shows a thread reply only when the person also sent it to the room. */
    fun shownInRoom(message: Message): Boolean = message.threadRootId == null || message.alsoInRoom == true

    /** A line a thread can start from or continue: a kind the computer accepts, with words. */
    fun canReplyInThread(message: Message): Boolean =
        message.kind in THREAD_LINE_KINDS && !message.text.isNullOrBlank()

    /** The thread "Reply in thread" opens: the thread the line is in, or its own. */
    fun rootId(message: Message): String = message.threadRootId ?: message.id

    /**
     * The thread a plain "Reply" to this line joins: the thread it is in, or its own once it has
     * replies. Null keeps the reply in the room.
     */
    fun replyRootId(message: Message, loaded: Map<String, Int>): String? =
        message.threadRootId ?: message.id.takeIf { pillCount(message, loaded) > 0 }

    data class Lines(val root: Message?, val replies: List<Message>)

    /** The thread's first message and its replies, in the order they were said. Only loaded lines count. */
    fun lines(messages: List<Message>, rootId: String): Lines = Lines(
        root = messages.firstOrNull { it.id == rootId },
        replies = messages.filter { it.threadRootId == rootId && it.kind in THREAD_LINE_KINDS },
    )
}

/** What a room row needs to draw its reply pill and open its thread. Null outside a room transcript. */
internal class RoomThreadPills(
    val loaded: Map<String, Int>,
    val open: (rootId: String) -> Unit,
    /** Opens a thread with the keyboard in its reply box. Null in a bot-to-bot room, which starts no threads. */
    val reply: ((rootId: String) -> Unit)?,
)

internal val LocalRoomThreadPills = compositionLocalOf<RoomThreadPills?> { null }

internal const val ROOM_THREAD_PILL_TAG = "room-thread-pill"
internal const val ROOM_THREAD_COPY_TAG = "room-thread-copy"

@Composable
internal fun RoomThreadPill(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Seira.colors
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .clip(shape)
            .background(colors.s1, shape)
            .border(1.dp, colors.hairline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .testTag(ROOM_THREAD_PILL_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(SeiraIcons.MessageCircle, contentDescription = null, tint = colors.accentText, modifier = Modifier.size(14.dp))
        Text(
            text = pluralStringResource(R.plurals.room_thread_replies, count, count),
            fontSize = 13.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.accentText,
        )
    }
}

/** Under a thread reply that was also sent to the room: the way back to its thread. */
@Composable
internal fun RoomThreadCopyLink(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Seira.colors
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 28.dp)
            .padding(horizontal = 4.dp)
            .testTag(ROOM_THREAD_COPY_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(ChatIcons.CornerDownRight, contentDescription = null, tint = colors.ink2, modifier = Modifier.size(14.dp))
        Text(
            text = stringResource(R.string.room_thread_replied_in_thread),
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = colors.ink2,
        )
    }
}
