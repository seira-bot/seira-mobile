package bot.seira.companion.ui.home.inbox

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.seira.companion.R
import bot.seira.companion.core.BoardCard
import bot.seira.companion.core.BoardCardState
import bot.seira.companion.core.BoardColumn
import bot.seira.companion.core.BoardMoveOutcome
import bot.seira.companion.core.BoardState
import bot.seira.companion.core.Chat
import bot.seira.companion.core.CompanionState
import bot.seira.companion.ui.BotAvatar
import bot.seira.companion.ui.ChromeButton
import bot.seira.companion.ui.RelativeStamp
import bot.seira.companion.ui.localizedMobileCopy
import bot.seira.companion.ui.profile.ProfileNotice
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons

@StringRes
private fun BoardColumn.label(): Int = when (this) {
    BoardColumn.TODO -> R.string.board_column_todo
    BoardColumn.WORKING -> R.string.board_column_working
    BoardColumn.NEEDS_YOU -> R.string.board_column_needs_you
    BoardColumn.DONE -> R.string.board_column_done
}

@StringRes
private fun BoardCardState.label(): Int = when (this) {
    BoardCardState.QUEUED -> R.string.board_state_queued
    BoardCardState.RUNNING -> R.string.board_state_running
    BoardCardState.WAITING_TEAMMATE -> R.string.board_state_waiting_teammate
    BoardCardState.NEEDS_INPUT -> R.string.board_state_needs_input
    BoardCardState.WAITING_ON_YOU -> R.string.board_state_waiting_on_you
    BoardCardState.FAILED -> R.string.board_state_failed
    BoardCardState.COMPLETED -> R.string.board_state_completed
    BoardCardState.CLOSED -> R.string.board_state_closed
    BoardCardState.OPEN -> R.string.board_state_open
    BoardCardState.SCHEDULED -> R.string.board_state_scheduled
    BoardCardState.UNASSIGNED -> R.string.board_state_unassigned
}

/** A move that failed while its card was in [column]. */
internal data class BoardMoveFailure(val column: BoardColumn, val outcome: BoardMoveOutcome.Failed)

/** The moves the list offers, with the cards on their way and the moves that failed, by card id. */
internal class BoardMoves(
    val moving: Collection<String>,
    val failures: Map<String, BoardMoveFailure>,
    val onMove: (BoardCard, BoardColumn) -> Unit,
)

/** The Board as a list: a problem first, then the four columns one under the other. */
internal fun LazyListScope.boardItems(
    board: BoardState,
    state: CompanionState,
    /** The number on Needs you. A thing that needs the person can have no card. */
    needsYou: Int,
    now: Long,
    onRetry: () -> Unit,
    onOpen: (Chat) -> Unit,
    onOpenGoal: (BoardCard) -> Unit,
    /** Null on a computer that does not let a phone move cards. */
    moves: BoardMoves? = null,
) {
    board.problem?.let { problem ->
        item(key = "board-problem") { BoardProblem(problem, onRetry) }
    }
    if (board.cards == null) return
    if (board.isEmpty) {
        item(key = "board-empty") { BoardEmpty() }
        return
    }
    BoardColumn.entries.forEach { column ->
        val cards = board.cardsIn(column)
        val count = if (column == BoardColumn.NEEDS_YOU) needsYou else cards.size
        item(key = "board-column-${column.wire}") { ColumnHeader(column, count, empty = cards.isEmpty() && count == 0) }
        items(cards, key = { "board-card-${it.id}" }) { card ->
            if (card.isGoal) {
                BoardGoalRow(card, board, now, onClick = { onOpenGoal(card) })
            } else {
                BoardCardRow(
                    card = card,
                    state = state,
                    now = now,
                    moves = moves,
                    onClick = card.chat(state)?.let { chat -> { onOpen(chat) } },
                )
            }
        }
    }
}

@Composable
internal fun BoardProblem(problem: BoardState.Problem, onRetry: () -> Unit) {
    when (problem) {
        BoardState.Problem.REFUSED -> ProfileNotice(
            text = stringResource(R.string.board_not_allowed),
            modifier = Modifier.testTag("board-not-allowed"),
            retry = onRetry,
        )
        BoardState.Problem.FAILED -> ProfileNotice(
            text = stringResource(R.string.board_load_failed),
            modifier = Modifier.testTag("board-failed"),
            retry = onRetry,
        )
    }
}

/** One goal: its title, and how far its parts are. */
@Composable
internal fun BoardGoalRow(goal: BoardCard, board: BoardState, now: Long, onClick: () -> Unit) {
    val colors = Seira.colors
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(shape)
            .background(colors.s1)
            .border(1.dp, colors.hairline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("board-card-${goal.id}"),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        CardTitle(goal, now)
        BoardGoalSummary(goal, board)
    }
}

/** "2 of 3 done · 1 needs you". */
@Composable
internal fun BoardGoalSummary(goal: BoardCard, board: BoardState) {
    val colors = Seira.colors
    val progress = board.progressOf(goal)
    val asking = board.needsYouIn(goal.id)
    val parts = mutableListOf(stringResource(R.string.board_goal_done, progress.done, progress.total))
    if (asking > 0) parts += pluralStringResource(R.plurals.board_goal_needs_you, asking, asking)
    // A goal works between two hand-offs too, when every part so far is done.
    if (goal.column == BoardColumn.WORKING && progress.done == progress.total) parts += stringResource(R.string.board_state_running)
    Text(
        text = parts.joinToString(" · "),
        fontSize = 13.sp,
        color = if (asking > 0) colors.accentText else colors.ink3,
        modifier = Modifier.testTag("board-goal-summary-${goal.id}"),
    )
}

@Composable
private fun CardTitle(card: BoardCard, now: Long) {
    val colors = Seira.colors
    val time = localizedMobileCopy(RelativeStamp.list(card.updatedAt, now))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = card.title.ifBlank { stringResource(R.string.board_untitled) },
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (time.isNotEmpty()) {
            Text(text = time, fontSize = 12.sp, color = colors.ink3, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun ColumnHeader(column: BoardColumn, count: Int, empty: Boolean) {
    val colors = Seira.colors
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) { heading() }
                .testTag("board-column-${column.wire}"),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(column.label()),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink3,
            )
            Text(text = count.toString(), fontSize = 13.sp, color = colors.ink3)
        }
        if (empty) {
            Text(text = stringResource(R.string.board_column_empty), fontSize = 13.5.sp, color = colors.ink3)
        }
    }
}

@Composable
private fun BoardEmpty() {
    val colors = Seira.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, colors.hairline, RoundedCornerShape(20.dp))
            .padding(horizontal = 16.dp, vertical = 34.dp)
            .testTag("board-empty"),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.board_empty),
            fontSize = 14.5.sp,
            color = colors.ink2,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun BoardCardRow(
    card: BoardCard,
    state: CompanionState,
    now: Long,
    moves: BoardMoves?,
    /** The text under the state. */
    detail: String? = card.detail,
    onClick: (() -> Unit)?,
) {
    val colors = Seira.colors
    val shape = RoundedCornerShape(16.dp)
    val bot = state.bot(card.botId)
    val closer = card.closerName(state)
    val stateLabel = when {
        closer != null -> stringResource(R.string.board_state_closed_by, closer)
        card.isStuck -> stringResource(R.string.board_state_stuck)
        else -> card.state?.let { stringResource(it.label()) }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(shape)
            .background(colors.s1)
            .border(1.dp, colors.hairline, shape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("board-card-${card.id}"),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        CardTitle(card, now)
        Row(verticalAlignment = Alignment.Bottom) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (bot != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        BotAvatar(bot = bot, size = 18.dp, animated = false)
                        Text(text = bot.name, fontSize = 13.sp, color = colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (stateLabel != null) {
                    Text(
                        text = stateLabel,
                        fontSize = 13.sp,
                        color = when {
                            card.state == BoardCardState.FAILED -> colors.danger
                            card.column == BoardColumn.NEEDS_YOU -> colors.accentText
                            else -> colors.ink3
                        },
                    )
                }
                detail?.let {
                    Text(text = it, fontSize = 13.sp, color = colors.ink2, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                moves?.failures?.get(card.id)?.takeIf { it.column == card.column }?.let { failure ->
                    val reason = failure.outcome.reason?.let { localizedMobileCopy(it) }
                    Text(
                        text = if (reason == null) {
                            stringResource(R.string.board_move_failed)
                        } else {
                            stringResource(R.string.board_move_failed_reason, reason)
                        },
                        fontSize = 13.sp,
                        color = colors.danger,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            val to = card.move
            if (moves != null && to != null) {
                BoardMoveMenu(card, to, enabled = card.id !in moves.moving, onMove = { moves.onMove(card, to) })
            }
        }
    }
}

@Composable
private fun BoardMoveMenu(card: BoardCard, to: BoardColumn, enabled: Boolean, onMove: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val title = card.title.ifBlank { stringResource(R.string.board_untitled) }
    Box {
        ChromeButton(
            icon = SeiraIcons.MoreHorizontal,
            contentDescription = stringResource(R.string.board_move_menu, title),
            onClick = { open = true },
            size = 36.dp,
            glyph = 18.dp,
            enabled = enabled,
            modifier = Modifier.testTag("board-move-${card.id}"),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(
                            when (to) {
                                BoardColumn.WORKING -> R.string.board_move_start
                                BoardColumn.TODO -> R.string.board_move_to_todo
                                else -> R.string.board_move_to_done
                            },
                        ),
                    )
                },
                onClick = {
                    open = false
                    onMove()
                },
            )
        }
    }
}

/** A finished todo loses its result when it goes back to To do, so the person confirms first. */
@Composable
internal fun BoardRedoDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.board_redo_title)) },
        text = { Text(stringResource(R.string.board_redo_text)) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("board-redo-confirm")) {
                Text(stringResource(R.string.board_redo_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.mobile_cancel_77dfd213)) }
        },
    )
}
