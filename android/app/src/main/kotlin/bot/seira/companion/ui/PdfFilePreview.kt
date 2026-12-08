package bot.seira.companion.ui

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import bot.seira.companion.core.AttachmentPolicy
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal object PdfPreviewRules {
    const val MAXIMUM_FILE_BYTES = AttachmentPolicy.MAXIMUM_FILE_BYTES
    const val MAXIMUM_PAGES = 256
    private const val MAXIMUM_EDGE = 1536

    fun canPreview(bytes: Int, pages: Int): Boolean =
        bytes in 1..MAXIMUM_FILE_BYTES && pages in 1..MAXIMUM_PAGES

    fun bitmapSize(width: Int, height: Int): IntSize {
        if (width <= 0 || height <= 0) return IntSize.Zero
        val scale = MAXIMUM_EDGE.toDouble() / maxOf(width, height)
        return IntSize(
            (width * scale).roundToInt().coerceIn(1, MAXIMUM_EDGE),
            (height * scale).roundToInt().coerceIn(1, MAXIMUM_EDGE),
        )
    }

    fun <T> orNull(block: () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }
}

private fun <T> withPdfRenderer(file: File, block: (PdfRenderer) -> T): T {
    val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    // PdfRenderer owns the descriptor only after successful construction.
    val renderer = try {
        PdfRenderer(descriptor)
    } catch (error: Throwable) {
        descriptor.close()
        throw error
    }
    return renderer.use(block)
}

private fun renderPdfPage(file: File, index: Int): ImageBitmap? = PdfPreviewRules.orNull {
    withPdfRenderer(file) { renderer ->
        renderer.openPage(index).use { page ->
            val size = PdfPreviewRules.bitmapSize(page.width, page.height)
            if (size == IntSize.Zero) return@use null
            val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(AndroidColor.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap.asImageBitmap()
            } catch (error: Throwable) {
                bitmap.recycle()
                throw error
            }
        }
    }
}

@Composable
internal fun PdfFilePreview(item: FilePreviewItem) {
    var pageCount by remember(item.file) { mutableStateOf<Int?>(null) }
    var failed by remember(item.file) { mutableStateOf(false) }
    val renderLock = remember(item.file) { Mutex() }
    LaunchedEffect(item.file) {
        val count = withContext(Dispatchers.IO) {
            if (item.data.size !in 1..PdfPreviewRules.MAXIMUM_FILE_BYTES) null
            else PdfPreviewRules.orNull { withPdfRenderer(item.file) { it.pageCount } }
        }
        if (count == null || !PdfPreviewRules.canPreview(item.data.size, count)) failed = true
        else pageCount = count
    }

    val count = pageCount
    when {
        failed -> GenericFilePreview(item)
        count == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        else -> LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(count) { index ->
                PdfPagePreview(item, index, renderLock, onFailure = { failed = true })
            }
        }
    }
}

@Composable
private fun PdfPagePreview(item: FilePreviewItem, index: Int, renderLock: Mutex, onFailure: () -> Unit) {
    var image by remember(item.file, index) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(item.file, index) {
        val rendered = withContext(Dispatchers.IO) {
            renderLock.withLock { renderPdfPage(item.file, index) }
        }
        if (rendered == null) onFailure() else image = rendered
    }
    val bitmap = image
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .heightIn(min = 180.dp, max = 1200.dp)
            .aspectRatio(bitmap?.let { (it.width.toFloat() / it.height).coerceIn(0.25f, 3f) } ?: 0.75f)
            .background(Color.White)
            .clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap == null) CircularProgressIndicator()
        else ZoomableImage(bitmap, "${item.filename} · ${index + 1}", allowParentScroll = true)
    }
}
