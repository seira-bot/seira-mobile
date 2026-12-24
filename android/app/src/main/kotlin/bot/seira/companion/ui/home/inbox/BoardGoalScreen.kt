package bot.seira.companion.ui.home.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.Chat
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.profile.ProfileLoading
import bot.seira.companion.ui.profile.ProfileNotice
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraType

/** One goal of the Board: its parts as rows, the ones that need the person first. */
@Composable
internal fun BoardGoalScreen(cardId: String, onBack: () -> Unit, onOpenChat: (Chat) -> Unit) {
    val colors = Seira.colors
    val session = LocalCompanion.current.session
    val state by session.state.collectAsState()
    val board by session.board.collectAsState()
    val movesOffered by session.boardMovesOffered.collectAsState()
    val actions = rememberBoardActions(session)
    KeepBoardCurrent(session, actions, open = true)
    actions.RedoDialog()

    val goal = board.goal(cardId)
    val parts = remember(board, cardId) { board.partsOf(cardId) }
    val now = remember(board) { System.currentTimeMillis() }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.app)
            .testTag("board-goal-screen"),
    ) {
        PageTopBar(title = stringResource(R.string.board_title), onBack = onBack)
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().navigationBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            board.problem?.let { problem ->
                item(key = "board-problem") { BoardProblem(problem, onRetry = actions::retry) }
            }
            if (goal == null) {
                if (board.cards != null || board.isUnavailable) {
                    item(key = "board-goal-gone") {
                        ProfileNotice(
                            text = stringResource(R.string.board_goal_gone),
                            modifier = Modifier.testTag("board-goal-gone"),
                        )
                    }
                } else if (board.problem == null) {
                    item(key = "board-goal-loading") { ProfileLoading() }
                }
                return@LazyColumn
            }
            item(key = "board-goal-header") {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = goal.title.ifBlank { stringResource(R.string.board_untitled) },
                        style = SeiraType.title2,
                        color = colors.ink,
                        modifier = Modifier.semantics { heading() },
                    )
                    BoardGoalSummary(goal, board)
                }
            }
            items(parts, key = { "board-card-${it.id}" }) { part ->
                BoardCardRow(
                    card = part,
                    state = state,
                    now = now,
                    moves = actions.moves.takeIf { movesOffered },
                    detail = part.words,
                    onClick = part.chat(state)?.let { chat -> { onOpenChat(chat) } },
                )
            }
        }
    }
}
