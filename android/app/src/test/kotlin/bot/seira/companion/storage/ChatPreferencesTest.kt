package bot.seira.companion.storage

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import bot.seira.companion.core.Chat
import bot.seira.companion.core.BotTask
import bot.seira.companion.core.forTask
import bot.seira.companion.ui.bot
import bot.seira.companion.ui.room
import bot.seira.companion.core.ActivityDetail
import bot.seira.companion.core.QuickReply
import bot.seira.companion.core.RosterDensity
import bot.seira.companion.ui.theme.ThemeMode
import bot.seira.companion.ui.cssHexToArgb
import kotlin.test.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Local chat choices survive the Activity/process boundary and stay non-secret. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatPreferencesTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    private fun store(name: String): ChatPreferences = ChatPreferences(
        context.getSharedPreferences(name, Context.MODE_PRIVATE),
    )

    @Test
    fun `activity detail survives a new preferences instance`() {
        val name = "chat-activity-detail"
        store(name).setActivityDetail(ActivityDetail.HIDDEN)

        assertEquals(ActivityDetail.HIDDEN, store(name).activityDetail.value)
    }

    @Test
    fun `bot color bubbles are off until the person turns them on and survive a restart`() {
        val name = "chat-bot-color"
        assertEquals(false, store(name).botColorBubbles.value)

        store(name).setBotColorBubbles(true)
        assertEquals(true, store(name).botColorBubbles.value)

        store(name).setBotColorBubbles(false)
        assertEquals(false, store(name).botColorBubbles.value)
    }

    @Test
    fun `each computer keeps its own announcements mark`() {
        val name = "chat-announcements"
        val first = store(name)
        first.setAnnouncementsReadAt("studio", 1_000)
        first.setAnnouncementsReadAt("laptop", 2_000)
        assertEquals(mapOf("studio" to 1_000L, "laptop" to 2_000L), first.announcementsReadAt.value)
        assertEquals(first.announcementsReadAt.value, store(name).announcementsReadAt.value)
    }

    @Test
    fun `the format row is closed until the person opens it and the choice survives a restart`() {
        val name = "chat-format-row"
        assertEquals(false, store(name).formatRow.value)

        val first = store(name)
        first.setFormatRow(true)
        assertEquals(true, first.formatRow.value)
        assertEquals(true, store(name).formatRow.value)

        store(name).setFormatRow(false)
        assertEquals(false, store(name).formatRow.value)
    }

    @Test
    fun `text size starts at 100 percent and a chosen step survives a restart`() {
        val name = "chat-text-scale"
        assertEquals(100, store(name).textScalePercent.value)

        val first = store(name)
        first.setTextScalePercent(125)
        assertEquals(125, first.textScalePercent.value)
        assertEquals(125, store(name).textScalePercent.value)
    }

    @Test
    fun `a text size that is not a step is stored as the default`() {
        val name = "chat-text-scale-unknown"
        store(name).setTextScalePercent(137)
        assertEquals(100, store(name).textScalePercent.value)

        context.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            .putInt("companion.prefs.textScalePercent", 400).commit()
        assertEquals(100, store(name).textScalePercent.value)
    }

    @Test
    fun `voice language follows the phone until the person picks one`() {
        assertEquals(null, store("chat-voice-fresh").voiceLanguage.value)
    }

    @Test
    fun `voice language survives a new preferences instance and can return to the phone`() {
        val name = "chat-voice-saved"
        store(name).setVoiceLanguage("id-ID")
        assertEquals("id-ID", store(name).voiceLanguage.value)

        store(name).setVoiceLanguage(null)
        assertEquals(null, store(name).voiceLanguage.value)
    }

    @Test
    fun `a voice language this build does not list reads as the phone`() {
        val name = "chat-voice-unknown"
        context.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            .putString("companion.prefs.voiceLanguage", "xx-XX").commit()
        assertEquals(null, store(name).voiceLanguage.value)
    }

    @Test
    fun `no group is folded on a fresh install`() {
        assertEquals(emptySet(), store("chat-folded-fresh").foldedGroups.value)
    }

    @Test
    fun `folded groups survive a new preferences instance`() {
        val name = "chat-folded-saved"
        store(name).setFoldedGroups(setOf("department:Ops", "groups"))
        assertEquals(setOf("department:Ops", "groups"), store(name).foldedGroups.value)

        store(name).setFoldedGroups(emptySet())
        assertEquals(emptySet(), store(name).foldedGroups.value)
    }

    @Test
    fun `live captions are on until the person turns them off`() {
        assertEquals(true, store("chat-captions-fresh").liveCaptions.value)
    }

    @Test
    fun `reading aloud and the speech service are off until the person turns them on`() {
        val name = "chat-walkie"
        assertEquals(listOf(false, false), store(name).run { listOf(walkieVoice.value, networkSpeech.value) })
        store(name).setWalkieVoice(true)
        store(name).setNetworkSpeech(true)
        assertEquals(listOf(true, true), store(name).run { listOf(walkieVoice.value, networkSpeech.value) })
    }

    @Test
    fun `live captions off survives a new preferences instance`() {
        val name = "chat-captions-saved"
        store(name).setLiveCaptions(false)

        assertEquals(false, store(name).liveCaptions.value)
    }

    @Test
    fun `a fresh install lists the roster compactly`() {
        assertEquals(RosterDensity.COMPACT, store("chat-density-fresh").rosterDensity.value)
    }

    @Test
    fun `the list density survives a new preferences instance`() {
        val name = "chat-density-saved"
        store(name).setRosterDensity(RosterDensity.COMFORTABLE)

        assertEquals(RosterDensity.COMFORTABLE, store(name).rosterDensity.value)
        store(name).setRosterDensity(RosterDensity.COMPACT)
        assertEquals(RosterDensity.COMPACT, store(name).rosterDensity.value)
    }

    @Test
    fun `a stored density this build cannot read falls back to compact`() {
        // The desktop's third density is avatars only; a phone has no such mode.
        val name = "chat-density-unreadable"
        context.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            .putString("companion.prefs.rosterDensity", "icons").commit()

        assertEquals(RosterDensity.COMPACT, store(name).rosterDensity.value)
    }

    @Test
    fun `an intentionally empty quick reply list stays empty after relaunch`() {
        val name = "chat-empty-quick-replies"
        store(name).setQuickReplies(emptyList())

        assertEquals(emptyList(), store(name).quickReplies.value)
    }

    @Test
    fun `custom quick replies persist in their selected order`() {
        val name = "chat-custom-quick-replies"
        val replies = listOf(
            QuickReply(id = "deploy", title = "Deploy", prompt = "Deploy staging", icon = "send"),
            QuickReply(id = "logs", title = "Logs", prompt = "Show logs", icon = "document"),
        )
        store(name).setQuickReplies(replies)

        assertEquals(replies, store(name).quickReplies.value)
    }

    @Test
    fun `theme mode defaults to auto and survives relaunch`() {
        val name = "chat-theme-mode"
        context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        assertEquals(ThemeMode.AUTO, store(name).themeMode.value)
        store(name).setThemeMode(ThemeMode.DARK)
        assertEquals(ThemeMode.DARK, store(name).themeMode.value)
        store(name).setThemeMode(ThemeMode.LIGHT)
        assertEquals(ThemeMode.LIGHT, store(name).themeMode.value)
    }

    @Test
    fun `an unreadable theme mode reads as auto`() {
        val name = "chat-theme-mode-bad"
        context.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            .putString("companion.prefs.themeMode", "sepia").commit()

        assertEquals(ThemeMode.AUTO, store(name).themeMode.value)
    }

    @Test
    fun `theme offers light, dark and auto`() {
        assertEquals(listOf("light", "dark", "auto"), ThemeMode.entries.map(ThemeMode::wireValue))
    }

    @Test
    fun `CSS RGBA token keeps its alpha in Compose`() {
        assertEquals(0x99FCFCFCL, cssHexToArgb("FCFCFC99"))
        assertEquals(0x99FCFCFC.toInt(), Color(cssHexToArgb("FCFCFC99")).toArgb())
    }

    @Test
    fun `last share destination is remembered per computer`() {
        val name = "chat-share-destination"
        val prefs = store(name)
        assertEquals(null, prefs.lastShareDestination("air"))
        prefs.setLastShareDestination("air", "bot:vision")
        prefs.setLastShareDestination("pro", "channel:team")
        assertEquals("bot:vision", store(name).lastShareDestination("air"))
        assertEquals("channel:team", store(name).lastShareDestination("pro"))
    }

    @Test
    fun `last todo bot is remembered per computer`() {
        val name = "chat-todo-bot"
        store(name).setLastTodoBot("air", "scout")
        assertEquals("scout", store(name).lastTodoBot("air"))
        assertEquals(null, store(name).lastTodoBot("pro"))
    }

    @Test
    fun `last bot thread survives relaunch and is isolated per computer and bot`() {
        val name = "chat-last-thread"
        val bot = bot().copy(tasks = listOf(BotTask(threadId = "chosen", title = "Chosen", createdAt = 0.0)))
        val chat = Chat.BotChat(bot)
        store(name).rememberThread(Chat.BotChat(bot.forTask("chosen")!!), "computer-one")
        val restored = store(name)
        assertEquals("chosen", restored.restoringThread(chat, "computer-one").threadId)
        assertEquals(chat.threadId, restored.restoringThread(chat, "computer-two").threadId)
        assertEquals(chat.threadId, restored.restoringThread(Chat.BotChat(bot.copy(id = "other")), "computer-one").threadId)
        assertEquals(chat.threadId, restored.restoringThread(chat, null).threadId)
    }

    @Test
    fun `deleted threads fall back and room navigation remains shared`() {
        val prefs = store("chat-deleted-thread")
        val bot = bot().copy(tasks = listOf(BotTask(threadId = "deleted", title = "Deleted", createdAt = 0.0)))
        prefs.rememberThread(Chat.BotChat(bot.forTask("deleted")!!), "computer")
        assertEquals(bot.threadId, prefs.restoringThread(Chat.BotChat(bot.copy(tasks = listOf(BotTask(threadId = bot.threadId, title = "Default", createdAt = 0.0)))), "computer").threadId)
        val room = Chat.RoomChat(room())
        prefs.rememberThread(room, "computer")
        assertEquals(room, prefs.restoringThread(room, "computer"))
    }

}
