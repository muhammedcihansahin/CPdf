package com.cpdf.app.storage

import com.cpdf.app.ink.DocumentInkStore
import com.cpdf.app.ink.InkStroke
import com.cpdf.app.pdf.VirtualNoteManifest
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

data class PageSaveTask(
    val pageIndex: Int,
    val revision: Long,
    val strokes: List<InkStroke>
)

data class SaveBatchResult(
    val savedPages: Set<Int>,
    val deletedPages: Set<Int>,
    val failedPages: Set<Int>
) {
    val hasFailures: Boolean
        get() = failedPages.isNotEmpty()
}

class InkSidecarRepository(private val rootDir: File) {

    private val ioLock = Any()

    fun getDocumentDir(documentKey: String): File {
        return File(rootDir, sanitizeKey(documentKey))
    }

    fun getPageFile(documentKey: String, pageIndex: Int): File {
        return File(getDocumentDir(documentKey), "$PAGE_FILE_PREFIX$pageIndex$PAGE_FILE_SUFFIX")
    }

    fun getNoteManifestFile(documentKey: String): File {
        return File(getDocumentDir(documentKey), NOTE_PAGES_FILE_NAME)
    }

    fun listDocumentKeys(): List<String> {
        synchronized(ioLock) {
            if (!rootDir.isDirectory) return emptyList()
            val dirs = rootDir.listFiles() ?: return emptyList()
            val keys = ArrayList<String>(dirs.size)
            for (dir in dirs) {
                if (dir.isDirectory && dir.name.isNotBlank()) {
                    keys.add(dir.name)
                }
            }
            keys.sort()
            return keys
        }
    }

    fun listSavedPageIndices(documentKey: String): Set<Int> {
        synchronized(ioLock) {
            val docDir = getDocumentDir(documentKey)
            if (!docDir.isDirectory) return emptySet()
            val files = docDir.listFiles() ?: return emptySet()
            val indices = HashSet<Int>(files.size)
            for (file in files) {
                val idx = parsePageIndex(file.name)
                if (idx != null) {
                    indices.add(idx)
                }
            }
            return indices
        }
    }

    fun getAnnotatedPageCount(documentKey: String): Int {
        return listSavedPageIndices(documentKey).size
    }

    fun loadPage(documentKey: String, pageIndex: Int): List<InkStroke> {
        synchronized(ioLock) {
            val file = getPageFile(documentKey, pageIndex)
            if (!file.isFile) return emptyList()
            return try {
                val bytes = file.readBytes()
                SidecarBinaryCodec.decodePage(bytes, expectedPageIndex = pageIndex)
            } catch (_: IOException) {
                emptyList()
            }
        }
    }

    fun savePage(documentKey: String, pageIndex: Int, strokes: List<InkStroke>): Boolean {
        synchronized(ioLock) {
            val docDir = getDocumentDir(documentKey)
            val targetFile = getPageFile(documentKey, pageIndex)

            if (strokes.isEmpty()) {
                val deleted = if (targetFile.exists()) targetFile.delete() else true
                cleanupEmptyDocDir(docDir)
                return deleted
            }

            if (!docDir.exists() && !docDir.mkdirs()) {
                return false
            }

            val encoded = SidecarBinaryCodec.encodePage(pageIndex, strokes)
            val tmpFile = File(docDir, "${targetFile.name}.tmp")
            return try {
                FileOutputStream(tmpFile).use { fos ->
                    fos.write(encoded)
                    fos.flush()
                }
                if (targetFile.exists() && !targetFile.delete()) {
                    // Fallback: rename may still overwrite on POSIX, try it before failing
                    if (!tmpFile.renameTo(targetFile)) {
                        tmpFile.delete()
                        return false
                    }
                    return true
                }
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.delete()
                    return false
                }
                true
            } catch (_: IOException) {
                tmpFile.delete()
                false
            }
        }
    }

    fun loadNoteManifest(documentKey: String): VirtualNoteManifest {
        synchronized(ioLock) {
            val file = getNoteManifestFile(documentKey)
            if (!file.isFile) return VirtualNoteManifest.EMPTY
            return try {
                VirtualNoteManifest.decode(file.readText(StandardCharsets.UTF_8))
            } catch (_: IOException) {
                VirtualNoteManifest.EMPTY
            }
        }
    }

    fun saveNoteManifest(documentKey: String, manifest: VirtualNoteManifest): Boolean {
        synchronized(ioLock) {
            val docDir = getDocumentDir(documentKey)
            val targetFile = getNoteManifestFile(documentKey)

            if (manifest.isEmpty) {
                val deleted = if (targetFile.exists()) targetFile.delete() else true
                cleanupEmptyDocDir(docDir)
                return deleted
            }

            if (!docDir.exists() && !docDir.mkdirs()) {
                return false
            }

            val encoded = VirtualNoteManifest.encode(manifest)
            val tmpFile = File(docDir, "${targetFile.name}.tmp")
            return try {
                FileOutputStream(tmpFile).use { fos ->
                    fos.write(encoded.toByteArray(StandardCharsets.UTF_8))
                    fos.flush()
                }
                if (targetFile.exists() && !targetFile.delete()) {
                    if (!tmpFile.renameTo(targetFile)) {
                        tmpFile.delete()
                        return false
                    }
                    return true
                }
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.delete()
                    return false
                }
                true
            } catch (_: IOException) {
                tmpFile.delete()
                false
            }
        }
    }

    fun snapshotDirtyTasks(store: DocumentInkStore): List<PageSaveTask> {
        val dirtyIndices = store.getDirtyPageIndices()
        if (dirtyIndices.isEmpty()) return emptyList()
        val tasks = ArrayList<PageSaveTask>(dirtyIndices.size)
        for (pageIndex in dirtyIndices) {
            val layer = store.getPageOrNull(pageIndex) ?: continue
            tasks.add(
                PageSaveTask(
                    pageIndex = pageIndex,
                    revision = layer.revision,
                    strokes = ArrayList(layer.getStrokes())
                )
            )
        }
        return tasks
    }

    fun persistTasks(
        documentKey: String,
        tasks: List<PageSaveTask>
    ): Pair<SaveBatchResult, Map<Int, Long>> {
        if (tasks.isEmpty()) {
            return SaveBatchResult(emptySet(), emptySet(), emptySet()) to emptyMap()
        }
        val saved = LinkedHashSet<Int>()
        val deleted = LinkedHashSet<Int>()
        val failed = LinkedHashSet<Int>()
        val savedRevisions = HashMap<Int, Long>(tasks.size)

        for (task in tasks) {
            val ok = savePage(documentKey, task.pageIndex, task.strokes)
            if (ok) {
                savedRevisions[task.pageIndex] = task.revision
                if (task.strokes.isEmpty()) {
                    deleted.add(task.pageIndex)
                } else {
                    saved.add(task.pageIndex)
                }
            } else {
                failed.add(task.pageIndex)
            }
        }

        return SaveBatchResult(saved, deleted, failed) to savedRevisions
    }

    fun saveDirtyPages(documentKey: String, store: DocumentInkStore): SaveBatchResult {
        val tasks = snapshotDirtyTasks(store)
        val (result, savedRevisions) = persistTasks(documentKey, tasks)
        for ((pageIndex, rev) in savedRevisions) {
            store.getPageOrNull(pageIndex)?.markSaved(rev)
        }
        return result
    }

    fun deleteDocumentSidecars(documentKey: String) {
        synchronized(ioLock) {
            val docDir = getDocumentDir(documentKey)
            if (docDir.exists()) {
                docDir.deleteRecursively()
            }
        }
    }

    fun migrateDocumentSidecars(oldDocumentKey: String, newDocumentKey: String): Boolean {
        if (oldDocumentKey == newDocumentKey) return true
        synchronized(ioLock) {
            val oldDir = getDocumentDir(oldDocumentKey)
            if (!oldDir.isDirectory) return true
            val files = oldDir.listFiles() ?: return true
            val newDir = getDocumentDir(newDocumentKey)
            if (!newDir.exists() && !newDir.mkdirs()) return false

            var allOk = true
            for (file in files) {
                val isSidecarFile = file.name.endsWith(PAGE_FILE_SUFFIX) ||
                    file.name == BOOKMARKS_FILE_NAME ||
                    file.name == NOTE_PAGES_FILE_NAME
                if (!file.isFile || !isSidecarFile) continue
                val dst = File(newDir, file.name)
                if (!dst.exists()) {
                    val moved = file.renameTo(dst)
                    if (!moved) {
                        val copied = try {
                            file.copyTo(dst, overwrite = false)
                            file.delete()
                            true
                        } catch (_: IOException) {
                            false
                        }
                        if (!copied) allOk = false
                    }
                } else {
                    file.delete()
                }
            }
            cleanupEmptyDocDir(oldDir)
            return allOk
        }
    }

    fun getBookmarksFile(documentKey: String): File {
        return File(getDocumentDir(documentKey), BOOKMARKS_FILE_NAME)
    }

    fun loadBookmarks(documentKey: String): Set<Int> {
        synchronized(ioLock) {
            val file = getBookmarksFile(documentKey)
            if (!file.isFile) return emptySet()
            return try {
                parseBookmarksContent(file.readText(StandardCharsets.UTF_8))
            } catch (_: IOException) {
                emptySet()
            }
        }
    }

    fun saveBookmarks(documentKey: String, pageIndices: Set<Int>): Boolean {
        synchronized(ioLock) {
            val docDir = getDocumentDir(documentKey)
            val targetFile = getBookmarksFile(documentKey)
            val cleaned = pageIndices.filter { it >= 0 }.toSortedSet()

            if (cleaned.isEmpty()) {
                val deleted = if (targetFile.exists()) targetFile.delete() else true
                cleanupEmptyDocDir(docDir)
                return deleted
            }

            if (!docDir.exists() && !docDir.mkdirs()) {
                return false
            }

            val sb = StringBuilder(64)
            sb.append(BOOKMARKS_HEADER).append('\n')
            for (idx in cleaned) {
                sb.append(idx).append('\n')
            }

            val tmpFile = File(docDir, "${targetFile.name}.tmp")
            return try {
                FileOutputStream(tmpFile).use { fos ->
                    fos.write(sb.toString().toByteArray(StandardCharsets.UTF_8))
                    fos.flush()
                }
                if (targetFile.exists() && !targetFile.delete()) {
                    if (!tmpFile.renameTo(targetFile)) {
                        tmpFile.delete()
                        return false
                    }
                    return true
                }
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.delete()
                    return false
                }
                true
            } catch (_: IOException) {
                tmpFile.delete()
                false
            }
        }
    }

    fun toggleBookmark(documentKey: String, pageIndex: Int): Set<Int> {
        synchronized(ioLock) {
            val current = loadBookmarks(documentKey).toMutableSet()
            if (pageIndex < 0) return LinkedHashSet(current.toSortedSet())
            if (!current.add(pageIndex)) {
                current.remove(pageIndex)
            }
            saveBookmarks(documentKey, current)
            return LinkedHashSet(current.toSortedSet())
        }
    }

    private fun cleanupEmptyDocDir(docDir: File) {
        if (!docDir.isDirectory) return
        val remaining = docDir.listFiles()
        if (remaining != null && remaining.isEmpty()) {
            docDir.delete()
        }
    }

    private fun sanitizeKey(key: String): String {
        val cleaned = key.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return cleaned.ifBlank { "default" }
    }

    companion object {
        const val SIDECAR_DIR_NAME = "sidecars"
        const val PAGE_FILE_PREFIX = "page_"
        const val PAGE_FILE_SUFFIX = ".cpink"
        const val BOOKMARKS_FILE_NAME = "bookmarks.v1"
        const val NOTE_PAGES_FILE_NAME = VirtualNoteManifest.MANIFEST_FILE_NAME
        private const val BOOKMARKS_HEADER = "CPDF_BM_V1"

        fun parsePageIndex(fileName: String): Int? {
            if (!fileName.startsWith(PAGE_FILE_PREFIX) || !fileName.endsWith(PAGE_FILE_SUFFIX)) {
                return null
            }
            val numPart = fileName.substring(
                PAGE_FILE_PREFIX.length,
                fileName.length - PAGE_FILE_SUFFIX.length
            )
            return numPart.toIntOrNull()?.takeIf { it >= 0 }
        }

        fun parseBookmarksContent(rawContent: String): Set<Int> {
            val lines = rawContent.lineSequence().toList()
            if (lines.isEmpty() || lines[0].trim() != BOOKMARKS_HEADER) {
                return emptySet()
            }
            val parsed = sortedSetOf<Int>()
            for (i in 1 until lines.size) {
                val idx = lines[i].trim().toIntOrNull()
                if (idx != null && idx >= 0) {
                    parsed.add(idx)
                }
            }
            return LinkedHashSet(parsed)
        }

        fun computeDocumentKey(uriString: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(uriString.toByteArray(StandardCharsets.UTF_8))
            val hex = StringBuilder(32)
            for (i in 0 until 16) {
                val b = digest[i].toInt() and 0xFF
                hex.append(HEX_CHARS[b ushr 4])
                hex.append(HEX_CHARS[b and 0x0F])
            }
            return hex.toString()
        }

        private val HEX_CHARS = charArrayOf(
            '0', '1', '2', '3', '4', '5', '6', '7',
            '8', '9', 'a', 'b', 'c', 'd', 'e', 'f'
        )
    }
}
