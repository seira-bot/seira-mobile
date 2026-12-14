package bot.seira.companion.ui.settings

internal enum class SettingsGroup {
    COMPUTER,
    APPEARANCE,
    NOTIFICATIONS,
    PHONE_APPS,
    CHAT,
    WORKSPACE,
    PRIVACY,
    ADVANCED,
    HELP,
    SIGN_OUT,
    UPDATES,
}

internal enum class AppearanceRowKind { THEME, DISPLAY_LANGUAGE, BOT_COLOR_BUBBLES, TEXT_SIZE }

internal enum class ChatRowKind { ACTIVITY, QUICK_REPLIES, DENSITY, VOICE_LANGUAGE, NETWORK_SPEECH, VOICE, CAPTIONS, ASSISTANT }

internal object SettingsLayout {
    fun groups(
        showsComputer: Boolean,
        paired: Boolean,
        showsWorkspace: Boolean,
        showsPrivacy: Boolean,
        updatesAvailable: Boolean,
        showsPhoneApps: Boolean = false,
    ): List<SettingsGroup> = buildList {
        if (showsComputer) add(SettingsGroup.COMPUTER)
        add(SettingsGroup.APPEARANCE)
        add(SettingsGroup.NOTIFICATIONS)
        if (showsPhoneApps) add(SettingsGroup.PHONE_APPS)
        add(SettingsGroup.CHAT)
        if (showsWorkspace) add(SettingsGroup.WORKSPACE)
        if (showsPrivacy) add(SettingsGroup.PRIVACY)
        add(SettingsGroup.ADVANCED)
        add(SettingsGroup.HELP)
        if (paired) add(SettingsGroup.SIGN_OUT)
        if (updatesAvailable) add(SettingsGroup.UPDATES)
    }

    /** The first two rows are the phone's own; the others come with Advanced mode. */
    fun appearanceRows(advancedMode: Boolean): List<AppearanceRowKind> = buildList {
        add(AppearanceRowKind.THEME)
        add(AppearanceRowKind.DISPLAY_LANGUAGE)
        if (advancedMode) {
            add(AppearanceRowKind.BOT_COLOR_BUBBLES)
            add(AppearanceRowKind.TEXT_SIZE)
        }
    }

    fun chatRows(paired: Boolean, callsEnabled: Boolean, showsAssistant: Boolean = false): List<ChatRowKind> = buildList {
        add(ChatRowKind.ACTIVITY)
        add(ChatRowKind.QUICK_REPLIES)
        add(ChatRowKind.DENSITY)
        add(ChatRowKind.VOICE_LANGUAGE)
        add(ChatRowKind.NETWORK_SPEECH)
        if (paired && callsEnabled) {
            add(ChatRowKind.VOICE)
            add(ChatRowKind.CAPTIONS)
        }
        if (showsAssistant) add(ChatRowKind.ASSISTANT)
    }

    /** With another computer saved, the sign-out row removes only the current one. */
    fun removesOneOfMany(computerCount: Int): Boolean = computerCount > 1
}
