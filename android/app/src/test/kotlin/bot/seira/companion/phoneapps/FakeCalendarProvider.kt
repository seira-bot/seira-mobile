package bot.seira.companion.phoneapps

import android.content.ContentProvider
import android.content.ContentProviderOperation
import android.content.ContentProviderResult
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.CalendarContract

/**
 * The parts of Android's calendar provider that the tools use, over SQLite so the real selections run. Repeating events
 * are only "FREQ=DAILY;COUNT=n", and an exception of a series is checked against the columns that Android accepts.
 */
internal class FakeCalendarProvider : ContentProvider() {
    private lateinit var db: SQLiteDatabase

    /** The provider answers null when it does not save this guest. */
    var refusedGuest: String? = null

    override fun onCreate(): Boolean {
        db = SQLiteDatabase.create(null)
        db.execSQL(
            "CREATE TABLE calendars (_id INTEGER PRIMARY KEY, calendar_displayName TEXT, calendar_access_level INTEGER, " +
                "ownerAccount TEXT, visible INTEGER DEFAULT 1, isPrimary INTEGER DEFAULT 0)",
        )
        db.execSQL(
            "CREATE TABLE events (_id INTEGER PRIMARY KEY AUTOINCREMENT, calendar_id INTEGER, title TEXT, allDay INTEGER DEFAULT 0, " +
                "eventLocation TEXT, description TEXT, rrule TEXT, rdate TEXT, availability INTEGER DEFAULT 0, " +
                "selfAttendeeStatus INTEGER DEFAULT 0, dtstart INTEGER, dtend INTEGER, duration TEXT, eventTimezone TEXT, " +
                "eventStatus INTEGER, deleted INTEGER DEFAULT 0, original_id INTEGER, originalInstanceTime INTEGER)",
        )
        db.execSQL(
            "CREATE TABLE attendees (_id INTEGER PRIMARY KEY AUTOINCREMENT, event_id INTEGER, attendeeName TEXT, attendeeEmail TEXT, " +
                "attendeeRelationship INTEGER, attendeeType INTEGER, attendeeStatus INTEGER)",
        )
        db.execSQL(
            "CREATE VIEW view_events AS SELECT e.*, c.calendar_displayName, c.calendar_access_level, c.ownerAccount, c.visible " +
                "FROM events e JOIN calendars c ON c._id = e.calendar_id",
        )
        db.execSQL("CREATE TABLE times (event_id INTEGER, \"begin\" INTEGER, \"end\" INTEGER)")
        return true
    }

    fun calendar(id: Long, name: String, access: Int = 700, owner: String = "me@example.com", primary: Boolean = false, visible: Boolean = true) {
        db.execSQL(
            "INSERT INTO calendars VALUES (?,?,?,?,?,?)",
            arrayOf<Any>(id, name, access, owner, if (visible) 1 else 0, if (primary) 1 else 0),
        )
    }

    fun event(calendar: Long, title: String, start: Long, end: Long, vararg more: Pair<String, Any>): Long = db.insertOrThrow(
        "events",
        null,
        ContentValues().apply {
            put("calendar_id", calendar)
            put("title", title)
            put("dtstart", start)
            put("dtend", end)
            more.forEach { (column, value) -> if (value is Number) put(column, value.toLong()) else put(column, "$value") }
        },
    )

    fun daily(calendar: Long, title: String, start: Long, minutes: Int, count: Int): Long {
        val id = event(calendar, title, start, start, "duration" to "P${minutes * 60}S", "rrule" to "FREQ=DAILY;COUNT=$count")
        db.execSQL("UPDATE events SET dtend=NULL WHERE _id=$id")
        return id
    }

    fun attendee(event: Long, email: String, relationship: Int = 1, status: Int = 3) {
        db.execSQL(
            "INSERT INTO attendees (event_id, attendeeEmail, attendeeRelationship, attendeeStatus) VALUES (?,?,?,?)",
            arrayOf<Any>(event, email, relationship, status),
        )
    }

    fun value(sql: String): String? = db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getString(0) else null }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor {
        val table = when (uri.pathSegments.first()) {
            "calendars" -> "calendars"
            "attendees" -> "attendees"
            "events" -> "view_events"
            "instances" -> {
                fillTimes(uri.pathSegments[2].toLong(), uri.pathSegments[3].toLong())
                "(SELECT t.event_id, t.\"begin\", t.\"end\", v.* FROM times t JOIN view_events v ON v._id = t.event_id)"
            }
            else -> error("$uri")
        }
        val columns = projection!!.joinToString { "\"$it\"" }
        val where = selection?.let { " WHERE $it" }.orEmpty()
        return db.rawQuery("SELECT $columns FROM $table$where${order?.let { " ORDER BY $it" }.orEmpty()}", args)
    }

    private fun fillTimes(from: Long, to: Long) {
        db.execSQL("DELETE FROM times")
        db.rawQuery("SELECT _id, dtstart, dtend, duration, rrule FROM events WHERE deleted=0", null).use { row ->
            while (row.moveToNext()) {
                val id = row.getLong(0)
                val start = row.getLong(1)
                val end = if (row.isNull(2)) start + PhoneCalendar.durationMillis(row.getString(3)) else row.getLong(2)
                val count = row.getString(4)?.substringAfter("COUNT=")?.toInt() ?: 1
                repeat(count) { day ->
                    val shift = day * 86_400_000L
                    val replaced = value("SELECT 1 FROM events WHERE original_id=$id AND originalInstanceTime=${start + shift}") != null
                    if (!replaced && start + shift <= to && end + shift >= from) {
                        db.execSQL("INSERT INTO times VALUES ($id, ${start + shift}, ${end + shift})")
                    }
                }
            }
        }
    }

    override fun applyBatch(operations: ArrayList<ContentProviderOperation>): Array<ContentProviderResult> {
        db.beginTransaction()
        try {
            return super.applyBatch(operations).also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        values!!
        if (refusedGuest != null && values.getAsString("attendeeEmail") == refusedGuest) return null
        if (uri.pathSegments.first() == "exception") {
            val refused = values.keySet() - EXCEPTION_COLUMNS
            require(refused.isEmpty()) { "Exceptions can't overwrite $refused" }
            val original = uri.lastPathSegment!!.toLong()
            val start = requireNotNull(values.getAsLong("originalInstanceTime"))
            db.execSQL(
                "INSERT INTO events (calendar_id, title, allDay, eventLocation, description, dtstart, dtend, eventStatus, original_id, originalInstanceTime) " +
                    "SELECT calendar_id, title, allDay, eventLocation, description, $start, NULL, eventStatus, _id, $start FROM events WHERE _id=$original",
            )
            val id = value("SELECT max(_id) FROM events")!!.toLong()
            val length = PhoneCalendar.durationMillis(values.getAsString("duration") ?: value("SELECT duration FROM events WHERE _id=$original"))
            db.update("events", ContentValues(values).apply { remove("duration") }, "_id=$id", null)
            db.execSQL("UPDATE events SET dtend=dtstart+$length WHERE _id=$id")
            return ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)
        }
        return ContentUris.withAppendedId(uri, db.insertOrThrow(uri.pathSegments.first(), null, values))
    }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int =
        db.update(uri.pathSegments.first(), values, "_id=${ContentUris.parseId(uri)}", null)

    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int =
        if (uri.pathSegments.size > 1) {
            db.delete(uri.pathSegments.first(), "_id=${ContentUris.parseId(uri)}", null)
        } else {
            db.delete(uri.pathSegments.first(), selection, args)
        }

    override fun getType(uri: Uri): String? = null

    private companion object {
        val EXCEPTION_COLUMNS = setOf(
            "title", "eventLocation", "description", "eventStatus", "selfAttendeeStatus", "dtstart", "eventTimezone", "duration",
            "allDay", "originalInstanceTime",
        )
    }
}
