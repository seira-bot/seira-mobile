package bot.seira.companion.core

/** The Help part of Settings. Advanced mode adds the entries of the desktop's Help menu. */
enum class HelpRow {
    HELP_CENTER,
    WHATS_NEW,
    ANNOUNCEMENTS,
    FAQ,
    REPORT,
    PRIVACY,
    ABOUT,
    ;

    companion object {
        /** [announcements] is whether the connected computer offers that page. */
        fun rows(advancedMode: Boolean, announcements: Boolean): List<HelpRow> =
            if (advancedMode) entries.filter { it != ANNOUNCEMENTS || announcements } else listOf(FAQ, REPORT, PRIVACY)
    }
}

/** The version lines of About: the phone app, then the connected computer when it says its version. */
sealed interface AboutLine {
    data class App(val version: String) : AboutLine

    data class Computer(val name: String, val version: String) : AboutLine

    companion object {
        /** What a server sends when it cannot read its own version. */
        private const val UNKNOWN_VERSION = "unknown"

        /** [computerName] is null when no computer is connected. */
        fun lines(appVersion: String, computerName: String?, computerVersion: String?): List<AboutLine> = buildList {
            appVersion.trim().takeIf { it.isNotEmpty() }?.let { add(App(it)) }
            val version = computerVersion?.trim().orEmpty()
            if (computerName != null && version.isNotEmpty() && version != UNKNOWN_VERSION) {
                add(Computer(computerName, version))
            }
        }
    }
}
