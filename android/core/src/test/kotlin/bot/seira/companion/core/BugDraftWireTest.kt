package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject

class BugDraftWireTest {
    @Test
    fun aMessageRetainsItsOfferAndConfigRetainsTheAuthenticatedReader() {
        val offer = """{"id":"draft_001","for":"member:7","state":"offer","from":"devs"}"""
        val wire = """{"id":"m","kind":"text","role":"user","at":1,"text":"report","bugOffer":$offer}"""
        val message = CompanionJson.decodeFromString<Message>(wire)
        val config = CompanionJson.decodeFromString<ConfigStatus>("""{"reader":"member:7"}""")
        assertEquals(CompanionJson.parseToJsonElement(offer), CompanionJson.parseToJsonElement(
            CompanionJson.encodeToString(message),
        ).jsonObject["bugOffer"])
        assertEquals("\"member:7\"", CompanionJson.parseToJsonElement(
            CompanionJson.encodeToString(config),
        ).jsonObject["reader"].toString())
    }

    @Test
    fun anOlderComputerStillShowsTheMessageAndDoesNotAssumeAReader() {
        val wire = """{"id":"m","kind":"text","role":"user","at":1,"text":"report"}"""
        assertEquals("report", CompanionJson.decodeFromString<Message>(wire).text)
        val config = CompanionJson.decodeFromString<ConfigStatus>("{}")
        assertNull(CompanionJson.parseToJsonElement(CompanionJson.encodeToString(config)).jsonObject["reader"])
    }
}
