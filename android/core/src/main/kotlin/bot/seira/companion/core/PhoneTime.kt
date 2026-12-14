package bot.seira.companion.core

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** The times of the phone tools: ISO 8601 with an offset on the wire, epoch milliseconds on the phone. */
object PhoneTime {
    /** A time without an offset is read in the phone's [zone]. */
    fun parse(text: String, zone: ZoneId): OffsetDateTime {
        val value = text.trim()
        return attempt { OffsetDateTime.parse(value) }
            ?: attempt { LocalDateTime.parse(value).atZone(zone).toOffsetDateTime() }
            ?: attempt { LocalDate.parse(value).atStartOfDay(zone).toOffsetDateTime() }
            ?: throw PhoneJobException("\"${value.take(64)}\" is not a time. Use ISO 8601 with an offset.")
    }

    fun millis(text: String, zone: ZoneId): Long = parse(text, zone).toInstant().toEpochMilli()

    fun format(millis: Long, zone: ZoneId): String =
        DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochMilli(millis).atZone(zone).withNano(0))

    /** The calendar provider keeps an all-day event as UTC midnights. This is the same day at midnight on the phone. */
    fun formatAllDay(utcMillis: Long, zone: ZoneId): String =
        DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
            Instant.ofEpochMilli(utcMillis).atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone),
        )

    /** The UTC midnights of an all-day event; the end is the first day after it, and at least one day later. */
    fun allDayRange(start: OffsetDateTime, end: OffsetDateTime): LongRange {
        val first = start.toLocalDate()
        val last = if (end.toLocalTime() == LocalTime.MIDNIGHT) end.toLocalDate() else end.toLocalDate().plusDays(1)
        val until = if (last.isAfter(first)) last else first.plusDays(1)
        return utcMidnight(first)..utcMidnight(until)
    }

    private fun utcMidnight(day: LocalDate): Long = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (_: DateTimeException) {
        null
    }
}

/** Gaps between busy times. */
object FreeTime {
    /** The gaps of at least [minMillis] in [from, to) that no range of [busy] touches. */
    fun gaps(from: Long, to: Long, busy: List<LongRange>, minMillis: Long): List<LongRange> {
        val found = mutableListOf<LongRange>()
        var cursor = from
        for (range in busy.sortedBy { it.first }) {
            if (range.last <= cursor) continue
            if (range.first >= to) break
            if (range.first - cursor >= minMillis) found += cursor..range.first
            cursor = range.last
        }
        if (to - cursor >= minMillis) found += cursor..to
        return found
    }
}
