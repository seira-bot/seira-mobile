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
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.CallModeBlock
import bot.seira.companion.ui.LiveCallRules
import bot.seira.companion.ui.localizedMobileCopy
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.theme.SeiraType

/** The two call modes: Live, which a phone uses, and Take turns, which only the computer has. Nothing to choose here. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CallModeSheet(block: CallModeBlock?, onSettings: () -> Unit, onDismiss: () -> Unit) {
    val colors = Seira.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.sheet,
        shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp),
        tonalElevation = 0.dp,
        modifier = Modifier.testTag("call-mode-sheet"),
    ) {
        Column(modifier = Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(
                text = stringResource(R.string.composer_tool_call_mode),
                style = SeiraType.title3,
                color = colors.ink,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            CallModeRow(
                R.string.composer_call_mode_live,
                listOf(R.string.composer_call_mode_used_here, R.string.composer_call_mode_live_hint),
                current = true,
                modifier = Modifier.testTag("call-mode-live"),
            )
            block?.let {
                Text(
                    text = callModeReason(it),
                    style = SeiraType.caption,
                    color = colors.ink,
                    modifier = Modifier.testTag("call-mode-reason").padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }
            CallModeRow(
                R.string.composer_call_mode_turns,
                listOf(R.string.composer_call_mode_turns_where),
                current = false,
                modifier = Modifier.testTag("call-mode-turns"),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onSettings)
                    .testTag("call-mode-settings")
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.mobile_live_call_settings_7815e15d),
                    style = SeiraType.bodyMedium,
                    color = colors.ink,
                    modifier = Modifier.weight(1f),
                )
                Icon(SeiraIcons.ChevronRight, contentDescription = null, tint = colors.ink3, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun callModeReason(block: CallModeBlock): String = when (block) {
    CallModeBlock.OnThisPhone -> stringResource(R.string.composer_call_mode_on_this_phone)
    is CallModeBlock.Busy -> localizedMobileCopy(LiveCallRules.busyMessage(block.call))
    CallModeBlock.NeedsKey ->
        stringResource(R.string.composer_call_mode_no_key) + "\n" + localizedMobileCopy(LiveCallRules.NEEDS_KEY_MESSAGE)
}

@Composable
private fun CallModeRow(@StringRes title: Int, notes: List<Int>, current: Boolean, modifier: Modifier = Modifier) {
    val colors = Seira.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { if (current) selected = true }
            .heightIn(min = 56.dp)
            .padding(horizontal = 20.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(title), style = SeiraType.bodyMedium, color = colors.ink)
            notes.forEach { Text(stringResource(it), style = SeiraType.caption, color = colors.ink2) }
        }
        if (current) {
            Icon(SeiraIcons.Check, contentDescription = null, tint = colors.ink, modifier = Modifier.size(20.dp))
        }
    }
}
