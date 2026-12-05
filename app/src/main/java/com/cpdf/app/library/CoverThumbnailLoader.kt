package com.cpdf.app.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.util.LruCache
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

class CoverThumbnailLoader(
    context: Context,
    val store: CoverThumbnailStore
) {
    private val appContext = context.applicationContext
    private val loaderScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val renderSemaphore = Semaphore(MAX_CONCURRENT_RENDERS)
    private val failedKeys = Collections.synchronizedSet(HashSet<String>())
    private val inFlight = ConcurrentHashMap<String, Deferred<Bitmap?>>()

    private val memoryCache: LruCache<String, Bitmap> = run {
        val maxBytes = min(
            MAX_RAM_CACHE_BYTES,
            (Runtime.getRuntime().maxMemory() / 16L).toInt().coerceAtLeast(1024 * 1024)
        )
        object : LruCache<String, Bitmap>(maxBytes) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
        }
    }

    fun getCachedSync(documentKey: String): Bitmap? = memoryCache.get(documentKey)

    suspend fun loadCover(documentKey: String, uriString: String): Bitmap? {
        memoryCache.get(documentKey)?.let { return it }
        if (failedKeys.contains(documentKey)) return null

        val deferred = inFlight.computeIfAbsent(documentKey) {
            loaderScope.async {
                try {
                    loadOrRenderCover(documentKey, uriString)
                } finally {
                    inFlight.remove(documentKey)
                }
            }
        }
        return deferred.await()
    }

    fun invalidate(documentKey: String) {
        memoryCache.remove(documentKey)
        failedKeys.remove(documentKey)
        store.deleteCover(documentKey)
    }

    fun migrate(oldKey: String, newKey: String) {
        memoryCache.remove(oldKey)?.let { bmp ->
            memoryCache.put(newKey, bmp)
        }
        failedKeys.remove(oldKey)
        failedKeys.remove(newKey)
        store.migrateCover(oldKey, newKey)
    }

    fun clearFailures() {
        failedKeys.clear()
    }

    fun clearMemory() {
        memoryCache.evictAll()
    }

    private suspend fun loadOrRenderCover(documentKey: String, uriString: String): Bitmap? =
        withContext(Dispatchers.IO) {
            memoryCache.get(documentKey)?.let { return@withContext it }

            // 1. Check disk cache first without acquiring PdfRenderer semaphore
            val cachedFile = store.fileFor(documentKey)
            if (cachedFile.isFile && cachedFile.length() > 0L) {
                val decoded = runCatching {
                    BitmapFactory.decodeFile(cachedFile.absolutePath)
                }.getOrNull()
                if (decoded != null) {
                    memoryCache.put(documentKey, decoded)
                    return@withContext decoded
                } else {
                    cachedFile.delete()
                }
            }

            // 2. Render first page with bounded parallelism
            renderSemaphore.withPermit {
                memoryCache.get(documentKey)?.let { return@withPermit it }
                val rendered = renderFirstPageFromUri(uriString)
                if (rendered == null) {
                    failedKeys.add(documentKey)
                    return@withPermit null
                }
                writeJpegCache(cachedFile, rendered)
                memoryCache.put(documentKey, rendered)
                rendered
            }
        }

    private fun renderFirstPageFromUri(uriString: String): Bitmap? {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        return try {
            appContext.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount <= 0) return null
                    renderer.openPage(0).use { page ->
                        val (w, h) = store.computeThumbnailDimensions(
                            page.width,
                            page.height,
                            CoverThumbnailStore.DEFAULT_MAX_EDGE_PX
                        )
                        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap
                    }
                }
            }
        } catch (_: SecurityException) {
            null
        } catch (_: IOException) {
            null
        } catch (_: IllegalStateException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    private fun writeJpegCache(targetFile: File, bitmap: Bitmap) {
        if (!store.ensureDir()) return
        val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
        try {
            FileOutputStream(tmpFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fos)
                fos.flush()
            }
            if (targetFile.exists() && !targetFile.delete()) {
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.delete()
                }
                return
            }
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.delete()
            }
        } catch (_: IOException) {
            tmpFile.delete()
        }
    }

    companion object {
        private const val MAX_RAM_CACHE_BYTES = 6 * 1024 * 1024
        private const val MAX_CONCURRENT_RENDERS = 2
        private const val JPEG_QUALITY = 85
    }
}
