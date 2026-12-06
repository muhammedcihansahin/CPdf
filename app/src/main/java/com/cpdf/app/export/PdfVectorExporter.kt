package com.cpdf.app.export

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import com.cpdf.app.ink.InkStroke
import com.cpdf.app.ink.PenRenderer
import com.cpdf.app.pdf.NotePageTemplateRenderer
import com.cpdf.app.pdf.PageSlot
import com.cpdf.app.pdf.PdfDocumentSession
import com.cpdf.app.pdf.ReadingFilterMode
import com.cpdf.app.storage.InkSidecarRepository
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class ExportPageRange(
    val startPage: Int,
    val endPage: Int
) {
    init {
        require(startPage >= 0 && endPage >= startPage) {
            "Invalid ExportPageRange ($startPage..$endPage)"
        }
    }

    val pageCount: Int
        get() = endPage - startPage + 1

    companion object {
        fun create(startOneBased: Int, endOneBased: Int, totalPages: Int): ExportPageRange? {
            if (totalPages <= 0) return null
            if (startOneBased < 1 || endOneBased > totalPages || startOneBased > endOneBased) {
                return null
            }
            return ExportPageRange(startPage = startOneBased - 1, endPage = endOneBased - 1)
        }
    }
}

data class ExportResult(
    val exportedPages: Int,
    val totalStrokesEmbedded: Int
)

object PdfVectorExporter {

    fun buildSuggestedFileName(originalDisplayName: String): String {
        val trimmed = originalDisplayName.trim().ifEmpty { "belge.pdf" }
        val base = if (trimmed.endsWith(".pdf", ignoreCase = true)) {
            trimmed.dropLast(4).ifBlank { "belge" }
        } else {
            trimmed
        }
        return "${base}_notlu.pdf"
    }

    @Throws(IOException::class)
    suspend fun exportToUri(
        context: Context,
        session: PdfDocumentSession,
        documentKey: String,
        inMemoryPages: Map<Int, List<InkStroke>>,
        sidecarRepo: InkSidecarRepository,
        destinationUri: Uri,
        pageRange: ExportPageRange,
        onProgress: (completed: Int, total: Int) -> Unit
    ): ExportResult = withContext(Dispatchers.IO) {
        val pdfDocument = PdfDocument()
        val penRenderer = PenRenderer()
        val templateRenderer = NotePageTemplateRenderer()
        val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        val destRect = RectF()
        var totalStrokesEmbedded = 0

        try {
            val total = pageRange.pageCount
            var ordinal = 0
            for (displayPageIndex in pageRange.startPage..pageRange.endPage) {
                currentCoroutineContext().ensureActive()
                ordinal++

                val slot = session.getPageSlot(displayPageIndex)
                val storageId = slot?.storagePageId ?: displayPageIndex
                val strokes = inMemoryPages[storageId]
                    ?: sidecarRepo.loadPage(documentKey, storageId)

                if (slot is PageSlot.NotePage) {
                    val pageWidthPt = slot.record.widthPt.coerceAtLeast(1f)
                    val pageHeightPt = slot.record.heightPt.coerceAtLeast(1f)
                    val pageInfo = PdfDocument.PageInfo.Builder(
                        pageWidthPt.roundToInt().coerceAtLeast(1),
                        pageHeightPt.roundToInt().coerceAtLeast(1),
                        ordinal
                    ).create()
                    val pdfPage = pdfDocument.startPage(pageInfo)
                    pdfPage.canvas.drawColor(Color.WHITE)
                    templateRenderer.drawTemplate(
                        canvas = pdfPage.canvas,
                        template = slot.record.template,
                        widthPt = pageWidthPt,
                        heightPt = pageHeightPt,
                        filterMode = ReadingFilterMode.NORMAL
                    )
                    if (strokes.isNotEmpty()) {
                        penRenderer.drawPageStrokes(
                            canvas = pdfPage.canvas,
                            strokes = strokes,
                            visLeftPt = 0f,
                            visTopPt = 0f,
                            visRightPt = pageWidthPt,
                            visBottomPt = pageHeightPt
                        )
                        totalStrokesEmbedded += strokes.size
                    }
                    pdfDocument.finishPage(pdfPage)
                } else {
                    val rendered = session.renderPageForExport(displayPageIndex)
                        ?: throw IOException("Sayfa ${displayPageIndex + 1} dışa aktarma için işlenemedi.")

                    val pageWidthPtInt = rendered.widthPt.roundToInt().coerceAtLeast(1)
                    val pageHeightPtInt = rendered.heightPt.roundToInt().coerceAtLeast(1)
                    val pageInfo = PdfDocument.PageInfo.Builder(
                        pageWidthPtInt,
                        pageHeightPtInt,
                        ordinal
                    ).create()

                    val pdfPage = pdfDocument.startPage(pageInfo)
                    try {
                        destRect.set(0f, 0f, rendered.widthPt, rendered.heightPt)
                        pdfPage.canvas.drawBitmap(rendered.bitmap, null, destRect, bitmapPaint)
                        if (strokes.isNotEmpty()) {
                            penRenderer.drawPageStrokes(
                                canvas = pdfPage.canvas,
                                strokes = strokes,
                                visLeftPt = 0f,
                                visTopPt = 0f,
                                visRightPt = rendered.widthPt,
                                visBottomPt = rendered.heightPt
                            )
                            totalStrokesEmbedded += strokes.size
                        }
                        pdfDocument.finishPage(pdfPage)
                    } finally {
                        rendered.bitmap.recycle()
                    }
                }

                withContext(Dispatchers.Main) {
                    onProgress(ordinal, total)
                }
            }

            currentCoroutineContext().ensureActive()
            val outStream = context.contentResolver.openOutputStream(destinationUri, "w")
                ?: throw IOException("Hedef PDF dosyası açılamadı.")
            outStream.use { stream ->
                pdfDocument.writeTo(stream)
                stream.flush()
            }

            ExportResult(
                exportedPages = total,
                totalStrokesEmbedded = totalStrokesEmbedded
            )
        } finally {
            penRenderer.clearCache()
            runCatching { pdfDocument.close() }
        }
    }
}
