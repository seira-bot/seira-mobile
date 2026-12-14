package bot.seira.companion.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.Bot
import bot.seira.companion.core.Session
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.settings.GroupCard
import bot.seira.companion.ui.settings.PageActionPill
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraType
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull

/** Desktop's Archived bots: the bots taken off the list, each with Restore. */
internal object ArchivedBots {
    fun of(bots: List<Bot>): List<Bot> = bots.filter { it.hidden == true && (it.movedTo == null || it.movedTo == JsonNull) }.sortedBy { it.name.lowercase() }
}

/** Advanced mode, admin pairing only: restoring patches `hidden`, which the computer takes from an admin only. */
@Composable
internal fun ArchivedBotsScreen(onBack: () -> Unit) {
    val environment = LocalCompanion.current
    val session = environment.session
    val state by session.state.collectAsState()
    val advanced by environment.chatPreferences.advancedMode.collectAsState()
    val connection by session.connection.collectAsState()
    val runtimeEpoch by session.runtimeEpoch.collectAsState()
    val status by session.status.collectAsState()
    val supportedAccess by session.archiveAccess.collectAsState()
    val access = remember(session) { session.accessBinding() }
    if (!advanced || connection?.canAdminister != true ||
        status == Session.Status.Unauthorized ||
        access == null || access != supportedAccess || access.runtime.epoch != runtimeEpoch || !session.isServing(access)
    ) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val archived = ArchivedBots.of(state.bots)
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(archived.isEmpty(), busy) { if (archived.isEmpty() && !busy) onBack() }

    fun restore(bots: List<Bot>) {
        if (busy || bots.isEmpty() || !environment.chatPreferences.advancedMode.value || !session.isServing(access)) return
        busy = true
        failure = null
        scope.launch {
            var restored = 0
            try {
                for (bot in bots) {
                    if (!environment.chatPreferences.advancedMode.value || !session.isServing(access)) break
                    val result = session.setArchived(bot.id, archived = false, expected = access)
                    if (result != Session.ArchiveResult.SAVED) {
                        failure = if (result == Session.ArchiveResult.FORBIDDEN) {
                            R.string.chat_works_on_forbidden
                        } else {
                            R.string.auto2_failed
                        }
                        break
                    }
                    restored++
                }
            } finally {
                busy = false
            }
            if (restored == 1 && bots.size == 1) {
                Toast.makeText(context, context.getString(R.string.archived_restored, bots.first().name), Toast.LENGTH_SHORT).show()
            } else if (restored > 0) {
                Toast.makeText(context, context.getString(R.string.archived_restored_many, restored), Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(Seira.colors.app)) {
        PageTopBar(
            title = stringResource(R.string.archived_title),
            onBack = onBack,
            trailing = if (archived.size > 1) {
                {
                    PageActionPill(
                        text = stringResource(R.string.archived_restore_all),
                        enabled = !busy,
                        onClick = { restore(archived) },
                        modifier = Modifier.testTag("archived-restore-all"),
                    )
                }
            } else {
                null
            },
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.archived_subtitle), style = SeiraType.callout, color = Seira.colors.ink2)
            failure?.let { message ->
                Text(
                    stringResource(message),
                    style = SeiraType.callout,
                    color = Seira.colors.danger,
                    modifier = Modifier.testTag("archived-failed"),
                )
            }
            GroupCard {
                archived.forEachIndexed { index, bot ->
                    if (index > 0) HorizontalDivider(color = Seira.colors.hairline)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BotAvatar(bot = bot, size = 36.dp, animated = false)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(bot.name, style = SeiraType.bodyMedium, color = Seira.colors.ink, maxLines = 1)
                            if (bot.title.isNotBlank()) {
                                Text(bot.title, style = SeiraType.caption, color = Seira.colors.ink3, maxLines = 1)
                            }
                        }
                        TextButton(
                            enabled = !busy,
                            onClick = { restore(listOf(bot)) },
                            modifier = Modifier.testTag("archived-restore-${bot.id}"),
                        ) { Text(stringResource(R.string.archived_restore)) }
                    }
                }
            }
        }
    }
}
