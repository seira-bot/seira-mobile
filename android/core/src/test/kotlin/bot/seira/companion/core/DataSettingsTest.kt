package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DataSettingsTest {
    private fun settings(body: String): DataSettings = DataSettings.of(CompanionJson.decodeFromString<ConfigStatus>(body))

    private fun fixture(name: String): DataSettings = DataSettings.of(decodeFixture<ConfigStatus>(name))

    private fun size(bytes: String): DataLimit? = settings("""{"threads":{"eventLogMaxBytes":$bytes}}""").eventLogSize

    private val off = DataSettings(DataLimit.Off, DataLimit.Off, DataLimit.Off)

    @Test
    fun aFullAnswerFillsEveryRow() {
        val expected = DataSettings(
            oldConversations = DataLimit.Days(90),
            oldEventLogs = DataLimit.Days(30),
            eventLogSize = DataLimit.Size("50"),
            approvalDays = 180,
            approvalDaysFixed = true,
        )
        assertEquals(expected, fixture("config-data"))
    }

    @Test
    fun aLimitThatTheComputerLeavesOutIsOff() {
        assertEquals(off, settings("""{"threads":{"maxConcurrentPerBot":3}}"""))
        assertEquals(
            off,
            settings("""{"threads":{"cleanupDays":null,"eventLogRetentionDays":null,"eventLogMaxBytes":null}}"""),
        )
        assertFalse(off.isEmpty)
    }

    @Test
    fun theLongestTimeThatTheDesktopTakesShows() {
        val longest = settings("""{"threads":{"cleanupDays":365,"eventLogRetentionDays":3650},"decisions":{"retentionDays":3650}}""")
        assertEquals(off.copy(oldConversations = DataLimit.Days(365), oldEventLogs = DataLimit.Days(3650), approvalDays = 3650), longest)
    }

    @Test
    fun anOlderAnswerNeverReadsAsOff() {
        assertTrue(fixture("config").isEmpty)
        assertTrue(settings("{}").isEmpty)
        for (shape in listOf("null", "true", "7", "\"off\"", "[]")) {
            assertTrue(settings("""{"threads":$shape,"decisions":$shape}""").isEmpty, shape)
        }
    }

    @Test
    fun anUnknownShapeHidesOnlyItsOwnRow() {
        for (shape in listOf("true", "\"30\"", "[30]", "{}", "0", "-1", "1.5", "1e300")) {
            assertEquals(off.copy(oldConversations = null), settings("""{"threads":{"cleanupDays":$shape}}"""), shape)
            assertEquals(off.copy(oldEventLogs = null), settings("""{"threads":{"eventLogRetentionDays":$shape}}"""), shape)
            assertEquals(off.copy(eventLogSize = null), settings("""{"threads":{"eventLogMaxBytes":$shape}}"""), shape)
            assertTrue(settings("""{"decisions":{"retentionDays":$shape,"fixed":true}}""").isEmpty, shape)
        }
        assertTrue(settings("""{"decisions":{"retentionDays":null,"fixed":true}}""").isEmpty)
    }

    @Test
    fun theSizeHasTheTextOfTheDesktop() {
        assertEquals(DataLimit.Size("0.25"), size("262144"))
        assertEquals(DataLimit.Size("1.5"), size("1572864"))
        assertEquals(DataLimit.Size("4096"), size("4294967296"))
        assertEquals(DataLimit.Size("0.29"), size("300000"))
        assertEquals(DataLimit.Size("1.05"), size("1101005"))
        assertNull(size("1"))
    }

    @Test
    fun theApprovalHistoryIsFixedOnlyWhenTheComputerSaysSo() {
        assertEquals(DataSettings(approvalDays = 45, approvalDaysFixed = true), settings("""{"decisions":{"retentionDays":45,"fixed":true}}"""))
        for (fixed in listOf("false", "null", "\"true\"", "1", "{}")) {
            assertEquals(DataSettings(approvalDays = 45), settings("""{"decisions":{"retentionDays":45,"fixed":$fixed}}"""), fixed)
        }
        assertEquals(DataSettings(approvalDays = 45), settings("""{"decisions":{"retentionDays":45}}"""))
    }
}
