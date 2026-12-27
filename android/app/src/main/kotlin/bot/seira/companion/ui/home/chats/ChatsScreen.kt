package bot.seira.companion.ui.home.chats

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.seira.companion.BuildConfig
import bot.seira.companion.R
import bot.seira.companion.core.Bot
import bot.seira.companion.core.Chat
import bot.seira.companion.core.ChatSummary
import bot.seira.companion.core.ChatTarget
import bot.seira.companion.core.DepartmentPause
import bot.seira.companion.core.DepartmentPauseNote
import bot.seira.companion.core.DepartmentRules
import bot.seira.companion.core.FoldRules
import bot.seira.companion.core.HomeDot
import bot.seira.companion.core.HomeDotRules
import bot.seira.companion.core.HomeGroup
import bot.seira.companion.core.HomeGroupKind
import bot.seira.companion.core.HomeLayoutRules
import bot.seira.companion.core.PlacementOutcome
import bot.seira.companion.core.RosterDensity
import bot.seira.companion.core.RosterBotRow
import bot.seira.companion.core.SavedChat
import bot.seira.companion.core.SavedCopyOwner
import bot.seira.companion.core.Session
import bot.seira.companion.core.WorkspacePickerModel
import bot.seira.companion.core.chat
import bot.seira.companion.core.chatSummaries
import bot.seira.companion.ui.BotThreadTree
import bot.seira.companion.ui.CharacterMood
import bot.seira.companion.ui.ChangeLookSheet
import bot.seira.companion.ui.CompanionNavigator
import bot.seira.companion.ui.Destination
import bot.seira.companion.ui.HapticCue
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.NewGroupSheet
import bot.seira.companion.ui.RosterEmptyState
import bot.seira.companion.ui.RosterLayout
import bot.seira.companion.ui.StatusBanner
import bot.seira.companion.ui.TactileAction
import bot.seira.companion.ui.TaskSheet
import bot.seira.companion.ui.WorkspaceSheet
import bot.seira.companion.ui.WorkspaceSheetRules
import bot.seira.companion.ui.forChat
import bot.seira.companion.ui.play
import bot.seira.companion.ui.rememberHaptics
import bot.seira.companion.ui.rememberPhoneOnline
import bot.seira.companion.ui.rememberSnoozeNow
import bot.seira.companion.ui.rosterEmpty
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.theme.SeiraMotion
import bot.seira.companion.ui.theme.rememberReducedMotion
import bot.seira.companion.ui.theme.seiraTween
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val WORKSPACE_POLL_MILLIS = 3_000L

/**
 * The Chats tab. Simple mode shows the bots as tiles; Advanced mode shows one
 * row per bot with its threads. Departments fold, and [sectionFilter] limits the
 * list to one of them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatsScreen(
    navigator: CompanionNavigator,
    sectionFilter: String?,
    onNewChat: () -> Unit,
    callsEnabled: Boolean = BuildConfig.LIVE_CALLS,
) {
    val environment = LocalCompanion.current
    val session = environment.session
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val state by session.state.collectAsState()
    val connection by session.connection.collectAsState()
    val status by session.status.collectAsState()
    val runtimeEpoch by session.runtimeEpoch.collectAsState()
    val activityDetail by environment.chatPreferences.activityDetail.collectAsState()
    val advanced by environment.chatPreferences.advancedMode.collectAsState()
    val reduced = rememberReducedMotion()

    var refreshing by remember { mutableStateOf(false) }
    val folded by environment.chatPreferences.foldedGroups.collectAsState()
    val density by environment.chatPreferences.rosterDensity.collectAsState()
    val showPreview = density != RosterDensity.COMPACT
    var expandedBots by rememberSaveable(stateSaver = StringSetSaver) { mutableStateOf(emptySet<String>()) }
    var collapsedFolders by rememberSaveable(stateSaver = StringSetSaver) { mutableStateOf(emptySet<String>()) }
    var creatingThreads by remember { mutableStateOf(emptySet<String>()) }
    var managingThreads by remember { mutableStateOf<Chat?>(null) }
    var changingLookId by rememberSaveable { mutableStateOf<String?>(null) }
    var showingNewGroup by remember { mutableStateOf(false) }
    var showingWorkspaces by remember { mutableStateOf(false) }
    var menuFor by rememberSaveable { mutableStateOf<String?>(null) }
    var menuAccess by remember(runtimeEpoch) { mutableStateOf<Session.AccessBinding?>(null) }
    val departmentPause = remember(runtimeEpoch) {
        DepartmentPause(
            load = { menuAccess?.let { session.loadDepartmentPauseState(it) } },
            change = { name, paused -> menuAccess?.let { session.setDepartmentPaused(name, paused, it) } },
            botIdsOf = { name -> session.state.value.bots.filter { it.section == name }.map(Bot::id) },
        )
    }
    val pauseView by departmentPause.view.collectAsState()
    var pausingDepartment by remember(runtimeEpoch) { mutableStateOf<String?>(null) }
    var deletingDepartment by remember(runtimeEpoch) { mutableStateOf<String?>(null) }
    var deletionInProgress by remember(runtimeEpoch) { mutableStateOf(false) }
    var renamingDepartment by remember(runtimeEpoch) { mutableStateOf<String?>(null) }
    var renameInProgress by remember(runtimeEpoch) { mutableStateOf(false) }
    var renameError by remember(runtimeEpoch) { mutableStateOf<String?>(null) }
    var addBotsFor by rememberSaveable { mutableStateOf<String?>(null) }
    var newBotFor by rememberSaveable { mutableStateOf<String?>(null) }
    var creatingBot by remember { mutableStateOf(false) }
    var botFailed by remember { mutableStateOf(false) }
    var unfiled by remember { mutableStateOf<UnfiledBot?>(null) }
    var refiling by remember { mutableStateOf(false) }
    val workspaceUnnamed = stringResource(R.string.workspace_unnamed)
    val workspacePicker = remember(session, connection?.id) {
        WorkspacePickerModel(connection?.id.orEmpty(), session.workspaceSource) { session.connection.value?.id }
    }
    val workspaces by workspacePicker.state.collectAsState()

    LaunchedEffect(connection?.id, status, showingWorkspaces, workspaces.polling) {
        if (status != Session.Status.Live || connection == null) return@LaunchedEffect
        workspacePicker.refresh()
        while (showingWorkspaces || workspaces.polling) {
            delay(WORKSPACE_POLL_MILLIS)
            workspacePicker.refresh()
        }
    }
    LaunchedEffect(workspaces.finished) {
        showingWorkspaces = false
    }
    LaunchedEffect(workspaces.showsSheet) {
        if (!workspaces.showsSheet) showingWorkspaces = false
    }

    val saved = state.savedCopy
    var openedCopy by remember { mutableStateOf<SavedCopyOwner?>(null) }
    var openedChat by remember { mutableStateOf<SavedChat?>(null) }
    LaunchedEffect(saved, openedCopy, state.answered) {
        val owner = openedCopy ?: return@LaunchedEffect
        if (saved != null && saved.owner == owner) {
            openedChat = saved.chat
            return@LaunchedEffect
        }
        // The live chat takes the place of the saved one, only in the workspace the saved one came from.
        val target = openedChat
        openedCopy = null
        openedChat = null
        if (target == null || !state.answered || connection?.id != owner.connectionId ||
            state.servedFor?.environmentId != owner.environmentId
        ) return@LaunchedEffect
        val live = state.chat(ChatTarget.Bot(target.ownerId, target.threadId))
            ?: state.chat(ChatTarget.Room(target.ownerId, target.threadId))
        live?.let(navigator::openWithThreads)
    }

    val fleet = remember(
        state.bots, state.rooms, state.messages, state.activeLeafIds, state.pendingEdits, state.pendingQueued,
        state.declaredSections,
    ) { state }
    val summaries = remember(fleet, activityDetail) { fleet.chatSummaries(activityDetail) }
    val summariesById = remember(summaries) { summaries.associateBy { it.id } }
    val approvals = remember(fleet) { fleet.pendingApprovals }
    val waiting = remember(fleet, approvals) { RosterLayout.waitingChats(fleet, approvals) }
    val faces = remember(fleet, summaries) {
        summaries.associate { it.id to CharacterMood.forChat(it.chat, fleet) }
    }
    val layout = remember(fleet, advanced, sectionFilter) { HomeLayoutRules.layout(fleet, advanced, sectionFilter) }
    val queuedThreadIds = fleet.queuedThreadIds

    LaunchedEffect(layout.groups.map(HomeGroup::key), sectionFilter) {
        if (sectionFilter == null && fleet.bots.isNotEmpty()) {
            val next = FoldRules.prune(folded, layout.groups.mapTo(mutableSetOf(), HomeGroup::key))
            if (next != folded) environment.chatPreferences.setFoldedGroups(next)
        }
    }

    val toggleGroup: (String) -> Unit = { key ->
        haptics.play(HapticCue.SELECT)
        environment.chatPreferences.setFoldedGroups(FoldRules.toggle(folded, key))
    }
    val toggleBot: (String) -> Unit = { botId ->
        haptics.play(HapticCue.SELECT)
        expandedBots = if (botId in expandedBots) expandedBots - botId else expandedBots + botId
    }
    val toggleFolder: (String) -> Unit = { key ->
        haptics.play(HapticCue.SELECT)
        collapsedFolders = if (key in collapsedFolders) collapsedFolders - key else collapsedFolders + key
    }
    val createThread: (Bot) -> Unit = { bot ->
        if (bot.id !in creatingThreads) {
            creatingThreads = creatingThreads + bot.id
            scope.launch {
                try {
                    val created = session.createTask(bot, title = null)
                    if (created != null) {
                        navigator.openWithThreads(Chat.BotChat(created))
                    } else if (session.actionError == null) {
                        session.actionError = "Couldn't create a thread. Check the connection and try again."
                    }
                } finally {
                    creatingThreads = creatingThreads - bot.id
                }
            }
        }
    }
    val openSummary: (ChatSummary) -> Unit = { summary ->
        navigator.openWithThreads(environment.chatPreferences.restoringThread(summary.chat, connection?.id))
    }
    val openBot: (Bot) -> Unit = { bot ->
        summariesById[bot.id]?.let(openSummary) ?: navigator.openWithThreads(Chat.BotChat(bot))
    }
    val refresh: () -> Unit = {
        if (!refreshing) {
            scope.launch {
                refreshing = true
                session.refresh()
                refreshing = false
            }
        }
    }
    val phoneOnline = rememberPhoneOnline()
    val startNewGroup = {
        haptics.play(TactileAction.START_NEW_GROUP)
        showingNewGroup = true
    }
    val openSearch = {
        haptics.play(TactileAction.OPEN_SEARCH)
        navigator.push(Destination.Search)
    }
    val openDepartmentMenu: (String) -> Unit = { name ->
        haptics.play(HapticCue.SELECT)
        menuAccess = session.accessBinding()
        menuFor = name
        scope.launch { departmentPause.open(name) }
    }
    val openAddBots: (String) -> Unit = { name ->
        haptics.play(HapticCue.SELECT)
        addBotsFor = name
    }
    val statusOf: (Bot) -> HomeDot = { bot ->
        HomeDotRules.of(bot, RosterBotRow(bot, hasPendingCard = bot.id in waiting).status)
    }
    val groupStart = if (advanced) 16.dp else 20.dp
    val openChatOf: (Bot) -> Unit = { bot ->
        navigator.openWithThreads(Chat.BotChat(session.state.value.bot(bot.id) ?: bot))
    }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = refresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("roster-list"),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "banner") { StatusBanner() }
            if (saved != null) savedChats(saved, syncing = status !is Session.Status.Offline, groupStart) { openedCopy = saved.owner }
            if (workspaces.visible) {
                item(key = "workspace") {
                    ChatsWorkspaceChip(
                        name = workspaces.current?.let { WorkspaceSheetRules.name(it) ?: workspaceUnnamed }.orEmpty(),
                        onClick = {
                            haptics.play(HapticCue.SELECT)
                            showingWorkspaces = true
                        },
                        modifier = Modifier.padding(start = 12.dp, top = 4.dp),
                    )
                }
            }
            if (layout.department != null) {
                item(key = "show-all") {
                    Box(modifier = Modifier.padding(start = 8.dp)) {
                        ShowAllChatsButton(onClick = {
                            haptics.play(HapticCue.SELECT)
                            navigator.showChats(null)
                        })
                    }
                }
            }
            if (advanced && layout.department == null) {
                item(key = "search") { SearchRow(onClick = openSearch) }
            }
            layout.chief?.let { chief ->
                item(key = "chief-${chief.id}") {
                    val summary = summariesById[chief.id]
                    AdvancedBotEntry(
                        bot = chief,
                        chief = true,
                        summary = summary,
                        face = faces[chief.id] ?: CharacterMood.IDLE,
                        dot = statusOf(chief),
                        hasPendingCard = chief.id in waiting,
                        expanded = chief.id in expandedBots,
                        collapsedFolders = collapsedFolders,
                        creating = chief.id in creatingThreads,
                        queuedThreadIds = queuedThreadIds,
                        reduced = reduced,
                        onOpenRow = { openBot(chief) },
                        onToggle = { toggleBot(chief.id) },
                        onToggleFolder = toggleFolder,
                        onCreate = { createThread(chief) },
                        onManage = { managingThreads = Chat.BotChat(chief) },
                        onOpen = navigator::openWithThreads,
                        showPreview = showPreview,
                    )
                }
            }

            (if (saved == null) layout.groups else emptyList()).forEach { group ->
                val open = FoldRules.isOpen(folded, group.key)
                val foldable = group.kind != HomeGroupKind.BOTS && (advanced || group.kind == HomeGroupKind.DEPARTMENT)
                item(key = "header-${group.key}") {
                    val name = group.name
                    GroupHeader(
                        title = when (group.kind) {
                            HomeGroupKind.BOTS -> stringResource(R.string.home2_bots)
                            HomeGroupKind.DEPARTMENT -> name.orEmpty()
                            HomeGroupKind.GROUPS -> stringResource(R.string.home2_group_chats)
                        },
                        foldable = foldable,
                        open = open,
                        onToggle = { toggleGroup(group.key) },
                        tag = "group-header.${group.key}",
                        startPadding = groupStart,
                        modifier = Modifier.padding(top = 4.dp),
                        waitingCount = if (group.kind == HomeGroupKind.DEPARTMENT) {
                            HomeDotRules.waitingCount(group.bots.map(statusOf))
                        } else {
                            0
                        },
                        trailing = {
                            when (group.kind) {
                                HomeGroupKind.BOTS -> if (!advanced) {
                                    HeaderIconButton(
                                        icon = SeiraIcons.Search,
                                        label = stringResource(R.string.home2_search),
                                        tag = "chats-search",
                                        onClick = openSearch,
                                    )
                                }
                                HomeGroupKind.DEPARTMENT -> if (name != null) {
                                    HeaderIconButton(
                                        icon = SeiraIcons.MoreHorizontal,
                                        label = stringResource(R.string.home2_department_actions, name),
                                        tag = "department-actions.$name",
                                        onClick = { openDepartmentMenu(name) },
                                    )
                                    if (advanced) {
                                        HeaderIconButton(
                                            icon = SeiraIcons.Plus,
                                            label = stringResource(R.string.home2_department_add_bots_label, name),
                                            tag = "department-add.$name",
                                            onClick = { openAddBots(name) },
                                        )
                                    }
                                }
                                HomeGroupKind.GROUPS -> HeaderIconButton(
                                    icon = SeiraIcons.Plus,
                                    label = stringResource(R.string.home2_new_group),
                                    tag = "groups-new",
                                    onClick = startNewGroup,
                                )
                            }
                        },
                    )
                }
                if (!open) return@forEach

                if (group.kind == HomeGroupKind.DEPARTMENT && group.bots.isEmpty() && group.rooms.isEmpty()) {
                    val name = group.name.orEmpty()
                    item(key = "empty-${group.key}") {
                        if (advanced) {
                            Text(
                                text = stringResource(R.string.home2_department_empty),
                                fontSize = 14.sp,
                                color = Seira.colors.ink3,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .padding(start = groupStart + 4.dp, end = 16.dp, top = 12.dp)
                                    .testTag("department-empty.$name"),
                            )
                        } else {
                            TextButton(
                                onClick = { openAddBots(name) },
                                modifier = Modifier
                                    .padding(start = groupStart - 8.dp)
                                    .heightIn(min = 48.dp)
                                    .testTag("department-empty.$name"),
                            ) {
                                Text(
                                    text = stringResource(R.string.home2_menu_add_bots),
                                    fontSize = 14.sp,
                                    color = Seira.colors.accentText,
                                )
                            }
                        }
                    }
                    return@forEach
                }

                if (advanced) {
                    items(group.bots.size, key = { "${group.key}-bot-${group.bots[it].id}" }) { index ->
                        val bot = group.bots[index]
                        AdvancedBotEntry(
                            bot = bot,
                            chief = bot.chiefOfStaff == true,
                            summary = summariesById[bot.id],
                            face = faces[bot.id] ?: CharacterMood.IDLE,
                            dot = statusOf(bot),
                            hasPendingCard = bot.id in waiting,
                            expanded = bot.id in expandedBots,
                            collapsedFolders = collapsedFolders,
                            creating = bot.id in creatingThreads,
                            queuedThreadIds = queuedThreadIds,
                            reduced = reduced,
                            onOpenRow = { openBot(bot) },
                            onToggle = { toggleBot(bot.id) },
                            onToggleFolder = toggleFolder,
                            onCreate = { createThread(bot) },
                            onManage = { managingThreads = Chat.BotChat(bot) },
                            onOpen = navigator::openWithThreads,
                            showPreview = showPreview,
                        )
                    }
                } else {
                    val rows = HomeLayoutRules.tileRows(group.bots)
                    items(rows.size, key = { "${group.key}-tiles-${rows[it].first().id}" }) { index ->
                        TileRow(rows[index]) { bot, modifier ->
                            BotTile(
                                bot = bot,
                                chief = bot.chiefOfStaff == true,
                                dot = statusOf(bot),
                                face = faces[bot.id] ?: CharacterMood.IDLE,
                                onOpen = { openBot(bot) },
                                modifier = modifier,
                            )
                        }
                    }
                }

                if (group.rooms.isNotEmpty()) {
                    items(group.rooms.size, key = { "${group.key}-room-${group.rooms[it].id}" }) { index ->
                        val room = group.rooms[index]
                        val summary = summariesById[room.id]
                        GroupChatRow(
                            room = room,
                            members = remember(fleet, room) { RosterLayout.memberBots(fleet, room) },
                            preview = summary?.preview.orEmpty(),
                            lastActivity = summary?.lastActivity ?: 0.0,
                            waiting = room.id in waiting,
                            advanced = advanced,
                            onOpen = { navigator.openWithThreads(Chat.RoomChat(room)) },
                            showPreview = !advanced || showPreview,
                        )
                    }
                }
            }

            val empty = rosterEmpty(status, phoneOnline, state.answered)
            if (saved == null && empty != null && layout.isEmpty && summaries.isEmpty()) {
                item(key = "empty") {
                    RosterEmptyState(
                        empty = empty,
                        refreshing = refreshing,
                        onNewChat = onNewChat,
                        onPairComputer = { session.beginPairing() },
                        onRefresh = refresh,
                        modifier = Modifier.fillParentMaxHeight(0.6f),
                    )
                }
            }
        }
    }

    val savedChat = saved?.takeIf { it.owner == openedCopy }?.chat
    if (savedChat != null) SavedChatSheet(savedChat, onDismiss = { openedCopy = null })

    if (showingNewGroup) {
        NewGroupSheet(
            onCreated = { room ->
                showingNewGroup = false
                navigator.openWithThreads(Chat.RoomChat(room))
            },
            onDismiss = { showingNewGroup = false },
        )
    }

    if (showingWorkspaces && workspaces.showsSheet) {
        WorkspaceSheet(
            state = workspaces,
            onOpen = { id -> scope.launch { workspacePicker.open(id) } },
            onOpenNow = { id -> scope.launch { workspacePicker.open(id, now = true) } },
            onCancel = { id -> scope.launch { workspacePicker.cancel(id) } },
            onDismiss = {
                showingWorkspaces = false
                workspacePicker.dismissNotice()
            },
        )
    }

    changingLookId?.let { id ->
        state.bot(id)?.let { bot -> ChangeLookSheet(bot = bot, onDismiss = { changingLookId = null }) }
    }

    managingThreads?.let { chat ->
        TaskSheet(
            chat = chat,
            onDismiss = { managingThreads = null },
            onSelectTask = { target ->
                managingThreads = null
                session.state.value.chat(target)?.let(navigator::openWithThreads)
            },
        )
    }

    val canRenameDepartment = connection?.canRenameDepartment == true && status == Session.Status.Live &&
        menuAccess?.let(session::isServing) == true
    val canDeleteDepartment = connection?.canDeleteDepartment == true && status == Session.Status.Live &&
        menuAccess?.let(session::isServing) == true
    val canPauseDepartment = connection?.canAdminister == true && status == Session.Status.Live &&
        menuAccess?.let(session::isServing) == true
    val setDepartmentPaused: (String, Boolean) -> Unit = { name, paused ->
        scope.launch {
            departmentPause.set(name, paused)
            val note = departmentPause.view.value.note
            if (note != null && !note.failed && note != DepartmentPauseNote.MayStillRun) haptics.play(HapticCue.SUCCESS)
        }
    }
    LaunchedEffect(departmentPause, menuFor) { if (menuFor == null) departmentPause.close() }
    menuFor?.let { department ->
        DepartmentMenuSheet(
            department = department,
            onAddBots = {
                menuFor = null
                addBotsFor = department
            },
            onNewBot = {
                menuFor = null
                botFailed = false
                newBotFor = department
            },
            onRename = if (canRenameDepartment) {
                {
                    menuFor = null
                    renameError = null
                    renamingDepartment = department
                }
            } else null,
            onDelete = if (canDeleteDepartment) {
                {
                    menuFor = null
                    deletingDepartment = department
                }
            } else null,
            onDismiss = { menuFor = null },
            pause = pauseView.takeIf { it.department == department }
                ?.let { if (canPauseDepartment) it else it.copy(paused = null, busy = true) },
            onPause = { pausingDepartment = department },
            onResume = { setDepartmentPaused(department, false) },
            onPauseAgain = { setDepartmentPaused(department, true) },
        )
    }

    pausingDepartment?.let { department ->
        PauseDepartmentDialog(
            department = department,
            enabled = canPauseDepartment,
            onPause = {
                pausingDepartment = null
                setDepartmentPaused(department, true)
            },
            onDismiss = { pausingDepartment = null },
        )
    }

    val renameFallbackError = stringResource(R.string.home2_department_rename_failed)
    renamingDepartment?.let { department ->
        val access = menuAccess
        RenameDepartmentDialog(
            department = department,
            enabled = canRenameDepartment,
            saving = renameInProgress,
            error = renameError,
            onSave = { nextName ->
                if (access != null && !renameInProgress) {
                    renameInProgress = true
                    renameError = null
                    scope.launch {
                        try {
                            when (val result = session.renameSection(department, nextName, access)) {
                                Session.RenameSectionResult.Renamed -> {
                                    haptics.play(HapticCue.SUCCESS)
                                    if (menuAccess == access) renamingDepartment = null
                                }
                                is Session.RenameSectionResult.Refused -> {
                                    if (menuAccess == access) renameError = result.message?.takeIf(String::isNotBlank) ?: renameFallbackError
                                }
                                Session.RenameSectionResult.Ignored -> {
                                    if (menuAccess == access) renamingDepartment = null
                                }
                            }
                        } finally {
                            if (menuAccess == access) renameInProgress = false
                        }
                    }
                }
            },
            onDismiss = {
                renamingDepartment = null
                renameError = null
            },
        )
    }

    deletingDepartment?.let { department ->
        val access = menuAccess
        AlertDialog(
            onDismissRequest = { if (!deletionInProgress) deletingDepartment = null },
            title = { Text(stringResource(R.string.home2_department_delete_confirm, department)) },
            text = { Text(stringResource(R.string.home2_department_delete_info)) },
            confirmButton = {
                TextButton(
                    enabled = canDeleteDepartment && !deletionInProgress,
                    onClick = {
                        if (access != null && !deletionInProgress) {
                            deletionInProgress = true
                            scope.launch {
                                try {
                                    if (session.deleteSection(department, access)) {
                                        haptics.play(HapticCue.SUCCESS)
                                    }
                                } finally {
                                    if (menuAccess == access) {
                                        deletingDepartment = null
                                        deletionInProgress = false
                                    }
                                }
                            }
                        }
                    },
                ) {
                    Text(
                        stringResource(R.string.home2_department_delete),
                        color = if (canDeleteDepartment && !deletionInProgress) Seira.colors.danger else Seira.colors.ink3,
                    )
                }
            },
            dismissButton = {
                TextButton(enabled = !deletionInProgress, onClick = { deletingDepartment = null }) {
                    Text(stringResource(R.string.home2_cancel))
                }
            },
        )
    }

    addBotsFor?.let { department ->
        AddBotsSheet(
            department = department,
            bots = DepartmentRules.selectable(state),
            onSave = { placement ->
                val calls = placement.calls(department)
                var succeeded = 0
                for (call in calls) {
                    if (session.assignSection(call.name, call.botIds, reportsError = false) == null) break
                    succeeded++
                }
                val outcome = PlacementOutcome.of(succeeded, calls.size)
                if (outcome != PlacementOutcome.SAVED) session.refresh()
                outcome
            },
            onDismiss = { addBotsFor = null },
        )
    }

    newBotFor?.let { department ->
        NewBotSheet(
            creating = creatingBot,
            failed = botFailed,
            onCreate = { name, job, retryKey ->
                if (!creatingBot) {
                    creatingBot = true
                    botFailed = false
                    scope.launch {
                        try {
                            val bot = session.createBot(NewBotRules.spec(name, job, retryKey))
                            if (bot != null) {
                                haptics.play(TactileAction.CREATE_BOT_SUCCESS)
                                val filed = session.assignSection(department, listOf(bot.id), reportsError = false)
                                newBotFor = null
                                if (filed != null) {
                                    openChatOf(bot)
                                } else {
                                    unfiled = UnfiledBot(bot, department)
                                }
                            } else {
                                session.actionError = null
                                botFailed = true
                            }
                        } finally {
                            creatingBot = false
                        }
                    }
                }
            },
            onDismiss = { newBotFor = null },
        )
    }

    unfiled?.let { pending ->
        AlertDialog(
            onDismissRequest = {
                if (!refiling) {
                    unfiled = null
                    openChatOf(pending.bot)
                }
            },
            title = {
                Text(stringResource(R.string.home2_new_bot_not_filed, pending.bot.name, pending.department))
            },
            confirmButton = {
                TextButton(
                    enabled = !refiling,
                    modifier = Modifier.testTag("new-bot-retry-file"),
                    onClick = {
                        refiling = true
                        scope.launch {
                            try {
                                val filed = session.assignSection(
                                    pending.department,
                                    listOf(pending.bot.id),
                                    reportsError = false,
                                )
                                if (filed != null) {
                                    unfiled = null
                                    openChatOf(pending.bot)
                                }
                            } finally {
                                refiling = false
                            }
                        }
                    },
                ) { Text(stringResource(R.string.home2_try_again)) }
            },
            dismissButton = {
                TextButton(
                    enabled = !refiling,
                    modifier = Modifier.testTag("new-bot-skip-file"),
                    onClick = {
                        unfiled = null
                        openChatOf(pending.bot)
                    },
                ) { Text(stringResource(R.string.home2_not_now)) }
            },
        )
    }
}

private data class UnfiledBot(val bot: Bot, val department: String)

@Composable
private fun AdvancedBotEntry(
    bot: Bot,
    chief: Boolean,
    summary: ChatSummary?,
    face: CharacterMood,
    dot: HomeDot,
    hasPendingCard: Boolean,
    expanded: Boolean,
    collapsedFolders: Set<String>,
    creating: Boolean,
    queuedThreadIds: Set<String>,
    reduced: Boolean,
    onOpenRow: () -> Unit,
    onToggle: () -> Unit,
    onToggleFolder: (String) -> Unit,
    onCreate: () -> Unit,
    onManage: () -> Unit,
    onOpen: (Chat) -> Unit,
    showPreview: Boolean,
) {
    val now = rememberSnoozeNow(bot.tasks.orEmpty())
    val row = RosterBotRow(bot, hasPendingCard, queuedThreadIds, now)
    Column(modifier = Modifier.fillMaxWidth()) {
        AdvancedBotRow(
            bot = bot,
            chief = chief,
            dot = dot,
            face = face,
            preview = summary?.preview.orEmpty(),
            lastActivity = summary?.lastActivity ?: 0.0,
            threadCount = row.threadCount,
            expanded = expanded,
            onOpen = onOpenRow,
            onToggleThreads = onToggle,
            showPreview = showPreview,
        )
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(seiraTween(SeiraMotion.BASE, reduced)) + fadeIn(seiraTween(SeiraMotion.BASE, reduced)),
            exit = shrinkVertically(seiraTween(SeiraMotion.BASE, reduced)) + fadeOut(seiraTween(SeiraMotion.FAST, reduced)),
        ) {
            BotThreadTree(
                bot = bot,
                query = "",
                expanded = true,
                collapsedFolders = collapsedFolders,
                creating = creating,
                onToggle = onToggle,
                onToggleFolder = onToggleFolder,
                onCreate = onCreate,
                onManage = onManage,
                onOpen = onOpen,
                queuedThreadIds = queuedThreadIds,
            )
        }
    }
}
