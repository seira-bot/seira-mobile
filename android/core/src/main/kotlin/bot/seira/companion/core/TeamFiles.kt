package bot.seira.companion.core

import kotlinx.serialization.Serializable

/** The team a Team Cloud is the home of (`team` in `GET /api/config`). */
@Serializable
data class ConfigTeam(val id: String, val name: String = "")

/** One file or folder of the team (`GET /api/team-files`). */
@Serializable
data class TeamFile(
    val name: String,
    /** Relative to the team's folder, "/"-separated. */
    val path: String,
    val kind: String,
    val size: Long = 0,
    val modifiedAt: Double = 0.0,
) {
    val isFolder: Boolean get() = kind == "folder"
}

/** What one folder of the team holds. */
@Serializable
data class TeamFilesListing(val path: String = "", val entries: List<TeamFile> = emptyList())

object TeamFilesRules {
    /** Folders first, then by name. */
    fun sorted(entries: List<TeamFile>): List<TeamFile> =
        entries.sortedWith(compareBy<TeamFile> { !it.isFolder }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    /** A phone opens files up to the same size as a file from a chat. */
    fun openable(file: TeamFile): Boolean = !file.isFolder && file.size <= CompanionClient.MAXIMUM_FILE_DOWNLOAD_BYTES

    /** The folder above `path`; "" is the team's folder itself. */
    fun parent(path: String): String = path.substringBeforeLast('/', "")
}

sealed interface TeamFilesResult {
    data class Loaded(val listing: TeamFilesListing) : TeamFilesResult
    data object Forbidden : TeamFilesResult
    data object Failed : TeamFilesResult
}
