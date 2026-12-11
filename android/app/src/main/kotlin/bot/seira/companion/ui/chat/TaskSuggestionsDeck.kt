package bot.seira.companion.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.TaskSuggestion
import bot.seira.companion.core.TaskSuggestionAction
import bot.seira.companion.core.TaskSuggestionState
import bot.seira.companion.core.TaskSuggestionsCard
import bot.seira.companion.ui.SwipeSide
import bot.seira.companion.ui.SwipeableCardFrame
import bot.seira.companion.ui.TactileAction
import bot.seira.companion.ui.play
import bot.seira.companion.ui.rememberHaptics
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.theme.SeiraType
import bot.seira.companion.ui.theme.rememberReducedMotion
import bot.seira.companion.ui.theme.seiraTween
import kotlinx.coroutines.launch

/**
 * What the deck shows of a card (seira-bot/seira#602). The server owns each state; the phone only remembers which entries it
 * is changing now and which ones it hid in this view, so it can offer Undo for those.
 */
internal object TaskSuggestionDeckRules {
    /** The open entries, in card order; the first is on top. */
    fun deck(card: TaskSuggestionsCard, busy: Set<String>): List<TaskSuggestion> =
        card.suggestions.filter { it.state == TaskSuggestionState.OPEN && it.id !in busy }

    /** The entries hidden in this view: each gets a "Hidden · Undo" row. An entry hidden elsewhere is not drawn. */
    fun undoable(card: TaskSuggestionsCard, hiddenHere: Set<String>, busy: Set<String>): List<TaskSuggestion> =
        card.suggestions.filter { it.state == TaskSuggestionState.HIDDEN && it.id in hiddenHere && it.id !in busy }

    fun started(card: TaskSuggestionsCard): List<TaskSuggestion> =
        card.suggestions.filter { it.state == TaskSuggestionState.STARTED }

    /** A swipe to the right starts the task; to the left hides it. Both use the same path as the buttons. */
    fun action(side: SwipeSide): TaskSuggestionAction =
        if (side == SwipeSide.ALLOW) TaskSuggestionAction.START else TaskSuggestionAction.HIDE

    /** Whether the line draws anything: a card with only entries hidden elsewhere draws nothing. */
    fun drawsAnything(card: TaskSuggestionsCard, hiddenHere: Set<String>): Boolean =
        card.suggestions.any { it.state != TaskSuggestionState.HIDDEN || it.id in hiddenHere }
}

internal const val TASK_SUGGESTIONS_TAG = "task-suggestions"
internal const val TASK_SUGGESTION_START_TAG = "task-suggestion-start"
internal const val TASK_SUGGESTION_HIDE_TAG = "task-suggestion-hide"
internal const val TASK_SUGGESTION_UNDO_TAG = "task-suggestion-undo"

/**
 * The "Tasks I could help with" card as a deck: the top task can be swiped right to Start or left to Hide, and its
 * buttons do the same. Start sends the title as the person's own line. [act] asks the computer and answers false when the
 * ask failed.
 */
@Composable
internal fun TaskSuggestionsDeck(
    card: TaskSuggestionsCard,
    enabled: Boolean,
    act: suspend (TaskSuggestion, TaskSuggestionAction) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val reduced = rememberReducedMotion()
    val colors = Seira.colors
    var busy by remember { mutableStateOf(emptySet<String>()) }
    var hiddenHere by remember { mutableStateOf(emptySet<String>()) }
    var failed by remember { mutableStateOf(false) }
    var firstKey by remember { mutableStateOf<String?>(null) }

    if (!TaskSuggestionDeckRules.drawsAnything(card, hiddenHere)) return

    fun run(entry: TaskSuggestion, action: TaskSuggestionAction) {
        if (entry.id in busy) return
        failed = false
        busy = busy + entry.id
        scope.launch {
            val done = act(entry, action)
            busy = busy - entry.id
            if (!done) {
                failed = true
                return@launch
            }
            hiddenHere = when (action) {
                TaskSuggestionAction.HIDE -> hiddenHere + entry.id
                TaskSuggestionAction.SHOW -> hiddenHere - entry.id
                TaskSuggestionAction.START -> hiddenHere
            }
        }
    }

    val queue = TaskSuggestionDeckRules.deck(card, busy)
    val top = queue.firstOrNull()
    val startLabel = stringResource(R.string.task_suggestions_start)
    val hideLabel = stringResource(R.string.task_suggestions_hide)

    Column(
        modifier = modifier.widthIn(max = 600.dp).fillMaxWidth().testTag(TASK_SUGGESTIONS_TAG),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = card.intro ?: stringResource(R.string.task_suggestions_title),
            style = SeiraType.headline,
            color = colors.ink,
        )
        if (top != null) {
            val behind = (queue.size - 1).coerceAtMost(MAX_BEHIND)
            Box(modifier = Modifier.fillMaxWidth().padding(bottom = EDGE * behind)) {
                for (depth in behind downTo 1) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .offset(y = EDGE * depth)
                            .padding(horizontal = EDGE_INSET * depth)
                            .background(if (depth == 1) colors.s2 else colors.s3, CARD_SHAPE)
                            .border(1.dp, colors.hairline, CARD_SHAPE),
                    )
                }
                key(top.id) {
                    val rise = remember { Animatable(if (firstKey == null || reduced) 1f else RISE_FROM) }
                    LaunchedEffect(Unit) {
                        firstKey = top.id
                        rise.animateTo(1f, seiraTween(RISE_MILLIS, reduced))
                    }
                    SwipeableCardFrame(
                        enabled = enabled,
                        shape = CARD_SHAPE,
                        onThreshold = { haptics.play(TactileAction.SWIPE_THRESHOLD) },
                        onDecision = { side -> run(top, TaskSuggestionDeckRules.action(side)) },
                        modifier = Modifier.graphicsLayer {
                            scaleX = rise.value
                            scaleY = rise.value
                        },
                        leaves = true,
                        rightLabel = startLabel,
                        leftLabel = hideLabel,
                        rightIcon = SeiraIcons.Play,
                        leftIcon = SeiraIcons.EyeOff,
                    ) {
                        SuggestionCard(
                            entry = top,
                            enabled = enabled,
                            onHide = { run(top, TaskSuggestionAction.HIDE) },
                            onStart = {
                                haptics.play(TactileAction.CHOOSE_APPROVAL)
                                run(top, TaskSuggestionAction.START)
                            },
                        )
                    }
                }
            }
        }
        TaskSuggestionDeckRules.undoable(card, hiddenHere, busy).forEach { entry ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.task_suggestions_hidden_row, entry.title),
                    style = SeiraType.callout,
                    color = colors.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                TextButton(
                    onClick = { run(entry, TaskSuggestionAction.SHOW) },
                    enabled = enabled,
                    modifier = Modifier.testTag(TASK_SUGGESTION_UNDO_TAG),
                ) { Text(stringResource(R.string.task_suggestions_undo)) }
            }
        }
        TaskSuggestionDeckRules.started(card).forEach { entry ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(SeiraIcons.Check, contentDescription = null, tint = colors.success, modifier = Modifier.size(16.dp))
                Text(
                    text = stringResource(R.string.task_suggestions_started_row, entry.title),
                    style = SeiraType.callout,
                    color = colors.ink2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (failed) {
            Text(
                text = stringResource(R.string.task_suggestions_failed),
                style = SeiraType.caption,
                color = colors.danger,
            )
        }
    }
}

@Composable
private fun SuggestionCard(
    entry: TaskSuggestion,
    enabled: Boolean,
    onHide: () -> Unit,
    onStart: () -> Unit,
) {
    val colors = Seira.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.s1, CARD_SHAPE)
            .border(1.dp, colors.hairline, CARD_SHAPE)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                modifier = Modifier.size(36.dp).background(colors.accentSoft, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(iconFor(entry.icon), contentDescription = null, tint = colors.accentText, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(text = entry.title, style = SeiraType.headline, color = colors.ink)
                entry.description?.let {
                    Text(
                        text = it,
                        style = SeiraType.callout,
                        color = colors.ink2,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = onHide,
                enabled = enabled,
                modifier = Modifier.testTag(TASK_SUGGESTION_HIDE_TAG),
            ) { Text(stringResource(R.string.task_suggestions_hide)) }
            Button(
                onClick = onStart,
                enabled = enabled,
                colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                modifier = Modifier.testTag(TASK_SUGGESTION_START_TAG),
            ) { Text(stringResource(R.string.task_suggestions_start)) }
        }
    }
}

private fun iconFor(name: String): ImageVector = when (name) {
    "mail" -> SeiraIcons.Inbox
    "calendar" -> SeiraIcons.Calendar
    "document" -> SeiraIcons.File
    "search" -> SeiraIcons.Search
    "chart" -> SeiraIcons.BarChart
    "reminder" -> SeiraIcons.Clock
    "message" -> SeiraIcons.MessageCircle
    "task" -> SeiraIcons.Check
    else -> SeiraIcons.Lightbulb
}

private val CARD_SHAPE = RoundedCornerShape(22.dp)
private val EDGE = 9.dp
private val EDGE_INSET = 10.dp
private const val MAX_BEHIND = 2
private const val RISE_FROM = 0.955f
private const val RISE_MILLIS = 260
