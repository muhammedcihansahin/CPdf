package com.cpdf.app.storage

import com.cpdf.app.ink.InkStrokeBuffer
import com.cpdf.app.library.FolderColor
import com.cpdf.app.library.LibraryRepository
import com.cpdf.app.model.PenType
import com.cpdf.app.pdf.NoteInsertPosition
import com.cpdf.app.pdf.NotePageTemplate
import com.cpdf.app.pdf.VirtualNoteManifest
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CpinkBackupManagerTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private fun sampleStroke(
        id: Long,
        pageId: Int,
        colorArgb: Int,
        startTimeMs: Long,
        offsetX: Float
    ): com.cpdf.app.ink.InkStroke {
        val buf = InkStrokeBuffer(4)
        buf.begin(id, pageId, PenType.BALLPOINT, colorArgb, 2.4f, startTimeMs)
        buf.addPoint(10f + offsetX, 20f, 1f, startTimeMs, minDistancePt = 0f)
        buf.addPoint(60f + offsetX, 80f, 1f, startTimeMs + 25L, minDistancePt = 0f)
        return buf.toImmutableStroke()
    }

    @Test
    fun exportAndCleanRestoreRoundTripPreservesFoldersColorsBookmarksNotesAndInk() {
        val srcLib = LibraryRepository(tempFolder.newFolder("src_lib"))
        val srcSidecar = InkSidecarRepository(tempFolder.newFolder("src_sidecar"))

        val folder = srcLib.createFolder("Geometri", color = FolderColor.VIOLET, nowMs = 100L)!!
        val docUri = "content://docs/geometri_1.pdf"
        val doc = srcLib.upsertOpenedDocument(
            uriString = docUri,
            displayName = "Geometri_1.pdf",
            pageCount = 12,
            folderId = folder.id,
            nowMs = 200L
        )
        srcLib.updateReadingProgress(doc.documentKey, lastPageIndex = 4, pageCount = 12, annotatedPageCount = 2, touchedInk = true, nowMs = 250L)

        val insertedNote = VirtualNoteManifest.EMPTY.insertNote(
            pdfPageCount = 12,
            referenceDisplayIndex = 4,
            position = NoteInsertPosition.AFTER,
            template = NotePageTemplate.GRID,
            widthPt = 595f,
            heightPt = 842f
        )
        assertTrue(srcSidecar.saveNoteManifest(doc.documentKey, insertedNote.manifest))
        val virtualPageId = insertedNote.insertedRecord.storagePageId

        assertTrue(
            srcSidecar.savePage(
                doc.documentKey,
                0,
                listOf(sampleStroke(1L, 0, 0xFF0F172A.toInt(), 500L, 0f))
            )
        )
        assertTrue(
            srcSidecar.savePage(
                doc.documentKey,
                virtualPageId,
                listOf(sampleStroke(2L, virtualPageId, 0xFFDC2626.toInt(), 600L, 15f))
            )
        )
        assertTrue(srcSidecar.saveBookmarks(doc.documentKey, setOf(0, 4, virtualPageId)))

        val backupOut = ByteArrayOutputStream()
        val exportResult = CpinkBackupManager.exportBackup(
            libraryRepo = srcLib,
            sidecarRepo = srcSidecar,
            out = backupOut,
            appVersion = "1.1",
            nowMs = 1_700_000_000_000L
        )
        assertEquals(1, exportResult.folderCount)
        assertEquals(1, exportResult.documentCount)
        assertEquals(4, exportResult.sidecarFileCount) // page_0, page_1000001, bookmarks, note_pages
        assertTrue(exportResult.totalBytesWritten > 100L)

        // Restore into empty target storage
        val dstLib = LibraryRepository(tempFolder.newFolder("dst_lib"))
        val dstSidecar = InkSidecarRepository(tempFolder.newFolder("dst_sidecar"))
        val restoreResult = CpinkBackupManager.importBackup(
            libraryRepo = dstLib,
            sidecarRepo = dstSidecar,
            input = ByteArrayInputStream(backupOut.toByteArray())
        )
        assertEquals("1.1", restoreResult.appVersionFromBackup)
        assertEquals(1, restoreResult.addedFolders)
        assertEquals(1, restoreResult.addedDocuments)
        assertEquals(2, restoreResult.mergedSidecarPages)
        assertEquals(1, restoreResult.mergedBookmarkFiles)
        assertEquals(1, restoreResult.mergedNoteManifests)
        assertEquals(0, restoreResult.skippedInvalidEntries)

        val restoredSnap = dstLib.load()
        assertEquals(1, restoredSnap.folders.size)
        assertEquals("Geometri", restoredSnap.folders[0].name)
        assertEquals(FolderColor.VIOLET, restoredSnap.folders[0].color)
        assertEquals(1, restoredSnap.documents.size)
        assertEquals(folder.id, restoredSnap.documents[0].folderId)
        assertEquals(2, restoredSnap.documents[0].annotatedPageCount)

        assertEquals(setOf(0, 4, virtualPageId), dstSidecar.loadBookmarks(doc.documentKey))
        assertEquals(insertedNote.manifest, dstSidecar.loadNoteManifest(doc.documentKey))
        assertEquals(1, dstSidecar.loadPage(doc.documentKey, 0).size)
        assertEquals(0xFFDC2626.toInt(), dstSidecar.loadPage(doc.documentKey, virtualPageId)[0].colorArgb)
    }

    @Test
    fun mergeImportPreservesExistingLocalStrokesAndIsIdempotentOnReimport() {
        val srcLib = LibraryRepository(tempFolder.newFolder("src_merge_lib"))
        val srcSidecar = InkSidecarRepository(tempFolder.newFolder("src_merge_sidecar"))
        val docUri = "content://docs/shared.pdf"
        val doc = srcLib.upsertOpenedDocument(docUri, "Shared.pdf", 8, nowMs = 300L)
        srcLib.createFolder("ortak", color = FolderColor.BLUE, nowMs = 100L)
        val backupStroke = sampleStroke(id = 1L, pageId = 2, colorArgb = 0xFF1D4ED8.toInt(), startTimeMs = 2000L, offsetX = 50f)
        assertTrue(srcSidecar.savePage(doc.documentKey, 2, listOf(backupStroke)))

        val baos = ByteArrayOutputStream()
        CpinkBackupManager.exportBackup(srcLib, srcSidecar, baos, appVersion = "1.1")
        val backupBytes = baos.toByteArray()

        // Pre-populate target with a case-matching folder and a DIFFERENT local stroke that ALSO has id == 1
        val dstLib = LibraryRepository(tempFolder.newFolder("dst_merge_lib"))
        val dstSidecar = InkSidecarRepository(tempFolder.newFolder("dst_merge_sidecar"))
        dstLib.createFolder("Ortak", color = FolderColor.EMERALD, nowMs = 50L)
        val localStroke = sampleStroke(id = 1L, pageId = 2, colorArgb = 0xFF0F172A.toInt(), startTimeMs = 1000L, offsetX = 0f)
        assertTrue(dstSidecar.savePage(doc.documentKey, 2, listOf(localStroke)))

        val firstImport = CpinkBackupManager.importBackup(dstLib, dstSidecar, ByteArrayInputStream(backupBytes))
        assertEquals(0, firstImport.addedFolders) // matched "Ortak" case-insensitively
        assertEquals(1, firstImport.addedDocuments)

        val mergedAfterFirst = dstSidecar.loadPage(doc.documentKey, 2)
        assertEquals(2, mergedAfterFirst.size)
        assertEquals(1L, mergedAfterFirst[0].id)
        assertEquals(2L, mergedAfterFirst[1].id) // colliding id remapped cleanly!

        // Re-importing same backup must be completely idempotent (no duplicate strokes or folders)
        val secondImport = CpinkBackupManager.importBackup(dstLib, dstSidecar, ByteArrayInputStream(backupBytes))
        assertEquals(0, secondImport.addedFolders)
        assertEquals(0, secondImport.addedDocuments)
        assertEquals(0, secondImport.updatedDocuments)
        assertEquals(2, dstSidecar.loadPage(doc.documentKey, 2).size)
        assertEquals(1, dstLib.load().folders.size)
        assertEquals(FolderColor.EMERALD, dstLib.load().folders[0].color)
    }

    @Test
    fun corruptedHeaderAndZipSlipEntriesAreRejectedWithoutTouchingLocalData() {
        val dstLib = LibraryRepository(tempFolder.newFolder("sec_lib"))
        val dstSidecar = InkSidecarRepository(tempFolder.newFolder("sec_sidecar"))
        dstLib.createFolder("Mevcut", color = FolderColor.AMBER, nowMs = 10L)

        // 1. Wrong manifest header
        val badHeaderZip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.v1"))
                zos.write("NOT_A_CPDF_BACKUP\n".toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
        }.toByteArray()

        var threwBadHeader = false
        try {
            CpinkBackupManager.importBackup(dstLib, dstSidecar, ByteArrayInputStream(badHeaderZip))
        } catch (_: IOException) {
            threwBadHeader = true
        }
        assertTrue(threwBadHeader)

        // 2. ZIP Slip path traversal
        val zipSlipBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.v1"))
                zos.write("CPDF_BACKUP_V1\nAPP_VERSION=1.1\n".toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("../../etc/passwd"))
                zos.write("bad".toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
        }.toByteArray()

        var threwZipSlip = false
        try {
            CpinkBackupManager.importBackup(dstLib, dstSidecar, ByteArrayInputStream(zipSlipBytes))
        } catch (_: IOException) {
            threwZipSlip = true
        }
        assertTrue(threwZipSlip)

        // Existing local folder untouched
        val snap = dstLib.load()
        assertEquals(1, snap.folders.size)
        assertEquals("Mevcut", snap.folders[0].name)
    }
}
