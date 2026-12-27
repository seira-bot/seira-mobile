package bot.seira.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.PhoneWorkspace
import bot.seira.companion.core.WorkspaceNotice
import bot.seira.companion.core.WorkspacePicker
import bot.seira.companion.core.WorkspacePickerState
import bot.seira.companion.core.WorkspaceRow
import bot.seira.companion.core.WorkspaceStatus
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.theme.SeiraType

internal object WorkspaceSheetRules {
    private val HEX = Regex("^#?([0-9a-fA-F]{6})$")

    /** The color of a workspace as the desktop rail shows it; null for anything that is not six hex digits. */
    fun parseColor(value: String?): Long? =
        value?.trim()?.let { HEX.matchEntire(it) }?.groupValues?.get(1)?.toLong(16)?.let { 0xFF000000L or it }

    /** The name of a workspace, or null when it has none and the sheet words it itself. */
    fun name(workspace: PhoneWorkspace): String? = workspace.name?.trim()?.takeIf { it.isNotEmpty() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkspaceSheet(
    state: WorkspacePickerState,
    onOpen: (String) -> Unit,
    onOpenNow: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Seira.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.sheet,
        shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp),
        tonalElevation = 0.dp,
        modifier = Modifier.testTag("workspace-sheet"),
    ) {
        WorkspaceList(state, onOpen, onOpenNow, onCancel)
    }
}

@Composable
internal fun WorkspaceList(
    state: WorkspacePickerState,
    onOpen: (String) -> Unit,
    onOpenNow: (String) -> Unit,
    onCancel: (String) -> Unit,
) {
    val colors = Seira.colors
    var confirming by remember { mutableStateOf<String?>(null) }
    val asked = state.rows.firstOrNull { it.workspace.id == confirming && state.opensNow(it) }
    // A row that stopped waiting has no work to stop. A later wait of the same row is a new question.
    LaunchedEffect(asked == null) { if (asked == null) confirming = null }
    asked?.let { row ->
        OpenNowDialog(
            name = workspaceTitle(row.workspace),
            enabled = !state.asking,
            onConfirm = {
                confirming = null
                onOpenNow(row.workspace.id)
            },
            onDismiss = { confirming = null },
        )
    }
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "title") {
            Text(
                text = stringResource(R.string.workspace_sheet_title),
                style = SeiraType.title2,
                color = colors.ink,
                modifier = Modifier
                    .padding(start = 20.dp, end = 20.dp, bottom = 8.dp)
                    .semantics { heading() },
            )
        }
        state.notice?.let { notice ->
            item(key = "notice") {
                Text(
                    text = stringResource(workspaceNoticeText(notice)),
                    style = SeiraType.caption,
                    color = colors.ink2,
                    modifier = Modifier
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                        .testTag("workspace-notice")
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        items(state.rows, key = { "workspace-${it.workspace.id}" }) { row ->
            WorkspaceRowView(
                row = row,
                isOpening = state.opening == row.workspace.id,
                onOpen = if (state.opens(row)) ({ onOpen(row.workspace.id) }) else null,
            )
            if (state.opensNow(row)) {
                WorkspaceWaitActions(
                    id = row.workspace.id,
                    enabled = !state.asking,
                    onOpenNow = { confirming = row.workspace.id },
                    onCancel = if (state.cancels(row)) ({ onCancel(row.workspace.id) }) else null,
                )
            }
        }
    }
}

@Composable
private fun workspaceTitle(workspace: PhoneWorkspace): String =
    WorkspaceSheetRules.name(workspace) ?: stringResource(R.string.workspace_unnamed)

/** [onCancel] is null for a switch that this phone may not cancel. */
@Composable
private fun WorkspaceWaitActions(id: String, enabled: Boolean, onOpenNow: () -> Unit, onCancel: (() -> Unit)?) {
    Row(
        modifier = Modifier.padding(start = 60.dp, end = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TextButton(enabled = enabled, onClick = onOpenNow, modifier = Modifier.testTag("workspace-open-now.$id")) {
            Text(stringResource(R.string.workspace_open_now))
        }
        if (onCancel != null) {
            TextButton(enabled = enabled, onClick = onCancel, modifier = Modifier.testTag("workspace-cancel.$id")) {
                Text(stringResource(R.string.home2_cancel))
            }
        }
    }
}

@Composable
private fun OpenNowDialog(name: String, enabled: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workspace_open_now_title, name)) },
        text = { Text(stringResource(R.string.workspace_open_now_info)) },
        confirmButton = {
            TextButton(enabled = enabled, onClick = onConfirm, modifier = Modifier.testTag("workspace-open-now-confirm")) {
                Text(stringResource(R.string.workspace_open_now))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.home2_cancel)) }
        },
    )
}

/** [onOpen] is null for a row that a tap does not open. */
@Composable
private fun WorkspaceRowView(row: WorkspaceRow, isOpening: Boolean, onOpen: (() -> Unit)?) {
    val colors = Seira.colors
    val workspace = row.workspace
    val title = workspaceTitle(workspace)
    val subtitle = workspaceStatusText(row) ?: stringResource(R.string.workspace_status_opening).takeIf { isOpening }
    val dot = WorkspaceSheetRules.parseColor(workspace.color)?.let { Color(it) } ?: colors.control
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("workspace-row.${workspace.id}")
            .semantics { selected = workspace.current }
            .then(if (onOpen == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onOpen))
            .heightIn(min = 60.dp)
            .padding(horizontal = 20.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(40.dp).background(colors.control, CircleShape), contentAlignment = Alignment.Center) {
            Box(modifier = Modifier.size(16.dp).background(dot, CircleShape))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = SeiraType.bodyMedium, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = SeiraType.caption,
                    color = colors.ink3,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (isOpening) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
                )
            }
        }
        if (workspace.current) {
            Icon(SeiraIcons.Check, contentDescription = null, tint = colors.ink, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun workspaceStatusText(row: WorkspaceRow): String? = when (row.status) {
    WorkspaceStatus.NONE -> null
    WorkspaceStatus.OPEN -> stringResource(R.string.workspace_status_open)
    WorkspaceStatus.UNAVAILABLE -> stringResource(R.string.workspace_status_unavailable)
    WorkspaceStatus.WAITING -> WorkspacePicker.waitingFor(row.workspace)
        ?.let { stringResource(R.string.workspace_status_waiting, it) }
        ?: stringResource(R.string.workspace_status_waiting_generic)
}

private fun workspaceNoticeText(notice: WorkspaceNotice): Int = when (notice) {
    WorkspaceNotice.NOT_ALLOWED -> R.string.workspace_notice_not_allowed
    WorkspaceNotice.GONE -> R.string.workspace_notice_gone
    WorkspaceNotice.UNAVAILABLE -> R.string.workspace_notice_unavailable
    WorkspaceNotice.NOT_STARTED_YET -> R.string.workspace_notice_not_started
    WorkspaceNotice.CANCELLED -> R.string.workspace_notice_cancelled
    WorkspaceNotice.SUPERSEDED -> R.string.workspace_notice_superseded
    WorkspaceNotice.ENDED -> R.string.workspace_notice_ended
    WorkspaceNotice.UNCONFIRMED -> R.string.workspace_notice_unconfirmed
    WorkspaceNotice.FAILED -> R.string.workspace_notice_failed
}
