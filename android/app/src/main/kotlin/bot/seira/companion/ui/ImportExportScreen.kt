package bot.seira.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.settings.GroupNote
import bot.seira.companion.ui.settings.ReadOnlySetting
import bot.seira.companion.ui.settings.ReadOnlySettingsGroup
import bot.seira.companion.ui.theme.Seira

/**
 * Where the desktop's Import & export page has each import and export. A phone can start none of them: the computer
 * refuses it. As on the desktop, only an owner or an admin has the page, and only in Advanced mode.
 */
@Composable
internal fun ImportExportScreen(onBack: () -> Unit) {
    val environment = LocalCompanion.current
    val connection by environment.session.connection.collectAsState()
    val advanced by environment.chatPreferences.advancedMode.collectAsState()
    if (!advanced || connection?.canAdminister != true) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    Column(modifier = Modifier.fillMaxSize().background(Seira.colors.app)) {
        PageTopBar(title = stringResource(R.string.import_export_title), onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
        ) {
            GroupNote(stringResource(R.string.import_export_note))
            ReadOnlySettingsGroup(
                stringResource(R.string.import_export_bring_in),
                listOf(
                    ReadOnlySetting(stringResource(R.string.import_export_other_ai)),
                    ReadOnlySetting(stringResource(R.string.import_export_grok_bot)),
                    ReadOnlySetting(stringResource(R.string.import_export_import_backup)),
                    ReadOnlySetting(stringResource(R.string.import_export_other_server)),
                ),
            )
            ReadOnlySettingsGroup(
                stringResource(R.string.import_export_take_out),
                listOf(ReadOnlySetting(stringResource(R.string.import_export_export_backup))),
            )
        }
    }
}
