package com.cpdf.app.pdf

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.util.LruCache
import kotlin.math.max
import kotlin.math.min

class PdfTileCache(
    maxMemoryBytes: Long = Runtime.getRuntime().maxMemory()
) {
    private val baseBudgetKb: Int = max(
        4 * 1024,
        min(24 * 1024, (maxMemoryBytes / 12L / 1024L).toInt())
    )
    private val tileBudgetKb: Int = max(
        8 * 1024,
        min(64 * 1024, (maxMemoryBytes / 6L / 1024L).toInt())
    )

    // Note: intentionally do not call bitmap.recycle() in entryRemoved because the UI thread
    // may still hold a reference within the current frame; ART NativeAllocationRegistry reclaims it safely.
    private val basePreviewCache = object : LruCache<PdfTileKey, Bitmap>(baseBudgetKb) {
        override fun sizeOf(key: PdfTileKey, value: Bitmap): Int {
            return max(1, value.allocationByteCount / 1024)
        }
    }

    private val tileCache = object : LruCache<PdfTileKey, Bitmap>(tileBudgetKb) {
        override fun sizeOf(key: PdfTileKey, value: Bitmap): Int {
            return max(1, value.allocationByteCount / 1024)
        }
    }

    fun get(key: PdfTileKey): Bitmap? {
        val bitmap = if (key.isBasePreview) {
            basePreviewCache.get(key)
        } else {
            tileCache.get(key)
        }
        return if (bitmap != null && !bitmap.isRecycled) bitmap else null
    }

    fun put(key: PdfTileKey, bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        if (key.isBasePreview) {
            basePreviewCache.put(key, bitmap)
        } else {
            tileCache.put(key, bitmap)
        }
    }

    fun contains(key: PdfTileKey): Boolean = get(key) != null

    @Suppress("DEPRECATION")
    fun trimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> {
                tileCache.evictAll()
                basePreviewCache.trimToSize(baseBudgetKb / 3)
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE -> {
                tileCache.trimToSize(tileBudgetKb / 3)
                basePreviewCache.trimToSize(baseBudgetKb / 2)
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> {
                tileCache.trimToSize(tileBudgetKb / 2)
            }
        }
    }

    fun clear() {
        tileCache.evictAll()
        basePreviewCache.evictAll()
    }
}
