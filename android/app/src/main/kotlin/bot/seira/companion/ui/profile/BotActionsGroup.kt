package bot.seira.companion.ui.profile

import android.content.ClipData
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.Bot
import bot.seira.companion.core.BotDepartments
import bot.seira.companion.core.ChatTarget
import bot.seira.companion.core.PauseState
import bot.seira.companion.core.Session
import bot.seira.companion.core.isOffSidebar
import bot.seira.companion.ui.HapticCue
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.rememberHaptics
import bot.seira.companion.ui.theme.InkPillButton
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.theme.SeiraType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long an answer stays under the group. */
private const val ANSWER_MILLIS = 2500L

/**
 * "Bot actions": small things to do with one bot, shown in Advanced mode only.
 * Each row changes the screen after the computer answers, never before.
 */
@Composable
internal fun BotActionsGroup(bot: Bot, onOpenChat: (ChatTarget) -> Unit = {}) {
    val environment = LocalCompanion.current
    val advanced by environment.chatPreferences.advancedMode.collectAsState()
    if (!advanced) return

    val session = environment.session
    val state by session.state.collectAsState()
    val colors = Seira.colors
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val clipboard = LocalClipboard.current
    var busy by remember { mutableStateOf(false) }
    var answer by remember { mutableStateOf<String?>(null) }
    var answerFailed by remember { mutableStateOf(false) }
    var answerTick by remember { mutableStateOf(0) }
    var moving by rememberSaveable { mutableStateOf(false) }
    var pause by remember { mutableStateOf<PauseState?>(null) }
    var confirmingDeleteAll by remember { mutableStateOf(false) }
    var archiveAccess by remember(bot.id) { mutableStateOf<Session.AccessBinding?>(null) }
    val canAdminister = session.canAdminister
    val supportedArchiveAccess by session.archiveAccess.collectAsState()

    val supportedDuplicateAccess by session.duplicateAccess.collectAsState()

    LaunchedEffect(canAdminister) {
        if (canAdminister) pause = session.loadPauseState()
    }

    val failed = stringResource(R.string.auto2_failed)
    val changeOnComputer = stringResource(R.string.chat_works_on_forbidden)
    val pinnedDone = stringResource(R.string.auto2_done_pinned)
    val unpinnedDone = stringResource(R.string.auto2_done_unpinned)
    val unreadDone = stringResource(R.string.auto2_done_unread)
    val allReadDone = stringResource(R.string.auto2_done_all_read)
    val movedDone = stringResource(R.string.auto2_done_moved)
    val copiedDone = stringResource(R.string.auto2_done_copied)
    val pausedDone = stringResource(R.string.bot_action_done_paused)
    val resumedDone = stringResource(R.string.bot_action_done_resumed)
    val pausedAllDone = stringResource(R.string.bot_action_done_paused_all)
    val resumedAllDone = stringResource(R.string.bot_action_done_resumed_all)
    val offSidebar = bot.isOffSidebar
    val sidebarDone = stringResource(if (offSidebar) R.string.bot_action_done_shown else R.string.bot_action_done_hidden, bot.name)
    val archivedDone = stringResource(R.string.archive_done, bot.name)

    LaunchedEffect(answerTick) {
        if (answer == null) return@LaunchedEffect
        delay(ANSWER_MILLIS)
        answer = null
    }

    fun say(text: String, isError: Boolean = false) {
        answer = text
        answerFailed = isError
        answerTick++
    }

    fun change(done: String, call: suspend () -> Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            val ok = try {
                call()
            } finally {
                busy = false
            }
            if (ok) {
                haptics.play(HapticCue.SUCCESS)
                say(done)
            } else {
                say(failed)
            }
        }
    }

    fun setPaused(botId: String?, paused: Boolean, done: String) {
        if (busy) return
        busy = true
        scope.launch {
            val next = try {
                session.setPaused(botId, paused)
            } finally {
                busy = false
            }
            if (next != null) {
                pause = next
                haptics.play(HapticCue.SUCCESS)
                say(done)
            } else {
                say(failed)
            }
        }
    }

    val pinned = BotActionRules.isPinned(bot)
    val archiveBlock = BotActionRules.archiveBlock(bot, state.bots)
    val pausedHere = pause?.pausedHere(bot.id) == true
    val everyBotPaused = pause?.everyBotPaused == true
    val heldElsewhere = pause?.let { BotActionRules.pauseHeldElsewhere(bot, it) } == true
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ProfileGroup(title = stringResource(R.string.auto2_actions_group)) {
            val canDuplicate = supportedDuplicateAccess?.let(session::isServing) == true
            val actions = BotActionRules.visible(bot, canAdminister, pause, canDuplicate).filter {
                it != BotAction.ARCHIVE || supportedArchiveAccess?.let(session::isServing) == true
            }
            actions.forEachIndexed { index, action ->
                if (index > 0) CardDivider()
                val title = when (action) {
                    BotAction.NEW_THREAD -> stringResource(R.string.bot_action_new_thread)
                    BotAction.PIN -> stringResource(if (pinned) R.string.auto2_unpin else R.string.auto2_pin)
                    BotAction.MARK_UNREAD -> stringResource(R.string.auto2_mark_unread)
                    BotAction.MARK_ALL_READ -> stringResource(R.string.auto2_mark_all_read)
                    BotAction.MOVE -> stringResource(R.string.auto2_move_department)
                    BotAction.DUPLICATE -> stringResource(R.string.bot_action_duplicate)
                    BotAction.PAUSE -> stringResource(if (pausedHere) R.string.bot_action_resume else R.string.bot_action_pause)
                    BotAction.PAUSE_ALL -> stringResource(
                        if (everyBotPaused) R.string.bot_action_resume_all else R.string.bot_action_pause_all,
                    )
                    BotAction.COPY_ID -> stringResource(R.string.auto2_copy_id)
                    BotAction.SIDEBAR -> if (offSidebar) {
                        stringResource(R.string.bot_action_show_in_sidebar, bot.name)
                    } else {
                        stringResource(R.string.bot_action_hide_from_sidebar)
                    }
                    BotAction.ARCHIVE -> stringResource(R.string.archive_action)
                    BotAction.DELETE_ALL -> stringResource(R.string.bot_action_delete_all)
                }
                val held = action == BotAction.PAUSE && heldElsewhere
                val noArchive = if (action == BotAction.ARCHIVE) archiveBlock else null
                ProfileRow(
                    title = title,
                    titleColor = if (action == BotAction.DELETE_ALL) colors.danger else colors.ink,
                    subtitle = when {
                        held -> stringResource(if (everyBotPaused) R.string.bot_action_held_all else R.string.bot_action_held_department)
                        noArchive == ArchiveBlock.CHIEF -> stringResource(R.string.archive_blocked_chief)
                        noArchive == ArchiveBlock.LAST -> stringResource(R.string.archive_blocked_last)
                        action == BotAction.SIDEBAR -> stringResource(R.string.bot_action_sidebar_hint)
                        else -> null
                    },
                    enabled = !busy && !held && noArchive == null,
                    modifier = Modifier.testTag("bot-action-${action.name}"),
                    onClick = {
                        when (action) {
                            BotAction.NEW_THREAD -> if (!busy) {
                                busy = true
                                scope.launch {
                                    val created = try {
                                        session.createTask(bot, title = null)
                                    } finally {
                                        busy = false
                                    }
                                    if (created != null) {
                                        haptics.play(HapticCue.SUCCESS)
                                        onOpenChat(ChatTarget.Bot(created.id, created.threadId))
                                    } else {
                                        say(failed)
                                    }
                                }
                            }
                            BotAction.DUPLICATE -> if (!busy) {
                                busy = true
                                scope.launch {
                                    val result = try {
                                        session.duplicateBot(bot.id)
                                    } finally {
                                        busy = false
                                    }
                                    when (result) {
                                        is Session.DuplicateResult.Made -> {
                                            haptics.play(HapticCue.SUCCESS)
                                            onOpenChat(ChatTarget.Bot(result.bot.id, result.bot.threadId))
                                        }
                                        is Session.DuplicateResult.Refused -> say(result.message, isError = true)
                                        Session.DuplicateResult.Failed -> say(failed)
                                    }
                                }
                            }
                            BotAction.PAUSE -> setPaused(bot.id, !pausedHere, if (pausedHere) resumedDone else pausedDone)
                            BotAction.PAUSE_ALL -> setPaused(
                                null,
                                !everyBotPaused,
                                if (everyBotPaused) resumedAllDone else pausedAllDone,
                            )
                            BotAction.PIN -> change(if (pinned) unpinnedDone else pinnedDone) {
                                session.setBotFlags(bot.id, pinned = !pinned)
                            }
                            BotAction.MARK_UNREAD -> change(unreadDone) { session.setBotFlags(bot.id, unread = true) }
                            BotAction.MARK_ALL_READ -> change(allReadDone) { session.markBotAllRead(bot.id) }
                            BotAction.MOVE -> moving = true
                            BotAction.COPY_ID -> scope.launch {
                                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Conversation ID", bot.threadId)))
                                haptics.play(HapticCue.SELECT)
                                say(copiedDone)
                            }
                            BotAction.SIDEBAR -> change(sidebarDone) { session.setSidebarHidden(bot.id, hidden = !offSidebar) }
                            BotAction.ARCHIVE -> archiveAccess = session.accessBinding()
                            BotAction.DELETE_ALL -> confirmingDeleteAll = true
                        }
                    },
                )
            }
        }
        Text(
            text = answer.orEmpty(),
            style = SeiraType.callout,
            color = if (answerFailed || answer == failed || answer == changeOnComputer) colors.danger else colors.ink2,
            modifier = Modifier
                .padding(horizontal = 4.dp)
                .heightIn(min = 20.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag("bot-action-answer"),
        )
    }

    val confirmedAccess = archiveAccess
    if (confirmedAccess != null && confirmedAccess == supportedArchiveAccess && session.isServing(confirmedAccess)) {
        AlertDialog(
            onDismissRequest = { archiveAccess = null },
            modifier = Modifier.testTag("bot-action-archive-dialog"),
            title = { Text(stringResource(R.string.archive_confirm_title, bot.name)) },
            text = { Text(stringResource(R.string.archive_confirm_body, bot.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        archiveAccess = null
                        if (busy) return@TextButton
                        busy = true
                        scope.launch {
                            val latest = session.state.value
                            val current = latest.bot(bot.id)
                            val result = try {
                                if (environment.chatPreferences.advancedMode.value &&
                                    current != null && current.hidden != true && !BotActionRules.isDefault(current) &&
                                    BotActionRules.archiveBlock(current, latest.bots) == null
                                ) {
                                    session.setArchived(bot.id, archived = true, expected = confirmedAccess)
                                } else {
                                    Session.ArchiveResult.FAILED
                                }
                            } finally {
                                busy = false
                            }
                            when (result) {
                                Session.ArchiveResult.SAVED -> {
                                    haptics.play(HapticCue.SUCCESS)
                                    say(archivedDone)
                                }
                                Session.ArchiveResult.FORBIDDEN -> say(changeOnComputer)
                                Session.ArchiveResult.FAILED -> say(failed)
                            }
                        }
                    },
                    modifier = Modifier.testTag("bot-action-archive-confirm"),
                ) { Text(stringResource(R.string.archive_action)) }
            },
            dismissButton = {
                TextButton(onClick = { archiveAccess = null }) { Text(stringResource(R.string.archive_cancel)) }
            },
        )
    }

    if (confirmingDeleteAll) {
        val threads = BotActionRules.deletableThreads(bot)
        val pinnedCount = threads.count { it.pinned == true }
        val body = listOfNotNull(
            stringResource(R.string.bot_action_delete_all_body),
            if (pinnedCount > 0) stringResource(R.string.bot_action_delete_all_pinned, pinnedCount) else null,
            if (BotActionRules.deleteAllStartsFresh(bot)) stringResource(R.string.bot_action_delete_all_fresh) else null,
        ).joinToString(" ")
        val resources = LocalContext.current.resources
        AlertDialog(
            onDismissRequest = { if (!busy) confirmingDeleteAll = false },
            title = { Text(stringResource(R.string.bot_action_delete_all_title, threads.size)) },
            text = { Text(body) },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    modifier = Modifier.testTag("bot-action-delete-all-confirm"),
                    onClick = {
                        busy = true
                        scope.launch {
                            val outcome = try {
                                session.deleteThreads(bot, threads.map { it.threadId })
                            } finally {
                                busy = false
                                confirmingDeleteAll = false
                            }
                            if (outcome.error == null) haptics.play(HapticCue.SUCCESS)
                            say(
                                listOfNotNull(
                                    resources.getString(R.string.bot_action_delete_all_result, outcome.deleted),
                                    if (outcome.busy > 0) resources.getString(R.string.bot_action_delete_all_busy, outcome.busy) else null,
                                    if (outcome.missing > 0) resources.getString(R.string.bot_action_delete_all_missing, outcome.missing) else null,
                                    outcome.error?.let { resources.getString(R.string.bot_action_delete_all_error, it) },
                                ).joinToString(" "),
                            )
                        }
                    },
                ) {
                    Text(stringResource(R.string.bot_action_delete_all_confirm, threads.size), color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { confirmingDeleteAll = false }) {
                    Text(stringResource(R.string.bot_action_cancel))
                }
            },
        )
    }

    if (moving) {
        DepartmentSheet(
            bot = bot,
            departments = BotDepartments.names(state.bots, state.declaredSections),
            onPick = { name ->
                moving = false
                change(movedDone) { session.moveToDepartment(bot.id, name) }
            },
            onDismiss = { moving = false },
        )
    }
}

/** General, the departments the phone knows, and a way to start a new one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DepartmentSheet(
    bot: Bot,
    departments: List<String>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Seira.colors
    val current = BotDepartments.current(bot)
    var naming by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    val clean = BotDepartments.cleanName(draft)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.sheet,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
                .testTag("department-sheet"),
        ) {
            Text(
                text = stringResource(R.string.auto2_department_title),
                style = SeiraType.title3,
                color = colors.ink,
                modifier = Modifier
                    .padding(horizontal = 24.dp, vertical = 8.dp)
                    .semantics { heading() },
            )
            val choices = listOf("" to stringResource(R.string.auto2_department_general)) + departments.map { it to it }
            choices.forEach { (name, label) ->
                val isCurrent = BotActionRules.sameDepartment(current, name)
                val description = if (isCurrent) stringResource(R.string.auto2_department_current, label) else label
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable(role = Role.Button) { onPick(name) }
                        .semantics(mergeDescendants = true) {
                            contentDescription = description
                            selected = isCurrent
                        }
                        .padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = SeiraType.bodyMedium, color = colors.ink, modifier = Modifier.weight(1f))
                    if (isCurrent) {
                        Icon(SeiraIcons.Check, contentDescription = null, tint = colors.ink, modifier = Modifier.size(20.dp))
                    }
                }
            }
            if (!naming) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable(role = Role.Button) { naming = true }
                        .padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(SeiraIcons.Plus, contentDescription = null, tint = colors.ink2, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.auto2_department_new), style = SeiraType.bodyMedium, color = colors.ink)
                }
            } else {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { if (it.length <= BotDepartments.MAX_NAME_LENGTH) draft = it },
                        label = { Text(stringResource(R.string.auto2_department_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("department-name"),
                    )
                    InkPillButton(
                        text = stringResource(R.string.auto2_department_move),
                        enabled = clean != null,
                        onClick = { clean?.let(onPick) },
                        modifier = Modifier.fillMaxWidth().testTag("department-move"),
                    )
                }
            }
        }
    }
}
