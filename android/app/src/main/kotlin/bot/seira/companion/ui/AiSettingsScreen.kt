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
import bot.seira.companion.core.AiChoice
import bot.seira.companion.core.AiHelperState
import bot.seira.companion.core.AiImageChoice
import bot.seira.companion.core.AiImageDetail
import bot.seira.companion.core.AiImagesState
import bot.seira.companion.core.AiPoolMode
import bot.seira.companion.core.AiProviderState
import bot.seira.companion.core.AiService
import bot.seira.companion.core.AiSettings
import bot.seira.companion.core.Session
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.settings.GroupNote
import bot.seira.companion.ui.settings.PageActionPill
import bot.seira.companion.ui.settings.ReadOnlySetting
import bot.seira.companion.ui.settings.ReadOnlySettingsGroup
import bot.seira.companion.ui.theme.Seira

/**
 * The desktop's AI page, to read only: the computer changes these settings. As on the desktop, only an
 * owner or an admin has it, and only in Advanced mode.
 */
@Composable
internal fun AiSettingsScreen(onBack: () -> Unit) {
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
        PageTopBar(title = stringResource(R.string.ai_settings_title), onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
        ) {
            key(connection?.id) { LoadedAiSettings(session, live = status == Session.Status.Live) }
        }
    }
}

@Composable
private fun LoadedAiSettings(session: Session, live: Boolean) {
    var settings by remember { mutableStateOf<AiSettings?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(attempt, live) {
        failed = false
        val loaded = session.loadAiSettings()
        if (loaded == null) failed = true else settings = loaded
    }

    val current = settings
    when {
        failed -> Column(
            modifier = Modifier.padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.ai_settings_load_failed), color = Seira.colors.ink2)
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
        else -> AiSettingsGroups(current)
    }
}

@Composable
private fun AiSettingsGroups(settings: AiSettings) {
    GroupNote(stringResource(R.string.you_and_bots_note))

    ReadOnlySettingsGroup(
        stringResource(R.string.ai_settings_providers),
        settings.providers.map { ReadOnlySetting(aiName(it.name), stringResource(it.state.label)) },
    )
    ReadOnlySettingsGroup(
        stringResource(R.string.ai_settings_pool),
        listOfNotNull(
            settings.pool?.let { ReadOnlySetting(stringResource(R.string.ai_settings_share), onOff(it)) },
            settings.poolMode?.let {
                ReadOnlySetting(stringResource(R.string.ai_settings_mode), stringResource(it.label))
            },
        ) + settings.poolMembers.orEmpty().map { ReadOnlySetting(aiName(it.name), it.model) },
    )
    ReadOnlySettingsGroup(
        stringResource(R.string.ai_settings_limit),
        listOfNotNull(
            settings.continueAfterLimit?.let {
                ReadOnlySetting(stringResource(R.string.ai_settings_continue), onOff(it))
            },
            settings.savedResets?.let {
                ReadOnlySetting(stringResource(R.string.ai_settings_saved_reset), onOff(it))
            },
            settings.savedResetsKept?.let {
                ReadOnlySetting(stringResource(R.string.ai_settings_always_keep), it.toString())
            },
        ),
    )
    ReadOnlySettingsGroup(
        stringResource(R.string.ai_settings_backup),
        listOfNotNull(
            settings.recovery?.let { ReadOnlySetting(stringResource(R.string.ai_settings_recovery), onOff(it)) },
        ) + settings.backups.orEmpty().mapIndexed { index, backup -> numbered(index, backup) },
    )
    settings.accountRotation?.let {
        // The desktop gives this group no title.
        ReadOnlySettingsGroup(
            title = null,
            settings = listOf(ReadOnlySetting(stringResource(R.string.ai_settings_rotate), onOff(it))),
        )
    }
    ReadOnlySettingsGroup(
        stringResource(R.string.ai_settings_routing),
        listOfNotNull(
            settings.helpers?.let {
                ReadOnlySetting(stringResource(R.string.ai_settings_helpers), stringResource(it.label))
            },
            settings.helperService?.let {
                ReadOnlySetting(stringResource(R.string.ai_settings_provider), serviceName(it))
            },
            settings.roomRouting?.let {
                ReadOnlySetting(stringResource(R.string.ai_settings_room_routing), onOff(it))
            },
        ),
    )
    ReadOnlySettingsGroup(
        stringResource(R.string.ai_settings_images),
        listOfNotNull(
            settings.images?.let {
                ReadOnlySetting(stringResource(R.string.mobile_settings_status_label), stringResource(it.label))
            },
        ) + imageRows(stringResource(R.string.ai_settings_image_primary), settings.imagePrimary) +
            imageRows(stringResource(R.string.ai_settings_image_fallback), settings.imageFallback) +
            listOfNotNull(
                settings.imagesPerTurn?.let {
                    ReadOnlySetting(stringResource(R.string.ai_settings_images_per_turn), it.toString())
                },
                settings.imageDetail?.let {
                    ReadOnlySetting(stringResource(R.string.ai_settings_image_detail), stringResource(it.label))
                },
            ),
    )
}

@Composable
private fun imageRows(title: String, choice: AiImageChoice?): List<ReadOnlySetting> {
    if (choice == null) return emptyList()
    val service = choice.service?.let { serviceName(it) } ?: stringResource(R.string.ai_settings_image_none)
    return listOfNotNull(
        ReadOnlySetting(title, service),
        choice.model?.let { ReadOnlySetting(stringResource(R.string.mobile_model_68c2cc7f), it) },
    )
}

@Composable
private fun serviceName(service: AiService): String = service.product ?: stringResource(
    when (service) {
        AiService.CUSTOM -> R.string.ai_settings_custom
        AiService.CLOUD_PLAN -> R.string.ai_settings_cloud_plan
        else -> R.string.ai_settings_other
    },
)

@Composable
private fun numbered(index: Int, choice: AiChoice) = ReadOnlySetting("${index + 1}. ${aiName(choice.name)}", choice.model)

@Composable
private fun aiName(name: String?): String = name ?: stringResource(R.string.ai_settings_other)

@Composable
private fun onOff(on: Boolean): String =
    stringResource(if (on) R.string.desktop_settings_on else R.string.desktop_settings_off)

private val AiProviderState.label: Int
    get() = when (this) {
        AiProviderState.READY -> R.string.ai_settings_ready
        AiProviderState.NEEDS_SIGN_IN -> R.string.ai_settings_needs_sign_in
        AiProviderState.NOT_SET_UP -> R.string.ai_settings_not_set_up
        AiProviderState.OFF -> R.string.desktop_settings_off
    }

private val AiHelperState.label: Int
    get() = when (this) {
        AiHelperState.NOT_SET_UP -> R.string.ai_settings_not_set_up
        AiHelperState.ON -> R.string.desktop_settings_on
        AiHelperState.OFF -> R.string.desktop_settings_off
    }

private val AiImagesState.label: Int
    get() = when (this) {
        AiImagesState.NOT_SET_UP -> R.string.ai_settings_not_set_up
        AiImagesState.READY -> R.string.ai_settings_ready
        AiImagesState.BACKUP_ONLY -> R.string.ai_settings_images_backup_only
    }

private val AiImageDetail.label: Int
    get() = when (this) {
        AiImageDetail.LOW -> R.string.you_and_bots_effort_low
        AiImageDetail.MEDIUM -> R.string.you_and_bots_effort_medium
        AiImageDetail.HIGH -> R.string.you_and_bots_effort_high
    }

private val AiPoolMode.label: Int
    get() = when (this) {
        AiPoolMode.EVEN -> R.string.ai_settings_mode_even
        AiPoolMode.TURNS -> R.string.ai_settings_mode_turns
        AiPoolMode.IN_ORDER -> R.string.ai_settings_mode_in_order
    }
