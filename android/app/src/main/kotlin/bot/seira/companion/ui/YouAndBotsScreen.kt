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
import bot.seira.companion.core.BotMemoryLimit
import bot.seira.companion.core.ConfigStatus
import bot.seira.companion.core.NewBotEffort
import bot.seira.companion.core.Session
import bot.seira.companion.core.YouAndBotsSettings
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.settings.GroupNote
import bot.seira.companion.ui.settings.PageActionPill
import bot.seira.companion.ui.settings.ReadOnlySetting
import bot.seira.companion.ui.settings.ReadOnlySettingsGroup
import bot.seira.companion.ui.theme.Seira

/** The desktop's "You and your bots" settings, to read. The computer is the only place that changes them. */
@Composable
internal fun YouAndBotsScreen(onBack: () -> Unit) {
    val session = LocalCompanion.current.session
    val connection by session.connection.collectAsState()
    val status by session.status.collectAsState()
    val connectionId = connection?.id
    val live = status == Session.Status.Live
    var config by remember(connectionId) { mutableStateOf<ConfigStatus?>(null) }
    var failed by remember(connectionId) { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(connectionId, live, attempt) {
        failed = false
        val loaded = session.configStatus()
        if (loaded != null) config = loaded else failed = config == null
    }

    Column(modifier = Modifier.fillMaxSize().background(Seira.colors.app)) {
        PageTopBar(title = stringResource(R.string.you_and_bots_title), onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            val current = config?.let { YouAndBotsSettings.of(it, canAdminister = connection?.canAdminister == true) }
            when {
                current != null -> YouAndBotsRows(current)
                failed -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.you_and_bots_load_failed), color = Seira.colors.ink2)
                    PageActionPill(text = stringResource(R.string.home2_try_again), onClick = { attempt++ })
                }
                else -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                }
            }
        }
    }
}

@Composable
private fun YouAndBotsRows(settings: YouAndBotsSettings) {
    val name = settings.name?.let { ReadOnlySetting(stringResource(R.string.you_and_bots_name), it) }
    val effort = settings.newBotEffort?.let {
        ReadOnlySetting(stringResource(R.string.you_and_bots_effort), stringResource(it.label))
    }
    val groupTurn = settings.groupTurnMinutes?.let {
        ReadOnlySetting(stringResource(R.string.you_and_bots_group_turn), minutesText(it))
    }
    val toolTime = settings.toolTimeMinutes?.let {
        ReadOnlySetting(stringResource(R.string.you_and_bots_tool_time), minutesText(it))
    }
    val memory = settings.botMemory?.let {
        ReadOnlySetting(stringResource(R.string.you_and_bots_memory), memoryText(it))
    }
    val threads = settings.parallelThreads?.let {
        ReadOnlySetting(stringResource(R.string.you_and_bots_threads), it.toString())
    }

    GroupNote(stringResource(R.string.you_and_bots_note))
    ReadOnlySettingsGroup(stringResource(R.string.you_and_bots_about_you), listOfNotNull(name))
    ReadOnlySettingsGroup(stringResource(R.string.you_and_bots_new_bots), listOfNotNull(effort))
    ReadOnlySettingsGroup(
        stringResource(R.string.you_and_bots_limits),
        listOfNotNull(groupTurn, toolTime, memory, threads),
    )
}

@Composable
private fun minutesText(minutes: Int): String = pluralStringResource(R.plurals.mobile_minutes_count, minutes, minutes)

@Composable
private fun memoryText(limit: BotMemoryLimit): String = when (limit) {
    is BotMemoryLimit.Fixed -> stringResource(R.string.you_and_bots_memory_gb, limit.gb)
    is BotMemoryLimit.Auto -> stringResource(R.string.you_and_bots_memory_auto, limit.gb)
}

private val NewBotEffort.label: Int
    get() = when (this) {
        NewBotEffort.PROVIDER_DEFAULT -> R.string.you_and_bots_effort_default
        NewBotEffort.NONE -> R.string.you_and_bots_effort_none
        NewBotEffort.LOW -> R.string.you_and_bots_effort_low
        NewBotEffort.MEDIUM -> R.string.you_and_bots_effort_medium
        NewBotEffort.HIGH -> R.string.you_and_bots_effort_high
        NewBotEffort.XHIGH -> R.string.you_and_bots_effort_xhigh
        NewBotEffort.MAX -> R.string.you_and_bots_effort_max
    }
