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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.BrowserNotice
import bot.seira.companion.core.DesktopSettings
import bot.seira.companion.core.PrivateDesktops
import bot.seira.companion.core.Session
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.settings.GroupCard
import bot.seira.companion.ui.settings.GroupNote
import bot.seira.companion.ui.settings.GroupTitle
import bot.seira.companion.ui.settings.PageActionPill
import bot.seira.companion.ui.settings.RowDivider
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraType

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
        ReadOnlyGroup(R.string.desktop_settings_browser, listOf(stringResource(R.string.desktop_settings_built_in) to onOff(on)))
        settings.browserNotice?.let { GroupNote(stringResource(it.label)) }
    }

    val notSetUp = stringResource(R.string.desktop_settings_not_set_up)
    val setUp = stringResource(R.string.desktop_settings_set_up)
    val desktops = listOfNotNull(
        settings.privateDesktops?.let { stringResource(R.string.desktop_settings_private) to stringResource(it.label) },
        settings.ownServers?.let { stringResource(R.string.desktop_settings_own_servers) to if (it) setUp else notSetUp },
        settings.cloudVm?.let { stringResource(R.string.mobile_cloud_vm_26ca291f) to if (it) setUp else notSetUp },
    )
    if (desktops.isNotEmpty()) ReadOnlyGroup(R.string.desktop_settings_desktops, desktops)

    settings.browserProfiles?.let { names ->
        ReadOnlyGroup(
            R.string.desktop_settings_profiles,
            names.ifEmpty { listOf(stringResource(R.string.desktop_settings_no_profiles)) }.map { it to null },
        )
    }

    settings.savedSteps?.let { on ->
        ReadOnlyGroup(
            R.string.desktop_settings_automation,
            listOf(stringResource(R.string.desktop_settings_saved_steps) to onOff(on)),
        )
    }
}

/** Each row is a name and, where there is one, its value. */
@Composable
private fun ReadOnlyGroup(title: Int, rows: List<Pair<String, String?>>) {
    GroupTitle(stringResource(title))
    GroupCard {
        rows.forEachIndexed { index, (name, value) ->
            if (index > 0) RowDivider()
            DesignRow(
                title = name,
                modifier = Modifier.semantics(mergeDescendants = true) {},
                trailing = if (value != null) {
                    { Text(value, style = SeiraType.body, color = Seira.colors.ink2) }
                } else {
                    null
                },
            )
        }
    }
}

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
