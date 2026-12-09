package bot.seira.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import bot.seira.companion.core.AttachmentPolicy
import bot.seira.companion.pdf.PdfRenderSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlin.math.roundToInt

internal object PdfPreviewRules {
    const val MAXIMUM_FILE_BYTES = AttachmentPolicy.MAXIMUM_FILE_BYTES
    const val MAXIMUM_PAGES = 256
    const val MAXIMUM_EDGE = 1536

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

@Composable
internal fun PdfFilePreview(item: FilePreviewItem) {
    var pageCount by remember(item.file) { mutableStateOf<Int?>(null) }
    var failed by remember(item.file) { mutableStateOf(false) }
    val context = LocalContext.current
    var session by remember(item.file) { mutableStateOf<PdfRenderSession?>(null) }
    val listState = rememberLazyListState()
    val renderWindow by remember(listState) {
        derivedStateOf { listState.layoutInfo.visibleItemsInfo.map { it.index } }
    }
    LaunchedEffect(item.file) {
        if (item.data.size !in 1..PdfPreviewRules.MAXIMUM_FILE_BYTES) {
            failed = true
            return@LaunchedEffect
        }
        val opened = PdfRenderSession.open(context, item.file)
        if (opened == null) {
            failed = true
            return@LaunchedEffect
        }
        try {
            val count = opened.pageCount()
            if (count == null || !PdfPreviewRules.canPreview(item.data.size, count)) {
                failed = true
            } else {
                session = opened
                pageCount = count
                awaitCancellation()
            }
        } finally {
            opened.close()
        }
    }

    val count = pageCount
    val currentSession = session
    when {
        failed -> GenericFilePreview(item)
        count == null || currentSession == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        else -> BoxWithConstraints(Modifier.fillMaxSize()) {
            // Bound the number of simultaneously visible page bitmaps.
            val minimumPageHeight = maxOf(180.dp, maxHeight / 3)
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(count) { index ->
                    PdfPagePreview(item, index, currentSession, index in renderWindow, minimumPageHeight) {
                        currentSession.close()
                        failed = true
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPagePreview(item: FilePreviewItem, index: Int, session: PdfRenderSession, visible: Boolean, minimumPageHeight: Dp, onFailure: () -> Unit) {
    var image by remember(item.file, index, session, visible) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(item.file, index, session, visible) {
        if (!visible) return@LaunchedEffect
        val rendered = session.page(index)
        if (rendered == null) onFailure() else image = rendered.asImageBitmap()
    }
    val bitmap = image
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .heightIn(min = minimumPageHeight, max = maxOf(minimumPageHeight, 1200.dp))
            .aspectRatio(bitmap?.let { (it.width.toFloat() / it.height).coerceIn(0.25f, 3f) } ?: 0.75f)
            .background(Color.White)
            .clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap == null) CircularProgressIndicator()
        else ZoomableImage(bitmap, "${item.filename} · ${index + 1}", allowParentScroll = true)
    }
}
