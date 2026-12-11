package bot.seira.companion.ui.profile

import bot.seira.companion.core.Bot
import bot.seira.companion.core.Chat
import bot.seira.companion.core.ChatTarget
import bot.seira.companion.core.CompanionJson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OverviewSetupTest {
    private val bot: Bot = CompanionJson.decodeFromString(
        """{"id":"b","threadId":"main","name":"Scout","title":"","description":"","notifications":true,
            "color":"#000000","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"codex","model":"m"}}""",
    )

    @Test
    fun `the chat opens only after the setup message is sent`() = runBlocking {
        val events = mutableListOf<String>()
        val sent = CompletableDeferred<Unit>()
        val run = async {
            OverviewSetup.start(
                bot,
                send = { text, to ->
                    events += "send $text to ${(to as Chat.BotChat).bot.threadId}"
                    sent.await()
                },
                openChat = { target -> events += "open ${(target as ChatTarget.Bot).threadId}" },
            )
        }
        yield()
        assertEquals(listOf("send /setup to main"), events)
        sent.complete(Unit)
        run.await()
        assertEquals(listOf("send /setup to main", "open main"), events)
    }

    @Test
    fun `setup is offered only to an admin of an idle bot, once at a time`() {
        assertTrue(OverviewSetup.canStart(canAdminister = true, botBusy = null, sending = false))
        assertTrue(OverviewSetup.canStart(canAdminister = true, botBusy = false, sending = false))
        assertFalse(OverviewSetup.canStart(canAdminister = false, botBusy = false, sending = false))
        assertFalse(OverviewSetup.canStart(canAdminister = true, botBusy = true, sending = false))
        assertFalse(OverviewSetup.canStart(canAdminister = true, botBusy = false, sending = true))
    }

    @Test
    fun `routines open the Activity tab and other sections stay on Settings`() {
        assertEquals(ProfileTab.ACTIVITY, OverviewSetup.tabFor("routines"))
        assertNull(OverviewSetup.tabFor("identity"))
        assertNull(OverviewSetup.tabFor("soul"))
    }
}
