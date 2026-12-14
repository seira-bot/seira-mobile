package bot.seira.companion.phoneapps

import bot.seira.companion.core.CompanionJson
import bot.seira.companion.core.PhoneJobCode
import bot.seira.companion.core.PhoneJobException
import bot.seira.companion.core.ReminderAlert
import java.io.File
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class PhoneRemindersTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val now = OffsetDateTime.parse("2026-12-14T08:00:00+07:00").toInstant().toEpochMilli()
    private val file by lazy { File(folder.root, "reminders.json") }
    private val store by lazy { PhoneReminderStore(file) }
    private var exact = true
    private var ids = 0

    private fun tools(computer: String) = PhoneReminders(
        store,
        computer,
        exact = { exact },
        zone = { ZoneId.of("Asia/Jakarta") },
        clock = { now },
        newId = { "r${++ids}" },
    )

    private fun run(tool: String, arguments: String, computer: String = "air") =
        tools(computer).run(tool, ToolArguments(CompanionJson.parseToJsonElement(arguments).jsonObject)).jsonObject

    private fun JsonObject.text(name: String) = this[name]?.jsonPrimitive?.content

    @Test
    fun theAlarmsListMakesAnAlarm() {
        val answer = run("PHONE_CREATE_REMINDER", """{"title":"Wake up","due":"2026-12-15T05:00:00+07:00","list":"alarms"}""")

        val reminder = answer.getValue("reminder").jsonObject
        assertEquals("Alarms", reminder.text("list"))
        assertEquals("alarm", reminder.text("alert"))
        assertEquals("2026-12-15T05:00:00+07:00", reminder.text("due"))
        assertEquals(listOf("Reminders", "Alarms", "Calls"), answer.getValue("lists").jsonArray.map { it.jsonObject.text("name") })
        assertNull(answer["note"])
    }

    @Test
    fun aSavedCallsListReminderFromBeforeScheduledCallsStaysANotification() {
        file.writeText(
            """[{"id":"old","title":"Return a call","list":"Calls","due":${now + 1000},"connectionId":"air"}]""",
        )

        val old = store.reminders.value.single()
        assertEquals(ReminderAlert.NOTIFICATION, old.alert)
        assertEquals(now + 1000, old.pendingAlert)
        run("PHONE_UPDATE_REMINDER", """{"id":"old","due":"2026-12-15T05:00:00+07:00"}""")
        run("PHONE_CREATE_REMINDER", """{"title":"Stand up","list":"calls","due":"2026-12-15T05:00+07:00"}""")

        val saved = PhoneReminderStore(file).reminders.value.associateBy { it.id }
        assertEquals(ReminderAlert.NOTIFICATION, saved.getValue("old").alert)
        assertEquals(ReminderAlert.CALL, saved.getValue("r1").alert)
    }

    @Test
    fun aBuildWithoutLiveCallsDoesNotOfferCalls() {
        val quiet = PhoneReminders(store, "air", calls = false)
        val lists = quiet.run("PHONE_LIST_REMINDERS", ToolArguments(JsonObject(emptyMap()))).jsonObject.getValue("lists").jsonArray
        assertEquals(listOf("Reminders", "Alarms"), lists.map { it.jsonObject.text("name") })
    }

    @Test
    fun saysWhenTheAlertCanBeLate() {
        exact = false
        assertTrue("note" in run("PHONE_CREATE_REMINDER", """{"title":"Call","due":"2026-12-15T05:00:00+07:00"}"""))
        assertTrue("note" !in run("PHONE_CREATE_REMINDER", """{"title":"No time"}"""))
    }

    @Test
    fun aPastTimeSavesNothing() {
        assertFailsWith<PhoneJobException> { run("PHONE_CREATE_REMINDER", """{"title":"Late","due":"2026-12-14T07:00:00+07:00"}""") }
        assertTrue(store.reminders.value.isEmpty())
    }

    @Test
    fun changesCompletesAndDeletes() {
        run("PHONE_CREATE_REMINDER", """{"title":"Milk","notes":"2 l"}""")
        run("PHONE_UPDATE_REMINDER", """{"id":"r1","title":"Oat milk","notes":""}""")
        val saved = store.reminders.value.single()
        assertEquals("Oat milk", saved.title)
        assertNull(saved.notes)
        assertFailsWith<PhoneJobException> { run("PHONE_UPDATE_REMINDER", """{"id":"r1"}""") }

        run("PHONE_COMPLETE_REMINDER", """{"id":"r1"}""")
        assertEquals(0, run("PHONE_LIST_REMINDERS", "{}").getValue("reminders").jsonArray.size)
        assertEquals(1, run("PHONE_LIST_REMINDERS", """{"completed":true}""").getValue("reminders").jsonArray.size)

        run("PHONE_DELETE_REMINDER", """{"id":"r1"}""")
        val error = assertFailsWith<PhoneJobException> { run("PHONE_DELETE_REMINDER", """{"id":"r1"}""") }
        assertEquals(PhoneJobCode.NOT_FOUND, error.code)
    }

    @Test
    fun aComputerReachesOnlyItsOwnReminders() {
        run("PHONE_CREATE_REMINDER", """{"title":"Milk"}""")
        assertEquals(0, run("PHONE_LIST_REMINDERS", "{}", computer = "pro").getValue("reminders").jsonArray.size)
        for ((tool, arguments) in listOf(
            "PHONE_UPDATE_REMINDER" to """{"id":"r1","title":"X"}""",
            "PHONE_COMPLETE_REMINDER" to """{"id":"r1"}""",
            "PHONE_DELETE_REMINDER" to """{"id":"r1"}""",
        )) {
            val error = assertFailsWith<PhoneJobException> { run(tool, arguments, computer = "pro") }
            assertEquals(PhoneJobCode.NOT_FOUND, error.code)
        }
        assertEquals("Milk", store.reminders.value.single { it.open }.title)
    }

    @Test
    fun theListOutlivesTheProcessAndABrokenFileIsEmpty() {
        run("PHONE_CREATE_REMINDER", """{"title":"Milk"}""")
        assertEquals(store.reminders.value, PhoneReminderStore(file).reminders.value)

        file.writeText("{not json")
        assertTrue(PhoneReminderStore(file).reminders.value.isEmpty())
    }
}
