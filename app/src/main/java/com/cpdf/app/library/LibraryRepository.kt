package com.cpdf.app.library

import com.cpdf.app.storage.InkSidecarRepository
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlin.math.max

class LibraryRepository(private val rootDir: File) {

    private val indexFile = File(rootDir, INDEX_FILE_NAME)
    private val ioLock = Any()

    fun load(): LibrarySnapshot {
        synchronized(ioLock) {
            return loadInternal()
        }
    }

    fun getDocument(documentKey: String): LibraryDocument? {
        synchronized(ioLock) {
            val snap = loadInternal()
            return snap.documents.firstOrNull { it.documentKey == documentKey }
        }
    }

    fun createFolder(
        name: String,
        color: FolderColor = FolderColor.AMBER,
        nowMs: Long = System.currentTimeMillis()
    ): LibraryFolder? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        synchronized(ioLock) {
            val snap = loadInternal()
            val folders = snap.folders.toMutableList()
            val created = LibraryFolder(
                id = "fld_${UUID.randomUUID().toString().replace("-", "").take(8)}",
                name = trimmed,
                createdAtMs = nowMs,
                color = color
            )
            folders.add(created)
            saveInternal(LibrarySnapshot(folders, snap.documents))
            return created
        }
    }

    fun renameFolder(folderId: String, newName: String): Boolean {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return false
        synchronized(ioLock) {
            val snap = loadInternal()
            val idx = snap.folders.indexOfFirst { it.id == folderId }
            if (idx < 0) return false
            val folders = snap.folders.toMutableList()
            folders[idx] = folders[idx].copy(name = trimmed)
            saveInternal(LibrarySnapshot(folders, snap.documents))
            return true
        }
    }

    fun updateFolder(folderId: String, newName: String, newColor: FolderColor): Boolean {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return false
        synchronized(ioLock) {
            val snap = loadInternal()
            val idx = snap.folders.indexOfFirst { it.id == folderId }
            if (idx < 0) return false
            val folders = snap.folders.toMutableList()
            folders[idx] = folders[idx].copy(name = trimmed, color = newColor)
            saveInternal(LibrarySnapshot(folders, snap.documents))
            return true
        }
    }

    fun updateFolderColor(folderId: String, newColor: FolderColor): Boolean {
        synchronized(ioLock) {
            val snap = loadInternal()
            val idx = snap.folders.indexOfFirst { it.id == folderId }
            if (idx < 0) return false
            val folders = snap.folders.toMutableList()
            folders[idx] = folders[idx].copy(color = newColor)
            saveInternal(LibrarySnapshot(folders, snap.documents))
            return true
        }
    }

    fun deleteFolder(folderId: String): Boolean {
        synchronized(ioLock) {
            val snap = loadInternal()
            val folders = snap.folders.toMutableList()
            val removed = folders.removeAll { it.id == folderId }
            if (!removed) return false
            val docs = snap.documents.map { doc ->
                if (doc.folderId == folderId) doc.copy(folderId = null) else doc
            }
            saveInternal(LibrarySnapshot(folders, docs))
            return true
        }
    }

    fun upsertOpenedDocument(
        uriString: String,
        displayName: String,
        pageCount: Int = 0,
        folderId: String? = null,
        annotatedPageCount: Int? = null,
        nowMs: Long = System.currentTimeMillis()
    ): LibraryDocument {
        synchronized(ioLock) {
            val snap = loadInternal()
            val docKey = InkSidecarRepository.computeDocumentKey(uriString)
            val safeName = displayName.trim().ifEmpty { "document.pdf" }
            val docs = snap.documents.toMutableList()
            val existingIdx = docs.indexOfFirst { it.documentKey == docKey }

            val validFolderId = if (folderId != null && snap.folders.any { it.id == folderId }) {
                folderId
            } else {
                null
            }

            val result = if (existingIdx >= 0) {
                val existing = docs[existingIdx]
                val resolvedPages = if (pageCount > 0) pageCount else existing.pageCount
                val resolvedLastPage = if (resolvedPages > 0) {
                    existing.lastPageIndex.coerceIn(0, resolvedPages - 1)
                } else {
                    existing.lastPageIndex.coerceAtLeast(0)
                }
                val resolvedAnnotated = annotatedPageCount?.coerceAtLeast(0) ?: existing.annotatedPageCount
                val resolvedFolder = validFolderId ?: existing.folderId
                val updated = existing.copy(
                    uriString = uriString,
                    displayName = safeName,
                    folderId = resolvedFolder,
                    pageCount = resolvedPages,
                    lastPageIndex = resolvedLastPage,
                    annotatedPageCount = resolvedAnnotated,
                    lastOpenedAtMs = nowMs
                )
                docs[existingIdx] = updated
                updated
            } else {
                val created = LibraryDocument(
                    documentKey = docKey,
                    uriString = uriString,
                    displayName = safeName,
                    folderId = validFolderId,
                    pageCount = pageCount.coerceAtLeast(0),
                    lastPageIndex = 0,
                    annotatedPageCount = (annotatedPageCount ?: 0).coerceAtLeast(0),
                    lastOpenedAtMs = nowMs,
                    lastModifiedAtMs = nowMs
                )
                docs.add(created)
                created
            }

            saveInternal(LibrarySnapshot(snap.folders, docs))
            return result
        }
    }

    fun updateReadingProgress(
        documentKey: String,
        lastPageIndex: Int,
        pageCount: Int,
        annotatedPageCount: Int,
        touchedInk: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        synchronized(ioLock) {
            val snap = loadInternal()
            val idx = snap.documents.indexOfFirst { it.documentKey == documentKey }
            if (idx < 0) return false
            val existing = snap.documents[idx]
            val resolvedPages = if (pageCount > 0) pageCount else existing.pageCount
            val clampedLastPage = if (resolvedPages > 0) {
                lastPageIndex.coerceIn(0, resolvedPages - 1)
            } else {
                lastPageIndex.coerceAtLeast(0)
            }
            val updated = existing.copy(
                pageCount = resolvedPages,
                lastPageIndex = clampedLastPage,
                annotatedPageCount = annotatedPageCount.coerceAtLeast(0),
                lastModifiedAtMs = if (touchedInk) max(existing.lastModifiedAtMs, nowMs) else existing.lastModifiedAtMs
            )
            val docs = snap.documents.toMutableList()
            docs[idx] = updated
            saveInternal(LibrarySnapshot(snap.folders, docs))
            return true
        }
    }

    fun moveDocumentToFolder(documentKey: String, targetFolderId: String?): Boolean {
        synchronized(ioLock) {
            val snap = loadInternal()
            if (targetFolderId != null && snap.folders.none { it.id == targetFolderId }) {
                return false
            }
            val idx = snap.documents.indexOfFirst { it.documentKey == documentKey }
            if (idx < 0) return false
            val docs = snap.documents.toMutableList()
            docs[idx] = docs[idx].copy(folderId = targetFolderId)
            saveInternal(LibrarySnapshot(snap.folders, docs))
            return true
        }
    }

    fun relinkDocumentUri(
        oldDocumentKey: String,
        newUriString: String,
        newDisplayName: String,
        sidecarRepository: InkSidecarRepository? = null,
        nowMs: Long = System.currentTimeMillis()
    ): LibraryDocument? {
        synchronized(ioLock) {
            val snap = loadInternal()
            val oldIdx = snap.documents.indexOfFirst { it.documentKey == oldDocumentKey }
            if (oldIdx < 0) return null

            val newKey = InkSidecarRepository.computeDocumentKey(newUriString)
            sidecarRepository?.migrateDocumentSidecars(oldDocumentKey, newKey)

            val oldDoc = snap.documents[oldIdx]
            val migratedCount = sidecarRepository?.getAnnotatedPageCount(newKey) ?: oldDoc.annotatedPageCount
            val safeName = newDisplayName.trim().ifEmpty { oldDoc.displayName }

            val docs = snap.documents.toMutableList()
            val duplicateIdx = if (newKey != oldDocumentKey) {
                docs.indexOfFirst { it.documentKey == newKey }
            } else {
                -1
            }

            val relinked = oldDoc.copy(
                documentKey = newKey,
                uriString = newUriString,
                displayName = safeName,
                annotatedPageCount = migratedCount,
                lastOpenedAtMs = nowMs
            )

            if (duplicateIdx >= 0) {
                // Remove old entry and replace duplicate keeping preserved folder/progress
                val existingDup = docs[duplicateIdx]
                val merged = relinked.copy(
                    folderId = relinked.folderId ?: existingDup.folderId,
                    pageCount = max(relinked.pageCount, existingDup.pageCount),
                    lastPageIndex = if (relinked.lastPageIndex > 0) relinked.lastPageIndex else existingDup.lastPageIndex,
                    annotatedPageCount = max(relinked.annotatedPageCount, existingDup.annotatedPageCount)
                )
                docs[duplicateIdx] = merged
                docs.removeAt(oldIdx)
                saveInternal(LibrarySnapshot(snap.folders, docs))
                return merged
            } else {
                docs[oldIdx] = relinked
                saveInternal(LibrarySnapshot(snap.folders, docs))
                return relinked
            }
        }
    }

    fun removeDocument(documentKey: String): Boolean {
        synchronized(ioLock) {
            val snap = loadInternal()
            val docs = snap.documents.toMutableList()
            val removed = docs.removeAll { it.documentKey == documentKey }
            if (!removed) return false
            saveInternal(LibrarySnapshot(snap.folders, docs))
            return true
        }
    }

    fun refreshAnnotatedCounts(sidecarRepository: InkSidecarRepository): LibrarySnapshot {
        synchronized(ioLock) {
            val snap = loadInternal()
            var changed = false
            val updatedDocs = snap.documents.map { doc ->
                val actualCount = sidecarRepository.getAnnotatedPageCount(doc.documentKey)
                if (actualCount != doc.annotatedPageCount) {
                    changed = true
                    doc.copy(annotatedPageCount = actualCount)
                } else {
                    doc
                }
            }
            val result = LibrarySnapshot(snap.folders, updatedDocs)
            if (changed) {
                saveInternal(result)
            }
            return result
        }
    }

    data class LibraryMergeResult(
        val addedFolders: Int,
        val addedDocuments: Int,
        val updatedDocuments: Int
    )

    fun mergeSnapshot(incoming: LibrarySnapshot): LibraryMergeResult {
        synchronized(ioLock) {
            val current = loadInternal()
            val mergedFolders = current.folders.toMutableList()
            val existingFolderIds = HashSet<String>(mergedFolders.size)
            val existingFolderNamesLower = HashMap<String, String>(mergedFolders.size)
            for (folder in mergedFolders) {
                existingFolderIds.add(folder.id)
                existingFolderNamesLower[folder.name.trim().lowercase()] = folder.id
            }

            val folderIdMap = HashMap<String, String>(incoming.folders.size)
            var addedFolders = 0
            for (incFolder in incoming.folders) {
                if (incFolder.id in existingFolderIds) {
                    folderIdMap[incFolder.id] = incFolder.id
                    continue
                }
                val matchByNameId = existingFolderNamesLower[incFolder.name.trim().lowercase()]
                if (matchByNameId != null) {
                    folderIdMap[incFolder.id] = matchByNameId
                    continue
                }
                mergedFolders.add(incFolder)
                existingFolderIds.add(incFolder.id)
                existingFolderNamesLower[incFolder.name.trim().lowercase()] = incFolder.id
                folderIdMap[incFolder.id] = incFolder.id
                addedFolders++
            }

            val mergedDocs = current.documents.toMutableList()
            val docIndexByKey = HashMap<String, Int>(mergedDocs.size)
            for (i in mergedDocs.indices) {
                docIndexByKey[mergedDocs[i].documentKey] = i
            }

            var addedDocuments = 0
            var updatedDocuments = 0
            for (incDoc in incoming.documents) {
                val rawTargetFolder = incDoc.folderId?.let { folderIdMap[it] ?: it }
                val safeIncomingFolder = rawTargetFolder?.takeIf { it in existingFolderIds }
                val existingIdx = docIndexByKey[incDoc.documentKey]
                if (existingIdx == null) {
                    val inserted = incDoc.copy(folderId = safeIncomingFolder)
                    docIndexByKey[inserted.documentKey] = mergedDocs.size
                    mergedDocs.add(inserted)
                    addedDocuments++
                } else {
                    val existing = mergedDocs[existingIdx]
                    val resolvedFolder = existing.folderId?.takeIf { it in existingFolderIds }
                        ?: safeIncomingFolder
                    val resolvedPages = max(existing.pageCount, incDoc.pageCount)
                    val rawLastPage = if (incDoc.lastOpenedAtMs > existing.lastOpenedAtMs) {
                        incDoc.lastPageIndex
                    } else {
                        existing.lastPageIndex
                    }
                    val resolvedLastPage = if (resolvedPages > 0) {
                        rawLastPage.coerceIn(0, resolvedPages - 1)
                    } else {
                        rawLastPage.coerceAtLeast(0)
                    }
                    val mergedDoc = existing.copy(
                        displayName = existing.displayName.ifBlank { incDoc.displayName },
                        folderId = resolvedFolder,
                        pageCount = resolvedPages,
                        lastPageIndex = resolvedLastPage,
                        annotatedPageCount = max(existing.annotatedPageCount, incDoc.annotatedPageCount),
                        lastOpenedAtMs = max(existing.lastOpenedAtMs, incDoc.lastOpenedAtMs),
                        lastModifiedAtMs = max(existing.lastModifiedAtMs, incDoc.lastModifiedAtMs)
                    )
                    if (mergedDoc != existing) {
                        mergedDocs[existingIdx] = mergedDoc
                        updatedDocuments++
                    }
                }
            }

            if (addedFolders > 0 || addedDocuments > 0 || updatedDocuments > 0) {
                saveInternal(LibrarySnapshot(mergedFolders, mergedDocs))
            }
            return LibraryMergeResult(
                addedFolders = addedFolders,
                addedDocuments = addedDocuments,
                updatedDocuments = updatedDocuments
            )
        }
    }

    fun exportSnapshotText(): String {
        return serializeSnapshot(load())
    }

    fun queryVisibleItems(
        currentFolderId: String?,
        searchQuery: String,
        sortOrder: LibrarySortOrder
    ): List<LibraryListItem> {
        val snap = load()
        val foldersById = HashMap<String, LibraryFolder>(snap.folders.size)
        val docCountsByFolder = HashMap<String, Int>(snap.folders.size)
        for (folder in snap.folders) {
            foldersById[folder.id] = folder
        }
        for (doc in snap.documents) {
            val fid = doc.folderId ?: continue
            docCountsByFolder[fid] = (docCountsByFolder[fid] ?: 0) + 1
        }

        val comparator = comparatorFor(sortOrder)
        val trimmedQuery = searchQuery.trim()
        val items = ArrayList<LibraryListItem>()

        if (trimmedQuery.isNotEmpty()) {
            val lowerQ = trimmedQuery.lowercase()
            val matchingFolders = snap.folders
                .filter { it.name.lowercase().contains(lowerQ) }
                .sortedBy { it.name.lowercase() }
            if (matchingFolders.isNotEmpty()) {
                items.add(LibraryListItem.SectionHeader(LibrarySectionKind.FOLDERS, matchingFolders.size))
                for (folder in matchingFolders) {
                    items.add(LibraryListItem.FolderItem(folder, docCountsByFolder[folder.id] ?: 0))
                }
            }

            val matchingDocs = snap.documents
                .filter { doc ->
                    val folderName = doc.folderId?.let { foldersById[it]?.name }
                    doc.displayName.lowercase().contains(lowerQ) ||
                        (folderName != null && folderName.lowercase().contains(lowerQ))
                }
                .sortedWith(comparator)
            if (matchingDocs.isNotEmpty()) {
                items.add(LibraryListItem.SectionHeader(LibrarySectionKind.DOCUMENTS, matchingDocs.size))
                for (doc in matchingDocs) {
                    val folder = doc.folderId?.let { foldersById[it] }
                    items.add(LibraryListItem.DocumentItem(doc, folder?.name, folder?.color))
                }
            }
            return items
        }

        if (currentFolderId != null) {
            val folder = foldersById[currentFolderId]
            val folderDocs = snap.documents
                .filter { it.folderId == currentFolderId }
                .sortedWith(comparator)
            if (folderDocs.isNotEmpty()) {
                items.add(LibraryListItem.SectionHeader(LibrarySectionKind.DOCUMENTS, folderDocs.size))
                for (doc in folderDocs) {
                    items.add(LibraryListItem.DocumentItem(doc, folder?.name, folder?.color))
                }
            }
            return items
        }

        // Root view: Recent (top 3), Folders, All Documents
        if (snap.documents.isNotEmpty()) {
            val recentDocs = snap.documents
                .sortedWith(comparatorFor(LibrarySortOrder.RECENT))
                .take(RECENT_SECTION_LIMIT)
            items.add(LibraryListItem.SectionHeader(LibrarySectionKind.RECENT, recentDocs.size))
            for (doc in recentDocs) {
                val folder = doc.folderId?.let { foldersById[it] }
                items.add(LibraryListItem.DocumentItem(doc, folder?.name, folder?.color))
            }
        }

        if (snap.folders.isNotEmpty()) {
            val sortedFolders = snap.folders.sortedBy { it.name.lowercase() }
            items.add(LibraryListItem.SectionHeader(LibrarySectionKind.FOLDERS, sortedFolders.size))
            for (folder in sortedFolders) {
                items.add(LibraryListItem.FolderItem(folder, docCountsByFolder[folder.id] ?: 0))
            }
        }

        if (snap.documents.isNotEmpty()) {
            val sortedDocs = snap.documents.sortedWith(comparator)
            items.add(LibraryListItem.SectionHeader(LibrarySectionKind.DOCUMENTS, sortedDocs.size))
            for (doc in sortedDocs) {
                val folder = doc.folderId?.let { foldersById[it] }
                items.add(LibraryListItem.DocumentItem(doc, folder?.name, folder?.color))
            }
        }

        return items
    }

    private fun comparatorFor(sortOrder: LibrarySortOrder): Comparator<LibraryDocument> {
        return when (sortOrder) {
            LibrarySortOrder.RECENT -> compareByDescending<LibraryDocument> { it.lastOpenedAtMs }
                .thenBy { it.displayName.lowercase() }
            LibrarySortOrder.NAME_ASC -> compareBy<LibraryDocument> { it.displayName.lowercase() }
                .thenByDescending { it.lastOpenedAtMs }
            LibrarySortOrder.ANNOTATED_DESC -> compareByDescending<LibraryDocument> { it.annotatedPageCount }
                .thenByDescending { it.lastOpenedAtMs }
        }
    }

    private fun loadInternal(): LibrarySnapshot {
        if (!indexFile.isFile) {
            return LibrarySnapshot(emptyList(), emptyList())
        }
        return try {
            parseSnapshot(indexFile.readText(StandardCharsets.UTF_8))
        } catch (_: IOException) {
            LibrarySnapshot(emptyList(), emptyList())
        }
    }

    private fun saveInternal(snapshot: LibrarySnapshot) {
        if (!rootDir.exists() && !rootDir.mkdirs()) {
            return
        }
        val content = serializeSnapshot(snapshot)

        val tmpFile = File(rootDir, "$INDEX_FILE_NAME.tmp")
        try {
            FileOutputStream(tmpFile).use { fos ->
                fos.write(content.toByteArray(StandardCharsets.UTF_8))
                fos.flush()
            }
            if (indexFile.exists() && !indexFile.delete()) {
                if (!tmpFile.renameTo(indexFile)) {
                    tmpFile.delete()
                }
                return
            }
            if (!tmpFile.renameTo(indexFile)) {
                tmpFile.delete()
            }
        } catch (_: IOException) {
            tmpFile.delete()
        }
    }

    companion object {
        const val LIBRARY_DIR_NAME = "library"
        const val INDEX_FILE_NAME = "library_index.v1"
        private const val FORMAT_HEADER = "CPDF_LIB_V1"
        private const val RECORD_FOLDER = "F"
        private const val RECORD_DOCUMENT = "D"
        private const val RECENT_SECTION_LIMIT = 3

        fun parseSnapshot(rawContent: String): LibrarySnapshot {
            val lines = rawContent.lineSequence().toList()
            if (lines.isEmpty() || lines[0].trimEnd('\r') != FORMAT_HEADER) {
                return LibrarySnapshot(emptyList(), emptyList())
            }
            val folders = ArrayList<LibraryFolder>()
            val docs = ArrayList<LibraryDocument>()
            for (i in 1 until lines.size) {
                val line = lines[i].trimEnd('\r')
                if (line.isBlank()) continue
                val parts = line.split('\t')
                when (parts.firstOrNull()) {
                    RECORD_FOLDER -> if (parts.size >= 4) {
                        val id = unescapeField(parts[1])
                        val name = unescapeField(parts[2])
                        val createdAt = parts[3].toLongOrNull() ?: 0L
                        val color = if (parts.size >= 5) {
                            FolderColor.fromKey(unescapeField(parts[4]))
                        } else {
                            FolderColor.AMBER
                        }
                        if (id.isNotEmpty() && name.isNotEmpty()) {
                            folders.add(LibraryFolder(id, name, createdAt, color))
                        }
                    }
                    RECORD_DOCUMENT -> if (parts.size >= 10) {
                        val key = unescapeField(parts[1])
                        val uri = unescapeField(parts[2])
                        val name = unescapeField(parts[3])
                        val folderId = unescapeField(parts[4]).takeIf { it.isNotEmpty() }
                        val pageCount = parts[5].toIntOrNull() ?: 0
                        val lastPage = parts[6].toIntOrNull() ?: 0
                        val annotated = parts[7].toIntOrNull() ?: 0
                        val lastOpened = parts[8].toLongOrNull() ?: 0L
                        val lastModified = parts[9].toLongOrNull() ?: 0L
                        if (key.isNotEmpty() && uri.isNotEmpty()) {
                            docs.add(
                                LibraryDocument(
                                    documentKey = key,
                                    uriString = uri,
                                    displayName = name.ifEmpty { "document.pdf" },
                                    folderId = folderId,
                                    pageCount = pageCount.coerceAtLeast(0),
                                    lastPageIndex = lastPage.coerceAtLeast(0),
                                    annotatedPageCount = annotated.coerceAtLeast(0),
                                    lastOpenedAtMs = lastOpened,
                                    lastModifiedAtMs = lastModified
                                )
                            )
                        }
                    }
                }
            }
            return LibrarySnapshot(folders, docs)
        }

        fun serializeSnapshot(snapshot: LibrarySnapshot): String {
            val sb = StringBuilder(512)
            sb.append(FORMAT_HEADER).append('\n')
            for (folder in snapshot.folders) {
                sb.append(RECORD_FOLDER).append('\t')
                    .append(escapeField(folder.id)).append('\t')
                    .append(escapeField(folder.name)).append('\t')
                    .append(folder.createdAtMs).append('\t')
                    .append(escapeField(folder.color.key)).append('\n')
            }
            for (doc in snapshot.documents) {
                sb.append(RECORD_DOCUMENT).append('\t')
                    .append(escapeField(doc.documentKey)).append('\t')
                    .append(escapeField(doc.uriString)).append('\t')
                    .append(escapeField(doc.displayName)).append('\t')
                    .append(escapeField(doc.folderId.orEmpty())).append('\t')
                    .append(doc.pageCount).append('\t')
                    .append(doc.lastPageIndex).append('\t')
                    .append(doc.annotatedPageCount).append('\t')
                    .append(doc.lastOpenedAtMs).append('\t')
                    .append(doc.lastModifiedAtMs).append('\n')
            }
            return sb.toString()
        }

        private fun escapeField(raw: String): String {
            if (raw.isEmpty()) return ""
            val sb = StringBuilder(raw.length)
            for (ch in raw) {
                when (ch) {
                    '%' -> sb.append("%25")
                    '\t' -> sb.append("%09")
                    '\n' -> sb.append("%0A")
                    '\r' -> sb.append("%0D")
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        private fun unescapeField(encoded: String): String {
            if (!encoded.contains('%')) return encoded
            val sb = StringBuilder(encoded.length)
            var i = 0
            while (i < encoded.length) {
                val ch = encoded[i]
                if (ch == '%' && i + 2 < encoded.length) {
                    val code = encoded.substring(i + 1, i + 3)
                    when (code) {
                        "25" -> {
                            sb.append('%')
                            i += 3
                            continue
                        }
                        "09" -> {
                            sb.append('\t')
                            i += 3
                            continue
                        }
                        "0A" -> {
                            sb.append('\n')
                            i += 3
                            continue
                        }
                        "0D" -> {
                            sb.append('\r')
                            i += 3
                            continue
                        }
                    }
                }
                sb.append(ch)
                i++
            }
            return sb.toString()
        }
    }
}
