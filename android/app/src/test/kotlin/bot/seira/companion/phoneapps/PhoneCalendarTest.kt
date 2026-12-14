package bot.seira.companion.phoneapps

import android.app.Application
import android.content.pm.ProviderInfo
import android.provider.CalendarContract
import bot.seira.companion.core.CompanionJson
import bot.seira.companion.core.PhoneJobCode
import bot.seira.companion.core.PhoneJobException
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PhoneCalendarTest {
    private lateinit var provider: FakeCalendarProvider
    private lateinit var calendar: PhoneCalendar
    private val nine = at("2026-12-14T09:00:00+07:00")

    @BeforeTest
    fun setUp() {
        provider = Robolectric.buildContentProvider(FakeCalendarProvider::class.java)
            .create(ProviderInfo().apply { authority = CalendarContract.AUTHORITY }).get()
        calendar = PhoneCalendar(RuntimeEnvironment.getApplication().contentResolver) { ZoneId.of("Asia/Jakarta") }
        provider.calendar(1, "Holidays", access = 200)
        provider.calendar(2, "Work")
        provider.calendar(3, "Home", primary = true)
    }

    private fun at(text: String) = OffsetDateTime.parse(text).toInstant().toEpochMilli()

    private fun run(tool: String, arguments: String) =
        calendar.run(tool, ToolArguments(CompanionJson.parseToJsonElement(arguments).jsonObject)).jsonObject

    private fun fails(tool: String, arguments: String) = assertFailsWith<PhoneJobException> { run(tool, arguments) }

    private fun JsonObject.text(name: String) = this[name]?.jsonPrimitive?.content

    private fun week(more: String = "") =
        run("PHONE_LIST_EVENTS", """{"from":"2026-12-14T00:00:00+07:00","to":"2026-12-21T00:00:00+07:00"$more}""")
            .getValue("events").jsonArray.map { it.jsonObject }

    @Test
    fun listsVisibleEventsInOrder() {
        provider.calendar(4, "Hidden", visible = false)
        provider.event(2, "Later", nine + HOUR, nine + 2 * HOUR)
        provider.event(2, "First", nine, nine + HOUR, "eventLocation" to "Room 1")
        provider.event(2, "Cancelled", nine, nine + HOUR, "eventStatus" to 2)
        provider.event(4, "Secret", nine, nine + HOUR)
        provider.event(1, "Holiday", at("2026-12-15T00:00:00Z"), at("2026-12-16T00:00:00Z"), "allDay" to 1)

        val events = week()

        assertEquals(listOf("First", "Later", "Holiday"), events.map { it.text("title") })
        assertEquals("2026-12-14T09:00:00+07:00", events[0].text("start"))
        assertEquals("Room 1", events[0].text("location"))
        assertEquals("2026-12-15T00:00:00+07:00", events[2].text("start"))
        assertEquals("true", events[2].text("readOnly"))
        assertEquals(listOf("Holiday"), week(""","calendar":"holidays"""").map { it.text("title") })
    }

    @Test
    fun refusesARangeThatIsWrongOrTooLong() {
        fails("PHONE_LIST_EVENTS", """{"from":"2026-12-14","to":"2026-12-14"}""")
        val long = fails("PHONE_LIST_EVENTS", """{"from":"2026-12-14","to":"2028-12-14"}""")
        assertEquals(PhoneJobCode.TOO_LARGE, long.code)
    }

    @Test
    fun freeTimeSkipsDeclinedAndFreeEvents() {
        provider.event(2, "Busy", nine, nine + HOUR)
        provider.event(2, "Shown as free", nine + HOUR, nine + 2 * HOUR, "availability" to 1)
        provider.event(2, "Declined", nine + 2 * HOUR, nine + 3 * HOUR, "selfAttendeeStatus" to 2)

        val free = run(
            "PHONE_FIND_FREE_TIME",
            """{"from":"2026-12-14T08:30:00+07:00","to":"2026-12-14T13:00:00+07:00","minutes":60}""",
        ).getValue("free").jsonArray.map { it.jsonObject }

        assertEquals(listOf("2026-12-14T10:00:00+07:00" to "2026-12-14T13:00:00+07:00"), free.map { it.text("start") to it.text("end") })
    }

    @Test
    fun createsAnEventInThePrimaryCalendarAndInvitesEmailsOnly() {
        val answer = run(
            "PHONE_CREATE_EVENT",
            """{"title":"Review","start":"2026-12-14T09:00:00+07:00","end":"2026-12-14T10:00:00+07:00","attendees":["sam@example.com","Budi"]}""",
        )

        val event = answer.getValue("event").jsonObject
        assertEquals("Home", event.text("calendar"))
        assertEquals("sam@example.com", event.getValue("attendees").jsonArray.single().jsonObject.text("email"))
        assertEquals("Budi", answer.getValue("notInvited").jsonArray.single().jsonPrimitive.content)
        assertEquals("$nine", provider.value("SELECT dtstart FROM events"))
        assertEquals("Asia/Jakarta", provider.value("SELECT eventTimezone FROM events"))
    }

    @Test
    fun anAllDayEventIsSavedAsUtcDays() {
        run("PHONE_CREATE_EVENT", """{"title":"Off","start":"2026-12-14T00:00:00+07:00","end":"2026-12-15T00:00:00+07:00","allDay":true}""")

        assertEquals("${at("2026-12-14T00:00:00Z")}", provider.value("SELECT dtstart FROM events"))
        assertEquals("${at("2026-12-15T00:00:00Z")}", provider.value("SELECT dtend FROM events"))
        assertEquals("UTC", provider.value("SELECT eventTimezone FROM events"))
    }

    @Test
    fun anEventCannotEndBeforeItStarts() {
        fails("PHONE_CREATE_EVENT", """{"title":"X","start":"2026-12-14T09:00:00+07:00","end":"2026-12-14T08:00:00+07:00"}""")
        assertNull(provider.value("SELECT _id FROM events"))
    }

    @Test
    fun aNewStartKeepsTheLength() {
        val id = provider.event(2, "Review", nine, nine + HOUR / 2)

        val event = run("PHONE_UPDATE_EVENT", """{"id":"$id","start":"2026-12-14T11:00:00+07:00"}""").getValue("event").jsonObject

        assertEquals("2026-12-14T11:30:00+07:00", event.text("end"))
        assertEquals("Review", event.text("title"))
    }

    @Test
    fun replacesTheGuestsButKeepsTheOrganizer() {
        val id = provider.event(2, "Review", nine, nine + HOUR)
        provider.attendee(id, "me@example.com", relationship = 2, status = 1)
        provider.attendee(id, "old@example.com")

        val event = run("PHONE_UPDATE_EVENT", """{"id":"$id","attendees":["new@example.com","me@example.com"]}""").getValue("event").jsonObject

        assertEquals(setOf("me@example.com", "new@example.com"), event.getValue("attendees").jsonArray.map { it.jsonObject.text("email") }.toSet())
    }

    @Test
    fun changesOneOccurrenceAndLeavesTheSeries() {
        val id = provider.daily(2, "Standup", nine, minutes = 15, count = 3)
        val second = week()[1]
        assertEquals("$id@${nine + DAY}", second.text("id"))

        val moved = run("PHONE_UPDATE_EVENT", """{"id":"${second.text("id")}","start":"2026-12-15T13:00:00+07:00"}""").getValue("event").jsonObject

        assertEquals("2026-12-15T13:15:00+07:00", moved.text("end"))
        assertEquals(
            listOf("2026-12-14T09:00:00+07:00", "2026-12-15T13:00:00+07:00", "2026-12-16T09:00:00+07:00"),
            week().map { it.text("start") },
        )
    }

    @Test
    fun deletesOneOccurrenceButNeverTheSeries() {
        val id = provider.daily(2, "Standup", nine, minutes = 15, count = 3)

        run("PHONE_DELETE_EVENT", """{"id":"$id@$nine"}""")
        assertEquals(2, week().size)

        assertEquals(PhoneJobCode.UNSUPPORTED, fails("PHONE_DELETE_EVENT", """{"id":"$id"}""").code)
        assertEquals(2, week().size)

        val single = provider.event(2, "Review", nine, nine + HOUR)
        run("PHONE_DELETE_EVENT", """{"id":"$single"}""")
        assertNull(provider.value("SELECT _id FROM events WHERE _id=$single"))
    }

    @Test
    fun aTimeThatTheSeriesDoesNotHaveChangesNothing() {
        val id = provider.daily(2, "Standup", nine, minutes = 15, count = 3)
        provider.attendee(id, "me@example.com")
        val other = provider.daily(2, "Lunch", nine + HOUR, minutes = 15, count = 3)
        run("PHONE_DELETE_EVENT", """{"id":"$id@${nine + DAY}"}""")
        val before = provider.value("SELECT count(*) FROM events")

        // Inside an occurrence, after the last one, of another series, and already deleted.
        for (time in listOf(nine + 60_000, nine + 3 * DAY, nine + HOUR, nine + DAY)) {
            for ((tool, more) in listOf(
                "PHONE_DELETE_EVENT" to "",
                "PHONE_UPDATE_EVENT" to ""","title":"X"""",
                "PHONE_RESPOND_TO_INVITE" to ""","response":"accept"""",
            )) {
                assertEquals(PhoneJobCode.NOT_FOUND, fails(tool, """{"id":"$id@$time"$more}""").code, "$tool $time")
            }
        }
        assertEquals(before, provider.value("SELECT count(*) FROM events"))
        assertEquals(3, week().count { it.text("id")!!.startsWith("$other@") })
    }

    @Test
    fun doesNotMoveAWholeSeries() {
        val id = provider.daily(2, "Standup", nine, minutes = 15, count = 3)
        assertEquals(PhoneJobCode.UNSUPPORTED, fails("PHONE_UPDATE_EVENT", """{"id":"$id","start":"2026-12-14T10:00:00+07:00"}""").code)
        run("PHONE_UPDATE_EVENT", """{"id":"$id","title":"Daily"}""")
        assertEquals(listOf("Daily", "Daily", "Daily"), week().map { it.text("title") })
    }

    @Test
    fun aRefusedGuestLeavesNoPartOfANewEvent() {
        provider.refusedGuest = "bad@example.com"
        fails(
            "PHONE_CREATE_EVENT",
            """{"title":"Plan","start":"2026-12-14T09:00:00+07:00","end":"2026-12-14T10:00:00+07:00","attendees":["ana@example.com","bad@example.com"]}""",
        )
        assertEquals("0", provider.value("SELECT count(*) FROM events"))
        assertEquals("0", provider.value("SELECT count(*) FROM attendees"))
    }

    @Test
    fun aRefusedGuestLeavesTheEventAndItsGuestsAsTheyWere() {
        val id = provider.event(2, "Offsite", nine, nine + HOUR)
        provider.attendee(id, "ana@example.com")
        provider.refusedGuest = "bad@example.com"

        fails("PHONE_UPDATE_EVENT", """{"id":"$id","title":"Moved","attendees":["budi@example.com","bad@example.com"]}""")

        assertEquals("Offsite", provider.value("SELECT title FROM events WHERE _id=$id"))
        assertEquals("ana@example.com", provider.value("SELECT group_concat(attendeeEmail) FROM attendees"))

        run("PHONE_UPDATE_EVENT", """{"id":"$id","title":"Moved","attendees":["budi@example.com"]}""")
        assertEquals("Moved", provider.value("SELECT title FROM events WHERE _id=$id"))
        assertEquals("budi@example.com", provider.value("SELECT group_concat(attendeeEmail) FROM attendees"))
    }

    @Test
    fun aReadOnlyCalendarIsNotChanged() {
        val id = provider.event(1, "Holiday", nine, nine + HOUR)
        assertEquals(PhoneJobCode.DENIED, fails("PHONE_UPDATE_EVENT", """{"id":"$id","title":"X"}""").code)
        assertEquals(PhoneJobCode.DENIED, fails("PHONE_DELETE_EVENT", """{"id":"$id"}""").code)
        assertEquals("Holiday", provider.value("SELECT title FROM events"))
    }

    @Test
    fun answersAnInvitationForThePersonOnly() {
        val id = provider.event(2, "Offsite", nine, nine + HOUR)
        fails("PHONE_RESPOND_TO_INVITE", """{"id":"$id","response":"accept"}""")
        provider.attendee(id, "ME@example.com")
        provider.attendee(id, "other@example.com")

        run("PHONE_RESPOND_TO_INVITE", """{"id":"$id","response":"accept"}""")

        assertEquals("1", provider.value("SELECT attendeeStatus FROM attendees WHERE attendeeEmail='ME@example.com'"))
        assertEquals("3", provider.value("SELECT attendeeStatus FROM attendees WHERE attendeeEmail='other@example.com'"))
    }

    @Test
    fun anUnknownIdIsNotFound() {
        for (id in listOf("99", "abc", "1@2@3", "1@x", "")) {
            val error = fails("PHONE_GET_EVENT", """{"id":"$id"}""")
            if (id.isNotEmpty()) assertEquals(PhoneJobCode.NOT_FOUND, error.code)
        }
    }

    @Test
    fun readsTheDurationsThatAndroidStores() {
        val hour = 3_600_000L
        assertEquals(
            listOf(hour, 24 * hour, 7 * 24 * hour, hour * 3 / 2, 0, 0),
            listOf("P3600S", "P1D", "P1W", "PT1H30M", "x", null).map(PhoneCalendar::durationMillis),
        )
    }

    private companion object {
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
    }
}
