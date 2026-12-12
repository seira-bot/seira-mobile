package bot.seira.companion.phoneapps

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import bot.seira.companion.core.FreeTime
import bot.seira.companion.core.PhoneJobCode
import bot.seira.companion.core.PhoneJobException
import bot.seira.companion.core.PhoneTime
import java.time.ZoneId
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Names an event, or one occurrence of a repeating event: "42", or "42@1760000000000" with the occurrence's start. */
internal data class EventRef(val eventId: Long, val occurrence: Long? = null) {
    override fun toString(): String = if (occurrence == null) "$eventId" else "$eventId@$occurrence"

    companion object {
        fun parse(text: String): EventRef {
            val parts = text.trim().split('@')
            val event = parts[0].toLongOrNull()
            val occurrence = parts.getOrNull(1)?.toLongOrNull()
            if (event == null || parts.size > 2 || (parts.size == 2 && occurrence == null)) throw noEvent()
            return EventRef(event, occurrence)
        }

        fun noEvent() = PhoneJobException("There is no event with this id.", PhoneJobCode.NOT_FOUND)
    }
}

/** The calendar tools, on the calendar provider of the phone. Every call needs the calendar permission. */
internal class PhoneCalendar(
    private val resolver: ContentResolver,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private class Event(
        val ref: EventRef,
        val calendarId: Long,
        val title: String,
        val begin: Long,
        val end: Long,
        val allDay: Boolean,
        val location: String?,
        val notes: String?,
        val calendar: String?,
        val access: Int,
        val owner: String?,
        val repeats: Boolean,
        val busy: Boolean,
        val declined: Boolean,
    )

    fun run(tool: String, arguments: ToolArguments): JsonElement = when (tool) {
        "PHONE_LIST_EVENTS" -> list(arguments)
        "PHONE_GET_EVENT" -> buildJsonObject { put("event", describe(find(arguments.required("id")), full = true)) }
        "PHONE_FIND_FREE_TIME" -> freeTime(arguments)
        "PHONE_CREATE_EVENT" -> create(arguments)
        "PHONE_UPDATE_EVENT" -> update(arguments)
        "PHONE_DELETE_EVENT" -> delete(arguments)
        "PHONE_RESPOND_TO_INVITE" -> respond(arguments)
        else -> throw PhoneJobException("This phone does not support $tool.", PhoneJobCode.UNSUPPORTED)
    }

    private fun list(arguments: ToolArguments): JsonElement {
        val (from, to) = range(arguments)
        val calendar = arguments.text("calendar")?.trim()?.takeIf { it.isNotEmpty() }
        val found = instances(from, to).filter { calendar == null || it.calendar.equals(calendar, ignoreCase = true) }
        return buildJsonObject {
            put("events", buildJsonArray { found.take(MAX_EVENTS).forEach { add(describe(it, full = false)) } })
            if (found.size > MAX_EVENTS) put("truncated", true)
        }
    }

    private fun freeTime(arguments: ToolArguments): JsonElement {
        val (from, to) = range(arguments)
        val minutes = arguments.number("minutes") ?: throw PhoneJobException("\"minutes\" is missing.")
        val busy = instances(from, to).filter { it.busy && !it.declined }.map { event ->
            if (event.allDay) {
                PhoneTime.millis(PhoneTime.formatAllDay(event.begin, zone()), zone())..
                    PhoneTime.millis(PhoneTime.formatAllDay(event.end, zone()), zone())
            } else {
                event.begin..event.end
            }
        }
        return buildJsonObject {
            put(
                "free",
                buildJsonArray {
                    FreeTime.gaps(from, to, busy, minutes * 60_000L).forEach { gap ->
                        add(
                            buildJsonObject {
                                put("start", PhoneTime.format(gap.first, zone()))
                                put("end", PhoneTime.format(gap.last, zone()))
                            },
                        )
                    }
                },
            )
        }
    }

    private fun create(arguments: ToolArguments): JsonElement {
        val calendar = defaultCalendar()
        val times = times(arguments.required("start"), arguments.required("end"), arguments.flag("allDay") == true)
        val values = ContentValues().apply {
            put(Events.CALENDAR_ID, calendar)
            put(Events.TITLE, arguments.required("title"))
            put(Events.DTSTART, times.start)
            put(Events.DTEND, times.end)
            put(Events.ALL_DAY, if (times.allDay) 1 else 0)
            put(Events.EVENT_TIMEZONE, times.timeZone)
            arguments.text("location")?.let { put(Events.EVENT_LOCATION, it) }
            arguments.text("notes")?.let { put(Events.DESCRIPTION, it) }
        }
        val uri = resolver.insert(Events.CONTENT_URI, values) ?: throw PhoneJobException("The phone's calendar did not save the event.")
        val ref = EventRef(ContentUris.parseId(uri))
        val skipped = invite(ref.eventId, arguments.list("attendees").orEmpty())
        return saved(ref, skipped)
    }

    private fun update(arguments: ToolArguments): JsonElement {
        val event = find(arguments.required("id"))
        requireWritable(event)
        val values = ContentValues()
        arguments.text("title")?.let { values.put(Events.TITLE, it) }
        arguments.text("location")?.let { values.put(Events.EVENT_LOCATION, it) }
        arguments.text("notes")?.let { values.put(Events.DESCRIPTION, it) }
        val attendees = arguments.list("attendees")
        val movesTime = arguments.has("start") || arguments.has("end") || arguments.has("allDay")
        val wholeSeries = event.repeats && event.ref.occurrence == null
        if (movesTime) {
            if (wholeSeries) {
                throw PhoneJobException(
                    "This event repeats. Change the time of one occurrence, with an id from PHONE_LIST_EVENTS.",
                    PhoneJobCode.UNSUPPORTED,
                )
            }
            val times = movedTimes(event, arguments)
            values.put(Events.DTSTART, times.start)
            values.put(Events.ALL_DAY, if (times.allDay) 1 else 0)
            values.put(Events.EVENT_TIMEZONE, times.timeZone)
            // The provider refuses DTEND in an exception of a repeating event and takes DURATION.
            if (event.repeats) values.put(Events.DURATION, times.duration) else values.put(Events.DTEND, times.end)
        }
        if (attendees != null && event.repeats) {
            throw PhoneJobException("The phone cannot change who is invited to a repeating event.", PhoneJobCode.UNSUPPORTED)
        }
        if (values.size() == 0 && attendees == null) throw PhoneJobException("There is nothing to change.")
        var ref = event.ref
        if (values.size() > 0) ref = write(event, values)
        val skipped = if (attendees == null) {
            emptyList()
        } else {
            resolver.delete(
                Attendees.CONTENT_URI,
                "${Attendees.EVENT_ID}=? AND ${Attendees.ATTENDEE_RELATIONSHIP}!=? AND ${Attendees.ATTENDEE_EMAIL}!=?",
                arrayOf("${event.ref.eventId}", "${Attendees.RELATIONSHIP_ORGANIZER}", event.owner.orEmpty()),
            )
            invite(event.ref.eventId, attendees.filterNot { it.equals(event.owner, ignoreCase = true) })
        }
        return saved(ref, skipped)
    }

    private fun delete(arguments: ToolArguments): JsonElement {
        val event = find(arguments.required("id"))
        requireWritable(event)
        if (event.repeats && event.ref.occurrence != null) {
            write(event, ContentValues().apply { put(Events.STATUS, Events.STATUS_CANCELED) })
        } else if (resolver.delete(eventUri(event.ref.eventId), null, null) == 0) {
            throw EventRef.noEvent()
        }
        return buildJsonObject { put("deleted", event.ref.toString()) }
    }

    private fun respond(arguments: ToolArguments): JsonElement {
        val event = find(arguments.required("id"))
        val status = when (arguments.required("response")) {
            "accept" -> Attendees.ATTENDEE_STATUS_ACCEPTED
            "decline" -> Attendees.ATTENDEE_STATUS_DECLINED
            "tentative" -> Attendees.ATTENDEE_STATUS_TENTATIVE
            else -> throw PhoneJobException("Use accept, decline or tentative.")
        }
        val mine = resolver.query(
            Attendees.CONTENT_URI,
            arrayOf(Attendees._ID),
            "${Attendees.EVENT_ID}=? AND ${Attendees.ATTENDEE_EMAIL}=? COLLATE NOCASE",
            arrayOf("${event.ref.eventId}", event.owner.orEmpty()),
            null,
        ).rows { it.getLong(0) }.firstOrNull()
            ?: throw PhoneJobException("This event is not an invitation to the person.", PhoneJobCode.UNSUPPORTED)
        val ref = if (event.repeats && event.ref.occurrence != null) {
            write(event, ContentValues().apply { put(Events.SELF_ATTENDEE_STATUS, status) })
        } else {
            resolver.update(
                ContentUris.withAppendedId(Attendees.CONTENT_URI, mine),
                ContentValues().apply { put(Attendees.ATTENDEE_STATUS, status) },
                null,
                null,
            )
            event.ref
        }
        return saved(ref, emptyList())
    }

    /** Writes [values] on the event, or on one occurrence as an exception of its series. */
    private fun write(event: Event, values: ContentValues): EventRef {
        val occurrence = event.ref.occurrence
        if (event.repeats && occurrence != null) {
            values.put(Events.ORIGINAL_INSTANCE_TIME, occurrence)
            val uri = resolver.insert(ContentUris.withAppendedId(Events.CONTENT_EXCEPTION_URI, event.ref.eventId), values)
                ?: throw PhoneJobException("The phone's calendar did not save the change.")
            return EventRef(ContentUris.parseId(uri))
        }
        if (resolver.update(eventUri(event.ref.eventId), values, null, null) == 0) throw EventRef.noEvent()
        return event.ref
    }

    private fun saved(ref: EventRef, notInvited: List<String>): JsonElement = buildJsonObject {
        put("event", describe(find(ref.toString()), full = true))
        if (notInvited.isNotEmpty()) {
            put("notInvited", buildJsonArray { notInvited.forEach { add(it) } })
            put("note", "An invitation needs an email address.")
        }
    }

    /** Adds the attendees that have an email address, and returns the others. */
    private fun invite(eventId: Long, people: List<String>): List<String> {
        val (emails, others) = people.partition { EMAIL.matches(it) }
        emails.distinctBy { it.lowercase() }.forEach { email ->
            resolver.insert(
                Attendees.CONTENT_URI,
                ContentValues().apply {
                    put(Attendees.EVENT_ID, eventId)
                    put(Attendees.ATTENDEE_EMAIL, email)
                    put(Attendees.ATTENDEE_RELATIONSHIP, Attendees.RELATIONSHIP_ATTENDEE)
                    put(Attendees.ATTENDEE_TYPE, Attendees.TYPE_REQUIRED)
                    put(Attendees.ATTENDEE_STATUS, Attendees.ATTENDEE_STATUS_INVITED)
                },
            )
        }
        return others
    }

    private class Times(val start: Long, val end: Long, val allDay: Boolean, val timeZone: String) {
        val duration: String get() = if (allDay) "P${(end - start) / DAY_MS}D" else "P${(end - start) / 1000}S"
    }

    private fun times(start: String, end: String, allDay: Boolean): Times {
        val from = PhoneTime.parse(start, zone())
        val to = PhoneTime.parse(end, zone())
        if (allDay) return PhoneTime.allDayRange(from, to).let { Times(it.first, it.last, true, "UTC") }
        val first = from.toInstant().toEpochMilli()
        val last = to.toInstant().toEpochMilli()
        if (last < first) throw PhoneJobException("The event ends before it starts.")
        return Times(first, last, false, zone().id)
    }

    /** A new start alone moves the event and keeps its length. */
    private fun movedTimes(event: Event, arguments: ToolArguments): Times {
        val allDay = arguments.flag("allDay") ?: event.allDay
        val before = event.begin..event.end
        val start = arguments.text("start") ?: shown(before.first, event.allDay)
        val end = arguments.text("end") ?: if (arguments.has("start")) {
            PhoneTime.format(PhoneTime.millis(start, zone()) + (before.last - before.first), zone())
        } else {
            shown(before.last, event.allDay)
        }
        return times(start, end, allDay)
    }

    private fun shown(millis: Long, allDay: Boolean): String =
        if (allDay) PhoneTime.formatAllDay(millis, zone()) else PhoneTime.format(millis, zone())

    private fun range(arguments: ToolArguments): Pair<Long, Long> {
        val from = PhoneTime.millis(arguments.required("from"), zone())
        val to = PhoneTime.millis(arguments.required("to"), zone())
        if (to <= from) throw PhoneJobException("The range ends before it starts.")
        if (to - from > MAX_RANGE_MS) throw PhoneJobException("The range is too long. Ask for one year or less.", PhoneJobCode.TOO_LARGE)
        return from to to
    }

    private fun instances(from: Long, to: Long): List<Event> {
        val uri = Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from)
            ContentUris.appendId(it, to)
        }.build()
        return resolver.query(
            uri,
            INSTANCE_COLUMNS,
            "${Instances.VISIBLE}=1 AND (${Instances.STATUS} IS NULL OR ${Instances.STATUS}!=${Events.STATUS_CANCELED})",
            null,
            "${Instances.BEGIN} ASC",
        ).rows { row ->
            val begin = row.getLong(INSTANCE_BEGIN)
            event(row, begin, row.getLong(INSTANCE_END)) { repeats -> EventRef(row.getLong(0), begin.takeIf { repeats }) }
        }.filter { it.end > from || it.begin >= from }
    }

    private fun find(id: String): Event {
        val ref = EventRef.parse(id)
        val event = resolver.query(
            Events.CONTENT_URI,
            EVENT_COLUMNS,
            "${Events._ID}=? AND ${Events.DELETED}=0",
            arrayOf("${ref.eventId}"),
            null,
        ).rows { row ->
            val begin = row.getLong(INSTANCE_BEGIN)
            val end = if (row.isNull(INSTANCE_END)) begin + durationMillis(row.getString(EVENT_DURATION)) else row.getLong(INSTANCE_END)
            val start = ref.occurrence ?: begin
            event(row, start, start + (end - begin)) { ref }
        }.firstOrNull() ?: throw EventRef.noEvent()
        if (ref.occurrence != null && !event.repeats) throw EventRef.noEvent()
        return event
    }

    private fun event(row: Cursor, begin: Long, end: Long, ref: (Boolean) -> EventRef): Event {
        val repeats = !row.getString(9).isNullOrBlank() || !row.getString(10).isNullOrBlank()
        return Event(
            ref = ref(repeats),
            calendarId = row.getLong(1),
            title = row.getString(2).orEmpty(),
            begin = begin,
            end = end,
            allDay = row.getInt(3) == 1,
            location = row.getString(4)?.takeIf { it.isNotBlank() },
            notes = row.getString(5)?.takeIf { it.isNotBlank() },
            calendar = row.getString(6),
            access = row.getInt(7),
            owner = row.getString(8),
            repeats = repeats,
            busy = row.getInt(11) != Events.AVAILABILITY_FREE,
            declined = row.getInt(12) == Attendees.ATTENDEE_STATUS_DECLINED,
        )
    }

    private fun describe(event: Event, full: Boolean): JsonObject = buildJsonObject {
        put("id", event.ref.toString())
        put("title", event.title)
        put("start", shown(event.begin, event.allDay))
        put("end", shown(event.end, event.allDay))
        put("allDay", event.allDay)
        event.location?.let { put("location", it) }
        event.notes?.let { put("notes", if (full) it.take(MAX_NOTES) else it.take(MAX_LISTED_NOTES)) }
        event.calendar?.let { put("calendar", it) }
        if (event.repeats) put("repeats", true)
        if (event.access < Calendars.CAL_ACCESS_CONTRIBUTOR) put("readOnly", true)
        if (full) {
            val people = resolver.query(
                Attendees.CONTENT_URI,
                arrayOf(Attendees.ATTENDEE_NAME, Attendees.ATTENDEE_EMAIL, Attendees.ATTENDEE_STATUS),
                "${Attendees.EVENT_ID}=?",
                arrayOf("${event.ref.eventId}"),
                null,
            ).rows { row -> Triple(row.getString(0), row.getString(1), row.getInt(2)) }
            if (people.isNotEmpty()) {
                put(
                    "attendees",
                    buildJsonArray {
                        people.take(MAX_ATTENDEES).forEach { (name, email, status) ->
                            add(
                                buildJsonObject {
                                    name?.takeIf { it.isNotBlank() }?.let { put("name", it) }
                                    email?.let { put("email", it) }
                                    RESPONSES[status]?.let { put("response", JsonPrimitive(it)) }
                                },
                            )
                        }
                    },
                )
            }
        }
    }

    private fun requireWritable(event: Event) {
        if (event.access < Calendars.CAL_ACCESS_CONTRIBUTOR) {
            throw PhoneJobException("The phone can only read the calendar of this event.", PhoneJobCode.DENIED)
        }
    }

    private fun defaultCalendar(): Long = resolver.query(
        Calendars.CONTENT_URI,
        arrayOf(Calendars._ID),
        "${Calendars.CALENDAR_ACCESS_LEVEL}>=${Calendars.CAL_ACCESS_CONTRIBUTOR} AND ${Calendars.VISIBLE}=1",
        null,
        "${Calendars.IS_PRIMARY} DESC, ${Calendars._ID} ASC",
    ).rows { it.getLong(0) }.firstOrNull()
        ?: throw PhoneJobException("There is no calendar on this phone that can take an event.", PhoneJobCode.UNSUPPORTED)

    private fun eventUri(id: Long): Uri = ContentUris.withAppendedId(Events.CONTENT_URI, id)

    private fun <T> Cursor?.rows(read: (Cursor) -> T): List<T> {
        this ?: throw PhoneJobException("The phone's calendar did not answer.")
        return use { cursor -> buildList { while (cursor.moveToNext()) add(read(cursor)) } }
    }

    companion object {
        private const val MAX_EVENTS = 200
        private const val MAX_ATTENDEES = 50
        private const val MAX_LISTED_NOTES = 300
        private const val MAX_NOTES = 5_000
        private const val DAY_MS = 86_400_000L
        private const val MAX_RANGE_MS = 366 * DAY_MS
        private val EMAIL = Regex("[^\\s@<>,]+@[^\\s@<>,]+\\.[^\\s@<>,]+")

        private val RESPONSES = mapOf(
            Attendees.ATTENDEE_STATUS_ACCEPTED to "accepted",
            Attendees.ATTENDEE_STATUS_DECLINED to "declined",
            Attendees.ATTENDEE_STATUS_TENTATIVE to "tentative",
            Attendees.ATTENDEE_STATUS_INVITED to "invited",
        )

        private val SHARED_COLUMNS = arrayOf(
            Events.CALENDAR_ID, Events.TITLE, Events.ALL_DAY, Events.EVENT_LOCATION, Events.DESCRIPTION,
            Events.CALENDAR_DISPLAY_NAME, Events.CALENDAR_ACCESS_LEVEL, Events.OWNER_ACCOUNT, Events.RRULE, Events.RDATE,
            Events.AVAILABILITY, Events.SELF_ATTENDEE_STATUS,
        )
        internal val INSTANCE_COLUMNS = arrayOf(Instances.EVENT_ID) + SHARED_COLUMNS + arrayOf(Instances.BEGIN, Instances.END)
        internal val EVENT_COLUMNS = arrayOf(Events._ID) + SHARED_COLUMNS + arrayOf(Events.DTSTART, Events.DTEND, Events.DURATION)
        private const val INSTANCE_BEGIN = 13
        private const val INSTANCE_END = 14
        private const val EVENT_DURATION = 15

        private val DURATION = Regex("P(?:(\\d+)W)?(?:(\\d+)D)?(?:T?(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?")

        /** RFC 2445 durations as the provider stores them: "P3600S", "P1D", "PT1H30M". */
        internal fun durationMillis(text: String?): Long {
            val parts = DURATION.matchEntire(text.orEmpty())?.groupValues?.drop(1)?.map { it.toLongOrNull() ?: 0L } ?: return 0
            val (weeks, days, hours, minutes, seconds) = parts
            return ((((weeks * 7 + days) * 24 + hours) * 60 + minutes) * 60 + seconds) * 1000
        }
    }
}
