package bot.seira.companion.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.seira.companion.R
import bot.seira.companion.core.Message
import bot.seira.companion.ui.TouchTarget
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons

/** The message a person is answering, held until the answer is sent. */
internal data class ReplyTarget(val messageId: String, val author: String, val text: String) {
    val firstLine: String get() = text.trim().lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim()
}

/**
 * A reply travels as ordinary text: a quoted block, a blank line, then the
 * person's own words. The computer needs no extra field for it.
 */
internal object ReplyQuote {
    const val LIMIT = 280

    fun quote(replied: String): String {
        val trimmed = replied.replace("\r\n", "\n").replace('\r', '\n').trim()
        val head = if (trimmed.length > LIMIT) {
            val cut = trimmed.take(LIMIT)
            if (cut.last().isHighSurrogate()) cut.dropLast(1) else cut
        } else {
            trimmed
        }
        return head.split('\n').joinToString("\n") { "> $it" }
    }

    fun wrap(replied: String?, text: String): String {
        if (replied.isNullOrBlank()) return text
        return quote(replied) + "\n\n" + text
    }

    /**
     * What goes out for a typed line: a command stays a bare command, and a
     * reply with no words of its own (attachments only) is the quote alone.
     */
    fun outgoing(replied: String?, text: String): String = when {
        replied.isNullOrBlank() -> text
        text.startsWith("/") -> text
        text.isBlank() -> quote(replied)
        else -> wrap(replied, text)
    }

    /** [text] without the quote of [replied] that [wrap] put at its start. */
    fun unwrap(replied: String, text: String): String {
        val quoted = quote(replied)
        if (text != quoted && !text.startsWith(quoted + "\n")) return text
        return text.removePrefix(quoted).trimStart('\n')
    }
}

/** Set by the chat screen; a row starts a quoting reply through it. Null where a message has no such reply. */
internal val LocalReplyHandler = compositionLocalOf<((Message) -> Unit)?> { null }

/** The quote over a message that answers another one. Null outside a chat's own transcript. */
internal class ReplyQuotes(
    /** The answered message, or null when it is not loaded. */
    val original: (messageId: String) -> ReplyTarget?,
    /** Goes to the answered message, or to its thread when the room does not show it. */
    val open: (messageId: String) -> Unit,
)

internal val LocalReplyQuotes = compositionLocalOf<ReplyQuotes?> { null }

internal const val MESSAGE_QUOTE_TAG = "message-quote"

@Composable
internal fun MessageQuote(target: ReplyTarget, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Seira.colors
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .widthIn(max = 300.dp)
            .clip(shape)
            .border(1.dp, colors.hairline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag(MESSAGE_QUOTE_TAG),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = target.author,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.accentText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = target.firstLine,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = colors.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal const val REPLY_STRIP_TAG = "reply-strip"
internal const val REPLY_STRIP_CLOSE_TAG = "reply-strip-close"

@Composable
internal fun ReplyStrip(target: ReplyTarget, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Seira.colors
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.s1, shape)
            .border(1.dp, colors.hairline, shape)
            .padding(start = 12.dp)
            .testTag(REPLY_STRIP_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                text = stringResource(R.string.chat2_reply_to, target.author),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.accentText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = target.firstLine,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = colors.ink2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TouchTarget(
            onClick = onClose,
            contentDescription = stringResource(R.string.chat2_reply_cancel),
            modifier = Modifier.testTag(REPLY_STRIP_CLOSE_TAG),
        ) {
            Icon(SeiraIcons.X, contentDescription = null, tint = colors.ink3, modifier = Modifier.size(18.dp))
        }
    }
}
