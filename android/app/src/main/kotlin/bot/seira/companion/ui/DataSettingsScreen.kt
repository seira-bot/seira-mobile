package bot.seira.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.DataLimit
import bot.seira.companion.core.DataSettings
import bot.seira.companion.core.Session
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.settings.GroupNote
import bot.seira.companion.ui.settings.PageActionPill
import bot.seira.companion.ui.settings.ReadOnlySetting
import bot.seira.companion.ui.settings.ReadOnlySettingsGroup
import bot.seira.companion.ui.theme.Seira

/**
 * The desktop's Data page, to read only: the computer changes these settings. As on the desktop, only an
 * owner or an admin has it, and only in Advanced mode.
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
        current.isEmpty -> Text(
            stringResource(R.string.desktop_settings_empty),
            color = Seira.colors.ink2,
            modifier = Modifier.padding(top = 8.dp),
        )
        else -> DataSettingsGroups(current)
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
