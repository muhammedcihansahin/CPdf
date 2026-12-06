package com.cpdf.app.storage

import com.cpdf.app.ink.InkStroke
import com.cpdf.app.library.LibraryRepository
import com.cpdf.app.pdf.VirtualNoteManifest
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.max

data class BackupExportResult(
    val folderCount: Int,
    val documentCount: Int,
    val sidecarFileCount: Int,
    val totalBytesWritten: Long
)

data class BackupRestoreResult(
    val appVersionFromBackup: String,
    val addedFolders: Int,
    val addedDocuments: Int,
    val updatedDocuments: Int,
    val mergedSidecarPages: Int,
    val mergedBookmarkFiles: Int,
    val mergedNoteManifests: Int,
    val skippedInvalidEntries: Int
)

object CpinkBackupManager {

    private const val MANIFEST_ENTRY = "manifest.v1"
    private const val BACKUP_HEADER = "CPDF_BACKUP_V1"
    private const val LIBRARY_DIR_PREFIX = "library/"
    private const val SIDECARS_DIR_PREFIX = "sidecars/"
    private const val MAX_ENTRY_BYTES = 32L * 1024L * 1024L
    private const val MAX_TOTAL_BYTES = 256L * 1024L * 1024L
    private val VALID_DOC_KEY_REGEX = Regex("^[a-zA-Z0-9_-]+$")

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            bytesWritten += len
        }

        override fun flush() {
            delegate.flush()
        }
    }

    fun buildSuggestedBackupFileName(nowMs: Long = System.currentTimeMillis()): String {
        val formatter = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US)
        val stamp = formatter.format(Date(nowMs))
        return "CPdf_Yedek_$stamp.cpink"
    }

    @Throws(IOException::class)
    fun exportBackup(
        libraryRepo: LibraryRepository,
        sidecarRepo: InkSidecarRepository,
        out: OutputStream,
        appVersion: String = "1.1",
        nowMs: Long = System.currentTimeMillis()
    ): BackupExportResult {
        val snapshot = libraryRepo.load()
        val libraryBytes = LibraryRepository.serializeSnapshot(snapshot)
            .toByteArray(StandardCharsets.UTF_8)

        val sidecarEntries = ArrayList<Pair<String, File>>()
        for (docKey in sidecarRepo.listDocumentKeys()) {
            val docDir = sidecarRepo.getDocumentDir(docKey)
            val files = docDir.listFiles() ?: continue
            files.sortBy { it.name }
            for (file in files) {
                if (!file.isFile) continue
                val isSupported = InkSidecarRepository.parsePageIndex(file.name) != null ||
                    file.name == InkSidecarRepository.BOOKMARKS_FILE_NAME ||
                    file.name == InkSidecarRepository.NOTE_PAGES_FILE_NAME
                if (isSupported) {
                    sidecarEntries.add("$SIDECARS_DIR_PREFIX$docKey/${file.name}" to file)
                }
            }
        }

        val manifestText = buildString {
            append(BACKUP_HEADER).append('\n')
            append("CREATED_MS=").append(nowMs).append('\n')
            append("APP_VERSION=").append(appVersion.trim().ifEmpty { "1.1" }).append('\n')
            append("FOLDERS=").append(snapshot.folders.size).append('\n')
            append("DOCUMENTS=").append(snapshot.documents.size).append('\n')
            append("SIDECAR_FILES=").append(sidecarEntries.size).append('\n')
        }

        val counter = CountingOutputStream(out)
        val zos = ZipOutputStream(BufferedOutputStream(counter))
        zos.putNextEntry(ZipEntry(MANIFEST_ENTRY))
        zos.write(manifestText.toByteArray(StandardCharsets.UTF_8))
        zos.closeEntry()

        zos.putNextEntry(ZipEntry("$LIBRARY_DIR_PREFIX${LibraryRepository.INDEX_FILE_NAME}"))
        zos.write(libraryBytes)
        zos.closeEntry()

        val buffer = ByteArray(8192)
        for ((entryPath, file) in sidecarEntries) {
            zos.putNextEntry(ZipEntry(entryPath))
            file.inputStream().use { fis ->
                while (true) {
                    val read = fis.read(buffer)
                    if (read <= 0) break
                    zos.write(buffer, 0, read)
                }
            }
            zos.closeEntry()
        }

        zos.finish()
        zos.flush()

        return BackupExportResult(
            folderCount = snapshot.folders.size,
            documentCount = snapshot.documents.size,
            sidecarFileCount = sidecarEntries.size,
            totalBytesWritten = counter.bytesWritten
        )
    }

    @Throws(IOException::class)
    fun importBackup(
        libraryRepo: LibraryRepository,
        sidecarRepo: InkSidecarRepository,
        input: InputStream
    ): BackupRestoreResult {
        val stagedEntries = stageAndValidateZip(input)
        val manifestBytes = stagedEntries[MANIFEST_ENTRY]
            ?: throw IOException("Yedek paketi eksik: manifest.v1 bulunamadı.")

        val manifestLines = String(manifestBytes, StandardCharsets.UTF_8)
            .lineSequence()
            .map { it.trimEnd('\r') }
            .toList()
        val firstNonEmpty = manifestLines.firstOrNull { it.isNotBlank() }
        if (firstNonEmpty != BACKUP_HEADER) {
            throw IOException("Geçersiz yedek başlığı.")
        }

        var appVersion = "1.0"
        for (line in manifestLines) {
            if (line.startsWith("APP_VERSION=")) {
                appVersion = line.substringAfter("APP_VERSION=").trim().ifEmpty { "1.0" }
            }
        }

        var skippedInvalid = 0
        val libraryEntryKey = "$LIBRARY_DIR_PREFIX${LibraryRepository.INDEX_FILE_NAME}"
        val mergeResult = stagedEntries[libraryEntryKey]?.let { libBytes ->
            val snapshot = LibraryRepository.parseSnapshot(String(libBytes, StandardCharsets.UTF_8))
            libraryRepo.mergeSnapshot(snapshot)
        } ?: LibraryRepository.LibraryMergeResult(0, 0, 0)

        var mergedSidecarPages = 0
        var mergedBookmarkFiles = 0
        var mergedNoteManifests = 0

        for ((name, bytes) in stagedEntries) {
            if (name == MANIFEST_ENTRY || name == libraryEntryKey) continue
            if (!name.startsWith(SIDECARS_DIR_PREFIX)) {
                skippedInvalid++
                continue
            }
            val rel = name.removePrefix(SIDECARS_DIR_PREFIX)
            val slashIdx = rel.indexOf('/')
            if (slashIdx <= 0 || slashIdx >= rel.lastIndex) {
                skippedInvalid++
                continue
            }
            val docKey = rel.substring(0, slashIdx)
            val fileName = rel.substring(slashIdx + 1)
            if (!VALID_DOC_KEY_REGEX.matches(docKey) || fileName.contains('/')) {
                skippedInvalid++
                continue
            }

            val storagePageId = InkSidecarRepository.parsePageIndex(fileName)
            when {
                storagePageId != null -> {
                    val incomingStrokes = try {
                        SidecarBinaryCodec.decodePage(bytes, expectedPageIndex = storagePageId)
                    } catch (_: SidecarFormatException) {
                        skippedInvalid++
                        continue
                    }
                    if (incomingStrokes.isEmpty()) continue
                    val existingStrokes = sidecarRepo.loadPage(docKey, storagePageId)
                    val merged = mergePageStrokes(existingStrokes, incomingStrokes)
                    if (merged != existingStrokes) {
                        sidecarRepo.savePage(docKey, storagePageId, merged)
                    }
                    mergedSidecarPages++
                }
                fileName == InkSidecarRepository.BOOKMARKS_FILE_NAME -> {
                    val rawBm = String(bytes, StandardCharsets.UTF_8)
                    val parsedBm = InkSidecarRepository.parseBookmarksContent(rawBm)
                    if (parsedBm.isEmpty() && !rawBm.trimStart().startsWith("CPDF_BM_V1")) {
                        skippedInvalid++
                        continue
                    }
                    if (parsedBm.isNotEmpty()) {
                        val existingBm = sidecarRepo.loadBookmarks(docKey)
                        val unionBm = LinkedHashSet<Int>(existingBm.size + parsedBm.size).apply {
                            addAll(existingBm)
                            addAll(parsedBm)
                        }
                        if (unionBm != existingBm) {
                            sidecarRepo.saveBookmarks(docKey, unionBm)
                        }
                        mergedBookmarkFiles++
                    }
                }
                fileName == InkSidecarRepository.NOTE_PAGES_FILE_NAME -> {
                    val rawNotes = String(bytes, StandardCharsets.UTF_8)
                    if (!rawNotes.trimStart().startsWith("CPDF_NOTES_V1")) {
                        skippedInvalid++
                        continue
                    }
                    val incomingManifest = VirtualNoteManifest.decode(rawNotes)
                    if (!incomingManifest.isEmpty) {
                        val existingManifest = sidecarRepo.loadNoteManifest(docKey)
                        val mergedManifest = existingManifest.mergeWith(incomingManifest)
                        if (mergedManifest != existingManifest) {
                            sidecarRepo.saveNoteManifest(docKey, mergedManifest)
                        }
                        mergedNoteManifests++
                    }
                }
                else -> {
                    skippedInvalid++
                }
            }
        }

        libraryRepo.refreshAnnotatedCounts(sidecarRepo)

        return BackupRestoreResult(
            appVersionFromBackup = appVersion,
            addedFolders = mergeResult.addedFolders,
            addedDocuments = mergeResult.addedDocuments,
            updatedDocuments = mergeResult.updatedDocuments,
            mergedSidecarPages = mergedSidecarPages,
            mergedBookmarkFiles = mergedBookmarkFiles,
            mergedNoteManifests = mergedNoteManifests,
            skippedInvalidEntries = skippedInvalid
        )
    }

    private fun stageAndValidateZip(input: InputStream): LinkedHashMap<String, ByteArray> {
        val entries = LinkedHashMap<String, ByteArray>()
        var grandTotalBytes = 0L
        val zis = ZipInputStream(BufferedInputStream(input))
        val chunk = ByteArray(8192)

        while (true) {
            val entry = zis.nextEntry ?: break
            val entryName = entry.name
            if (!isSafeEntryName(entryName)) {
                throw IOException("Güvenli olmayan yedek yolu: $entryName")
            }
            if (entry.isDirectory) {
                zis.closeEntry()
                continue
            }

            val baos = ByteArrayOutputStream()
            var entryBytes = 0L
            while (true) {
                val read = zis.read(chunk)
                if (read <= 0) break
                entryBytes += read
                grandTotalBytes += read
                if (entryBytes > MAX_ENTRY_BYTES || grandTotalBytes > MAX_TOTAL_BYTES) {
                    throw IOException("Yedek boyutu güvenlik sınırını aşıyor.")
                }
                baos.write(chunk, 0, read)
            }
            entries[entryName] = baos.toByteArray()
            zis.closeEntry()
        }
        return entries
    }

    private fun isSafeEntryName(rawName: String?): Boolean {
        if (rawName.isNullOrBlank()) return false
        if (rawName.startsWith("/") || rawName.startsWith("\\")) return false
        if (rawName.contains('\\') || rawName.contains('\u0000')) return false
        val segments = rawName.split('/')
        for (seg in segments) {
            if (seg == ".." || seg == ".") return false
        }
        return true
    }

    private fun mergePageStrokes(
        existing: List<InkStroke>,
        incoming: List<InkStroke>
    ): List<InkStroke> {
        if (existing.isEmpty()) return incoming
        if (incoming.isEmpty()) return existing

        val merged = ArrayList<InkStroke>(existing.size + incoming.size)
        merged.addAll(existing)

        val usedIds = HashSet<Long>(existing.size + incoming.size)
        var maxId = 0L
        for (s in existing) {
            usedIds.add(s.id)
            maxId = max(maxId, s.id)
        }

        var addedAny = false
        for (inc in incoming) {
            if (containsEquivalentStroke(merged, inc)) {
                continue
            }
            val resolvedStroke = if (inc.id !in usedIds) {
                usedIds.add(inc.id)
                maxId = max(maxId, inc.id)
                inc
            } else {
                val freshId = ++maxId
                usedIds.add(freshId)
                cloneStrokeWithId(inc, freshId)
            }
            merged.add(resolvedStroke)
            addedAny = true
        }
        return if (addedAny) merged else existing
    }

    private fun containsEquivalentStroke(list: List<InkStroke>, target: InkStroke): Boolean {
        for (i in list.indices) {
            val s = list[i]
            if (s.startTimeMs == target.startTimeMs &&
                s.pointCount == target.pointCount &&
                s.colorArgb == target.colorArgb &&
                s.penType == target.penType &&
                s.strokeWidthPt == target.strokeWidthPt &&
                s.minX == target.minX &&
                s.minY == target.minY &&
                s.maxX == target.maxX &&
                s.maxY == target.maxY
            ) {
                return true
            }
        }
        return false
    }

    private fun cloneStrokeWithId(stroke: InkStroke, newId: Long): InkStroke {
        val count = stroke.pointCount
        return InkStroke(
            id = newId,
            pageIndex = stroke.pageIndex,
            penType = stroke.penType,
            colorArgb = stroke.colorArgb,
            strokeWidthPt = stroke.strokeWidthPt,
            startTimeMs = stroke.startTimeMs,
            xPoints = stroke.xPoints.copyOf(count),
            yPoints = stroke.yPoints.copyOf(count),
            pressures = stroke.pressures.copyOf(count),
            timestamps = stroke.timestamps.copyOf(count),
            pointCount = count,
            minX = stroke.minX,
            minY = stroke.minY,
            maxX = stroke.maxX,
            maxY = stroke.maxY
        )
    }
}
