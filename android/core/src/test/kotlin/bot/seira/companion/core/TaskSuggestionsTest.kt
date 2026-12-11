package bot.seira.companion.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** `task-suggestions.json` is a capture from the computer (seira `capture-companion-fixtures.mjs`). */
class TaskSuggestionsTest {
    private val fixture: JsonObject = CompanionJson.parseToJsonElement(fixtureText("task-suggestions")).jsonObject

    private fun answer(name: String): Message = CompanionJson.decodeFromJsonElement(
        fixture.getValue(name).jsonObject.getValue("body").jsonObject.getValue("message"),
    )

    @Test
    fun `the captured card reads as three open tasks`() {
        val line: Message = CompanionJson.decodeFromJsonElement(fixture.getValue("card"))
        val card = TaskSuggestions.card(line)!!
        assertEquals("Hi, good morning! Tasks I could help with:", card.intro)
        assertEquals(listOf("s1", "s2", "s3"), card.suggestions.map { it.id })
        assertEquals(listOf("document", "calendar", "mail"), card.suggestions.map { it.icon })
        assertEquals(setOf(TaskSuggestionState.OPEN), card.suggestions.map { it.state }.toSet())
        assertNull(card.suggestions[1].description)
    }

    @Test
    fun `each captured answer carries the new state`() {
        assertEquals(TaskSuggestionState.HIDDEN, TaskSuggestions.card(answer("hide"))!!.suggestions[0].state)
        assertEquals(TaskSuggestionState.OPEN, TaskSuggestions.card(answer("show"))!!.suggestions[0].state)
        assertEquals(TaskSuggestionState.STARTED, TaskSuggestions.card(answer("start"))!!.suggestions[0].state)
        assertEquals(TaskSuggestionState.STARTED, TaskSuggestions.card(answer("startAgain"))!!.suggestions[0].state)
    }

    @Test
    fun `a bad entry is dropped and the rest still shows`() {
        val field = buildJsonObject {
            put("suggestions", buildJsonArray {
                add(buildJsonObject { put("id", "s1"); put("title", "Plan the week"); put("icon", "rocket"); put("state", "open") })
                add(buildJsonObject { put("id", "s2"); put("title", "x".repeat(81)); put("state", "open") })
                add(buildJsonObject { put("id", "s3"); put("title", "Sort mail"); put("state", "later") })
                add(buildJsonObject { put("id", "s1"); put("title", "Twice"); put("state", "open") })
                add(buildJsonObject { put("title", "No id"); put("state", "open") })
            })
        }
        val card = TaskSuggestions.card(field)!!
        assertEquals(listOf("Plan the week"), card.suggestions.map { it.title })
        assertEquals("idea", card.suggestions.single().icon)
        assertNull(card.intro)
    }

    @Test
    fun `a missing field, an empty list or a user line gives no card`() {
        assertNull(TaskSuggestions.card(null as kotlinx.serialization.json.JsonElement?))
        assertNull(TaskSuggestions.card(buildJsonObject { put("suggestions", buildJsonArray {}) }))
        val line: Message = CompanionJson.decodeFromJsonElement(fixture.getValue("card"))
        assertNull(TaskSuggestions.card(line.copy(role = Message.Role.USER)))
    }

    @Test
    fun `at most five entries are kept`() {
        val field = buildJsonObject {
            put("suggestions", buildJsonArray {
                repeat(8) { index -> add(buildJsonObject { put("id", "s$index"); put("title", "Task $index"); put("state", "open") }) }
            })
        }
        assertEquals(TaskSuggestions.MAX, TaskSuggestions.card(field)!!.suggestions.size)
    }

    @Test
    fun `the patch frame replaces the card in the transcript`() {
        val frames = fixture.getValue("frames").jsonObject.getValue("body") as kotlinx.serialization.json.JsonArray
        val patch = CompanionJson.decodeFromJsonElement(FrameSerializer, frames[0]) as Frame.MessagePatch
        assertEquals("fixture-id-1", patch.message.id)
        assertEquals(TaskSuggestionState.HIDDEN, TaskSuggestions.card(patch.message)!!.suggestions[0].state)
    }
}
