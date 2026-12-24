package bot.seira.companion.core

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * The saved copies of this phone, one file each, in a [directory] that no backup reads.
 *
 * Security invariants:
 * - [remove] and [showWorkspace] move the epoch of a computer on first. A write names the epoch it was prepared
 *   under and checks it in the same lock as the write, so a write that ends after a delete leaves nothing.
 * - A copy is found only through the index, and only when the owner written inside the file is the one asked for.
 * - A delete that fails is not forgotten: the copy stays unreachable, and [retain] deletes the file at the next start.
 */
class SavedCopyStore(
    private val directory: File,
    private val io: CoroutineContext = EmptyCoroutineContext,
    /** Runs inside a write, before its epoch check. Tests delete here. */
    private val beforeCommit: () -> Unit = {},
) {
    @Serializable
    private data class Entry(val owner: SavedCopyOwner, val file: String, val openedAt: Long)

    @Serializable
    private data class Index(
        val format: Int = SavedCopy.FORMAT,
        val entries: List<Entry> = emptyList(),
        /** The workspace each computer showed last, by pairing id. */
        val workspaces: Map<String, String> = emptyMap(),
    )

    private val lock = Any()
    private val epochs = ConcurrentHashMap<String, Int>()
    private var cached: Index? = null
    private val indexFile get() = File(directory, INDEX)

    /** The epoch a write must be prepared under. It never waits for the disk. */
    fun epoch(connectionId: String): Int = epochs[connectionId] ?: 0

    /**
     * The last copy for [connection], or null. A pairing that is pinned to an environment opens only that one; any other
     * pairing opens the workspace it showed last, and nothing when that is not known.
     */
    suspend fun load(connection: Connection): SavedCopy? = onDisk {
        val index = index()
        val environment = connection.serverEnvironmentId ?: index.workspaces[connection.id] ?: return@onDisk null
        val access = SavedCopyOwner.accessOf(connection)
        val entry = index.entries.filter {
            it.owner.connectionId == connection.id && it.owner.environmentId == environment && it.owner.access == access
        }.maxByOrNull { it.openedAt } ?: return@onDisk null
        val file = File(directory, entry.file)
        val copy = runCatching { file.takeIf { it.length() in 1..SavedCopy.MAX_BYTES }?.readText() }.getOrNull()
            ?.let(SavedCopy::decode)
            ?.takeIf { it.owner == entry.owner }
        if (copy == null) {
            runCatching { write(index.copy(entries = index.entries - entry)) }
            file.delete()
            return@onDisk null
        }
        val newest = index.entries.maxOf { it.openedAt }
        if (entry.openedAt != newest) {
            val opened = index.entries.map { if (it == entry) it.copy(openedAt = newest + 1) else it }
            runCatching { write(index.copy(entries = opened)) }
        }
        copy
    }

    /** Writes [copy] unless its computer was removed after [epoch] was read. True when the copy is on disk. */
    suspend fun save(copy: SavedCopy, epoch: Int, now: Long = copy.savedAt): Boolean = onDisk {
        val id = copy.owner.connectionId
        if (epoch(id) != epoch) return@onDisk false
        val index = index()
        // One workspace has one signed-in person per pairing: the copy of an earlier one goes with this write.
        val replaced = index.entries.filter {
            it.owner.connectionId == id && it.owner.environmentId == copy.owner.environmentId
        }
        val fresh = Entry(copy.owner, "$PREFIX${UUID.randomUUID()}$SUFFIX", maxOf(now, (index.entries.maxOfOrNull { it.openedAt } ?: 0) + 1))
        val kept = (index.entries - replaced.toSet() + fresh).sortedByDescending { it.openedAt }.take(MAX_COPIES)
        try {
            replace(File(directory, fresh.file), SavedCopy.encode(copy))
            beforeCommit()
            if (epoch(id) != epoch) {
                File(directory, fresh.file).delete()
                return@onDisk false
            }
            write(index.copy(entries = kept, workspaces = index.workspaces + (id to copy.owner.environmentId)))
        } catch (_: Exception) {
            File(directory, fresh.file).delete()
            return@onDisk false
        }
        (index.entries - kept.toSet()).forEach { File(directory, it.file).delete() }
        true
    }

    /**
     * The computer moved to [environmentId], or to a workspace the phone does not know yet. From here on only that
     * workspace opens for this pairing, and a write prepared for the old one saves nothing, so it cannot name the old
     * workspace again. When this cannot be written, the copies of the pairing go.
     */
    suspend fun showWorkspace(connectionId: String, environmentId: String?) {
        epochs.merge(connectionId, 1, Int::plus)
        val stored = onDisk {
            val index = index()
            val workspaces = if (environmentId == null) index.workspaces - connectionId else index.workspaces + (connectionId to environmentId)
            runCatching { if (workspaces != index.workspaces) write(index.copy(workspaces = workspaces)) }.isSuccess
        }
        if (!stored) remove(connectionId)
    }

    /** Deletes every copy of a computer and makes every write that was prepared before now save nothing. */
    suspend fun remove(connectionId: String) {
        epochs.merge(connectionId, 1, Int::plus)
        onDisk { drop { it != connectionId } }
    }

    /** Deletes every copy whose computer is not in [connectionIds], and every file no entry names. */
    suspend fun retain(connectionIds: Set<String>) = onDisk {
        drop { it in connectionIds }
        val named = index().entries.mapTo(mutableSetOf(INDEX)) { it.file }
        directory.listFiles().orEmpty().filterNot { it.name in named }.forEach { it.delete() }
    }

    private fun drop(keeps: (String) -> Boolean) {
        val index = index()
        val gone = index.entries.filterNot { keeps(it.owner.connectionId) }
        val next = index.copy(entries = index.entries - gone.toSet(), workspaces = index.workspaces.filterKeys(keeps))
        if (next == index) return
        // Out of memory first, so a failed write below cannot bring a removed copy back while the app runs.
        cached = next
        val written = runCatching { write(next) }.isSuccess
        gone.forEach { File(directory, it.file).delete() }
        // An index that still names a removed copy is worse than no index.
        if (!written) indexFile.delete()
    }

    private suspend fun <T> onDisk(block: () -> T): T = withContext(io + NonCancellable) { synchronized(lock) { block() } }

    private fun index(): Index = cached ?: read().also { cached = it }

    private fun read(): Index = runCatching {
        indexFile.takeIf { it.length() in 1..MAX_INDEX_BYTES }?.readText()?.let { json.decodeFromString(Index.serializer(), it) }
    }.getOrNull()?.takeIf { index ->
        index.format == SavedCopy.FORMAT && index.entries.size <= MAX_COPIES && index.entries.all { fileName.matches(it.file) }
    } ?: Index()

    private fun write(index: Index) {
        replace(indexFile, json.encodeToString(Index.serializer(), index))
        cached = index
    }

    private fun replace(target: File, text: String) {
        directory.mkdirs()
        val temp = File.createTempFile("write", ".tmp", directory)
        try {
            temp.writeText(text)
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    companion object {
        const val MAX_COPIES = 5
        private const val INDEX = "index.json"
        private const val PREFIX = "copy-"
        private const val SUFFIX = ".json"
        private const val MAX_INDEX_BYTES = 256L * 1024
        private val fileName = Regex("copy-[0-9a-f-]{36}\\.json")
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
