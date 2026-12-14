package bot.seira.companion.widget

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The last prompts the person sent from this phone, newest first, kept on disk so the Quick task
 * widget can offer them. A prompt is cut to [TEXT_MAX] characters. A chip shows only the first [LABEL_MAX]. A repeat moves to the front.
 *
 * Security invariant: the file holds message text, so it lives in `noBackupFilesDir` next to the snapshot.
 */
class PromptHistory(
    private val file: File,
    private val executor: Executor = Executor { it.run() },
) {
    private val lock = Any()
    private val held = MutableStateFlow(load())

    val recent: StateFlow<List<WidgetSnapshot.Prompt>> get() = held

    /** Notes a message the person sent to a bot. A blank message and a slash command are not prompts. */
    fun record(text: String, botId: String, botName: String) {
        val clean = clip(text.trim())
        if (clean.isEmpty() || clean.startsWith("/") || botId.isBlank()) return
        synchronized(lock) {
            val prompt = WidgetSnapshot.Prompt(clean, botId, botName)
            val list = (listOf(prompt) + held.value.filterNot { it.text == clean && it.botId == botId }).take(MAX)
            held.value = list
            executor.execute { save(list) }
        }
    }

    fun clear() {
        synchronized(lock) {
            held.value = emptyList()
            executor.execute { file.delete() }
        }
    }

    private fun load(): List<WidgetSnapshot.Prompt> = try {
        if (file.isFile) json.decodeFromString(ListSerializer(WidgetSnapshot.Prompt.serializer()), file.readText()).take(MAX) else emptyList()
    } catch (_: Exception) {
        emptyList()
    }

    private fun save(list: List<WidgetSnapshot.Prompt>) {
        try {
            val directory = file.parentFile ?: return
            directory.mkdirs()
            val temp = File.createTempFile("prompts", ".tmp", directory)
            try {
                temp.writeText(json.encodeToString(ListSerializer(WidgetSnapshot.Prompt.serializer()), list))
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temp.delete()
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        const val MAX = 3
        const val TEXT_MAX = 500
        const val LABEL_MAX = 80
        const val FILE_NAME = "prompts.json"
        private val json = Json { ignoreUnknownKeys = true }

        fun forStore(store: WidgetSnapshotStore, executor: Executor = Executor { it.run() }) =
            PromptHistory(File(store.directory, FILE_NAME), executor)

        private fun clip(text: String): String = clipTo(text, TEXT_MAX)

        /** The text of a chip: the first [LABEL_MAX] characters, then an ellipsis when the text is longer. */
        fun label(text: String): String = clipTo(text, LABEL_MAX).let { if (it.length < text.length) "$it…" else it }

        private fun clipTo(text: String, max: Int): String =
            if (text.codePointCount(0, text.length) <= max) text else text.substring(0, text.offsetByCodePoints(0, max))
    }
}
