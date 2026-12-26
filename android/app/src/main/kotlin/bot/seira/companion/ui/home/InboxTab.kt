package bot.seira.companion.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.seira.companion.R
import bot.seira.companion.core.AnsweredAsk
import bot.seira.companion.core.AnsweredAsksResult
import bot.seira.companion.core.AskResult
import bot.seira.companion.core.BriefingRules
import bot.seira.companion.core.BriefingView
import bot.seira.companion.core.Routine
import bot.seira.companion.core.RoutineRun
import bot.seira.companion.core.Session
import bot.seira.companion.core.Todos
import bot.seira.companion.core.needsYou
import bot.seira.companion.ui.ChromeButton
import bot.seira.companion.ui.CompanionNavigator
import bot.seira.companion.ui.Destination
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.RelativeStamp
import bot.seira.companion.ui.home.inbox.BoardCardRow
import bot.seira.companion.ui.home.inbox.BoardGoalRow
import bot.seira.companion.ui.home.inbox.DecisionDeck
import bot.seira.companion.ui.home.inbox.InboxDeck
import bot.seira.companion.ui.home.inbox.InboxNews
import bot.seira.companion.ui.home.inbox.KeepBoardCurrent
import bot.seira.companion.ui.home.inbox.NewTodoSheet
import bot.seira.companion.ui.home.inbox.NewsItem
import bot.seira.companion.ui.home.inbox.TitleSegment
import bot.seira.companion.ui.home.inbox.boardItems
import bot.seira.companion.ui.home.inbox.rememberBoardActions
import bot.seira.companion.ui.decisions
import bot.seira.companion.ui.localizedMobileCopy
import bot.seira.companion.ui.localizedUpdateLine
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.updates
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val CLOSED_NOTICE_MILLIS = 6_000L

/** The Inbox tab: what waits for your answer, then the news. Next to it, the Board, when the computer has one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InboxTab(navigator: CompanionNavigator) {
    val colors = Seira.colors
    val environment = LocalCompanion.current
    val session = environment.session
    val state by session.state.collectAsState()
    val activityDetail by environment.chatPreferences.activityDetail.collectAsState()
    val scope = rememberCoroutineScope()
    val briefing by (environment.briefing?.view ?: remember { kotlinx.coroutines.flow.MutableStateFlow<BriefingView?>(null) })
        .collectAsState()

    var routines by remember { mutableStateOf<List<Routine>>(emptyList()) }
    var runs by remember { mutableStateOf<List<RoutineRun>>(emptyList()) }
    var refreshing by remember { mutableStateOf(false) }
    val retrying = remember { mutableStateListOf<String>() }

    suspend fun reload() {
        val loaded = session.loadRoutines()
        routines = loaded.routines
        runs = loaded.runs
    }
    LaunchedEffect(Unit) { reload() }

    val board by session.board.collectAsState()
    val movesOffered by session.boardMovesOffered.collectAsState()
    val status by session.status.collectAsState()
    val runtime by session.runtimeEpoch.collectAsState()
    val onBoard = navigator.boardOpen && board.isOffered
    val todosOffered by session.todosOffered.collectAsState()
    val hasTodoBot = remember(state.bots) { Todos.bots(state.bots).isNotEmpty() }
    var addingTodo by rememberSaveable(runtime) { mutableStateOf(false) }
    val boardActions = rememberBoardActions(session)
    KeepBoardCurrent(session, boardActions, open = onBoard)

    val updates = remember(state, activityDetail) { state.updates(activityDetail) }
    val decisions = remember(state, updates) { state.decisions(updates) }
    // The computer had already closed the request that the person answered.
    var closedNotice by remember(runtime) { mutableStateOf(false) }
    LaunchedEffect(closedNotice) {
        if (closedNotice) {
            delay(CLOSED_NOTICE_MILLIS)
            closedNotice = false
        }
    }
    LaunchedEffect(decisions) {
        val open = decisions.mapTo(HashSet(), InboxDeck::key)
        val later = navigator.laterAsks.filter { it in open }
        if (status == Session.Status.Live && later != navigator.laterAsks) navigator.laterAsks = later
    }
    var decided by remember(runtime) { mutableStateOf<List<AnsweredAsk>>(emptyList()) }

    suspend fun reloadDecided() {
        when (val result = session.loadAnsweredAsks()) {
            is AnsweredAsksResult.Loaded -> decided = result.items
            AnsweredAsksResult.Unavailable -> decided = emptyList()
            AnsweredAsksResult.Failed -> Unit
        }
    }
    // An ask that leaves the deck was answered, so the list is read again.
    LaunchedEffect(status == Session.Status.Live, runtime, decisions.map(InboxDeck::key)) { reloadDecided() }
    val needsYou = remember(state, board) { state.needsYou(board) }
    val news = remember(updates, routines, runs, board) {
        InboxNews.build(updates, routines, runs, System.currentTimeMillis(), onBoard = board.cards.orEmpty())
    }
    val now = remember(news, board) { System.currentTimeMillis() }

    boardActions.RedoDialog()
    if (addingTodo) {
        NewTodoSheet(
            onDismiss = {
                addingTodo = false
                session.forgetTodoAdd()
            },
        )
    }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            scope.launch {
                refreshing = true
                boardActions.reload(byPerson = true)
                if (!onBoard) {
                    session.loadOpenAsks()
                    reload()
                    reloadDecided()
                }
                refreshing = false
            }
        },
        modifier = Modifier
            .fillMaxSize()
            .testTag("inbox-tab"),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "title") {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        TitleSegment(
                            label = stringResource(R.string.shell_tab_inbox),
                            selected = !onBoard,
                            onClick = { navigator.showBoard(false) }.takeIf { board.isOffered },
                            tag = "inbox-title",
                        )
                        if (board.isOffered) {
                            TitleSegment(
                                label = stringResource(R.string.board_title),
                                selected = onBoard,
                                onClick = { navigator.showBoard(true) },
                                tag = "inbox-segment-board",
                            )
                        }
                    }
                    if (onBoard && todosOffered && hasTodoBot) {
                        ChromeButton(
                            icon = SeiraIcons.Plus,
                            contentDescription = stringResource(R.string.board_todo_add),
                            onClick = {
                                session.forgetTodoAdd()
                                addingTodo = true
                            },
                            modifier = Modifier.testTag("board-todo-add"),
                        )
                    }
                }
            }

            if (onBoard) {
                boardItems(
                    board = board,
                    state = state,
                    needsYou = needsYou.count,
                    now = now,
                    onRetry = boardActions::retry,
                    onOpen = navigator::open,
                    onOpenGoal = { navigator.push(Destination.BoardGoal(it.id)) },
                    moves = boardActions.moves.takeIf { movesOffered },
                )
                return@LazyColumn
            }

            if (BriefingRules.showsEntry(briefing)) {
                item(key = "briefing-entry") {
                    BriefingEntry(count = briefing?.cards?.size ?: 0, onClick = { navigator.push(Destination.Briefing) })
                }
            }

            item(key = "decisions-header") {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    SectionLabel(
                        stringResource(if (needsYou.cards.isEmpty()) R.string.inbox_needs_decision else R.string.board_column_needs_you),
                    )
                    if (needsYou.count > 1) {
                        Text(
                            text = needsYou.count.toString(),
                            fontSize = 13.sp,
                            color = colors.ink3,
                            modifier = Modifier.testTag("inbox-needs-you-count"),
                        )
                    }
                }
            }

            if (needsYou.count == 0 && state.answered) {
                item(key = "empty") { InboxEmpty() }
            }

            if (decisions.isNotEmpty()) {
                item(key = "decisions-deck") {
                    DecisionDeck(
                        decisions = decisions,
                        later = navigator.laterAsks,
                        onLater = { navigator.laterAsks = it },
                        onAnswer = { update, card, choice ->
                            val result = if (card.questions.isEmpty()) {
                                session.submit(update.chat, card, choice, quietly = true)
                            } else {
                                session.submit(
                                    threadId = update.chat.threadId,
                                    requestId = card.requestId.orEmpty(),
                                    choice = choice,
                                    isPermission = false,
                                    quietly = true,
                                )
                            }
                            result.also { closedNotice = it is AskResult.Taken && it.closed }
                        },
                        onOpenChat = { update ->
                            navigator.open(update.chat)
                            update.messageId?.let { session.focusAsk(update.chat, it) }
                        },
                    )
                }
            }
            if (closedNotice) {
                item(key = "decision-closed") {
                    Text(
                        text = stringResource(R.string.inbox_already_closed),
                        fontSize = 13.sp,
                        color = colors.ink2,
                        modifier = Modifier
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag("decision-closed"),
                    )
                }
            }

            items(needsYou.cards, key = { "needs-you-${it.id}" }) { card ->
                if (card.isGoal) {
                    BoardGoalRow(card, board, now, onClick = { navigator.push(Destination.BoardGoal(card.id)) })
                } else {
                    BoardCardRow(
                        card = card,
                        state = state,
                        now = now,
                        moves = boardActions.moves.takeIf { movesOffered },
                        onClick = card.chat(state)?.let { chat -> { navigator.open(chat) } },
                    )
                }
            }

            if (decided.isNotEmpty()) {
                item(key = "decided-header") {
                    SectionLabel(stringResource(R.string.inbox_decided), modifier = Modifier.padding(top = 6.dp))
                }
                items(decided, key = { "decided-${it.id}" }) { ask ->
                    DecidedRow(ask, botName = state.bot(ask.botId)?.name)
                }
            }

            if (news.isNotEmpty()) {
                item(key = "news-header") {
                    SectionLabel(stringResource(R.string.inbox_news), modifier = Modifier.padding(top = 6.dp))
                }
            }

            items(news, key = { it.id }) { item ->
                when (item) {
                    is NewsItem.Finished -> NewsRow(
                        dot = colors.success,
                        title = stringResource(R.string.inbox_news_finished, item.update.chat.name),
                        detail = item.update.line.trim().takeIf { it.isNotEmpty() }?.let { localizedUpdateLine(it) },
                        time = item.at?.let { localizedMobileCopy(RelativeStamp.list(it, now)) },
                        onClick = { navigator.open(item.update.chat) },
                    )
                    is NewsItem.RoutineProblem -> NewsRow(
                        dot = colors.danger,
                        title = stringResource(R.string.inbox_news_routine_failed, item.routine.name),
                        detail = null,
                        time = item.at?.let { localizedMobileCopy(RelativeStamp.list(it, now)) },
                        enabled = item.run.id !in retrying,
                        onClick = {
                            retrying += item.run.id
                            scope.launch {
                                session.runRoutine(item.routine)
                                reload()
                                retrying -= item.run.id
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun BriefingEntry(count: Int, onClick: () -> Unit) {
    val colors = Seira.colors
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .background(colors.tint, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("briefing-entry"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.briefing_title),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
            )
            Text(
                text = stringResource(R.string.briefing_entry_text),
                fontSize = 13.sp,
                color = colors.ink2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(text = count.toString(), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = colors.ink3)
    }
}

@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        color = Seira.colors.ink3,
        modifier = modifier.semantics { heading() },
    )
}

@Composable
private fun InboxEmpty() {
    val colors = Seira.colors
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, colors.hairline, shape)
            .padding(horizontal = 10.dp, vertical = 26.dp)
            .testTag("inbox-empty"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(R.string.inbox_empty_title),
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.ink,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.inbox_empty_body),
            fontSize = 13.5.sp,
            color = colors.ink2,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun DecidedRow(ask: AnsweredAsk, botName: String?) {
    val colors = Seira.colors
    val answer = if (ask.answer == "answer") {
        ask.text.orEmpty()
    } else {
        val verdict = stringResource(
            if (ask.answer == "allow") R.string.inbox_decided_allowed else R.string.inbox_decided_denied,
        )
        listOfNotNull(verdict, ask.tool).joinToString(" · ")
    }
    val by = ask.answeredBy?.name?.let { stringResource(R.string.inbox_decided_by, it) }
    val who = listOfNotNull(botName, by).joinToString(" · ")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .testTag("decided-row"),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = ask.title,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium,
            color = colors.ink,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Text(text = answer, fontSize = 13.sp, color = colors.ink2, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (who.isNotEmpty()) {
            Text(text = who, fontSize = 12.sp, color = colors.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun NewsRow(
    dot: androidx.compose.ui.graphics.Color,
    title: String,
    detail: String?,
    time: String?,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val colors = Seira.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 8.dp)
                .size(9.dp)
                .background(dot, CircleShape),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = title,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) colors.ink else colors.ink3,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) {
                Text(
                    text = detail,
                    fontSize = 13.sp,
                    color = colors.ink2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!time.isNullOrEmpty()) {
            Text(text = time, fontSize = 12.sp, color = colors.ink3, modifier = Modifier.padding(top = 2.dp))
        }
    }
}
