package bot.seira.companion.core

import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PhoneTimeTest {
    private val jakarta = ZoneId.of("Asia/Jakarta")

    private fun at(text: String) = OffsetDateTime.parse(text).toInstant().toEpochMilli()

    @Test
    fun readsATimeWithAnOffsetAndAPlainTimeInThePhonesZone() {
        val nine = at("2026-12-14T09:00:00+07:00")
        assertEquals(nine, PhoneTime.millis("2026-12-14T09:00:00+07:00", jakarta))
        assertEquals(nine, PhoneTime.millis("2026-12-14T02:00:00Z", jakarta))
        assertEquals(nine, PhoneTime.millis(" 2026-12-14T09:00 ", jakarta))
        assertEquals(at("2026-12-14T00:00:00+07:00"), PhoneTime.millis("2026-12-14", jakarta))
        assertFailsWith<PhoneJobException> { PhoneTime.millis("tomorrow", jakarta) }
    }

    @Test
    fun writesTheOffsetOfThePhone() {
        assertEquals("2026-12-14T09:00:00+07:00", PhoneTime.format(at("2026-12-14T02:00:00Z"), jakarta))
    }

    @Test
    fun anAllDayEventKeepsItsDayInEveryZone() {
        val utc = at("2026-12-14T00:00:00Z")
        assertEquals("2026-12-14T00:00:00+07:00", PhoneTime.formatAllDay(utc, jakarta))
        assertEquals("2026-12-14T00:00:00-05:00", PhoneTime.formatAllDay(utc, ZoneId.of("America/New_York")))
    }

    @Test
    fun anAllDayRangeCoversWholeDays() {
        fun range(start: String, end: String) =
            PhoneTime.allDayRange(OffsetDateTime.parse(start), OffsetDateTime.parse(end))

        val day = at("2026-12-14T00:00:00Z")..at("2026-12-15T00:00:00Z")
        assertEquals(day, range("2026-12-14T00:00:00+07:00", "2026-12-15T00:00:00+07:00"))
        assertEquals(day, range("2026-12-14T00:00:00+07:00", "2026-12-14T00:00:00+07:00"))
        assertEquals(day, range("2026-12-14T09:00:00+07:00", "2026-12-14T17:00:00+07:00"))
    }

    @Test
    fun freeTimeIsWhatNoEventTouches() {
        val busy = listOf(50L..60L, 10L..30L, 20L..25L, 95L..200L)
        assertEquals(listOf(0L..10L, 30L..50L, 60L..95L), FreeTime.gaps(0, 100, busy, 10))
        assertEquals(listOf(60L..95L), FreeTime.gaps(0, 100, busy, 25))
        assertEquals(listOf(0L..100L), FreeTime.gaps(0, 100, emptyList(), 100))
        assertEquals(emptyList(), FreeTime.gaps(0, 100, listOf(-5L..100L), 1))
    }
}
