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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.BrowserNotice
import bot.seira.companion.core.DesktopSettings
import bot.seira.companion.core.PrivateDesktops
import bot.seira.companion.core.Session
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.settings.GroupNote
import bot.seira.companion.ui.settings.PageActionPill
import bot.seira.companion.ui.settings.ReadOnlySetting
import bot.seira.companion.ui.settings.ReadOnlySettingsGroup
import bot.seira.companion.ui.theme.Seira

/** The desktop's Desktops & browser page, to read only: the computer changes these settings. */
@Composable
internal fun DesktopSettingsScreen(onBack: () -> Unit) {
    val session = LocalCompanion.current.session
    val connection by session.connection.collectAsState()
    val status by session.status.collectAsState()

    Column(modifier = Modifier.fillMaxSize().background(Seira.colors.app)) {
        PageTopBar(title = stringResource(R.string.desktop_settings_title), onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
        ) {
            key(connection?.id) { LoadedDesktopSettings(session, live = status == Session.Status.Live) }
        }
    }
}

@Composable
private fun LoadedDesktopSettings(session: Session, live: Boolean) {
    var settings by remember { mutableStateOf<DesktopSettings?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(attempt, live) {
        failed = false
        val config = session.configStatus()
        if (config == null) failed = true else settings = DesktopSettings.from(config)
    }

    val current = settings
    when {
        failed -> Column(
            modifier = Modifier.padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.desktop_settings_load_failed), color = Seira.colors.ink2)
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
        else -> DesktopSettingsGroups(current)
    }
}

@Composable
private fun DesktopSettingsGroups(settings: DesktopSettings) {
    GroupNote(stringResource(R.string.desktop_settings_note))

    settings.builtInBrowser?.let { on ->
        ReadOnlySettingsGroup(
            stringResource(R.string.desktop_settings_browser),
            listOf(ReadOnlySetting(stringResource(R.string.desktop_settings_built_in), onOff(on))),
        )
        settings.browserNotice?.let { GroupNote(stringResource(it.label)) }
    }

    ReadOnlySettingsGroup(
        stringResource(R.string.desktop_settings_desktops),
        listOfNotNull(
            settings.privateDesktops?.let {
                ReadOnlySetting(stringResource(R.string.desktop_settings_private), stringResource(it.label))
            },
            settings.ownServers?.let {
                ReadOnlySetting(stringResource(R.string.desktop_settings_own_servers), setUp(it))
            },
            settings.cloudVm?.let {
                ReadOnlySetting(stringResource(R.string.mobile_cloud_vm_26ca291f), setUp(it))
            },
        ),
    )

    settings.browserProfiles?.let { names ->
        ReadOnlySettingsGroup(
            stringResource(R.string.desktop_settings_profiles),
            names.ifEmpty { listOf(stringResource(R.string.desktop_settings_no_profiles)) }.map { ReadOnlySetting(it) },
        )
    }

    settings.savedSteps?.let { on ->
        ReadOnlySettingsGroup(
            stringResource(R.string.desktop_settings_automation),
            listOf(ReadOnlySetting(stringResource(R.string.desktop_settings_saved_steps), onOff(on))),
        )
    }
}

@Composable
private fun setUp(configured: Boolean): String =
    stringResource(if (configured) R.string.desktop_settings_set_up else R.string.desktop_settings_not_set_up)

@Composable
private fun onOff(on: Boolean): String =
    stringResource(if (on) R.string.desktop_settings_on else R.string.desktop_settings_off)

private val BrowserNotice.label: Int
    get() = when (this) {
        BrowserNotice.INSTALLS_FIRST -> R.string.desktop_settings_installs_first
        BrowserNotice.NOT_INSTALLED -> R.string.desktop_settings_not_installed
        BrowserNotice.UNAVAILABLE -> R.string.desktop_settings_unavailable
    }

private val PrivateDesktops.label: Int
    get() = when (this) {
        PrivateDesktops.SHARED -> R.string.desktop_settings_shared
        PrivateDesktops.PER_BOT -> R.string.desktop_settings_per_bot
    }
