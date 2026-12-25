package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HelpMenuTest {
    @Test
    fun simpleModeKeepsTheThreeRowsItAlwaysHad() {
        assertEquals(listOf(HelpRow.FAQ, HelpRow.REPORT, HelpRow.PRIVACY), HelpRow.rows(advancedMode = false))
    }

    @Test
    fun advancedModeAddsHelpCenterWhatsNewAndAbout() {
        assertEquals(
            listOf(
                HelpRow.HELP_CENTER, HelpRow.WHATS_NEW, HelpRow.FAQ, HelpRow.REPORT, HelpRow.PRIVACY, HelpRow.ABOUT,
            ),
            HelpRow.rows(advancedMode = true),
        )
    }

    @Test
    fun aboutShowsTheVersionThatTheComputerSends() {
        val environment = decodeFixture<ServerEnvironment>("environment")
        assertEquals(
            listOf(AboutLine.App("1.4.0"), AboutLine.Computer("cab mini", "0.1.55")),
            AboutLine.lines("1.4.0", "cab mini", environment.version),
        )
    }

    @Test
    fun aboutLeavesOutAComputerThatSendsNoVersion() {
        val older = CompanionJson.decodeFromString<ServerEnvironment>("""{"environmentId":"e","label":"cab mini"}""")
        assertNull(older.version)
        val appOnly = listOf(AboutLine.App("1.4.0"))
        assertEquals(appOnly, AboutLine.lines("1.4.0", "cab mini", older.version))
        assertEquals(appOnly, AboutLine.lines("1.4.0", "cab mini", " "))
        assertEquals(appOnly, AboutLine.lines("1.4.0", "cab mini", "unknown"))
    }

    @Test
    fun aboutLeavesOutAComputerThatIsNotConnected() {
        assertEquals(listOf(AboutLine.App("1.4.0")), AboutLine.lines("1.4.0", null, "0.1.55"))
    }
}
