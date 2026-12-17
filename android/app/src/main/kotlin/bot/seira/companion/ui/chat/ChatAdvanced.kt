package bot.seira.companion.ui.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.AiUsageRules
import bot.seira.companion.core.Bot
import bot.seira.companion.core.BotTask
import bot.seira.companion.core.Chat
import bot.seira.companion.core.ContextBreakdown
import bot.seira.companion.core.ContextReport
import bot.seira.companion.core.ContextRowId
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.theme.SeiraMotion
import bot.seira.companion.ui.theme.SeiraType
import bot.seira.companion.ui.theme.seiraTween
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

internal enum class ComposerTool { TEACH, GOAL, CONTEXT }

/** How full the conversation's context is. Built only when the computer reported both numbers. */
internal data class ContextMeter(val percent: Int, val tokens: Long, val window: Long)

internal enum class CompactPhase { IDLE, WORKING, DONE, FAILED }

internal object ChatAdvanced {
    private const val TITLE_LIMIT = 80
    private const val DEFAULT_FILE = "conversation"
    private val UNSAFE_FILE_CHARS = Regex("[^\\p{L}\\p{M}\\p{N}]+")

    fun currentTask(bot: Bot): BotTask? = bot.tasks?.firstOrNull { it.threadId == bot.threadId }

    fun contextMeter(task: BotTask?): ContextMeter? {
        val line = AiUsageRules.conversationUsage(task?.usage) ?: return null
        val tokens = line.contextTokens ?: return null
        val window = line.contextWindow ?: return null
        val percent = (tokens * 100.0 / window).roundToInt().coerceIn(0, 100)
        return ContextMeter(percent, tokens, window)
    }

    /**
     * The tool chips above the field. Off, the row is empty, so the composer reads as it did before
     * Advanced mode. [learnAllowed] is the learn gate: Teach stays hidden while it is false.
     */
    fun tools(
        chat: Chat,
        advanced: Boolean,
        learnAllowed: Boolean,
        goalRunning: Boolean,
        context: ContextMeter?,
    ): List<ComposerTool> {
        if (!advanced) return emptyList()
        val isDm = (chat as? Chat.RoomChat)?.room?.dm == true
        return buildList {
            if (learnAllowed) add(ComposerTool.TEACH)
            if (!goalRunning && !isDm) add(ComposerTool.GOAL)
            if (chat is Chat.BotChat && context != null) add(ComposerTool.CONTEXT)
        }
    }

    /** A chip writes its command at the start of the field and keeps what was typed. */
    fun insertion(draft: String, command: String): String =
        if (draft.startsWith(command)) draft else command + draft

    /** A short count for the context line: 850, 1.5k, 12k, 1.2M. */
    fun compactCount(count: Long): String = when {
        count < 1_000 -> count.toString()
        count < 1_000_000 -> scaled(count / 1_000.0, "k")
        else -> scaled(count / 1_000_000.0, "M")
    }

    private fun scaled(value: Double, suffix: String): String =
        if (value >= 10) "${value.roundToInt()}$suffix" else String.format(Locale.ROOT, "%.1f", value).removeSuffix(".0") + suffix

    /** The file a downloaded transcript gets: the thread title as one safe word run, then `.md`. */
    fun markdownFileName(title: String?): String {
        val words = UNSAFE_FILE_CHARS.replace(title.orEmpty().trim(), "-").trim('-').take(TITLE_LIMIT)
        return (words.ifEmpty { DEFAULT_FILE }) + ".md"
    }

    /** The title a rename sends: trimmed and cut to what the computer keeps. */
    fun renameTitle(raw: String): String = raw.trim().take(TITLE_LIMIT)

    fun canSaveRename(raw: String): Boolean = raw.trim().isNotEmpty()

    const val RENAME_LIMIT = TITLE_LIMIT
}

internal const val RENAME_DIALOG_TAG = "chat-rename-dialog"
internal const val RENAME_FIELD_TAG = "chat-rename-field"
internal const val CONTEXT_SHEET_TAG = "chat-context-sheet"
internal const val CONTEXT_METER_TAG = "chat-context-meter"
internal const val CONTEXT_METER_FILL_TAG = "chat-context-meter-fill"
internal const val CONTEXT_COMPACT_TAG = "chat-context-compact"
internal const val CONTEXT_FRESH_TAG = "chat-context-start-fresh"
internal const val CONTEXT_FRESH_CONFIRM_TAG = "chat-context-start-fresh-confirm"
internal const val SESSION_ALLOW_TAG = "approval-allow-session"

@Composable
internal fun RenameThreadDialog(
    title: String,
    saving: Boolean,
    failed: Boolean,
    onTitleChange: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!saving) onCancel() },
        modifier = Modifier.testTag(RENAME_DIALOG_TAG),
        title = { Text(stringResource(R.string.chat3_rename_heading)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (failed) {
                    Text(stringResource(R.string.chat3_rename_failed), color = Seira.colors.danger, style = SeiraType.caption)
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { onTitleChange(it.take(ChatAdvanced.RENAME_LIMIT)) },
                    label = { Text(stringResource(R.string.chat3_rename_label)) },
                    singleLine = true,
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth().testTag(RENAME_FIELD_TAG),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onSave, enabled = !saving && ChatAdvanced.canSaveRename(title)) {
                Text(stringResource(R.string.chat3_rename_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !saving) { Text(stringResource(R.string.chat3_rename_cancel)) }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContextSheet(
    meter: ContextMeter?,
    phase: CompactPhase,
    canCompact: Boolean,
    onCompact: () -> Unit,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    report: ContextReport? = null,
    canStartFresh: Boolean = false,
    freshPending: Boolean = false,
    freshFailed: Boolean = false,
    onStartFresh: () -> Unit = {},
) {
    val colors = Seira.colors
    var confirmFresh by remember(report, canStartFresh) { mutableStateOf(false) }
    val idle = !freshPending && phase != CompactPhase.WORKING && phase != CompactPhase.DONE
    val fill = animateFloatAsState(
        targetValue = (meter?.percent ?: 0) / 100f,
        animationSpec = seiraTween(SeiraMotion.SHEET),
        label = "context-fill",
    )
    val percentLabel = meter?.let { stringResource(R.string.chat3_context_bar_a11y, it.percent) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.sheet,
        shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp),
        tonalElevation = 0.dp,
        modifier = Modifier.testTag(CONTEXT_SHEET_TAG),
    ) {
        Column(
            modifier = Modifier.navigationBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.chat3_context_title), style = SeiraType.headline, color = colors.ink)
                if (meter != null) Text("${meter.percent}%", style = SeiraType.headline, color = colors.ink)
            }
            if (meter != null && percentLabel != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .background(colors.control, CircleShape)
                        .testTag(CONTEXT_METER_TAG)
                        .semantics(mergeDescendants = true) { contentDescription = percentLabel },
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fill.value.coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .background(colors.primary, CircleShape)
                            .testTag(CONTEXT_METER_FILL_TAG),
                    )
                }
                Text(
                    stringResource(
                        R.string.chat3_context_usage,
                        ChatAdvanced.compactCount(meter.tokens),
                        ChatAdvanced.compactCount(meter.window),
                    ),
                    style = SeiraType.caption,
                    color = colors.ink3,
                )
                report?.breakdown?.let { ContextRows(it) }
            }
            val enabled = canCompact && idle
            ChatSheetRow(
                icon = ChatIcons.Layers,
                title = stringResource(R.string.chat3_context_compact),
                subtitle = when (phase) {
                    CompactPhase.WORKING -> stringResource(R.string.chat3_context_compacting)
                    CompactPhase.DONE -> stringResource(R.string.chat3_context_compacted)
                    CompactPhase.FAILED -> stringResource(R.string.chat3_context_failed)
                    CompactPhase.IDLE -> when {
                        busy -> stringResource(R.string.chat3_context_wait)
                        canCompact -> stringResource(R.string.chat3_context_compact_sub)
                        else -> null
                    }
                },
                tag = CONTEXT_COMPACT_TAG,
                enabled = enabled,
                onClick = onCompact,
            )
            if (report != null) {
                ChatSheetRow(
                    icon = SeiraIcons.PenSquare,
                    title = stringResource(R.string.chat3_context_fresh),
                    subtitle = null,
                    tag = CONTEXT_FRESH_TAG,
                    enabled = canStartFresh && idle,
                    onClick = { confirmFresh = true },
                )
                if (freshPending) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                if (freshFailed) {
                    Text(
                        stringResource(R.string.mobile_something_went_wrong_8d886c0b),
                        style = SeiraType.caption,
                        color = colors.danger,
                    )
                }
            }
        }
    }
    if (confirmFresh && canStartFresh && idle && report != null) {
        AlertDialog(
            onDismissRequest = { confirmFresh = false },
            title = { Text(stringResource(R.string.chat3_context_fresh)) },
            text = { Text(stringResource(R.string.chat3_context_fresh_hint)) },
            confirmButton = {
                TextButton(
                    modifier = Modifier.testTag(CONTEXT_FRESH_CONFIRM_TAG),
                    onClick = {
                        confirmFresh = false
                        onStartFresh()
                    },
                ) { Text(stringResource(R.string.chat3_context_fresh), color = colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmFresh = false }) { Text(stringResource(R.string.bot_action_cancel)) }
            },
        )
    }
}

@Composable
private fun ContextRows(breakdown: ContextBreakdown) {
    val rows = remember(breakdown) { breakdown.rows }
    val colors = Seira.colors
    val numbers = remember(Locale.getDefault()) { NumberFormat.getNumberInstance() }
    for (row in rows) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(row.id.label()), modifier = Modifier.weight(1f), style = SeiraType.caption, color = colors.ink)
            Text(
                "${numbers.format(row.tokens)} · ${numbers.format(row.percent)}%",
                style = SeiraType.caption,
                color = colors.ink3,
            )
        }
    }
    if (breakdown.autoCompact == true) {
        Text(stringResource(R.string.chat3_context_provider), style = SeiraType.caption, color = colors.ink3)
    }
}

private fun ContextRowId.label(): Int = when (this) {
    ContextRowId.SYSTEM_PROMPT -> R.string.chat3_context_system_prompt
    ContextRowId.MEMORY_FILES -> R.string.chat3_context_memory_files
    ContextRowId.TOOLS -> R.string.chat3_context_tools
    ContextRowId.SKILLS -> R.string.chat3_context_skills
    ContextRowId.TOOL_CALLS -> R.string.chat3_context_tool_calls
    ContextRowId.MESSAGES -> R.string.chat3_context_messages
    ContextRowId.OTHER -> R.string.chat3_context_other
    ContextRowId.RESERVED -> R.string.chat3_context_reserved
    ContextRowId.FREE -> R.string.chat3_context_free
}
