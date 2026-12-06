package com.cpdf.app.pdf

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.Closeable
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class PdfDocumentSession private constructor(
    val uri: Uri,
    val displayName: String,
    private val fileDescriptor: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    initialPdfPageSizes: MutableList<PageSize>,
    initialPdfPageConfirmed: BooleanArray,
    initialNoteManifest: VirtualNoteManifest
) : Closeable {

    data class RenderedTile(
        val key: PdfTileKey,
        val bitmap: Bitmap,
        val actualPageWidthPt: Float,
        val actualPageHeightPt: Float
    )

    data class ExportPageRender(
        val bitmap: Bitmap,
        val widthPt: Float,
        val heightPt: Float
    )

    private val renderLock = Any()
    private val pdfPageSizes: MutableList<PageSize> = initialPdfPageSizes
    private val pdfPageConfirmed: BooleanArray = initialPdfPageConfirmed
    val pdfPageCount: Int = pdfPageSizes.size

    @Volatile
    private var closed = false

    @Volatile
    var noteManifest: VirtualNoteManifest = initialNoteManifest
        private set

    @Volatile
    var pageSlots: List<PageSlot> = emptyList()
        private set

    @Volatile
    var layout: DocumentLayout = DocumentLayout.EMPTY
        private set

    @Volatile
    var layoutGeneration: Long = 0L
        private set

    val pageCount: Int
        get() = layout.pageCount

    init {
        rebuildLayoutLocked()
    }

    private fun rebuildLayoutLocked() {
        val slots = noteManifest.buildSlots(pdfPageCount)
        val slotSizes = ArrayList<PageSize>(slots.size)
        val confirmedFlags = BooleanArray(slots.size)
        for (i in slots.indices) {
            when (val slot = slots[i]) {
                is PageSlot.PdfPage -> {
                    slotSizes.add(pdfPageSizes[slot.pdfPageIndex])
                    confirmedFlags[i] = pdfPageConfirmed[slot.pdfPageIndex]
                }
                is PageSlot.NotePage -> {
                    slotSizes.add(PageSize(slot.record.widthPt, slot.record.heightPt))
                    confirmedFlags[i] = true
                }
            }
        }
        pageSlots = slots
        layout = PdfViewportMath.buildLayout(slotSizes, confirmedFlags)
    }

    fun getPageSlot(displayIndex: Int): PageSlot? = pageSlots.getOrNull(displayIndex)

    fun isVirtualNotePage(displayIndex: Int): Boolean = getPageSlot(displayIndex) is PageSlot.NotePage

    fun storagePageIdFor(displayIndex: Int): Int {
        return getPageSlot(displayIndex)?.storagePageId ?: displayIndex
    }

    fun displayIndexForStorageId(storagePageId: Int): Int {
        return pageSlots.indexOfFirst { it.storagePageId == storagePageId }
    }

    fun insertVirtualNotePage(
        referenceDisplayIndex: Int,
        position: NoteInsertPosition,
        template: NotePageTemplate
    ): InsertNoteResult {
        synchronized(renderLock) {
            val refLayoutPage = layout.pages.getOrNull(referenceDisplayIndex)
            val widthPt = refLayoutPage?.widthPt ?: 595f
            val heightPt = refLayoutPage?.heightPt ?: 842f
            val result = noteManifest.insertNote(
                pdfPageCount = pdfPageCount,
                referenceDisplayIndex = referenceDisplayIndex,
                position = position,
                template = template,
                widthPt = widthPt,
                heightPt = heightPt
            )
            noteManifest = result.manifest
            layoutGeneration++
            rebuildLayoutLocked()
            return result
        }
    }

    fun removeVirtualNotePage(displayIndex: Int): RemoveNoteResult? {
        synchronized(renderLock) {
            val noteSlot = pageSlots.getOrNull(displayIndex) as? PageSlot.NotePage ?: return null
            val result = noteManifest.removeNote(pdfPageCount, noteSlot.record.noteId) ?: return null
            noteManifest = result.manifest
            layoutGeneration++
            rebuildLayoutLocked()
            return result
        }
    }

    fun renderBasePreview(pageIndex: Int, targetWidthPx: Int): RenderedTile? {
        synchronized(renderLock) {
            val slot = pageSlots.getOrNull(pageIndex) as? PageSlot.PdfPage ?: return null
            if (closed || slot.pdfPageIndex !in 0 until pdfPageCount) return null
            return try {
                renderer.openPage(slot.pdfPageIndex).use { page ->
                    val pageW = page.width.toFloat().coerceAtLeast(1f)
                    val pageH = page.height.toFloat().coerceAtLeast(1f)

                    var outW = targetWidthPx.coerceIn(256, 1280)
                    var outH = ((outW / pageW) * pageH).roundToInt().coerceAtLeast(1)
                    if (outH > 2048) {
                        val clampFactor = 2048f / outH.toFloat()
                        outH = 2048
                        outW = max(1, (outW * clampFactor).roundToInt())
                    }

                    val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                    val key = PdfTileKey.basePreview(pageIndex)
                    RenderedTile(
                        key = key,
                        bitmap = bitmap,
                        actualPageWidthPt = pageW,
                        actualPageHeightPt = pageH
                    )
                }
            } catch (_: OutOfMemoryError) {
                null
            } catch (_: IllegalStateException) {
                null
            }
        }
    }

    fun renderTile(
        key: PdfTileKey,
        spec: TileSpec,
        renderScale: Float
    ): RenderedTile? {
        synchronized(renderLock) {
            val slot = pageSlots.getOrNull(key.pageIndex) as? PageSlot.PdfPage ?: return null
            if (closed || slot.pdfPageIndex !in 0 until pdfPageCount) return null
            if (spec.widthPx <= 0 || spec.heightPx <= 0) return null
            return try {
                renderer.openPage(slot.pdfPageIndex).use { page ->
                    val pageW = page.width.toFloat().coerceAtLeast(1f)
                    val pageH = page.height.toFloat().coerceAtLeast(1f)

                    val bitmap = Bitmap.createBitmap(spec.widthPx, spec.heightPx, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)

                    val matrix = Matrix().apply {
                        setScale(renderScale, renderScale)
                        postTranslate(-spec.leftPx.toFloat(), -spec.topPx.toFloat())
                    }
                    val destClip = Rect(0, 0, spec.widthPx, spec.heightPx)
                    page.render(bitmap, destClip, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                    RenderedTile(
                        key = key,
                        bitmap = bitmap,
                        actualPageWidthPt = pageW,
                        actualPageHeightPt = pageH
                    )
                }
            } catch (_: OutOfMemoryError) {
                null
            } catch (_: IllegalStateException) {
                null
            }
        }
    }

    fun renderPageForExport(
        pageIndex: Int,
        renderScale: Float = 2.0f,
        maxDimensionPx: Int = 2048
    ): ExportPageRender? {
        synchronized(renderLock) {
            val slot = pageSlots.getOrNull(pageIndex) as? PageSlot.PdfPage ?: return null
            if (closed || slot.pdfPageIndex !in 0 until pdfPageCount) return null
            return try {
                renderer.openPage(slot.pdfPageIndex).use { page ->
                    val pageW = page.width.toFloat().coerceAtLeast(1f)
                    val pageH = page.height.toFloat().coerceAtLeast(1f)
                    val safeScale = renderScale.coerceIn(0.5f, 4.0f)

                    var outW = (pageW * safeScale).roundToInt().coerceAtLeast(1)
                    var outH = (pageH * safeScale).roundToInt().coerceAtLeast(1)
                    val maxOut = max(outW, outH)
                    if (maxOut > maxDimensionPx) {
                        val clamp = maxDimensionPx.toFloat() / maxOut.toFloat()
                        outW = max(1, (outW * clamp).roundToInt())
                        outH = max(1, (outH * clamp).roundToInt())
                    }

                    val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    ExportPageRender(
                        bitmap = bitmap,
                        widthPt = pageW,
                        heightPt = pageH
                    )
                }
            } catch (_: OutOfMemoryError) {
                null
            } catch (_: IllegalStateException) {
                null
            }
        }
    }

    fun renderPageThumbnail(pageIndex: Int, maxEdgePx: Int = 220): Bitmap? {
        synchronized(renderLock) {
            if (closed) return null
            val slot = pageSlots.getOrNull(pageIndex) ?: return null
            return try {
                val targetMax = maxEdgePx.coerceIn(120, 360)
                when (slot) {
                    is PageSlot.PdfPage -> {
                        if (slot.pdfPageIndex !in 0 until pdfPageCount) return null
                        renderer.openPage(slot.pdfPageIndex).use { page ->
                            val pageW = page.width.toFloat().coerceAtLeast(1f)
                            val pageH = page.height.toFloat().coerceAtLeast(1f)
                            val (outW, outH) = computeThumbSize(pageW, pageH, targetMax)
                            val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            bitmap
                        }
                    }
                    is PageSlot.NotePage -> {
                        val pageW = slot.record.widthPt.coerceAtLeast(1f)
                        val pageH = slot.record.heightPt.coerceAtLeast(1f)
                        val (outW, outH) = computeThumbSize(pageW, pageH, targetMax)
                        val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        val canvas = Canvas(bitmap)
                        canvas.scale(outW.toFloat() / pageW, outH.toFloat() / pageH)
                        NotePageTemplateRenderer().drawTemplate(
                            canvas = canvas,
                            template = slot.record.template,
                            widthPt = pageW,
                            heightPt = pageH,
                            filterMode = ReadingFilterMode.NORMAL
                        )
                        bitmap
                    }
                }
            } catch (_: OutOfMemoryError) {
                null
            } catch (_: IllegalStateException) {
                null
            }
        }
    }

    private fun computeThumbSize(pageW: Float, pageH: Float, targetMax: Int): Pair<Int, Int> {
        return if (pageH >= pageW) {
            val outH = targetMax
            val outW = ((targetMax.toFloat() * pageW) / pageH).roundToInt().coerceIn(72, targetMax)
            outW to outH
        } else {
            val outW = targetMax
            val outH = ((targetMax.toFloat() * pageH) / pageW).roundToInt().coerceIn(72, targetMax)
            outW to outH
        }
    }

    fun updateLayoutIfPageSizeChanged(
        pageIndex: Int,
        actualWidthPt: Float,
        actualHeightPt: Float
    ): Boolean {
        synchronized(renderLock) {
            val slot = pageSlots.getOrNull(pageIndex) as? PageSlot.PdfPage ?: return false
            if (slot.pdfPageIndex !in 0 until pdfPageCount) return false
            pdfPageSizes[slot.pdfPageIndex] = PageSize(
                widthPt = actualWidthPt.coerceAtLeast(1f),
                heightPt = actualHeightPt.coerceAtLeast(1f)
            )
            pdfPageConfirmed[slot.pdfPageIndex] = true

            val current = layout
            val updated = PdfViewportMath.withUpdatedPageSize(current, pageIndex, actualWidthPt, actualHeightPt)
            if (updated !== current) {
                layout = updated
                return true
            }
            return false
        }
    }

    override fun close() {
        synchronized(renderLock) {
            if (closed) return
            closed = true
            runCatching { renderer.close() }
            runCatching { fileDescriptor.close() }
        }
    }

    companion object {
        private const val INITIAL_PROBE_COUNT = 16

        @Throws(IOException::class, SecurityException::class)
        fun open(
            context: Context,
            uri: Uri,
            initialNoteManifest: VirtualNoteManifest = VirtualNoteManifest.EMPTY
        ): PdfDocumentSession {
            val resolver = context.contentResolver
            val displayName = resolveDisplayName(resolver, uri)
            val pfd = openParcelFileDescriptor(resolver, uri)
            val renderer = try {
                PdfRenderer(pfd)
            } catch (t: Throwable) {
                runCatching { pfd.close() }
                throw t
            }

            try {
                val totalPages = renderer.pageCount
                if (totalPages <= 0) {
                    throw IOException("PDF contains zero pages")
                }

                val probeCount = min(totalPages, INITIAL_PROBE_COUNT)
                val sizes = ArrayList<PageSize>(totalPages)
                var fallbackSize = PageSize(595f, 842f)

                for (i in 0 until probeCount) {
                    renderer.openPage(i).use { page ->
                        val size = PageSize(
                            widthPt = page.width.toFloat().coerceAtLeast(1f),
                            heightPt = page.height.toFloat().coerceAtLeast(1f)
                        )
                        if (i == 0) fallbackSize = size
                        sizes.add(size)
                    }
                }
                for (i in probeCount until totalPages) {
                    sizes.add(fallbackSize)
                }

                val confirmed = BooleanArray(totalPages) { idx -> idx < probeCount }
                return PdfDocumentSession(
                    uri = uri,
                    displayName = displayName,
                    fileDescriptor = pfd,
                    renderer = renderer,
                    initialPdfPageSizes = sizes,
                    initialPdfPageConfirmed = confirmed,
                    initialNoteManifest = initialNoteManifest
                )
            } catch (t: Throwable) {
                runCatching { renderer.close() }
                runCatching { pfd.close() }
                throw t
            }
        }

        private fun openParcelFileDescriptor(
            resolver: ContentResolver,
            uri: Uri
        ): ParcelFileDescriptor {
            if (ContentResolver.SCHEME_FILE == uri.scheme) {
                val path = uri.path ?: throw IOException("Invalid file URI path")
                return ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
            }
            return resolver.openFileDescriptor(uri, "r")
                ?: throw IOException("Unable to open PDF file descriptor")
        }

        private fun resolveDisplayName(resolver: ContentResolver, uri: Uri): String {
            if (ContentResolver.SCHEME_CONTENT == uri.scheme) {
                runCatching {
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val colIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (colIdx >= 0) {
                                val name = cursor.getString(colIdx)
                                if (!name.isNullOrBlank()) return name
                            }
                        }
                    }
                }
            }
            return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: "document.pdf"
        }
    }
}
