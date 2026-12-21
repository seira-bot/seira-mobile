package bot.seira.companion.core

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NextMessageTest {
    private val chips = buildJsonArray {
        add(buildJsonObject { put("title", "Yes"); put("prompt", "Yes, send it.") })
        add(buildJsonObject { put("title", "Later"); put("prompt", "Not now.") })
    }

    private fun bot(id: String, kind: Message.Kind = Message.Kind.TEXT, withChips: Boolean = false) =
        Message(id = id, role = Message.Role.BOT, kind = kind, at = 1.0, text = "Done.", suggestedReplies = if (withChips) chips else null)

    private fun user(id: String) = Message(id = id, role = Message.Role.USER, kind = Message.Kind.TEXT, at = 2.0, text = "hi")

    @Test
    fun offersThePromptsOfTheBotsLastTextLineEvenWithActivityAfterIt() {
        val messages = listOf(user("u"), bot("b", withChips = true), bot("a", kind = Message.Kind.ACTIVITY))
        assertEquals(listOf("Yes, send it.", "Not now."), NextMessage.choices(messages, busy = false))
    }

    @Test
    fun offersNothingWhileBusyAfterThePersonsLineOrWithoutChips() {
        assertEquals(emptyList(), NextMessage.choices(listOf(bot("b", withChips = true)), busy = true))
        assertEquals(emptyList(), NextMessage.choices(listOf(bot("b", withChips = true), user("u")), busy = false))
        assertEquals(emptyList(), NextMessage.choices(listOf(bot("b")), busy = false))
        assertEquals(emptyList(), NextMessage.choices(emptyList(), busy = false))
    }

    @Test
    fun aSpaceInTheEmptyFieldTakesTheFirstChoiceAndNothingElseDoes() {
        val choices = listOf("Yes, send it.", "Not now.")
        assertEquals("Yes, send it.", NextMessage.spaceFills("", " ", choices))
        assertNull(NextMessage.spaceFills("", "a", choices))
        assertNull(NextMessage.spaceFills("Yes", "Yes ", choices))
        assertNull(NextMessage.spaceFills("", " ", emptyList()))
    }
}
