package bot.seira.companion.pdf

import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import bot.seira.companion.ui.PdfPreviewRules
import java.io.BufferedOutputStream
import java.io.DataOutputStream

internal object PdfRenderContract {
    const val DESCRIPTOR = "bot.seira.companion.pdf.Render"
    const val REQUEST = IBinder.FIRST_CALL_TRANSACTION
    const val COUNT = -1
    const val MAX_EDGE = PdfPreviewRules.MAXIMUM_EDGE
    const val MAX_BYTES = MAX_EDGE * MAX_EDGE * 4

    fun validDimensions(width: Int, height: Int): Boolean =
        width in 1..MAX_EDGE && height in 1..MAX_EDGE
}

class PdfRenderService : Service() {
    private val renderer = object : Binder() {
        @Synchronized
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != PdfRenderContract.REQUEST || reply == null) {
                return super.onTransact(code, data, reply, flags)
            }
            val result = PdfPreviewRules.orNull {
                data.enforceInterface(PdfRenderContract.DESCRIPTOR)
                val index = data.readInt()
                val input = data.readTypedObject(ParcelFileDescriptor.CREATOR) ?: return@orNull null
                input.use {
                    val output = data.readTypedObject(ParcelFileDescriptor.CREATOR) ?: return@orNull null
                    output.use {
                        if (data.dataAvail() != 0) return@orNull null
                        render(input, output, index)
                    }
                }
            }
            reply.writeNoException()
            reply.writeInt(result?.first ?: 0)
            reply.writeInt(result?.second ?: 0)
            return true
        }
    }

    override fun onBind(intent: Intent): IBinder = renderer

    private fun render(input: ParcelFileDescriptor, output: ParcelFileDescriptor, index: Int): Pair<Int, Int>? {
        val bytes = input.statSize
        if (bytes !in 1L..PdfPreviewRules.MAXIMUM_FILE_BYTES.toLong()) return null
        val owned = ParcelFileDescriptor.dup(input.fileDescriptor)
        val pdf = try {
            PdfRenderer(owned)
        } catch (error: Throwable) {
            owned.close()
            throw error
        }
        return pdf.use documentUse@ { document ->
            val count = document.pageCount
            if (!PdfPreviewRules.canPreview(bytes.toInt(), count)) return@documentUse null
            if (index == PdfRenderContract.COUNT) return@documentUse count to 0
            if (index !in 0 until count) return@documentUse null
            document.openPage(index).use pageUse@ { page ->
                val size = PdfPreviewRules.bitmapSize(page.width, page.height)
                if (!PdfRenderContract.validDimensions(size.width, size.height)) return@pageUse null
                val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val row = IntArray(size.width)
                    val stream = ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(output.fileDescriptor))
                    DataOutputStream(BufferedOutputStream(stream)).use { writer ->
                        for (y in 0 until size.height) {
                            bitmap.getPixels(row, 0, size.width, 0, y, size.width, 1)
                            for (pixel in row) writer.writeInt(pixel)
                        }
                    }
                    size.width to size.height
                } finally {
                    bitmap.recycle()
                }
            }
        }
    }
}
