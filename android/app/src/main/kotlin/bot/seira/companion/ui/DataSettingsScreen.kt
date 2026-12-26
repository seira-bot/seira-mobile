package bot.seira.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.seira.companion.R
import bot.seira.companion.core.DataLimit
import bot.seira.companion.core.DataSettings
import bot.seira.companion.core.Session
import bot.seira.companion.core.StorageReport
import bot.seira.companion.core.StorageResult
import bot.seira.companion.core.TrashRestoreResult
import bot.seira.companion.core.TrashResult
import bot.seira.companion.core.TrashedThread
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.settings.GroupCard
import bot.seira.companion.ui.settings.GroupNote
import bot.seira.companion.ui.settings.GroupTitle
import bot.seira.companion.ui.settings.PageActionPill
import bot.seira.companion.ui.settings.ReadOnlySetting
import bot.seira.companion.ui.settings.ReadOnlySettingsGroup
import bot.seira.companion.ui.settings.RowDivider
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraType
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * The desktop's Data page: the computer changes these settings, and a phone can only restore from the Trash. As on the
 * desktop, only an owner or an admin has it, and only in Advanced mode.
 */
@Composable
internal fun DataSettingsScreen(onBack: () -> Unit) {
    val environment = LocalCompanion.current
    val session = environment.session
    val connection by session.connection.collectAsState()
    val status by session.status.collectAsState()
    val advanced by environment.chatPreferences.advancedMode.collectAsState()
    if (!advanced || connection?.canAdminister != true) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    Column(modifier = Modifier.fillMaxSize().background(Seira.colors.app)) {
        PageTopBar(title = stringResource(R.string.data_settings_title), onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
        ) {
            key(connection?.id) { LoadedDataSettings(session, live = status == Session.Status.Live) }
        }
    }
}

@Composable
private fun LoadedDataSettings(session: Session, live: Boolean) {
    var settings by remember { mutableStateOf<DataSettings?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(attempt, live) {
        failed = false
        val config = session.configStatus()
        if (config == null) failed = true else settings = DataSettings.of(config)
    }

    // Measuring can take a while on a large computer, so it starts after the settings and never holds them back.
    var space by remember { mutableStateOf<StorageResult?>(null) }
    var spaceAttempt by remember { mutableIntStateOf(0) }
    val settled = settings != null
    LaunchedEffect(spaceAttempt, live, settled) {
        if (!settled || space is StorageResult.Report || space == StorageResult.NotAvailable) return@LaunchedEffect
        space = null
        space = session.loadStorageReport()
    }

    // Here and not in the part itself: a dropped connection replaces the page, and must not end a restore.
    val scope = rememberCoroutineScope()
    val trash = remember { TrashState(session) }
    var trashAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(trashAttempt, live, settled) {
        if (settled) trash.load(live)
    }

    val current = settings
    when {
        failed -> Column(
            modifier = Modifier.padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.you_and_bots_load_failed), color = Seira.colors.ink2)
            PageActionPill(text = stringResource(R.string.home2_try_again), onClick = { attempt++ })
        }
        current == null -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
        }
        else -> {
            if (current.isEmpty) {
                Text(
                    stringResource(R.string.desktop_settings_empty),
                    color = Seira.colors.ink2,
                    modifier = Modifier.padding(top = 8.dp),
                )
            } else {
                DataSettingsGroups(current)
            }
            TrashGroup(trash, onRestore = { scope.launch { trash.restore(it) } }, onRetry = { trashAttempt++ })
            BotSpaceGroup(space, onRetry = { spaceAttempt++ })
        }
    }
}

/** The Trash of one computer, and the restore that runs. */
@Stable
private class TrashState(private val session: Session) {
    /** Null while it loads. */
    var shown by mutableStateOf<TrashResult?>(null)
        private set
    var refused by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set

    /** The conversations whose restore had no answer, until the Trash loads again: the computer may have done it. */
    private var unanswered = emptySet<String>()

    suspend fun load(live: Boolean) {
        when (shown) {
            TrashResult.NotAvailable -> Unit
            is TrashResult.Threads -> if (live && unanswered.isNotEmpty()) whenFree {
                val asked = unanswered
                reload()?.let { left -> refused = left.any { it.threadId in asked } }
            }
            else -> {
                shown = null
                shown = session.loadTrash()
            }
        }
    }

    suspend fun restore(thread: TrashedThread) = whenFree {
        refused = false
        val result = session.restoreFromTrash(thread)
        if (result == TrashRestoreResult.Restored) {
            unanswered -= thread.threadId
            (shown as? TrashResult.Threads)?.let { shown = TrashResult.Threads(it.threads - thread) }
            return@whenFree
        }
        if (result == TrashRestoreResult.Unknown) unanswered += thread.threadId
        val asked = unanswered
        val left = reload()
        val gone = left != null && left.none { it.threadId == thread.threadId }
        refused = !gone || thread.threadId !in asked
    }

    /** The rows stay when the Trash can not be read. */
    private suspend fun reload(): List<TrashedThread>? {
        val fresh = session.loadTrash() as? TrashResult.Threads ?: return null
        shown = fresh
        unanswered = emptySet()
        return fresh.threads
    }

    private suspend fun whenFree(work: suspend () -> Unit) {
        if (busy) return
        busy = true
        try {
            work()
        } finally {
            busy = false
        }
    }
}

/**
 * The deleted conversations, each with a way back. Deleting one for good stays on the computer. It is above the space of
 * the bots, whose late answer would move a button that the person is about to tap.
 */
@Composable
private fun TrashGroup(state: TrashState, onRestore: (TrashedThread) -> Unit, onRetry: () -> Unit) {
    val trash = state.shown
    if (trash == TrashResult.NotAvailable) return
    val title = stringResource(R.string.data_settings_trash)

    when (trash) {
        is TrashResult.Threads -> {
            if (trash.threads.isEmpty()) {
                ReadOnlySettingsGroup(title, listOf(ReadOnlySetting(stringResource(R.string.data_settings_trash_empty))))
            } else {
                GroupTitle(title)
                GroupCard {
                    trash.threads.forEachIndexed { index, thread ->
                        if (index > 0) RowDivider()
                        TrashRow(thread, enabled = !state.busy, onRestore = { onRestore(thread) })
                    }
                }
            }
            if (state.refused) {
                Text(
                    stringResource(R.string.data_settings_trash_refused),
                    color = Seira.colors.ink2,
                    modifier = Modifier
                        .padding(start = 4.dp, end = 4.dp, top = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            GroupNote(stringResource(R.string.data_settings_trash_note))
        }
        TrashResult.Failed -> {
            GroupTitle(title)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.data_settings_trash_failed), color = Seira.colors.ink2)
                PageActionPill(text = stringResource(R.string.home2_try_again), onClick = onRetry)
            }
        }
        else -> ReadOnlySettingsGroup(title, listOf(ReadOnlySetting(stringResource(R.string.mobile_loading_33ce4174))))
    }
}

@Composable
private fun TrashRow(thread: TrashedThread, enabled: Boolean, onRestore: () -> Unit) {
    val name = thread.title ?: stringResource(R.string.data_settings_trash_untitled)
    val days = thread.daysLeft(System.currentTimeMillis())
    val restore = stringResource(R.string.archived_restore)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(name, style = SeiraType.bodyMedium.copy(fontSize = 16.sp), color = Seira.colors.ink)
            Text(
                "${thread.ownerName} · ${pluralStringResource(R.plurals.data_settings_trash_days, days, days)}",
                style = SeiraType.callout,
                color = Seira.colors.ink2,
            )
        }
        PageActionPill(
            text = restore,
            onClick = onRestore,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = "$restore, $name" },
        )
    }
}

/** What each bot uses, below the settings so that a late answer moves none of them. Null while the computer measures. */
@Composable
private fun BotSpaceGroup(space: StorageResult?, onRetry: () -> Unit) {
    if (space == StorageResult.NotAvailable) return
    val title = stringResource(R.string.data_settings_space)
    when (space) {
        is StorageResult.Report -> {
            val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
            val report = space.report
            ReadOnlySettingsGroup(
                title,
                report.bots.map { ReadOnlySetting(it.name, StorageReport.size(it.bytes, locale)) } + listOfNotNull(
                    report.updates?.let {
                        ReadOnlySetting(stringResource(R.string.data_settings_updates), StorageReport.size(it, locale))
                    },
                    report.temporary?.let {
                        ReadOnlySetting(stringResource(R.string.data_settings_temporary), StorageReport.size(it, locale))
                    },
                ),
            )
            GroupNote(stringResource(R.string.data_settings_space_note))
        }
        StorageResult.Failed -> {
            GroupTitle(title)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.data_settings_space_failed), color = Seira.colors.ink2)
                PageActionPill(text = stringResource(R.string.home2_try_again), onClick = onRetry)
            }
        }
        else -> ReadOnlySettingsGroup(title, listOf(ReadOnlySetting(stringResource(R.string.data_settings_measuring))))
    }
}

@Composable
private fun DataSettingsGroups(settings: DataSettings) {
    GroupNote(stringResource(R.string.you_and_bots_note))

    settings.oldConversations?.let {
        // The desktop has this row in its list of the space that the bots use.
        ReadOnlySettingsGroup(
            title = null,
            settings = listOf(
                ReadOnlySetting(stringResource(R.string.data_settings_conversations), limitText(it)),
            ),
        )
    }
    ReadOnlySettingsGroup(
        stringResource(R.string.data_settings_event_logs),
        listOfNotNull(
            settings.oldEventLogs?.let {
                ReadOnlySetting(stringResource(R.string.data_settings_old_logs), limitText(it))
            },
            settings.eventLogSize?.let {
                ReadOnlySetting(stringResource(R.string.data_settings_log_size), limitText(it))
            },
        ),
    )
    settings.approvalDays?.let {
        ReadOnlySettingsGroup(
            stringResource(R.string.data_settings_approvals),
            listOf(ReadOnlySetting(stringResource(R.string.data_settings_days_to_keep), it.toString())),
        )
        if (settings.approvalDaysFixed) GroupNote(stringResource(R.string.data_settings_fixed))
    }
}

@Composable
private fun limitText(limit: DataLimit): String = when (limit) {
    DataLimit.Off -> stringResource(R.string.desktop_settings_off)
    is DataLimit.Days -> pluralStringResource(R.plurals.data_settings_after_days, limit.days, limit.days)
    is DataLimit.Size -> stringResource(R.string.data_settings_mib, limit.mib)
}
