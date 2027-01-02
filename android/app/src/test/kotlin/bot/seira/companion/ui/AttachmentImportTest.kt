package bot.seira.companion.ui

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.OpenableColumns
import bot.seira.companion.core.AttachmentPolicy
import bot.seira.companion.core.PendingMessageAttachment
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AttachmentImportTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val resolver: ContentResolver get() = context.contentResolver
    private val provider = PickedFiles()
    private val limit = AttachmentPolicy.MAXIMUM_FILE_BYTES
    private val room = AttachmentPolicy.MAXIMUM_TOTAL_BYTES

    @Before
    fun registerTheProvider() {
        ShadowContentResolver.registerProviderInternal(AUTHORITY, provider)
    }

    @Test
    fun `a mixed pick keeps each video as it is and numbers only the photos`() {
        val bytes = byteArrayOf(1, 2, 3)
        val uris = listOf(
            picked("a.jpg", "image/jpeg") { ByteArrayInputStream(bytes) },
            picked("clip.mp4", "video/mp4") { ByteArrayInputStream(bytes) },
            picked("b.png", "image/png") { ByteArrayInputStream(bytes) },
        )

        val items = uris.indices.map { AttachmentImport.readPicked(resolver, uris, it, room) }

        assertEquals(listOf("Photo 1.jpg", "clip.mp4", "Photo 2.png"), items.map { it.name })
        assertEquals(listOf("image/jpeg", "video/mp4", "image/png"), items.map { it.mime })
        assertEquals(PendingMessageAttachment.Kind.FILE, items[1].kind)
        assertContentEquals(bytes, items[1].data)
    }

    @Test
    fun `one photo next to a video has no number`() {
        val uris = listOf(
            picked("clip.mov", "video/quicktime") { ByteArrayInputStream(byteArrayOf(1)) },
            picked("a.jpg", "image/jpeg") { ByteArrayInputStream(byteArrayOf(1)) },
        )
        assertEquals("Photo.jpg", AttachmentImport.readPicked(resolver, uris, 1, room).name)
    }

    @Test
    fun `a video the provider says is too large is refused before it is opened`() {
        var opened = false
        val clip = picked("clip.mp4", "video/mp4", size = limit + 1L) {
            opened = true
            ByteArrayInputStream(byteArrayOf(1))
        }
        assertEquals("clip.mp4 is larger than 25 MB.", refusal(clip, room))
        assertEquals(false, opened)
    }

    @Test
    fun `a video with a missing or wrong size stops at the limit`() {
        for (size in listOf(null, 1L)) {
            val clip = picked("clip.mp4", "video/mp4", size) { Zeros(limit + 1L) }
            assertEquals("clip.mp4 is larger than 25 MB.", refusal(clip, room))
        }
        val full = picked("full.mp4", "video/mp4", limit.toLong()) { Zeros(limit.toLong()) }
        assertEquals(limit, AttachmentImport.readPicked(resolver, listOf(full), 0, room).bytes)
    }

    @Test
    fun `a video over what the message has left names that limit`() {
        val clip = picked("clip.mp4", "video/mp4", 2_000_000) { Zeros(2_000_000) }
        assertEquals("clip.mp4 is larger than the 1.0 MB remaining attachment limit.", refusal(clip, 1_000_000))
    }

    @Test
    fun `a video type the computer does not take is refused by name`() {
        val clip = picked("clip.avi", "video/x-msvideo") { ByteArrayInputStream(byteArrayOf(1)) }
        assertEquals(
            "clip.avi isn't a supported attachment. Try an image, video, PDF, text, Word, Excel, or PowerPoint file.",
            refusal(clip, room),
        )
    }

    private fun refusal(uri: Uri, remaining: Int): String? =
        assertFailsWith<AttachmentImportException> {
            AttachmentImport.readPicked(resolver, listOf(uri), 0, remaining)
        }.message

    private fun picked(name: String, mime: String, size: Long? = null, open: () -> InputStream): Uri {
        val uri = Uri.parse("content://$AUTHORITY/$name")
        provider.files[uri.toString()] = Triple(name, mime, size)
        shadowOf(resolver).registerInputStreamSupplier(uri) { open() }
        return uri
    }

    private class Zeros(private var remaining: Long) : InputStream() {
        override fun read(): Int = if (remaining-- > 0) 0 else -1

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (remaining <= 0) return -1
            val count = minOf(length.toLong(), remaining).toInt()
            remaining -= count
            return count
        }
    }

    private class PickedFiles : ContentProvider() {
        val files = mutableMapOf<String, Triple<String, String, Long?>>()

        override fun onCreate(): Boolean = true

        override fun getType(uri: Uri): String? = files[uri.toString()]?.second

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? {
            val (name, _, size) = files[uri.toString()] ?: return null
            return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
                .apply { addRow(arrayOf<Any?>(name, size)) }
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }

    private companion object {
        const val AUTHORITY = "com.example.picker"
    }
}
