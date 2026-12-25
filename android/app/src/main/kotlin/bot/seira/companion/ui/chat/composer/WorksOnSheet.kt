package bot.seira.companion.ui.chat.composer

import androidx.annotation.StringRes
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.Bot
import bot.seira.companion.core.ConfigStatus
import bot.seira.companion.core.Session
import bot.seira.companion.core.WorksOnChoice
import bot.seira.companion.core.WorksOnPlace
import bot.seira.companion.core.WorksOnRefusal
import bot.seira.companion.core.WorksOnResult
import bot.seira.companion.core.WorksOnRow
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.theme.SeiraType
import kotlinx.coroutines.launch

@StringRes
internal fun worksOnPlaceRes(place: WorksOnPlace): Int = when (place) {
    WorksOnPlace.AUTO -> R.string.chat_works_on_place_auto
    WorksOnPlace.CLOUD_DESKTOP -> R.string.chat_sheet_desktop
    WorksOnPlace.OWN_SERVER -> R.string.chat_works_on_place_own_server
    WorksOnPlace.PRIVATE_DESKTOP -> R.string.chat_works_on_place_private_desktop
    WorksOnPlace.THIS_COMPUTER -> R.string.mobile_this_computer_4ccce6f4
    WorksOnPlace.BROWSER -> R.string.chat_works_on_place_browser
    WorksOnPlace.OFF -> R.string.chat_works_on_place_off
}

/**
 * What the Works on row of the + sheet shows for [bot], null without one. Each time the sheet opens, the computer is
 * asked again if it takes the change from this phone. Until it answers, the row only shows the value.
 */
@Composable
internal fun rememberWorksOnRow(session: Session, bot: Bot?, threadId: String, sheetOpen: Boolean): WorksOnRow? {
    val state by session.state.collectAsState()
    val connection by session.connection.collectAsState()
    val epoch by session.runtimeEpoch.collectAsState()
    var config by remember(epoch) { mutableStateOf<ConfigStatus?>(null) }
    val mayChange = connection?.let { it.pairedWithServer && it.canAdminister } == true
    val asks = sheetOpen && mayChange && bot != null
    LaunchedEffect(epoch, asks) {
        if (asks) session.configStatus()?.let { config = it }
    }
    if (bot == null) return null
    return WorksOnChoice.row(
        state.bot(bot.id) ?: bot, threadId, canAdminister = mayChange,
        editPending = state.pendingEdits.containsKey(threadId), config = config,
    )
}

/** The place a bot works now and the two changes a phone may make. It stays open after a change and shows the new place. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorksOnSheet(
    name: String,
    row: WorksOnRow,
    change: suspend (Boolean) -> WorksOnResult,
    onDismiss: () -> Unit,
) {
    val colors = Seira.colors
    val scope = rememberCoroutineScope()
    var changing by remember { mutableStateOf(false) }
    var refusal by remember { mutableStateOf<WorksOnRefusal?>(null) }

    fun request(ownServer: Boolean) {
        if (changing) return
        changing = true
        refusal = null
        scope.launch {
            try {
                refusal = (change(ownServer) as? WorksOnResult.Refused)?.reason
            } finally {
                changing = false
            }
        }
    }

    LaunchedEffect(row.place, row.working) { refusal = null }

    // The sheet stays until the computer answered: closing it would drop the request and hide a refusal.
    val dismissGate = remember { { value: SheetValue -> value != SheetValue.Hidden || !changing } }
    ModalBottomSheet(
        onDismissRequest = { if (!changing) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = dismissGate),
        containerColor = colors.sheet,
        shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp),
        tonalElevation = 0.dp,
        modifier = Modifier.testTag("works-on-sheet"),
    ) {
        Column(modifier = Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(
                text = stringResource(R.string.chat_works_on_where, name),
                style = SeiraType.title3,
                color = colors.ink,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) { selected = true }
                    .testTag("works-on-now")
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(worksOnPlaceRes(row.place)),
                    style = SeiraType.bodyMedium,
                    color = colors.ink,
                    modifier = Modifier.weight(1f),
                )
                Icon(SeiraIcons.Check, contentDescription = null, tint = colors.ink, modifier = Modifier.size(20.dp))
            }
            val enabled = !row.working && !changing
            if (row.offer.withoutComputer) {
                WorksOnChoiceRow(R.string.chat_works_on_without_computer, enabled) { request(ownServer = false) }
            }
            if (row.offer.ownServer) {
                WorksOnChoiceRow(R.string.chat_works_on_own_server, enabled) { request(ownServer = true) }
            }
            refusal?.let {
                val text = when (it) {
                    WorksOnRefusal.Forbidden -> stringResource(R.string.chat_works_on_forbidden)
                    WorksOnRefusal.Failed -> stringResource(R.string.chat_works_on_failed)
                    is WorksOnRefusal.Server -> it.sentence
                }
                WorksOnNote(text, colors.danger)
            }
            if (row.working) WorksOnNote(stringResource(R.string.chat_works_on_busy, name), colors.ink2)
            if (row.offer.withoutComputer || row.offer.ownServer) {
                WorksOnNote(stringResource(R.string.chat_works_on_whole_bot), colors.ink2)
            }
            if (row.canChange && row.keepsPlace) WorksOnNote(stringResource(R.string.chat_works_on_keeps_place), colors.ink2)
            WorksOnNote(stringResource(R.string.chat_works_on_other_places), colors.ink2)
        }
    }
}

@Composable
private fun WorksOnChoiceRow(@StringRes label: Int, enabled: Boolean, onClick: () -> Unit) {
    val colors = Seira.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), style = SeiraType.bodyMedium, color = if (enabled) colors.ink else colors.ink3)
    }
}

@Composable
private fun WorksOnNote(text: String, color: Color) {
    Text(text, style = SeiraType.caption, color = color, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
}
