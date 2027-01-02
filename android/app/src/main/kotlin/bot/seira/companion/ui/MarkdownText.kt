package bot.seira.companion.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.ClipEntry
import android.content.ClipData
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import bot.seira.companion.R
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraMotion
import bot.seira.companion.ui.theme.SeiraType
import bot.seira.companion.ui.theme.rememberReducedMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.seira.companion.core.Markdown
import bot.seira.companion.core.MarkdownAutolinks
import bot.seira.companion.core.MarkdownBlock

/**
 * Bot replies, rendered — the port of `ios/App/MarkdownText.swift`.
 *
 * `Markdown.blocks` (`:core`) does the splitting; this draws each block and hands
 * the inline run to [InlineMarkdown], which knows emphasis, code spans,
 * spoilers and links. Links are tappable, which is most of why this is worth
 * doing at all — a reply full of sources was otherwise a wall of bracketed URLs.
 *
 * Only bot messages get this. The desktop makes the same split: what you typed is
 * shown as you typed it, because markdown you did not intend is worse than
 * markdown you did. [plainLinkedText] makes only the web addresses in it tappable.
 */
@Composable
fun MarkdownText(
    source: String,
    modifier: Modifier = Modifier,
    /**
     * Draws a caret after the last block. The streaming bubble sets this so the
     * live reply and the settled one are the same view with the same layout — a
     * caret bolted on outside would sit on its own line the moment the reply ends
     * in a list item.
     */
    caret: Boolean = false,
    /**
     * Where a tapped link goes. Null hands every link to the system; a chat
     * supplies this so a bot's desktop path is fetched through the computer
     * instead of handed to a browser that cannot reach it.
     */
    openLink: ((String) -> Unit)? = null,
) {
    val segments = remember(source) { MarkdownTables.split(source) }
    CompositionLocalProvider(LocalLinkOpener provides openLink) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            segments.forEachIndexed { segmentIndex, segment ->
                val lastSegment = segmentIndex == segments.lastIndex
                when (segment) {
                    is MarkdownSegment.Table -> {
                        MarkdownTableView(segment, Modifier.padding(vertical = 6.dp))
                        // The caret still needs a line to sit on after a closing table.
                        if (caret && lastSegment) MarkdownBlockView(MarkdownBlock.Paragraph(""), tail = true)
                    }
                    is MarkdownSegment.Prose -> {
                        val blocks = remember(segment.source) { Markdown.blocks(segment.source) }
                        blocks.forEachIndexed { index, block ->
                            MarkdownBlockView(block, tail = caret && lastSegment && index == blocks.lastIndex)
                        }
                    }
                }
            }
        }
    }
}

/** The opener [MarkdownText] was given, reachable from every block's inline run. */
private val LocalLinkOpener = compositionLocalOf<((String) -> Unit)?> { null }

@Composable
private fun MarkdownBlockView(block: MarkdownBlock, tail: Boolean) {
    val muted = secondaryTint
    when (block) {
        is MarkdownBlock.Paragraph ->
            Text(inline(block.text, tail, muted), style = SeiraType.body, color = Seira.colors.ink, inlineContent = caretContent(), modifier = messageMenuOverLinks())

        is MarkdownBlock.Heading ->
            // Three sizes, not six. A chat bubble is not a document, and an h4
            // that looks exactly like body text is a heading that failed.
            Text(
                text = inline(block.text, tail, muted),
                fontSize = when {
                    block.level <= 1 -> 20.sp
                    block.level == 2 -> 17.sp
                    else -> 15.sp
                },
                lineHeight = 24.sp,
                color = Seira.colors.ink,
                fontWeight = FontWeight.SemiBold,
                inlineContent = caretContent(),
                modifier = messageMenuOverLinks().padding(top = 2.dp),
            )

        is MarkdownBlock.Bullet -> MarkerRow("•", block.indent, block.text, tail, muted)

        is MarkdownBlock.Ordered -> MarkerRow("${block.number}.", block.indent, block.text, tail, muted)

        is MarkdownBlock.Quote ->
            Row(
                modifier = Modifier.height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .background(muted.copy(alpha = 0.4f), RoundedCornerShape(1.5.dp)),
                )
                Text(inline(block.text, tail, muted), style = SeiraType.body, color = muted, inlineContent = caretContent(), modifier = messageMenuOverLinks())
            }

        is MarkdownBlock.Code ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(muted.copy(alpha = 0.14f), RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = block.language.orEmpty(),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                        color = muted,
                        modifier = Modifier.weight(1f),
                    )
                    if (!tail) CodeCopyButton(block.text, muted)
                }
                // Horizontal scroll rather than wrapping: wrapped code is harder
                // to read than code you have to push sideways, and indentation is
                // most of what a snippet is saying.
                // No selection here: the bubble's long press opens the message
                // menu, and "Select text" is where part of a reply is selected.
                Text(
                    text = buildAnnotatedString {
                        append(block.text)
                        appendCaret(tail)
                    },
                    fontSize = 14.sp,
                    fontFamily = FontFamily.Monospace,
                    color = Seira.colors.ink,
                    inlineContent = caretContent(),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                )
            }

        MarkdownBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = 2.dp))
    }
}

@Composable
private fun CodeCopyButton(text: String, tint: Color) {
    val clipboard = LocalClipboard.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    var copied by remember(text) { mutableStateOf(false) }
    var copiedTick by remember(text) { mutableIntStateOf(0) }
    LaunchedEffect(text, copiedTick) {
        if (copiedTick > 0) {
            delay(COPIED_VISIBLE_MS)
            copied = false
        }
    }
    Text(
        text = stringResource(if (copied) R.string.mobile_copied_8e3df45a else R.string.mobile_copy_af74f7c5),
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = tint,
        modifier = Modifier
            .testTag(CODE_COPY_TAG)
            .clickable(role = Role.Button) {
                scope.launch {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(CODE_CLIP_LABEL, text)))
                    haptics.play(HapticCue.SELECT)
                    copied = true
                    copiedTick++
                }
            }
            .minimumInteractiveComponentSize()
            .padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

internal const val CODE_COPY_TAG = "code-copy"
internal const val COPIED_VISIBLE_MS = 2000L
private const val CODE_CLIP_LABEL = "Seira code"

@Composable
private fun MarkerRow(symbol: String, indent: Int, text: String, tail: Boolean, muted: Color) {
    Row(
        modifier = Modifier.padding(start = (indent * 14).dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = symbol,
            style = SeiraType.body,
            color = muted,
            modifier = Modifier.widthIn(min = 16.dp),
        )
        Text(inline(text, tail, muted), style = SeiraType.body, color = Seira.colors.ink, inlineContent = caretContent(), modifier = messageMenuOverLinks())
    }
}

/**
 * One block's inline run. A hidden spoiler's words are left out of the string, so
 * they are neither drawn nor read aloud until it is revealed. [unstyled] is for
 * table cells, which draw no emphasis and no links.
 */
@Composable
internal fun inline(text: String, tail: Boolean, muted: Color, unstyled: Boolean = false): AnnotatedString {
    val linkColor = MaterialTheme.colorScheme.primary
    val opener = LocalLinkOpener.current
    val revealLabel = stringResource(R.string.mobile_reveal_spoiler_68fe8467)
    val hideLabel = stringResource(R.string.mobile_hide_34d8b60f)
    var revealed by remember { mutableStateOf(emptySet<String>()) }
    val spoilerStyle = TextLinkStyles(style = SpanStyle(color = linkColor, background = muted.copy(alpha = 0.14f)))

    fun AnnotatedString.Builder.appendSpan(span: InlineSpan) {
        if (unstyled) {
            append(span.text)
            return
        }
        val style = SpanStyle(
            fontWeight = if (InlineStyle.BOLD in span.styles) FontWeight.Bold else null,
            fontStyle = if (InlineStyle.ITALIC in span.styles) FontStyle.Italic else null,
            fontFamily = if (InlineStyle.CODE in span.styles) FontFamily.Monospace else null,
        )
        // An empty destination is a legal link (`[x]()`), but there is
        // nothing to open — render the label and leave it inert rather than
        // handing the UriHandler a blank URI.
        val url = span.link?.takeIf { it.isNotBlank() && (opener != null || handedToSystemSafely(it)) }
        if (url == null) {
            withStyle(style) { append(span.text) }
        } else {
            withLink(
                LinkAnnotation.Url(
                    url,
                    TextLinkStyles(
                        style = style.copy(
                            color = linkColor,
                            textDecoration = TextDecoration.Underline,
                        ),
                    ),
                    // With an opener the UriHandler is never consulted.
                    linkInteractionListener = opener?.let { open -> LinkInteractionListener { open(url) } },
                ),
            ) { append(span.text) }
        }
    }

    fun AnnotatedString.Builder.appendToggle(label: String, key: String) {
        withLink(
            LinkAnnotation.Clickable(
                tag = SPOILER_TAG,
                styles = spoilerStyle,
                linkInteractionListener = LinkInteractionListener {
                    revealed = if (key in revealed) revealed - key else revealed + key
                },
            ),
        ) { append(label) }
    }

    return buildAnnotatedString {
        val spans = InlineMarkdown.parse(text)
        var index = 0
        while (index < spans.size) {
            val spoiler = spans[index].spoiler
            if (spoiler == null) {
                appendSpan(spans[index])
                index += 1
                continue
            }
            var end = index
            while (end < spans.size && spans[end].spoiler == spoiler) end += 1
            val covered = spans.subList(index, end)
            val key = "$spoiler:${InlineMarkdown.plain(covered)}"
            if (key in revealed) {
                covered.forEach { appendSpan(it) }
                append(" ")
                appendToggle(hideLabel, key)
            } else {
                appendToggle(revealLabel, key)
            }
            index = end
        }
        appendCaret(tail)
    }
}

/** Text as typed, where each web address is an underlined link in the [ink] of the text around it. */
internal fun plainLinkedText(source: String, ink: Color, openLink: ((String) -> Unit)?): AnnotatedString = buildAnnotatedString {
    append(source)
    val styles = TextLinkStyles(style = SpanStyle(color = ink, textDecoration = TextDecoration.Underline))
    for (link in MarkdownAutolinks.plainLinks(source)) {
        addLink(LinkAnnotation.Url(link.url, styles, openLink?.let { open -> LinkInteractionListener { open(link.url) } }), link.start, link.end)
    }
}

private const val SPOILER_TAG = "spoiler"

/**
 * Without an opener every link goes to the system. A desktop path or a `file:`
 * address must never reach it, so those stay plain text.
 */
private fun handedToSystemSafely(url: String): Boolean {
    val scheme = SYSTEM_SCHEME.find(url)?.groupValues?.get(1)?.lowercase() ?: return false
    return scheme != "file"
}

private val SYSTEM_SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]+):")

/** The id the caret's inline content is registered under. */
private const val CARET_ID = "stream-caret"

/** The tag a test finds the caret by. */
internal const val STREAM_CARET_TAG = "stream-caret"
private const val CARET_BLINK = "caret"
private const val CARET_ALPHA = "caret-alpha"

/**
 * A space, then the caret as inline content, so it sits on the last line of the
 * prose off the last glyph instead of on a line of its own.
 */
private fun androidx.compose.ui.text.AnnotatedString.Builder.appendCaret(tail: Boolean) {
    if (!tail) return
    append(" ")
    appendInlineContent(CARET_ID, "|")
}

/**
 * The caret: 8 by 17 in ink, blinking once a second. Where the system removes
 * animations it holds still, a little faint.
 */
@Composable
private fun caretContent(): Map<String, InlineTextContent> {
    val color = Seira.colors.ink
    val reduced = rememberReducedMotion()
    return remember(color, reduced) {
        mapOf(
            CARET_ID to InlineTextContent(
                Placeholder(8.sp, 17.sp, PlaceholderVerticalAlign.TextCenter),
            ) {
                val alpha = if (reduced) {
                    0.7f
                } else {
                    val blink = rememberInfiniteTransition(label = CARET_BLINK)
                    blink.animateFloat(
                        initialValue = 0.7f,
                        targetValue = 0.1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 500, easing = SeiraMotion.Ease),
                            repeatMode = RepeatMode.Reverse,
                        ),
                        label = CARET_ALPHA,
                    ).value
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .testTag(STREAM_CARET_TAG)
                        .graphicsLayer { this.alpha = alpha }
                        .background(color),
                )
            },
        )
    }
}
