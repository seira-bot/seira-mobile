package bot.seira.companion.ui

import java.io.File

/**
 * Where a picked video waits until it is sent. A draft lives in memory only,
 * so a copy that is here when the app starts belongs to no draft.
 */
internal object ComposerVideos {
    private const val DIRECTORY = "composer-videos"

    fun directory(cacheDir: File): File = File(cacheDir, DIRECTORY)

    fun cleanStale(cacheDir: File) {
        directory(cacheDir).deleteRecursively()
    }
}
