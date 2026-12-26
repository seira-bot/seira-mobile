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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.CompanionState
import bot.seira.companion.core.Session
import bot.seira.companion.core.VaultBots
import bot.seira.companion.core.VaultNames
import bot.seira.companion.core.VaultResult
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.settings.GroupNote
import bot.seira.companion.ui.settings.PageActionPill
import bot.seira.companion.ui.settings.ReadOnlySetting
import bot.seira.companion.ui.settings.ReadOnlySettingsGroup
import bot.seira.companion.ui.theme.Seira
import java.text.Collator
import java.util.Locale

/**
 * The names in the desktop's Vault, to read only: the computer changes it. As on the desktop, only an owner or an
 * admin has it, and only in Advanced mode. The answer lives in this page alone and goes away with it.
 */
@Composable
internal fun VaultScreen(onBack: () -> Unit) {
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
        PageTopBar(title = stringResource(R.string.vault_title), onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
        ) {
            key(connection?.id) { LoadedVault(session, live = status == Session.Status.Live) }
        }
    }
}

@Composable
private fun LoadedVault(session: Session, live: Boolean) {
    var loaded by remember { mutableStateOf<VaultResult?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val state by session.state.collectAsState()

    LaunchedEffect(attempt, live) {
        val known = loaded
        if (known !is VaultResult.Names) loaded = null
        val result = session.loadVaultNames()
        // A phone that lost its connection keeps the names while the page is open. A computer that is connected and
        // refuses or fails takes them away: this pairing may have lost its rights.
        if (live || result is VaultResult.Names || known !is VaultResult.Names) loaded = result
    }

    when (val result = loaded) {
        VaultResult.NotAvailable -> Text(
            stringResource(R.string.vault_not_sent),
            color = Seira.colors.ink2,
            modifier = Modifier.padding(top = 8.dp),
        )
        else -> {
            GroupNote(stringResource(R.string.vault_note))
            when (result) {
                is VaultResult.Names -> VaultGroups(result.names, state)
                VaultResult.Failed -> Column(
                    modifier = Modifier.padding(top = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.vault_load_failed), color = Seira.colors.ink2)
                    PageActionPill(text = stringResource(R.string.home2_try_again), onClick = { attempt++ })
                }
                else -> Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                }
            }
        }
    }
}

@Composable
private fun VaultGroups(names: VaultNames, state: CompanionState) {
    // The computer sends each list as it stores it; the desktop sorts by name.
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val alphabet = remember(locale) { Collator.getInstance(locale) }
    if (names.isEmpty) GroupNote(stringResource(R.string.vault_empty))
    val twoFactor = stringResource(R.string.vault_two_factor)
    ReadOnlySettingsGroup(
        stringResource(R.string.vault_logins),
        names.logins.sortedWith { a, b -> alphabet.compare(a.site, b.site) }.map { login ->
            val parts = listOfNotNull(whoMayUse(login.bots, state), twoFactor.takeIf { login.hasTwoFactorKey })
            ReadOnlySetting(login.site, parts.joinToString(" · ").ifEmpty { null })
        },
    )
    ReadOnlySettingsGroup(
        stringResource(R.string.vault_secrets),
        names.secrets.sortedWith { a, b -> alphabet.compare(a.name, b.name) }.map { secret ->
            ReadOnlySetting(secret.name, whoMayUse(secret.bots, state))
        },
    )
    val connected = stringResource(R.string.settings_state_connected)
    ReadOnlySettingsGroup(
        stringResource(R.string.vault_manager),
        listOfNotNull(
            ReadOnlySetting("1Password", connected).takeIf { names.onePassword },
            ReadOnlySetting("Bitwarden", connected).takeIf { names.bitwarden },
        ),
    )
}

/** An id that this phone has no bot for is left out: such a bot is deleted, or the computer does not show it here. */
@Composable
private fun whoMayUse(bots: VaultBots, state: CompanionState): String? = when (bots) {
    VaultBots.All -> stringResource(R.string.vault_all_bots)
    VaultBots.Unknown -> null
    is VaultBots.Only -> {
        val known = bots.ids.mapNotNull { state.bot(it)?.name }
        when {
            known.isNotEmpty() -> known.joinToString(", ")
            bots.ids.isEmpty() -> stringResource(R.string.vault_no_bots)
            else -> stringResource(R.string.vault_other_bots)
        }
    }
}
