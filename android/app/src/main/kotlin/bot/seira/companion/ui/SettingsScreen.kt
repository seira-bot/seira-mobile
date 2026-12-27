package bot.seira.companion.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import bot.seira.companion.BuildConfig
import bot.seira.companion.R
import bot.seira.companion.assistant.DefaultAssistant
import bot.seira.companion.character.SeiraCharacter
import bot.seira.companion.core.ActivityDetail
import bot.seira.companion.core.AppLanguages
import bot.seira.companion.core.AiUsageRules
import bot.seira.companion.core.ComputerNotVerifiedException
import bot.seira.companion.core.HelpRow
import bot.seira.companion.core.RosterDensity
import bot.seira.companion.core.SeiraLook
import bot.seira.companion.core.TextScale
import bot.seira.companion.core.Session
import bot.seira.companion.core.VoiceLanguages
import bot.seira.companion.locale.AppLanguage
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.settings.AboutSheet
import bot.seira.companion.ui.settings.AppearanceRowKind
import bot.seira.companion.ui.settings.ChatRowKind
import bot.seira.companion.ui.settings.Chevron
import bot.seira.companion.ui.settings.ChipChoiceRow
import bot.seira.companion.ui.settings.ChoiceSheet
import bot.seira.companion.ui.settings.ConfirmSheet
import bot.seira.companion.ui.settings.GroupCard
import bot.seira.companion.ui.settings.GroupNote
import bot.seira.companion.ui.settings.GroupTitle
import bot.seira.companion.ui.settings.LanguageSheet
import bot.seira.companion.ui.settings.PhoneAppsSection
import bot.seira.companion.ui.settings.RowDivider
import bot.seira.companion.ui.settings.SettingsGroup
import bot.seira.companion.ui.settings.SettingsLayout
import bot.seira.companion.ui.settings.ValueWithChevron
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.theme.SeiraType
import bot.seira.companion.ui.theme.ThemeMode
import bot.seira.companion.ui.usage.PlanUsageRules
import kotlinx.coroutines.launch

/**
 * Phone settings. Almost everything else lives on the computer, because losing
 * the phone must not mean losing the ability to lock it out. The screen is also
 * the one the unpaired home reaches, so the actions that need a pairing are
 * simply absent without one.
 */
@Composable
internal fun SettingsScreen(
    onBack: () -> Unit,
    onOpenRoutines: (() -> Unit)? = null,
    onOpenConnectedApps: (() -> Unit)? = null,
    onOpenAiUsage: (() -> Unit)? = null,
    onConnect: (() -> Unit)? = null,
    accounts: AccountInfoSource? = null,
    callsEnabled: Boolean = BuildConfig.LIVE_CALLS,
    alwaysOnAvailable: Boolean = BuildConfig.ALWAYS_ON,
    onOpenComputers: (() -> Unit)? = null,
    onOpenPhoneDevices: (() -> Unit)? = null,
    onOpenAiSettings: (() -> Unit)? = null,
    onOpenYouAndBots: (() -> Unit)? = null,
    onOpenAnnouncements: (() -> Unit)? = null,
    onOpenDesktopSettings: (() -> Unit)? = null,
    onOpenVault: (() -> Unit)? = null,
    onOpenSpending: (() -> Unit)? = null,
    onOpenImportExport: (() -> Unit)? = null,
    onOpenDataSettings: (() -> Unit)? = null,
    onOpenPeople: (() -> Unit)? = null,
) {
    val environment = LocalCompanion.current
    val session = environment.session
    val connection by session.connection.collectAsState()
    val connections by session.connections.collectAsState()
    val status by session.status.collectAsState()
    val computerNotVerified by session.computerNotVerified.collectAsState()
    val notifications by environment.notifications.access.collectAsState()
    val activityDetail by environment.chatPreferences.activityDetail.collectAsState()
    val themeMode by environment.chatPreferences.themeMode.collectAsState()
    val rosterDensity by environment.chatPreferences.rosterDensity.collectAsState()
    val voiceLanguage by environment.chatPreferences.voiceLanguage.collectAsState()
    val networkSpeech by environment.chatPreferences.networkSpeech.collectAsState()
    val liveCaptions by environment.chatPreferences.liveCaptions.collectAsState()
    val advancedMode by environment.chatPreferences.advancedMode.collectAsState()
    val botColorBubbles by environment.chatPreferences.botColorBubbles.collectAsState()
    val textScalePercent by environment.chatPreferences.textScalePercent.collectAsState()
    val alwaysOnEnabled by environment.alwaysOnEnabled.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val colors = Seira.colors
    val bound = connection

    var confirmingSignOut by remember { mutableStateOf(false) }
    var choosingActivity by remember { mutableStateOf(false) }
    var choosingVoiceLanguage by remember { mutableStateOf(false) }
    var choosingDisplayLanguage by remember { mutableStateOf(false) }
    val appLanguage = remember(context) { AppLanguage(context) }
    var displayLanguage by remember { mutableStateOf(appLanguage.current()) }
    var editingQuickReplies by remember { mutableStateOf(false) }
    var showingAbout by rememberSaveable { mutableStateOf(false) }
    var showingLiveSettings by rememberSaveable { mutableStateOf(false) }
    var liveVoice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(connection?.id, status, showingLiveSettings) {
        if (connection == null || status != Session.Status.Live || showingLiveSettings) return@LaunchedEffect
        liveVoice = session.liveSettings()?.let { LiveCallRules.voiceLabel(it.voice) }
    }

    var channelStates by remember { mutableStateOf(readChannelStates(context)) }
    val assistantAvailable = remember { DefaultAssistant.available(context) }
    var seiraIsAssistant by remember { mutableStateOf(DefaultAssistant.isSeira(context)) }
    LifecycleResumeEffect(Unit) {
        environment.notifications.refresh()
        channelStates = readChannelStates(context)
        displayLanguage = appLanguage.current()
        seiraIsAssistant = DefaultAssistant.isSeira(context)
        onPauseOrDispose {}
    }

    val showsApps = onOpenConnectedApps != null
    val source = accounts ?: remember(session, showsApps) {
        AccountInfoSource {
            AccountInfo(
                connectedApps = if (showsApps) {
                    session.loadAllConnectorStatuses()
                        ?.takeIf { it.isAuthoritative }
                        ?.services?.values?.count { it.connected }
                } else {
                    null
                },
            )
        }
    }
    var account by remember { mutableStateOf(AccountInfo()) }
    LaunchedEffect(connection?.id, source) {
        account = if (connection != null) source.load() else AccountInfo()
    }

    val aiUsageHiddenFor by session.aiUsageHiddenFor.collectAsState()
    val planSnapshot by environment.planUsage.snapshot.collectAsState()
    val drawerShowsUsage = PlanUsageRules.rings(
        planSnapshot?.takeIf { it.connectionId == connection?.id }?.report?.engines.orEmpty(),
    ).isNotEmpty()
    val showsAiUsage = onOpenAiUsage != null && connection != null &&
        !AiUsageRules.hidden(aiUsageHiddenFor, connection?.id) && !drawerShowsUsage
    LaunchedEffect(connection?.id, status, onOpenAiUsage != null) {
        if (onOpenAiUsage != null && connection != null && status == Session.Status.Live) {
            environment.planUsage.refresh(connection?.id) { session.aiUsage() }
        }
    }

    val showsPhoneDevices = onOpenPhoneDevices != null && advancedMode && connection != null
    val showsAiSettings = onOpenAiSettings != null && connection != null && advancedMode
    val showsYouAndBots = onOpenYouAndBots != null && connection != null && advancedMode
    val showsDesktopSettings = onOpenDesktopSettings != null && advancedMode && connection != null
    val showsVault = onOpenVault != null && advancedMode && connection != null
    val showsSpending = onOpenSpending != null && advancedMode && connection != null
    val showsImportExport = onOpenImportExport != null && advancedMode && connection != null
    val showsDataSettings = onOpenDataSettings != null && advancedMode && connection != null
    val showsPeople = peopleRow(asks = onOpenPeople != null && advancedMode)
    val announcements = announcementsRow(shown = onOpenAnnouncements != null && advancedMode)

    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull()
            .orEmpty()
    }
    val versionText = if (version.isBlank()) {
        stringResource(R.string.mobile_openmausbot_befe710d)
    } else {
        stringResource(R.string.settings_version_footer, version)
    }
    val appUpdates = environment.appUpdates
    val updatesAvailable = appUpdates?.available == true
    val removesOne = SettingsLayout.removesOneOfMany(connections.size)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.app),
    ) {
        PageTopBar(title = stringResource(R.string.mobile_settings_c7f73bb5), onBack = onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            val groups = SettingsLayout.groups(
                showsComputer = bound != null || onConnect != null,
                paired = bound != null,
                showsWorkspace = onOpenRoutines != null || showsAiUsage || showsPhoneDevices || showsAiSettings ||
                    showsYouAndBots || showsDesktopSettings || showsVault || showsSpending || showsImportExport ||
                    showsDataSettings || showsPeople,
                showsPrivacy = showsApps,
                updatesAvailable = updatesAvailable,
                showsPhoneApps = bound != null && environment.phoneApps != null,
            )
            groups.forEach { group ->
                when (group) {
                    SettingsGroup.COMPUTER -> {
                        GroupTitle(stringResource(R.string.settings_your_computer))
                        GroupCard {
                            if (bound != null) {
                                val live = status == Session.Status.Live
                                val offline = status is Session.Status.Offline
                                DesignRow(
                                    title = bound.name,
                                    icon = SeiraIcons.Laptop,
                                    minHeight = 64.dp,
                                    subtitle = stringResource(R.string.settings2_computer_subtitle, computerStatusPhrase(status, computerNotVerified)),
                                    subtitleDot = if (live) colors.success else if (offline) colors.danger else null,
                                    onClick = onOpenComputers,
                                    trailing = if (onOpenComputers != null) {
                                        { Chevron() }
                                    } else {
                                        null
                                    },
                                )
                            } else {
                                DesignRow(
                                    title = stringResource(R.string.mobile_settings_connection_label),
                                    subtitle = localizedConnectionStatus(status, computerNotVerified),
                                    icon = SeiraIcons.Laptop,
                                    minHeight = 64.dp,
                                )
                                if (onConnect != null) {
                                    RowDivider(50.dp)
                                    DesignRow(
                                        title = stringResource(R.string.mobile_settings_connect_computer),
                                        icon = SeiraIcons.Plus,
                                        onClick = onConnect,
                                        trailing = { Chevron() },
                                    )
                                }
                            }
                        }
                    }

                    SettingsGroup.APPEARANCE -> {
                        GroupTitle(stringResource(R.string.mobile_settings_appearance))
                        GroupCard {
                            SettingsLayout.appearanceRows(advancedMode).forEachIndexed { index, row ->
                                if (index > 0) RowDivider()
                                when (row) {
                                    AppearanceRowKind.THEME -> ThemeEclipsePicker(
                                        selected = themeMode,
                                        onSelect = { environment.chatPreferences.setThemeMode(it) },
                                    )

                                    AppearanceRowKind.DISPLAY_LANGUAGE -> DesignRow(
                                        title = stringResource(R.string.settings_language_title),
                                        onClick = { choosingDisplayLanguage = true },
                                        trailing = {
                                            ValueWithChevron(
                                                displayLanguage?.let(::appLanguageName)
                                                    ?: stringResource(R.string.settings_language_follow_phone),
                                            )
                                        },
                                    )

                                    AppearanceRowKind.BOT_COLOR_BUBBLES -> SwitchRow(
                                        title = stringResource(R.string.settings_bubble_bot_color_title),
                                        subtitle = stringResource(R.string.settings_bubble_bot_color_body),
                                        icon = null,
                                        checked = botColorBubbles,
                                        onToggle = { environment.chatPreferences.setBotColorBubbles(!botColorBubbles) },
                                    )

                                    AppearanceRowKind.TEXT_SIZE -> Column {
                                        ChipChoiceRow(
                                            title = stringResource(R.string.settings_text_size_title),
                                            options = TextScale.STEPS.map { "$it%" },
                                            selectedIndex = TextScale.STEPS.indexOf(TextScale.fromStored(textScalePercent)),
                                            onSelect = { environment.chatPreferences.setTextScalePercent(TextScale.STEPS[it]) },
                                        )
                                        Text(
                                            text = stringResource(R.string.settings_text_size_body),
                                            style = SeiraType.callout,
                                            color = colors.ink3,
                                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                                        )
                                    }
                                }
                            }
                        }
                        GroupNote(stringResource(R.string.settings_appearance_caption))
                        if (advancedMode) GroupNote(stringResource(R.string.settings_appearance_computer_note))
                    }

                    SettingsGroup.NOTIFICATIONS -> {
                        GroupTitle(stringResource(R.string.mobile_settings_notifications_section))
                        GroupCard {
                            val appEnabled = notifications == NotificationAccess.GRANTED
                            if (!appEnabled) {
                                DesignRow(
                                    title = stringResource(R.string.settings_notif_turn_on),
                                    subtitle = stringResource(R.string.settings_notif_turn_on_body),
                                    minHeight = 64.dp,
                                    enabled = NotificationPermissionController.buttonEnabled(notifications),
                                    onClick = environment.notifications::act,
                                    trailing = { Chevron() },
                                )
                            } else {
                                NotificationChannelRow.entries.forEachIndexed { index, row ->
                                    if (index > 0) RowDivider()
                                    SwitchRow(
                                        title = stringResource(row.title),
                                        subtitle = stringResource(row.body),
                                        icon = row.icon,
                                        checked = channelStates[row.channelId] ?: true,
                                        onToggle = { openChannelSettings(context, row.channelId) },
                                    )
                                }
                            }
                            if (alwaysOnAvailable) {
                                RowDivider()
                                SwitchRow(
                                    title = stringResource(R.string.mobile_settings_always_on),
                                    subtitle = stringResource(
                                        if (alwaysOnEnabled) {
                                            R.string.mobile_settings_background_on_description
                                        } else {
                                            R.string.mobile_settings_background_off_description
                                        },
                                    ),
                                    icon = null,
                                    checked = alwaysOnEnabled,
                                    onToggle = environment.onToggleAlwaysOn,
                                )
                            }
                        }
                    }

                    SettingsGroup.PHONE_APPS -> environment.phoneApps?.let { PhoneAppsSection(it, environment) }

                    SettingsGroup.CHAT -> {
                        GroupTitle(stringResource(R.string.mobile_settings_chat_section))
                        GroupCard {
                            SettingsLayout.chatRows(paired = bound != null, callsEnabled = callsEnabled, showsAssistant = assistantAvailable)
                                .forEachIndexed { index, row ->
                                    if (index > 0) RowDivider()
                                    when (row) {
                                        ChatRowKind.ACTIVITY -> DesignRow(
                                            title = stringResource(R.string.mobile_settings_change_activity_detail),
                                            onClick = { choosingActivity = true },
                                            trailing = { ValueWithChevron(localizedActivityLabel(activityDetail)) },
                                        )

                                        ChatRowKind.QUICK_REPLIES -> DesignRow(
                                            title = stringResource(R.string.mobile_quick_replies_c14223c4),
                                            onClick = { editingQuickReplies = true },
                                            trailing = { Chevron() },
                                        )

                                        ChatRowKind.DENSITY -> ChipChoiceRow(
                                            title = localizedMobileCopy("List density"),
                                            options = RosterDensity.entries.map { localizedMobileCopy(it.label) },
                                            selectedIndex = RosterDensity.entries.indexOf(rosterDensity),
                                            onSelect = { environment.chatPreferences.setRosterDensity(RosterDensity.entries[it]) },
                                        )

                                        ChatRowKind.VOICE_LANGUAGE -> DesignRow(
                                            title = stringResource(R.string.settings_voice_language_title),
                                            subtitle = stringResource(R.string.settings_voice_language_body),
                                            onClick = { choosingVoiceLanguage = true },
                                            trailing = {
                                                ValueWithChevron(
                                                    voiceLanguage?.let(::voiceLanguageName)
                                                        ?: stringResource(R.string.settings_language_follow_phone),
                                                )
                                            },
                                        )

                                        ChatRowKind.NETWORK_SPEECH -> SwitchRow(
                                            title = stringResource(R.string.settings_network_speech_title),
                                            subtitle = stringResource(R.string.settings_network_speech_body),
                                            icon = null,
                                            checked = networkSpeech,
                                            onToggle = { environment.chatPreferences.setNetworkSpeech(!networkSpeech) },
                                        )

                                        ChatRowKind.VOICE -> DesignRow(
                                            title = stringResource(R.string.mobile_voice_3091c844),
                                            onClick = { showingLiveSettings = true },
                                            trailing = { liveVoice?.let { ValueWithChevron(it) } ?: Chevron() },
                                        )

                                        ChatRowKind.ASSISTANT -> DesignRow(
                                            title = stringResource(R.string.assistant_title),
                                            subtitle = stringResource(
                                                if (seiraIsAssistant) R.string.assistant_on_body else R.string.assistant_off_body,
                                            ),
                                            minHeight = 64.dp,
                                            onClick = { DefaultAssistant.openSystemPage(context) },
                                            trailing = {
                                                if (seiraIsAssistant) ValueWithChevron(stringResource(R.string.app_name)) else Chevron()
                                            },
                                        )

                                        ChatRowKind.CAPTIONS -> SwitchRow(
                                            title = stringResource(R.string.mobile_settings_live_captions),
                                            subtitle = stringResource(R.string.mobile_settings_live_captions_body),
                                            icon = null,
                                            checked = liveCaptions,
                                            onToggle = { environment.chatPreferences.setLiveCaptions(!liveCaptions) },
                                        )
                                    }
                                }
                        }
                    }

                    SettingsGroup.WORKSPACE -> {
                        GroupTitle(stringResource(R.string.mobile_settings_workspace_section))
                        GroupCard {
                            if (onOpenRoutines != null) {
                                DesignRow(
                                    title = stringResource(R.string.mobile_threads_routines_65d7efcd),
                                    icon = SeiraIcons.CalendarClock,
                                    onClick = onOpenRoutines,
                                    trailing = { Chevron() },
                                )
                            }
                            if (showsAiUsage) {
                                if (onOpenRoutines != null) RowDivider(50.dp)
                                DesignRow(
                                    title = stringResource(R.string.ai_usage_title),
                                    icon = SeiraIcons.Gauge,
                                    onClick = onOpenAiUsage,
                                    trailing = { Chevron() },
                                )
                            }
                            if (showsPhoneDevices) {
                                if (onOpenRoutines != null || showsAiUsage) RowDivider(50.dp)
                                DesignRow(
                                    title = stringResource(R.string.phone_devices_title),
                                    icon = SeiraIcons.Smartphone,
                                    onClick = onOpenPhoneDevices,
                                    trailing = { Chevron() },
                                )
                            }
                            if (showsAiSettings) {
                                if (onOpenRoutines != null || showsAiUsage || showsPhoneDevices) RowDivider(50.dp)
                                DesignRow(
                                    title = stringResource(R.string.ai_settings_title),
                                    icon = SeiraIcons.Sparkles,
                                    onClick = onOpenAiSettings,
                                    trailing = { Chevron() },
                                )
                            }
                            if (showsYouAndBots) {
                                if (onOpenRoutines != null || showsAiUsage || showsPhoneDevices || showsAiSettings) {
                                    RowDivider(50.dp)
                                }
                                DesignRow(
                                    title = stringResource(R.string.you_and_bots_title),
                                    icon = SeiraIcons.Users,
                                    onClick = onOpenYouAndBots,
                                    trailing = { Chevron() },
                                )
                            }
                            if (showsDesktopSettings) {
                                if (
                                    onOpenRoutines != null || showsAiUsage || showsPhoneDevices || showsAiSettings ||
                                    showsYouAndBots
                                ) {
                                    RowDivider(50.dp)
                                }
                                DesignRow(
                                    title = stringResource(R.string.desktop_settings_title),
                                    icon = SeiraIcons.Monitor,
                                    onClick = onOpenDesktopSettings,
                                    trailing = { Chevron() },
                                )
                            }
                            if (showsVault) {
                                if (
                                    onOpenRoutines != null || showsAiUsage || showsPhoneDevices || showsAiSettings ||
                                    showsYouAndBots || showsDesktopSettings
                                ) {
                                    RowDivider(50.dp)
                                }
                                DesignRow(
                                    title = stringResource(R.string.vault_title),
                                    icon = SeiraIcons.Lock,
                                    onClick = onOpenVault,
                                    trailing = { Chevron() },
                                )
                            }
                            if (showsSpending) {
                                if (
                                    onOpenRoutines != null || showsAiUsage || showsPhoneDevices || showsAiSettings ||
                                    showsYouAndBots || showsDesktopSettings || showsVault
                                ) {
                                    RowDivider(50.dp)
                                }
                                DesignRow(
                                    title = stringResource(R.string.spending_title),
                                    icon = SeiraIcons.BarChart,
                                    onClick = onOpenSpending,
                                    trailing = { Chevron() },
                                )
                            }
                            if (showsImportExport) {
                                if (
                                    onOpenRoutines != null || showsAiUsage || showsPhoneDevices || showsAiSettings ||
                                    showsYouAndBots || showsDesktopSettings || showsVault || showsSpending
                                ) {
                                    RowDivider(50.dp)
                                }
                                DesignRow(
                                    title = stringResource(R.string.import_export_title),
                                    icon = SeiraIcons.ArrowLeftRight,
                                    onClick = onOpenImportExport,
                                    trailing = { Chevron() },
                                )
                            }
                            if (showsDataSettings) {
                                if (
                                    onOpenRoutines != null || showsAiUsage || showsPhoneDevices || showsAiSettings ||
                                    showsYouAndBots || showsDesktopSettings || showsVault || showsSpending || showsImportExport
                                ) {
                                    RowDivider(50.dp)
                                }
                                DesignRow(
                                    title = stringResource(R.string.data_settings_title),
                                    icon = SeiraIcons.Folder,
                                    onClick = onOpenDataSettings,
                                    trailing = { Chevron() },
                                )
                            }
                            if (showsPeople) {
                                if (
                                    onOpenRoutines != null || showsAiUsage || showsPhoneDevices || showsAiSettings ||
                                    showsYouAndBots || showsDesktopSettings || showsVault || showsSpending ||
                                    showsImportExport || showsDataSettings
                                ) {
                                    RowDivider(50.dp)
                                }
                                DesignRow(
                                    title = stringResource(R.string.people_title),
                                    icon = SeiraIcons.User,
                                    onClick = onOpenPeople,
                                    trailing = { Chevron() },
                                )
                            }
                        }
                    }

                    SettingsGroup.PRIVACY -> {
                        GroupTitle(stringResource(R.string.settings_privacy))
                        GroupCard {
                            DesignRow(
                                title = stringResource(R.string.settings_connected_apps),
                                icon = SeiraIcons.Plug,
                                onClick = onOpenConnectedApps,
                                trailing = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        account.connectedApps?.let {
                                            Text(it.toString(), style = SeiraType.body, color = colors.ink2)
                                        }
                                        Chevron()
                                    }
                                },
                            )
                        }
                    }

                    SettingsGroup.ADVANCED -> {
                        GroupCard {
                            SwitchRow(
                                title = stringResource(R.string.home2_settings_advanced_title),
                                subtitle = stringResource(R.string.home2_settings_advanced_body),
                                icon = null,
                                checked = advancedMode,
                                onToggle = { environment.chatPreferences.setAdvancedMode(!advancedMode) },
                            )
                        }
                    }

                    SettingsGroup.HELP -> {
                        GroupTitle(stringResource(R.string.mobile_settings_help_section))
                        GroupCard {
                            HelpRow.rows(advancedMode, announcements != AnnouncementsRow.HIDDEN).forEachIndexed { index, row ->
                                if (index > 0) RowDivider(50.dp)
                                when (row) {
                                    HelpRow.HELP_CENTER -> HelpLinkRow(
                                        title = stringResource(R.string.settings_help_center),
                                        icon = SeiraIcons.BookMarked,
                                        url = SettingsPolicy.HELP_CENTER_URL,
                                    )

                                    HelpRow.WHATS_NEW -> HelpLinkRow(
                                        title = stringResource(R.string.settings_help_whats_new),
                                        icon = SeiraIcons.Sparkles,
                                        url = SettingsPolicy.WHATS_NEW_URL,
                                    )

                                    HelpRow.ANNOUNCEMENTS -> DesignRow(
                                        title = stringResource(R.string.announcements_title),
                                        icon = SeiraIcons.Bell,
                                        onClick = onOpenAnnouncements,
                                        trailing = {
                                            if (announcements == AnnouncementsRow.UNREAD) UnreadAnnouncementsDot()
                                            Chevron()
                                        },
                                    )

                                    HelpRow.FAQ -> HelpLinkRow(
                                        title = stringResource(R.string.mobile_settings_help_faq),
                                        icon = SeiraIcons.Search,
                                        url = SettingsPolicy.HELP_FAQ_URL,
                                    )

                                    HelpRow.REPORT -> HelpLinkRow(
                                        title = stringResource(R.string.mobile_settings_help_report),
                                        icon = SeiraIcons.File,
                                        url = SettingsPolicy.HELP_REPORT_URL,
                                    )

                                    HelpRow.PRIVACY -> HelpLinkRow(
                                        title = stringResource(R.string.mobile_settings_privacy_policy),
                                        icon = SeiraIcons.Shield,
                                        url = SettingsPolicy.PRIVACY_POLICY_URL,
                                    )

                                    HelpRow.ABOUT -> DesignRow(
                                        title = stringResource(R.string.settings_help_about),
                                        icon = SeiraIcons.Info,
                                        onClick = { showingAbout = true },
                                        trailing = { Chevron() },
                                    )
                                }
                            }
                        }
                    }

                    SettingsGroup.SIGN_OUT -> {
                        Box(modifier = Modifier.padding(top = 24.dp))
                        GroupCard {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .clickable(role = Role.Button) { confirmingSignOut = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    stringResource(if (removesOne) R.string.mobile_settings_remove_this_computer else R.string.settings_sign_out),
                                    style = SeiraType.bodyMedium.copy(fontSize = 16.sp),
                                    color = colors.danger,
                                )
                            }
                        }
                        if (!removesOne) GroupNote(stringResource(R.string.settings2_sign_out_footer))
                    }

                    SettingsGroup.UPDATES -> {
                        var updateCheck by remember { mutableStateOf(UpdateCheck.IDLE) }
                        Box(modifier = Modifier.padding(top = 24.dp))
                        GroupCard {
                            DesignRow(
                                title = stringResource(R.string.settings_check_updates),
                                subtitle = versionText,
                                minHeight = 64.dp,
                                enabled = updateCheck != UpdateCheck.CHECKING,
                                onClick = {
                                    updateCheck = UpdateCheck.CHECKING
                                    scope.launch {
                                        updateCheck = if (appUpdates?.checkNow() == true) UpdateCheck.FOUND else UpdateCheck.CURRENT
                                    }
                                },
                                trailing = {
                                    val text = when (updateCheck) {
                                        UpdateCheck.IDLE -> null
                                        UpdateCheck.CHECKING -> stringResource(R.string.settings_update_checking)
                                        UpdateCheck.FOUND -> stringResource(R.string.settings_update_found)
                                        UpdateCheck.CURRENT -> stringResource(R.string.settings_update_current)
                                    }
                                    if (text != null) Text(text, style = SeiraType.callout, color = colors.ink3)
                                },
                            )
                        }
                    }
                }
            }

            if (!updatesAvailable) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SeiraCharacter(look = SeiraLook.of(hair = "seira", color = "chrome"), size = 44.dp, animated = false)
                    Text(versionText, style = SeiraType.callout, color = colors.ink3)
                }
            }
            Box(modifier = Modifier.padding(bottom = 32.dp))
        }
    }

    if (showingAbout) {
        AboutSheet(
            session = session,
            computer = bound.takeIf { status == Session.Status.Live },
            appVersion = version,
            onDismiss = { showingAbout = false },
        )
    }

    if (showingLiveSettings) {
        LiveCallSettingsSheet(onDismiss = { showingLiveSettings = false })
    }

    if (confirmingSignOut) {
        ConfirmSheet(
            title = if (removesOne) {
                stringResource(R.string.mobile_remove_connection_name_e686927b, connection?.name.orEmpty())
            } else {
                stringResource(R.string.settings2_sign_out_title)
            },
            note = if (removesOne) {
                stringResource(R.string.mobile_this_removes_the_saved_connection__45c7d71e)
            } else {
                stringResource(R.string.settings2_sign_out_note)
            },
            confirmLabel = stringResource(if (removesOne) R.string.mobile_remove_e963907d else R.string.mobile_unpair_9c293ad4),
            onConfirm = {
                confirmingSignOut = false
                // Local token and connection only. Revoking the device itself is
                // done on the computer.
                session.signOut()
            },
            onDismiss = { confirmingSignOut = false },
            tag = "sign-out-sheet",
        )
    }

    if (choosingActivity) {
        ChoiceSheet(
            title = localizedMobileCopy("Activity detail"),
            options = ActivityDetail.entries,
            selected = activityDetail,
            label = { localizedActivityLabel(it) },
            caption = { localizedActivityCaption(it) },
            onChoose = environment.chatPreferences::setActivityDetail,
            onDismiss = { choosingActivity = false },
            tag = "activity-detail-sheet",
        )
    }

    if (choosingDisplayLanguage) {
        LanguageSheet(
            title = stringResource(R.string.settings_language_title),
            followLabel = stringResource(R.string.settings_language_follow_phone),
            options = AppLanguages.choices,
            selected = displayLanguage,
            onChoose = { tag ->
                displayLanguage = AppLanguages.fromStored(tag)
                if (appLanguage.set(tag)) (context as? Activity)?.recreate()
            },
            onDismiss = { choosingDisplayLanguage = false },
            tag = "display-language-sheet",
        )
    }

    if (choosingVoiceLanguage) {
        LanguageSheet(
            title = stringResource(R.string.settings_voice_language_title),
            followLabel = stringResource(R.string.settings_language_follow_phone),
            options = VoiceLanguages.choices,
            selected = voiceLanguage,
            onChoose = environment.chatPreferences::setVoiceLanguage,
            onDismiss = { choosingVoiceLanguage = false },
            tag = "voice-language-sheet",
        )
    }

    if (editingQuickReplies) {
        QuickRepliesEditor(
            preferences = environment.chatPreferences,
            onDismiss = { editingQuickReplies = false },
        )
    }
}

private fun appLanguageName(tag: String): String =
    AppLanguages.choices.firstOrNull { it.tag == tag }?.name ?: tag

private fun voiceLanguageName(tag: String): String =
    VoiceLanguages.choices.firstOrNull { it.tag == tag }?.name ?: tag

@Composable
private fun HelpLinkRow(title: String, icon: ImageVector, url: String) {
    val context = LocalContext.current
    DesignRow(title = title, icon = icon, onClick = { openLink(context, url) }, trailing = { Chevron() })
}

internal fun openLink(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
    }
}

private fun readChannelStates(context: Context): Map<String, Boolean> {
    val manager = NotificationManagerCompat.from(context)
    val enabled = manager.areNotificationsEnabled()
    return NotificationChannelRow.entries.associate { row ->
        row.channelId to SettingsDesign.channelIsOn(enabled, manager.getNotificationChannel(row.channelId)?.importance)
    }
}

private fun openChannelSettings(context: Context, channelId: String) {
    val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
    }
}

@Composable
private fun localizedConnectionStatus(status: Session.Status, computerNotVerified: Boolean): String = when (status) {
    Session.Status.Live -> stringResource(R.string.mobile_settings_connected_status)
    Session.Status.Connecting -> stringResource(R.string.mobile_settings_connecting_status)
    Session.Status.Unpaired -> stringResource(R.string.mobile_settings_not_paired_status)
    Session.Status.Unauthorized -> stringResource(
        if (computerNotVerified) R.string.mobile_needs_pairing else R.string.mobile_settings_unpaired_on_computer_status,
    )
    is Session.Status.Offline -> localizedMobileCopy(status.message)
}

@Composable
internal fun computerStatusPhrase(status: Session.Status, computerNotVerified: Boolean): String = when (status) {
    is Session.Status.Offline -> stringResource(R.string.settings_state_offline)
    else -> localizedConnectionStatus(status, computerNotVerified)
}

@Composable
private fun localizedActivityLabel(detail: ActivityDetail): String = when (detail) {
    ActivityDetail.FULL -> stringResource(R.string.mobile_activity_full)
    ActivityDetail.REDUCED -> stringResource(R.string.mobile_activity_reduced)
    ActivityDetail.HIDDEN -> stringResource(R.string.mobile_activity_hidden)
}

@Composable
private fun localizedActivityCaption(detail: ActivityDetail): String = when (detail) {
    ActivityDetail.FULL -> stringResource(R.string.mobile_activity_full_caption)
    ActivityDetail.REDUCED -> stringResource(R.string.mobile_activity_reduced_caption)
    ActivityDetail.HIDDEN -> stringResource(R.string.mobile_activity_hidden_caption)
}

/**
 * What the Troubleshooting section says before offering to reconnect — the port
 * of `ConnectionSecurityView.troubleshootingText` (`ios/App/SettingsView.swift:445-458`).
 */
internal fun troubleshootingText(status: Session.Status, computerNotVerified: Boolean = false): String = when (status) {
    Session.Status.Live -> "This computer is connected and responding normally."
    Session.Status.Connecting -> "Seira is trying the saved connection automatically."
    Session.Status.Unauthorized -> if (computerNotVerified) {
        ComputerNotVerifiedException.MESSAGE
    } else {
        "This phone was removed from the computer. Pair it again to reconnect."
    }
    Session.Status.Unpaired -> "This phone is not paired with a computer."
    is Session.Status.Offline -> status.message
}

/**
 * The address with its middle taken out, so a long tailnet name still shows the
 * host and the port it ends in — `shortened` in `ios/App/SettingsView.swift:460-464`.
 */
internal fun shortenedAddress(address: String): String {
    if (address.length <= 14) return address
    val leading = minOf(20, maxOf(8, address.length - 8))
    return address.take(leading) + "…" + address.takeLast(6)
}

private enum class UpdateCheck { IDLE, CHECKING, FOUND, CURRENT }
