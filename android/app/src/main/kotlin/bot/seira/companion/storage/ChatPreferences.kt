package bot.seira.companion.storage

import android.content.Context
import android.content.SharedPreferences
import bot.seira.companion.core.Chat
import bot.seira.companion.core.forTask
import bot.seira.companion.core.ActivityDetail
import bot.seira.companion.core.QuickReply
import bot.seira.companion.core.RosterDensity
import bot.seira.companion.core.TextScale
import bot.seira.companion.core.VoiceLanguages
import bot.seira.companion.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Phone-local controls for how conversations and the home list are presented.
 *
 * These are intentionally separate from pairing and from the encrypted token
 * store: they are presentation choices, not capabilities of the paired
 * computer. One instance is placed in [CompanionEnvironment], so Settings and
 * an already-open chat observe the same values immediately.
 */
class ChatPreferences(
    private val prefs: SharedPreferences,
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE),
    )

    private val _activityDetail = MutableStateFlow(
        ActivityDetail.fromWire(prefs.getString(ACTIVITY_DETAIL, null)),
    )
    val activityDetail: StateFlow<ActivityDetail> = _activityDetail.asStateFlow()

    private val _quickReplies = MutableStateFlow(QuickReply.decode(prefs.getString(QUICK_REPLIES, "").orEmpty()))
    val quickReplies: StateFlow<List<QuickReply>> = _quickReplies.asStateFlow()

    private val _themeMode = MutableStateFlow(ThemeMode.fromWire(prefs.getString(THEME_MODE, null)))
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    /**
     * How much each home-list row says. Per device, like the desktop's sidebar
     * density: a phone and a laptop have different room for a list. A value
     * this build cannot read reads as the default.
     */
    private val _rosterDensity = MutableStateFlow(RosterDensity.fromWire(prefs.getString(ROSTER_DENSITY, null)))
    val rosterDensity: StateFlow<RosterDensity> = _rosterDensity.asStateFlow()

    /**
     * The language dictation tries first, as a BCP-47 tag. Null follows the
     * phone's languages. A tag this build does not list reads as null.
     */
    private val _voiceLanguage = MutableStateFlow(VoiceLanguages.fromStored(prefs.getString(VOICE_LANGUAGE, null)))
    val voiceLanguage: StateFlow<String?> = _voiceLanguage.asStateFlow()

    fun setVoiceLanguage(tag: String?) {
        val value = VoiceLanguages.fromStored(tag)
        if (_voiceLanguage.value == value && prefs.contains(VOICE_LANGUAGE) == (value != null)) return
        prefs.edit().apply { if (value == null) remove(VOICE_LANGUAGE) else putString(VOICE_LANGUAGE, value) }.commit()
        _voiceLanguage.value = value
    }

    /** Whether a Live call shows the spoken words. Per phone; Settings and the call screen share it. */
    private val _liveCaptions = MutableStateFlow(prefs.getBoolean(LIVE_CAPTIONS, true))
    val liveCaptions: StateFlow<Boolean> = _liveCaptions.asStateFlow()

    /** Whether Walkie reads the answers aloud. Off until the person asks for it. */
    private val _walkieVoice = MutableStateFlow(prefs.getBoolean(WALKIE_VOICE, false))
    val walkieVoice: StateFlow<Boolean> = _walkieVoice.asStateFlow()

    fun setWalkieVoice(on: Boolean) {
        if (_walkieVoice.value == on && prefs.contains(WALKIE_VOICE)) return
        prefs.edit().putBoolean(WALKIE_VOICE, on).commit()
        _walkieVoice.value = on
    }

    /** Whether Walkie can use a speech service that sends the voice over the network. */
    private val _networkSpeech = MutableStateFlow(prefs.getBoolean(NETWORK_SPEECH, false))
    val networkSpeech: StateFlow<Boolean> = _networkSpeech.asStateFlow()

    fun setNetworkSpeech(on: Boolean) {
        if (_networkSpeech.value == on && prefs.contains(NETWORK_SPEECH)) return
        prefs.edit().putBoolean(NETWORK_SPEECH, on).commit()
        _networkSpeech.value = on
    }

    /**
     * Whether the phone shows the extra menus and tools of the computer's
     * Advanced mode. Per phone and off by default, like the desktop switch.
     */
    private val _advancedMode = MutableStateFlow(prefs.getBoolean(ADVANCED_MODE, false))
    val advancedMode: StateFlow<Boolean> = _advancedMode.asStateFlow()

    /**
     * Whether the person's own bubbles take the colour of the bot in a
     * one-to-one chat. Per phone and off by default; Advanced mode shows the switch.
     */
    private val _botColorBubbles = MutableStateFlow(prefs.getBoolean(BOT_COLOR_BUBBLES, false))
    val botColorBubbles: StateFlow<Boolean> = _botColorBubbles.asStateFlow()

    fun setBotColorBubbles(on: Boolean) {
        if (_botColorBubbles.value == on && prefs.contains(BOT_COLOR_BUBBLES)) return
        prefs.edit().putBoolean(BOT_COLOR_BUBBLES, on).commit()
        _botColorBubbles.value = on
    }

    /** The row of format buttons in the message box. Closed until the person opens it from the + sheet. */
    private val _formatRow = MutableStateFlow(prefs.getBoolean(FORMAT_ROW, false))
    val formatRow: StateFlow<Boolean> = _formatRow.asStateFlow()

    fun setFormatRow(open: Boolean) {
        if (_formatRow.value == open && prefs.contains(FORMAT_ROW)) return
        prefs.edit().putBoolean(FORMAT_ROW, open).commit()
        _formatRow.value = open
    }

    /** The in-app text size step in percent; a value that is not a [TextScale] step reads as 100. */
    private val _textScalePercent = MutableStateFlow(
        TextScale.fromStored(if (prefs.contains(TEXT_SCALE_PERCENT)) prefs.getInt(TEXT_SCALE_PERCENT, TextScale.DEFAULT) else null),
    )
    val textScalePercent: StateFlow<Int> = _textScalePercent.asStateFlow()

    fun setTextScalePercent(percent: Int) {
        val value = TextScale.fromStored(percent)
        if (_textScalePercent.value == value && prefs.contains(TEXT_SCALE_PERCENT)) return
        prefs.edit().putInt(TEXT_SCALE_PERCENT, value).commit()
        _textScalePercent.value = value
    }

    /**
     * The groups of the Chats tab that the person folded, by group key. Per
     * phone, so a fold survives opening a chat and restarting the app.
     */
    private val _foldedGroups = MutableStateFlow(prefs.getStringSet(FOLDED_GROUPS, null).orEmpty().toSet())
    val foldedGroups: StateFlow<Set<String>> = _foldedGroups.asStateFlow()

    fun setFoldedGroups(keys: Set<String>) {
        if (_foldedGroups.value == keys) return
        prefs.edit().putStringSet(FOLDED_GROUPS, keys.toSet()).commit()
        _foldedGroups.value = keys.toSet()
    }

    fun setAdvancedMode(on: Boolean) {
        if (_advancedMode.value == on && prefs.contains(ADVANCED_MODE)) return
        prefs.edit().putBoolean(ADVANCED_MODE, on).commit()
        _advancedMode.value = on
    }

    fun setLiveCaptions(on: Boolean) {
        if (_liveCaptions.value == on && prefs.contains(LIVE_CAPTIONS)) return
        prefs.edit().putBoolean(LIVE_CAPTIONS, on).commit()
        _liveCaptions.value = on
    }

    fun setActivityDetail(detail: ActivityDetail) {
        if (_activityDetail.value == detail && prefs.contains(ACTIVITY_DETAIL)) return
        // The value is small and changed only from Settings. Commit makes a
        // selection durable before a process recreation can observe it.
        prefs.edit().putString(ACTIVITY_DETAIL, detail.wireValue).commit()
        _activityDetail.value = detail
    }

    fun setRosterDensity(density: RosterDensity) {
        if (_rosterDensity.value == density && prefs.contains(ROSTER_DENSITY)) return
        prefs.edit().putString(ROSTER_DENSITY, density.wireValue).commit()
        _rosterDensity.value = density
    }

    fun setQuickReplies(replies: List<QuickReply>) {
        // An encoded empty list is meaningful: it hides the chip row. Do not
        // turn it into an absent key, which QuickReply.decode correctly treats
        // as a first-run default.
        val encoded = QuickReply.encode(replies)
        if (_quickReplies.value == replies && prefs.getString(QUICK_REPLIES, null) == encoded) return
        prefs.edit().putString(QUICK_REPLIES, encoded).commit()
        _quickReplies.value = replies
    }

    fun resetQuickReplies() = setQuickReplies(QuickReply.DEFAULTS)

    fun setThemeMode(mode: ThemeMode) {
        if (_themeMode.value == mode && prefs.getString(THEME_MODE, null) == mode.wireValue) return
        prefs.edit().putString(THEME_MODE, mode.wireValue).commit()
        _themeMode.value = mode
    }

    fun lastShareDestination(connectionId: String): String? =
        prefs.getString(destinationKey(connectionId), null)?.takeIf(String::isNotBlank)

    fun setLastShareDestination(connectionId: String, destinationId: String) {
        val key = destinationKey(connectionId)
        if (prefs.getString(key, null) == destinationId) return
        prefs.edit().putString(key, destinationId).commit()
    }

    /** The bot that got the last todo from this phone. */
    fun lastTodoBot(connectionId: String): String? = prefs.getString(todoBotKey(connectionId), null)

    fun setLastTodoBot(connectionId: String, botId: String) {
        if (lastTodoBot(connectionId) != botId) prefs.edit().putString(todoBotKey(connectionId), botId).commit()
    }

    private val _announcementsReadAt = MutableStateFlow(
        prefs.all.entries.mapNotNull { (key, value) ->
            (value as? Long)?.takeIf { key.startsWith(ANNOUNCEMENTS_READ) }?.let { key.removePrefix(ANNOUNCEMENTS_READ) to it }
        }.toMap(),
    )

    /** When the person last looked at the announcements of a computer, in epoch milliseconds by connection id. */
    val announcementsReadAt: StateFlow<Map<String, Long>> = _announcementsReadAt.asStateFlow()

    fun setAnnouncementsReadAt(connectionId: String, at: Long) {
        if (_announcementsReadAt.value[connectionId] == at) return
        prefs.edit().putLong(ANNOUNCEMENTS_READ + connectionId, at).commit()
        _announcementsReadAt.value += connectionId to at
    }

    /** Only a generic roster tap restores this preference; explicit links keep their target. */
    fun restoringThread(chat: Chat, connectionId: String?): Chat {
        if (chat !is Chat.BotChat || connectionId == null) return chat
        val threadId = prefs.getString(threadKey(connectionId, chat.id), null) ?: return chat
        return chat.bot.forTask(threadId)?.let(Chat::BotChat) ?: chat
    }

    fun rememberThread(chat: Chat, connectionId: String?) {
        if (chat !is Chat.BotChat || connectionId == null) return
        val key = threadKey(connectionId, chat.id)
        if (prefs.getString(key, null) != chat.threadId) {
            prefs.edit().putString(key, chat.threadId).commit()
        }
    }

    companion object {
        const val NAME = "openmaus.chat-preferences"
        const val FILE = "$NAME.xml"
        private const val ACTIVITY_DETAIL = "companion.prefs.activityDetail"
        private const val QUICK_REPLIES = "companion.prefs.quickReplies"
        private const val THEME_MODE = "companion.prefs.themeMode"
        private const val ROSTER_DENSITY = "companion.prefs.rosterDensity"
        private const val WALKIE_VOICE = "companion.prefs.walkieVoice"
        private const val NETWORK_SPEECH = "companion.prefs.networkSpeech"
        private const val VOICE_LANGUAGE = "companion.prefs.voiceLanguage"
        private const val LIVE_CAPTIONS = "companion.prefs.liveCaptions"
        private const val ADVANCED_MODE = "companion.prefs.advancedMode"
        private const val FOLDED_GROUPS = "companion.prefs.foldedGroups"
        private const val BOT_COLOR_BUBBLES = "companion.prefs.botColorBubbles"
        private const val FORMAT_ROW = "companion.prefs.formatRow"
        private const val TEXT_SCALE_PERCENT = "companion.prefs.textScalePercent"

        private const val ANNOUNCEMENTS_READ = "announcements.read-at."

        private fun threadKey(connectionId: String, botId: String): String =
            "thread.last-opened.${connectionId.length}:$connectionId$botId"

        private fun destinationKey(connectionId: String): String =
            "share.last-destination.$connectionId"

        private fun todoBotKey(connectionId: String): String = "board.last-todo-bot.$connectionId"
    }
}
