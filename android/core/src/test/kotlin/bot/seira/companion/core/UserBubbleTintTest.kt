package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UserBubbleTintTest {
    private fun name(chat: Chat, advanced: Boolean = true, on: Boolean = true, webhook: Boolean = false): String? =
        UserBubbleTint.colorName(advanced, on, chat is Chat.BotChat, chat.color, webhook)

    private fun botChat(color: String = "blue"): Chat = Chat.BotChat(
        Bot(
            id = "scout", threadId = "t1", name = "Scout", title = "", description = "",
            notifications = true, color = color, unread = false,
            modelSelection = ModelSelection("engine", "default"), createdAt = 1.0,
        ),
    )

    private fun roomChat(): Chat = Chat.RoomChat(
        Room(
            id = "ops", threadId = "ops-thread", name = "Ops", memberIds = listOf("a", "b"),
            defaultResponder = GroupResponder("first"), bulletin = "", unread = false, createdAt = 1.0,
        ),
    )

    @Test
    fun aOneToOneBotChatWithBothSwitchesOnUsesTheBotColor() {
        assertEquals("blue", name(botChat("blue")))
        assertEquals("coral", name(botChat("coral")))
    }

    @Test
    fun anUnknownBotColorReadsAsTheDefaultColor() {
        assertEquals(SeiraLookCatalog.DEFAULT_COLOR, name(botChat("mauve")))
    }

    @Test
    fun simpleModeKeepsTheNeutralBubbleWhateverTheSwitchSays() {
        assertNull(name(botChat(), advanced = false))
    }

    @Test
    fun theSwitchOffKeepsTheNeutralBubble() {
        assertNull(name(botChat(), on = false))
    }

    @Test
    fun aRoomKeepsTheNeutralBubble() {
        assertNull(name(roomChat()))
    }

    @Test
    fun aWebhookBubbleKeepsTheNeutralBubble() {
        assertNull(name(botChat(), webhook = true))
    }

    @Test
    fun everyPaletteFillKeepsWhiteTextReadable() {
        SeiraLookCatalog.colorHex.keys.forEach { name ->
            val fill = UserBubbleTint.fill(name)
            assertTrue(UserBubbleTint.contrastWithWhite(fill.top) >= UserBubbleTint.MIN_CONTRAST, "$name top")
            assertTrue(UserBubbleTint.contrastWithWhite(fill.bottom) >= UserBubbleTint.MIN_CONTRAST, "$name bottom")
        }
    }

    @Test
    fun theBottomStopIsDarkerThanTheTop() {
        val fill = UserBubbleTint.fill("purple")
        assertNotEquals(fill.top, fill.bottom)
        assertTrue(fill.bottom and 0xFF < fill.top and 0xFF)
    }

    @Test
    fun aColorThatAlreadyReadsOnWhiteKeepsItsOwnTopStop() {
        val fill = UserBubbleTint.fill("purple")
        assertEquals(0x8057C8, fill.top)
    }
}
