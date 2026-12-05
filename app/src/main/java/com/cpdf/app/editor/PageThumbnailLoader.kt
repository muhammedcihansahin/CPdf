package com.cpdf.app.editor

import android.graphics.Bitmap
import android.util.LruCache
import com.cpdf.app.pdf.PdfDocumentSession
import com.cpdf.app.pdf.PdfTileCache
import com.cpdf.app.pdf.PdfTileKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

class PageThumbnailLoader(
    private val session: PdfDocumentSession,
    private val tileCache: PdfTileCache?
) {
    private val renderSemaphore = Semaphore(1)

    private val thumbnailCache = object : LruCache<Int, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: Int, value: Bitmap): Int = value.byteCount
    }

    fun getCachedSync(pageIndex: Int): Bitmap? {
        thumbnailCache.get(pageIndex)?.let { return it }
        return tileCache?.get(PdfTileKey.basePreview(pageIndex))
    }

    suspend fun loadThumbnail(pageIndex: Int): Bitmap? {
        getCachedSync(pageIndex)?.let { return it }
        return withContext(Dispatchers.IO) {
            renderSemaphore.withPermit {
                getCachedSync(pageIndex)?.let { return@withPermit it }
                val rendered = session.renderPageThumbnail(pageIndex, THUMB_MAX_EDGE_PX)
                if (rendered != null) {
                    thumbnailCache.put(pageIndex, rendered)
                }
                rendered
            }
        }
    }

    fun clear() {
        thumbnailCache.evictAll()
    }

    companion object {
        private const val MAX_CACHE_BYTES = 4 * 1024 * 1024
        private const val THUMB_MAX_EDGE_PX = 220
    }
}
