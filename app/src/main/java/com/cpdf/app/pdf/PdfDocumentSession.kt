package com.cpdf.app.pdf

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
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
    initialLayout: DocumentLayout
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

    @Volatile
    private var closed = false

    @Volatile
    var layout: DocumentLayout = initialLayout
        private set

    val pageCount: Int
        get() = layout.pageCount

    fun renderBasePreview(pageIndex: Int, targetWidthPx: Int): RenderedTile? {
        synchronized(renderLock) {
            if (closed || pageIndex !in 0 until pageCount) return null
            return try {
                renderer.openPage(pageIndex).use { page ->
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
            if (closed || key.pageIndex !in 0 until pageCount) return null
            if (spec.widthPx <= 0 || spec.heightPx <= 0) return null
            return try {
                renderer.openPage(key.pageIndex).use { page ->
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
            if (closed || pageIndex !in 0 until pageCount) return null
            return try {
                renderer.openPage(pageIndex).use { page ->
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
            if (closed || pageIndex !in 0 until pageCount) return null
            return try {
                renderer.openPage(pageIndex).use { page ->
                    val pageW = page.width.toFloat().coerceAtLeast(1f)
                    val pageH = page.height.toFloat().coerceAtLeast(1f)
                    val targetMax = maxEdgePx.coerceIn(120, 360)
                    val outW: Int
                    val outH: Int
                    if (pageH >= pageW) {
                        outH = targetMax
                        outW = ((targetMax.toFloat() * pageW) / pageH)
                            .roundToInt()
                            .coerceIn(72, targetMax)
                    } else {
                        outW = targetMax
                        outH = ((targetMax.toFloat() * pageH) / pageW)
                            .roundToInt()
                            .coerceIn(72, targetMax)
                    }
                    val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                }
            } catch (_: OutOfMemoryError) {
                null
            } catch (_: IllegalStateException) {
                null
            }
        }
    }

    fun updateLayoutIfPageSizeChanged(
        pageIndex: Int,
        actualWidthPt: Float,
        actualHeightPt: Float
    ): Boolean {
        val current = layout
        val updated = PdfViewportMath.withUpdatedPageSize(current, pageIndex, actualWidthPt, actualHeightPt)
        if (updated !== current) {
            layout = updated
            return true
        }
        return false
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
        fun open(context: Context, uri: Uri): PdfDocumentSession {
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

                val layout = PdfViewportMath.buildLayout(
                    pageSizes = sizes,
                    confirmedCount = probeCount
                )
                return PdfDocumentSession(
                    uri = uri,
                    displayName = displayName,
                    fileDescriptor = pfd,
                    renderer = renderer,
                    initialLayout = layout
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
