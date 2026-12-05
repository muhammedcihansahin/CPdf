package com.cpdf.app.library

import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

class CoverThumbnailStore(private val rootDir: File) {

    fun ensureDir(): Boolean = rootDir.exists() || rootDir.mkdirs()

    fun fileFor(documentKey: String): File {
        val safeKey = sanitizeKey(documentKey)
        return File(rootDir, "$safeKey$COVER_EXT")
    }

    fun hasCover(documentKey: String): Boolean {
        val file = fileFor(documentKey)
        return file.isFile && file.length() > 0L
    }

    fun deleteCover(documentKey: String): Boolean {
        val target = fileFor(documentKey)
        val tmp = File(rootDir, "${target.name}.tmp")
        if (tmp.exists()) {
            tmp.delete()
        }
        return if (target.exists()) target.delete() else false
    }

    fun migrateCover(oldDocumentKey: String, newDocumentKey: String): Boolean {
        if (oldDocumentKey == newDocumentKey) return hasCover(newDocumentKey)
        val oldFile = fileFor(oldDocumentKey)
        if (!oldFile.isFile || oldFile.length() <= 0L) return false
        ensureDir()
        val newFile = fileFor(newDocumentKey)
        if (oldFile.absolutePath == newFile.absolutePath) return true
        if (newFile.exists()) {
            newFile.delete()
        }
        if (oldFile.renameTo(newFile)) {
            return true
        }
        return try {
            oldFile.copyTo(newFile, overwrite = true)
            oldFile.delete()
            true
        } catch (_: IOException) {
            false
        }
    }

    fun pruneOrphans(validDocumentKeys: Set<String>): Int {
        if (!rootDir.isDirectory) return 0
        val files = rootDir.listFiles() ?: return 0
        val validNames = HashSet<String>(validDocumentKeys.size)
        for (key in validDocumentKeys) {
            validNames.add(fileFor(key).name)
        }
        var deleted = 0
        for (file in files) {
            if (!file.isFile) continue
            val name = file.name
            val shouldDelete = name.endsWith(".tmp") ||
                (name.endsWith(COVER_EXT) && name !in validNames)
            if (shouldDelete && file.delete()) {
                deleted++
            }
        }
        return deleted
    }

    fun computeThumbnailDimensions(
        pageWidthPt: Int,
        pageHeightPt: Int,
        maxEdgePx: Int = DEFAULT_MAX_EDGE_PX
    ): Pair<Int, Int> {
        if (pageWidthPt <= 0 || pageHeightPt <= 0) {
            return DEFAULT_FALLBACK_WIDTH_PX to DEFAULT_FALLBACK_HEIGHT_PX
        }
        val targetMax = maxEdgePx.coerceIn(120, 640)
        return if (pageHeightPt >= pageWidthPt) {
            val outH = targetMax
            val outW = ((targetMax.toFloat() * pageWidthPt.toFloat()) / pageHeightPt.toFloat())
                .roundToInt()
                .coerceIn(MIN_SHORT_EDGE_PX, targetMax)
            outW to outH
        } else {
            val outW = targetMax
            val outH = ((targetMax.toFloat() * pageHeightPt.toFloat()) / pageWidthPt.toFloat())
                .roundToInt()
                .coerceIn(MIN_SHORT_EDGE_PX, targetMax)
            outW to outH
        }
    }

    private fun sanitizeKey(raw: String): String {
        val cleaned = raw.trim().replace(KEY_SANITIZE_REGEX, "_")
        return cleaned.ifEmpty { "doc" }
    }

    companion object {
        const val COVERS_DIR_NAME = "pdf_covers"
        const val DEFAULT_MAX_EDGE_PX = 360
        private const val MIN_SHORT_EDGE_PX = 96
        private const val DEFAULT_FALLBACK_WIDTH_PX = 256
        private const val DEFAULT_FALLBACK_HEIGHT_PX = 340
        private const val COVER_EXT = ".jpg"
        private val KEY_SANITIZE_REGEX = Regex("[^a-zA-Z0-9._-]")
    }
}
