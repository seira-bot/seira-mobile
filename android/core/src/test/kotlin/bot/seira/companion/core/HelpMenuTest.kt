package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals

class HelpMenuTest {
    @Test
    fun simpleModeKeepsTheThreeRowsItAlwaysHad() {
        for (offered in listOf(false, true)) {
            assertEquals(
                listOf(HelpRow.FAQ, HelpRow.REPORT, HelpRow.PRIVACY),
                HelpRow.rows(advancedMode = false, announcements = offered),
            )
        }
    }

    @Test
    fun advancedModeAddsHelpCenterWhatsNewAndAbout() {
        assertEquals(
            listOf(
                HelpRow.HELP_CENTER, HelpRow.WHATS_NEW, HelpRow.FAQ, HelpRow.REPORT, HelpRow.PRIVACY, HelpRow.ABOUT,
            ),
            HelpRow.rows(advancedMode = true, announcements = false),
        )
    }

    @Test
    fun announcementsComeAfterWhatsNewWhenTheComputerOffersThem() {
        assertEquals(
            listOf(
                HelpRow.HELP_CENTER, HelpRow.WHATS_NEW, HelpRow.ANNOUNCEMENTS, HelpRow.FAQ, HelpRow.REPORT,
                HelpRow.PRIVACY, HelpRow.ABOUT,
            ),
            HelpRow.rows(advancedMode = true, announcements = true),
        )
    }

    @Test
    fun aboutShowsTheVersionThatTheComputerSends() {
        assertEquals(
            listOf(AboutLine.App("1.4.0"), AboutLine.Computer("cab mini", "0.1.55")),
            AboutLine.lines("1.4.0", "cab mini", "0.1.55"),
        )
    }

    @Test
    fun aboutLeavesOutAComputerThatSendsNoVersion() {
        val appOnly = listOf(AboutLine.App("1.4.0"))
        assertEquals(appOnly, AboutLine.lines("1.4.0", "cab mini", null))
        assertEquals(appOnly, AboutLine.lines("1.4.0", "cab mini", " "))
        assertEquals(appOnly, AboutLine.lines("1.4.0", "cab mini", "unknown"))
    }

    @Test
    fun aboutLeavesOutAComputerThatIsNotConnected() {
        assertEquals(listOf(AboutLine.App("1.4.0")), AboutLine.lines("1.4.0", null, "0.1.55"))
    }
}
