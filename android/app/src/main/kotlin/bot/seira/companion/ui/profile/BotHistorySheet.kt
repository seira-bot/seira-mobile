package bot.seira.companion.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.seira.companion.R
import bot.seira.companion.core.Bot
import bot.seira.companion.core.BotHistory
import bot.seira.companion.core.BotHistoryRow
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.RelativeStamp
import bot.seira.companion.ui.secondaryTint
import kotlinx.coroutines.launch

/** Which history rows show what, as the desktop History section (seira `HistorySection.tsx`). */
internal object BotHistoryRules {
    fun sorted(rows: List<BotHistoryRow>): List<BotHistoryRow> = rows.sortedByDescending { it.at }

    /** Only an admin can undo, and only an instructions change the computer can restore. */
    fun canUndo(row: BotHistoryRow, canAdminister: Boolean): Boolean =
        canAdminister && row.field == "soul" && row.canRestore == true

    /** An instructions change that cannot be restored says why. */
    fun showsReason(row: BotHistoryRow): Boolean = row.field == "soul" && row.canRestore != true
}

/** The bot's change history, with "Undo this change" for instructions changes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BotHistorySheet(bot: Bot, onRestored: (Bot) -> Unit, onDismiss: () -> Unit) {
    val session = LocalCompanion.current.session
    val scope = rememberCoroutineScope()
    var history by remember(bot.id) { mutableStateOf<BotHistory?>(null) }
    var loading by remember(bot.id) { mutableStateOf(true) }
    var rollingBack by remember(bot.id) { mutableStateOf(false) }
    var target by remember(bot.id) { mutableStateOf<BotHistoryRow?>(null) }

    suspend fun load() {
        loading = true
        val loaded = session.loadHistory(bot.id)
        if (loaded != null || history == null) history = loaded
        loading = false
    }

    LaunchedEffect(bot.id) { load() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.history_title),
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            BotHistoryList(
                history = history,
                loading = loading,
                canAdminister = session.canAdminister && history?.revision != null,
                rollingBack = rollingBack,
                onUndo = { row -> if (history?.revision != null) target = row },
            )
        }
    }

    target?.let { row ->
        AlertDialog(
            onDismissRequest = { target = null },
            title = { Text(stringResource(R.string.history_restore_title)) },
            text = { Text(stringResource(R.string.history_restore_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        target = null
                        val revision = history?.revision ?: return@TextButton
                        scope.launch {
                            rollingBack = true
                            try {
                                session.rollbackHistory(bot.id, row.id, revision)?.let(onRestored)
                                load()
                            } finally {
                                rollingBack = false
                            }
                        }
                    },
                    modifier = Modifier.testTag("history-restore-confirm"),
                ) { Text(stringResource(R.string.history_restore_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { target = null }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}

@Composable
internal fun BotHistoryList(
    history: BotHistory?,
    loading: Boolean,
    canAdminister: Boolean,
    rollingBack: Boolean,
    onUndo: (BotHistoryRow) -> Unit,
) {
    when {
        history == null && loading -> Text(stringResource(R.string.history_loading), color = secondaryTint, fontSize = 13.sp)
        history == null -> Text(stringResource(R.string.history_failed), color = secondaryTint, fontSize = 13.sp)
        history.rows.isEmpty() -> Text(stringResource(R.string.history_empty), color = secondaryTint, fontSize = 13.sp)
        else -> BotHistoryRules.sorted(history.rows).forEachIndexed { index, row ->
            if (index > 0) HorizontalDivider()
            Column(
                modifier = Modifier.fillMaxWidth().testTag("history-row-${row.id}"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(row.summary, fontSize = 14.sp)
                        Text(
                            RelativeStamp.dateAndTime(row.at) + " · " + stringResource(R.string.history_by, row.actor, row.via),
                            fontSize = 12.sp,
                            color = secondaryTint,
                        )
                    }
                    if (BotHistoryRules.canUndo(row, canAdminister)) {
                        TextButton(
                            onClick = { onUndo(row) },
                            enabled = !rollingBack,
                            modifier = Modifier.testTag("history-undo-${row.id}"),
                        ) { Text(stringResource(R.string.history_undo), fontSize = 13.sp) }
                    }
                }
                if (BotHistoryRules.showsReason(row)) {
                    Text(
                        row.restoreUnavailableReason ?: stringResource(R.string.history_restore_unavailable),
                        fontSize = 12.sp,
                        color = secondaryTint,
                    )
                }
            }
        }
    }
}
