package bot.seira.companion.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.BackupNote
import bot.seira.companion.core.Bot
import bot.seira.companion.core.BotModelChange
import bot.seira.companion.core.BotModelRefusal
import bot.seira.companion.core.BotModelResult
import bot.seira.companion.core.BotModelSettings
import bot.seira.companion.core.ConfigStatus
import bot.seira.companion.core.Instance
import bot.seira.companion.core.KeepWarmChoice
import bot.seira.companion.core.ModelSelection
import bot.seira.companion.ui.ChoicePicker
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.VoiceChoice
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraType
import kotlinx.coroutines.launch

/** The order of a bot's backup models. Every change is saved at once, as on the desktop. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BackupModelsEditor(
    bot: Bot,
    saved: List<ModelSelection>,
    instances: List<Instance>,
    loaded: Boolean,
    config: ConfigStatus?,
) {
    val session = LocalCompanion.current.session
    val scope = rememberCoroutineScope()
    var pending by remember(bot.id) { mutableStateOf<List<ModelSelection>?>(null) }
    var refusal by remember(bot.id) { mutableStateOf<BotModelRefusal?>(null) }
    val chain = pending ?: saved
    val enabled = pending == null
    val save = { next: List<ModelSelection> ->
        if (pending == null && next != saved) {
            pending = next
            refusal = null
            scope.launch {
                try {
                    val result = session.changeBotModelSettings(bot.id, BotModelChange.Backups(next))
                    refusal = (result as? BotModelResult.Refused)?.reason
                } finally {
                    pending = null
                }
            }
        }
    }

    EditorColumn(
        title = stringResource(R.string.profile_backup_models),
        note = stringResource(R.string.profile_backup_models_note),
        refusal = refusal,
        modifier = Modifier.testTag("profile-backup-models"),
    ) {
        chain.forEachIndexed { index, backup ->
            val name = BotModelSettings.providerName(backup.instanceId, instances)
            val place = "${index + 1}. $name"
            Column(modifier = Modifier.fillMaxWidth()) {
                ChoicePicker(
                    label = place,
                    choices = BotModelSettings.models(index, bot.modelSelection, chain, instances)
                        .map { VoiceChoice(id = it.id, label = it.label, detail = null, enabled = true) },
                    selected = backup.model,
                    enabled = enabled,
                    onSelect = { model -> save(chain.mapIndexed { at, entry -> if (at == index) ModelSelection(entry.instanceId, model) else entry }) },
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (chain.size > 1) {
                        EntryButton(
                            text = stringResource(R.string.mobile_move_up_b4f57cd0),
                            description = "${stringResource(R.string.mobile_move_up_b4f57cd0)}, $place",
                            enabled = enabled && index > 0,
                            onClick = { save(BotModelSettings.moved(chain, index, -1)) },
                        )
                        EntryButton(
                            text = stringResource(R.string.mobile_move_down_260ff8ae),
                            description = "${stringResource(R.string.mobile_move_down_260ff8ae)}, $place",
                            enabled = enabled && index < chain.lastIndex,
                            onClick = { save(BotModelSettings.moved(chain, index, 1)) },
                        )
                    }
                    EntryButton(
                        text = stringResource(R.string.mobile_remove_e963907d),
                        description = stringResource(R.string.profile_backup_remove, place),
                        enabled = enabled,
                        onClick = { save(chain.filterIndexed { at, _ -> at != index }) },
                    )
                }
            }
        }
        if (chain.size < BotModelSettings.MAX_BACKUPS) {
            val offers = BotModelSettings.offers(bot.modelSelection, chain, instances, config)
            // An empty list of AIs means that it did not load, which the page reports on its own.
            val none = loaded && instances.isNotEmpty() && offers.isEmpty()
            ChoicePicker(
                label = stringResource(R.string.profile_backup_add),
                choices = if (none) {
                    listOf(VoiceChoice(id = "", label = stringResource(R.string.profile_backup_none_available), detail = null, enabled = false))
                } else {
                    offers.map { offer ->
                        VoiceChoice(
                            id = offer.instance.instanceId,
                            label = BotModelSettings.providerName(offer.instance.instanceId, instances),
                            detail = offer.note?.let { noteText(it) },
                            enabled = true,
                        )
                    }
                },
                selected = "",
                enabled = enabled && offers.isNotEmpty(),
                onSelect = { id ->
                    offers.firstOrNull { it.instance.instanceId == id }?.let { save(chain + ModelSelection(id, it.model)) }
                },
            )
        }
    }
}

/** Whether idle Claude threads of this bot keep their cache: as the workspace, always or never. */
@Composable
internal fun KeepWarmEditor(bot: Bot, saved: KeepWarmChoice, workspaceOn: Boolean) {
    val session = LocalCompanion.current.session
    val scope = rememberCoroutineScope()
    val follow = if (workspaceOn) KeepWarmChoice.FOLLOWS_ON else KeepWarmChoice.FOLLOWS_OFF
    var pending by remember(bot.id) { mutableStateOf<KeepWarmChoice?>(null) }
    var refusal by remember(bot.id) { mutableStateOf<BotModelRefusal?>(null) }
    val choices = listOf(follow, KeepWarmChoice.ON, KeepWarmChoice.OFF)

    EditorColumn(
        title = stringResource(R.string.profile_keep_warm),
        note = stringResource(R.string.profile_keep_warm_note),
        refusal = refusal,
        modifier = Modifier.testTag("profile-keep-warm"),
    ) {
        ChoicePicker(
            label = stringResource(R.string.profile_keep_warm),
            choices = choices.map { VoiceChoice(id = it.name, label = keepWarmLabel(it), detail = null, enabled = true) },
            selected = (pending ?: saved).name,
            enabled = pending == null,
            onSelect = { id ->
                val next = choices.firstOrNull { it.name == id }
                if (next != null && next != saved && pending == null) {
                    pending = next
                    refusal = null
                    val own = when (next) {
                        KeepWarmChoice.ON -> true
                        KeepWarmChoice.OFF -> false
                        KeepWarmChoice.FOLLOWS_ON, KeepWarmChoice.FOLLOWS_OFF -> null
                    }
                    scope.launch {
                        try {
                            val result = session.changeBotModelSettings(bot.id, BotModelChange.KeepWarm(own))
                            refusal = (result as? BotModelResult.Refused)?.reason
                        } finally {
                            pending = null
                        }
                    }
                }
            },
        )
    }
}

@Composable
internal fun keepWarmLabel(choice: KeepWarmChoice): String = when (choice) {
    KeepWarmChoice.FOLLOWS_ON -> stringResource(R.string.profile_keep_warm_follow, stringResource(R.string.profile_keep_warm_on))
    KeepWarmChoice.FOLLOWS_OFF -> stringResource(R.string.profile_keep_warm_follow, stringResource(R.string.profile_keep_warm_off))
    KeepWarmChoice.ON -> stringResource(R.string.profile_keep_warm_on)
    KeepWarmChoice.OFF -> stringResource(R.string.profile_keep_warm_off)
}

@Composable
private fun EditorColumn(
    title: String,
    note: String,
    refusal: BotModelRefusal?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = Seira.colors
    Column(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = SeiraType.bodyMedium, color = colors.ink)
            Text(text = note, style = SeiraType.callout, color = colors.ink3)
        }
        content()
        if (refusal != null) {
            Text(
                text = refusalText(refusal),
                style = SeiraType.callout,
                color = colors.danger,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

@Composable
private fun EntryButton(text: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.semantics { contentDescription = description },
    ) { Text(text) }
}

@Composable
private fun noteText(note: BackupNote): String = stringResource(
    when (note) {
        BackupNote.SAME_ACCOUNT -> R.string.profile_backup_same_account
        BackupNote.OTHER_SIGN_IN -> R.string.profile_backup_other_sign_in
    },
)

@Composable
private fun refusalText(refusal: BotModelRefusal): String = when (refusal) {
    BotModelRefusal.NeedsUpdate -> stringResource(R.string.profile_model_needs_update)
    BotModelRefusal.Forbidden -> stringResource(R.string.chat_works_on_forbidden)
    is BotModelRefusal.Server -> refusal.sentence
    BotModelRefusal.Failed -> stringResource(R.string.profile_model_failed)
}
