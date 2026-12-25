package bot.seira.companion.ui.home.inbox

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import bot.seira.companion.core.BoardCard
import bot.seira.companion.core.BoardColumn
import bot.seira.companion.core.BoardMoveOutcome
import bot.seira.companion.core.Session
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The shortest time between two reads of an open Board. */
private const val BOARD_REREAD_MS = 2_000L

/** Reads the Board and moves its cards, for a screen that shows cards. */
@Stable
internal class BoardActions(private val session: Session, private val scope: CoroutineScope) {
    private val moving = mutableStateListOf<String>()
    private val failures = mutableStateMapOf<String, BoardMoveFailure>()
    private var redoing by mutableStateOf<BoardCard?>(null)

    val moves = BoardMoves(moving, failures) { card, to ->
        if (to == BoardColumn.TODO) redoing = card else move(card, to)
    }

    /**
     * A read that the person asked for ([byPerson]) removes the messages of the moves that failed before it started. Any
     * other read keeps them, because the person may not have seen them.
     */
    suspend fun reload(byPerson: Boolean = false) {
        val failedBefore = failures.toMap()
        if (session.loadBoard() && byPerson) {
            failedBefore.forEach { (id, failure) -> if (failures[id] === failure) failures -= id }
        }
        session.checkBoardMoves()
        session.checkTodos()
    }

    fun retry() {
        scope.launch { reload(byPerson = true) }
    }

    private fun move(card: BoardCard, to: BoardColumn) {
        if (card.id in moving) return
        moving += card.id
        failures -= card.id
        scope.launch {
            try {
                val outcome = session.moveBoardCard(card.id, to)
                if (outcome is BoardMoveOutcome.Failed) failures[card.id] = BoardMoveFailure(card.column, outcome)
            } finally {
                moving -= card.id
            }
        }
    }

    /** Asks before a finished todo loses its result. Draw it on every screen that offers [moves]. */
    @Composable
    fun RedoDialog() {
        val card = redoing ?: return
        BoardRedoDialog(
            onConfirm = {
                redoing = null
                move(card, BoardColumn.TODO)
            },
            onDismiss = { redoing = null },
        )
    }
}

/** The actions for the active computer, and a read of the Board each time the connection goes live or ends. */
@Composable
internal fun rememberBoardActions(session: Session): BoardActions {
    val status by session.status.collectAsState()
    val runtime by session.runtimeEpoch.collectAsState()
    val scope = rememberCoroutineScope()
    val actions = remember(session, runtime) { BoardActions(session, scope) }
    LaunchedEffect(status == Session.Status.Live, runtime) { actions.reload() }
    return actions
}

/** Reads the Board on opening it, and again after work that starts, stops or asks, for as long as it is [open]. */
@Composable
internal fun KeepBoardCurrent(session: Session, actions: BoardActions, open: Boolean) {
    LaunchedEffect(open, actions) {
        if (!open) return@LaunchedEffect
        // The stream carries no Board frame. Work that starts, stops or asks replaces these lists.
        // The first value reads the Board on opening it, and a change during a read starts one more.
        session.state
            .map { it.bots to it.rooms }
            .distinctUntilChanged { old, new -> old.first === new.first && old.second === new.second }
            .conflate()
            .collect {
                actions.reload()
                delay(BOARD_REREAD_MS)
            }
    }
}
