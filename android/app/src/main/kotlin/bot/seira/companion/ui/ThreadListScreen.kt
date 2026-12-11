package bot.seira.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.seira.companion.R
import bot.seira.companion.core.ActivityDetail
import bot.seira.companion.core.BotTask
import bot.seira.companion.core.Chat
import bot.seira.companion.core.ChatTarget
import bot.seira.companion.core.CompanionState
import bot.seira.companion.core.displayTitle
import bot.seira.companion.core.listStamp
import bot.seira.companion.core.rosterPreview
import bot.seira.companion.core.target
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraType
import kotlinx.coroutines.launch

/**
 * The full-screen thread list of one bot or room. It sits between Home and the
 * chat, so back goes chat → this list → Home.
 *
 * Rows show the state dot, title, last line, time and one pill. The chips
 * above the rows filter them; each chip counts the rows it opens. A tap opens
 * the thread above the list. The list is re-read from the session on every
 * frame, so a thread that starts working or waits shows at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ThreadListScreen(
    destination: Destination.Threads,
    onBack: () -> Unit,
    onOpenThread: (ChatTarget) -> Unit,
    nowMillis: () -> Long = System::currentTimeMillis,
    retainsDraft: (ownerId: String) -> Boolean = { false },
) {
    val environment = LocalCompanion.current
    val session = environment.session
    val chatDrafts = environment.chatDrafts

    // The chats above this list leave their drafts here (see ChatScreen). When
    // the list itself leaves the stack and nothing of this owner is left, the
    // drafts go with it. A thread picked from the list keeps the list under the
    // chat, so that path keeps them.
    DisposableEffect(destination.ownerId) {
        onDispose {
            if (!retainsDraft(destination.ownerId)) {
                chatDrafts.clearOwner(destination.ownerId)
            }
        }
    }
    val scope = rememberCoroutineScope()
    val state by session.state.collectAsState()

    val chat: Chat? = remember(state, destination) {
        if (destination.isRoom) {
            state.rooms.firstOrNull { it.id == destination.ownerId }?.let(Chat::RoomChat)
        } else {
            state.bots.firstOrNull { it.id == destination.ownerId }?.let(Chat::BotChat)
        }
    }

    var filter by rememberSaveable { mutableStateOf(ThreadFilter.ACTIVE) }
    var managing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .testTag("thread-list"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HeaderBackButton(onBack = onBack)
            if (chat != null) {
                ChatAvatar(chat = chat, size = 36.dp, state = CharacterMood.IDLE, animated = false)
            }
            Text(
                text = chat?.let { stringResource(R.string.mobile_current_name_s_threads_d34c7ce0, it.name) }.orEmpty(),
                style = SeiraType.title3,
                color = Seira.colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (chat != null) {
                ChromeButton(
                    icon = Icons.Filled.MoreVert,
                    contentDescription = stringResource(R.string.mobile_manage_bot_name_s_threads_f3530e9f, chat.name),
                    onClick = { managing = true },
                    size = 36.dp,
                    glyph = 18.dp,
                    modifier = Modifier.testTag("thread-list-manage"),
                )
                ChromeButton(
                    icon = Icons.Filled.Add,
                    contentDescription = stringResource(R.string.mobile_new_thread_02057e28),
                    onClick = {
                        if (busy) return@ChromeButton
                        busy = true
                        error = null
                        scope.launch {
                            val created = createTask(session, chat, null)
                            busy = false
                            if (created == null) {
                                error = session.actionError ?: "Couldn't create this thread. Try again."
                                session.actionError = null
                            } else {
                                onOpenThread(created.target)
                            }
                        }
                    },
                    enabled = !busy && TaskRules.canCreate(chat),
                    size = 36.dp,
                    glyph = 18.dp,
                    modifier = Modifier.testTag("thread-list-new"),
                )
            }
        }

        if (chat == null) {
            Box(modifier = Modifier.fillMaxSize())
            return@Column
        }

        val tasks = remember(chat, state.queuedThreadIds) { TaskRules.tasks(chat) }
        val counts = remember(tasks) { ThreadListRules.counts(tasks) }
        val rows = remember(tasks, filter) { ThreadListRules.filtered(tasks, filter) }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThreadFilter.entries.forEach { option ->
                val label = when (option) {
                    ThreadFilter.ACTIVE -> stringResource(R.string.mobile_active_a733b809)
                    ThreadFilter.WAITING -> stringResource(R.string.threads_filter_waiting)
                    ThreadFilter.DONE -> stringResource(R.string.mobile_done_e9b450d1)
                }
                FilterChip(
                    selected = filter == option,
                    onClick = { filter = option },
                    label = { Text("$label ${counts[option] ?: 0}") },
                    modifier = Modifier.testTag("thread-filter.${option.name.lowercase()}"),
                )
            }
        }

        error?.let {
            Text(
                localizedMobileCopy(it),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }

        if (rows.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().testTag("thread-list-empty"), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.threads_empty), color = secondaryTint, fontSize = 15.sp)
            }
        } else {
            val now = nowMillis()
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(rows, key = { it.threadId }) { task ->
                    ThreadListRow(
                        task = task,
                        preview = state.threadPreview(task.threadId),
                        now = now,
                        onClick = {
                            if (busy) return@ThreadListRow
                            busy = true
                            error = null
                            scope.launch {
                                val selected = switchTask(session, task, chat)
                                busy = false
                                if (selected == null) {
                                    error = session.actionError ?: "Couldn't update this thread. Try again."
                                    session.actionError = null
                                } else {
                                    onOpenThread(selected.target)
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    if (managing && chat != null) {
        TaskSheet(
            chat = chat,
            onDismiss = { managing = false },
            onSelectTask = onOpenThread,
        )
    }
}

/** What the thread last said, in the reader's words; empty until the thread is loaded. */
private fun CompanionState.threadPreview(threadId: String): String =
    rosterPreview(visibleTranscript(threadId), ActivityDetail.HIDDEN)
        .replace('\n', ' ')
        .trim()

@Composable
private fun ThreadListRow(
    task: BotTask,
    preview: String,
    now: Long,
    onClick: () -> Unit,
) {
    val status = ThreadListRules.status(task)
    val pill = when (status) {
        ThreadStatus.WAITING_ON_YOU -> stringResource(R.string.mobile_waiting_on_you_edab5b72)
        ThreadStatus.WORKING -> stringResource(R.string.mobile_thread_working)
        ThreadStatus.FAILED -> stringResource(R.string.thread_status_failed)
        ThreadStatus.NONE -> null
    }
    val tone = when (status) {
        ThreadStatus.WAITING_ON_YOU -> Seira.colors.warning
        ThreadStatus.WORKING -> Seira.colors.accent
        ThreadStatus.FAILED -> Seira.colors.danger
        ThreadStatus.NONE -> Color.Transparent
    }
    val stamp = RelativeStamp.list(task.listStamp, now)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("thread-row.${task.threadId}")
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { if (pill != null) stateDescription = pill }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .testTag("thread-dot.${task.threadId}")
                .background(tone, CircleShape),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = task.displayTitle,
                fontSize = 16.sp,
                fontWeight = if (task.unread == true) FontWeight.SemiBold else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (preview.isNotEmpty()) {
                Text(
                    text = preview,
                    fontSize = 14.sp,
                    color = secondaryTint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (stamp.isNotEmpty()) {
                Text(text = stamp, fontSize = 12.sp, color = secondaryTint)
            }
            if (pill != null) {
                Text(
                    text = pill,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = tone,
                    modifier = Modifier
                        .testTag("thread-pill.${task.threadId}")
                        .background(tone.copy(alpha = 0.14f), RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
}
