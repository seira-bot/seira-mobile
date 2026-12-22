package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.encodeToString

class UiPlaceTest {
    private fun message(extra: String): Message = CompanionJson.decodeFromString(
        """{"id":"m1","role":"bot","kind":"text","at":1,"text":"Settings → AI."$extra}""",
    )

    @Test
    fun aPlaceKeepsItsIdAndItsText() {
        val line = message(""","uiPlace":{"id":"page:ai"}""")
        assertEquals(UiPlace("page:ai"), line.uiPlace)
        assertEquals(Message.Kind.TEXT, line.kind)
        assertEquals("Settings → AI.", line.text)
        assertEquals(line, CompanionJson.decodeFromString<Message>(CompanionJson.encodeToString(line)))
    }

    @Test
    fun aLineWithoutAPlaceHasNone() {
        assertNull(message("").uiPlace)
        assertNull(message(""","uiPlace":null""").uiPlace)
    }

    @Test
    fun anUnreadablePlaceDoesNotLoseTheLine() {
        listOf("""{"id":{}}""", "{}", "true", "\"page:ai\"").forEach { raw ->
            val line = message(""","uiPlace":$raw""")
            assertEquals("Settings → AI.", line.text, raw)
            assertNull(line.uiPlace, raw)
        }
    }
}
