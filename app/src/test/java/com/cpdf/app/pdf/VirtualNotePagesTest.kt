package com.cpdf.app.pdf

import com.cpdf.app.ink.InkStrokeBuffer
import com.cpdf.app.model.PenType
import com.cpdf.app.storage.InkSidecarRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VirtualNotePagesTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun insertingAndRemovingVirtualNotesMaintainsSlotsOrderAndMonotonicIds() {
        var manifest = VirtualNoteManifest.EMPTY
        assertEquals(listOf(0, 1, 2), manifest.buildSlots(3).map { it.storagePageId })

        // Insert lined note AFTER PDF page 0 (display index 0) -> lands at display index 1
        val r1 = manifest.insertNote(
            pdfPageCount = 3,
            referenceDisplayIndex = 0,
            position = NoteInsertPosition.AFTER,
            template = NotePageTemplate.LINED,
            widthPt = 595f,
            heightPt = 842f
        )
        manifest = r1.manifest
        assertEquals(1, r1.insertedRecord.noteId)
        assertEquals(VirtualNoteManifest.VIRTUAL_STORAGE_ID_BASE + 1, r1.insertedRecord.storagePageId)
        assertEquals(1, r1.insertedDisplayIndex)

        // Insert grid note BEFORE PDF page 0 (display index 0) -> lands at display index 0 (gap -1)
        val r2 = manifest.insertNote(
            pdfPageCount = 3,
            referenceDisplayIndex = 0,
            position = NoteInsertPosition.BEFORE,
            template = NotePageTemplate.GRID,
            widthPt = 595f,
            heightPt = 842f
        )
        manifest = r2.manifest
        assertEquals(2, r2.insertedRecord.noteId)
        assertEquals(0, r2.insertedDisplayIndex)

        // Slots now: [Note2 (gap -1), Pdf0, Note1 (gap 0), Pdf1, Pdf2]
        val slotsAfterTwo = manifest.buildSlots(3)
        assertEquals(5, slotsAfterTwo.size)
        assertTrue(slotsAfterTwo[0] is PageSlot.NotePage)
        assertEquals(0, (slotsAfterTwo[1] as PageSlot.PdfPage).pdfPageIndex)
        assertEquals(1_000_001, slotsAfterTwo[2].storagePageId)
        assertEquals(1, (slotsAfterTwo[3] as PageSlot.PdfPage).pdfPageIndex)
        assertEquals(2, (slotsAfterTwo[4] as PageSlot.PdfPage).pdfPageIndex)

        // Insert dots note BEFORE Note1 (display index 2) -> goes before Note1 inside gap 0
        val r3 = manifest.insertNote(
            pdfPageCount = 3,
            referenceDisplayIndex = 2,
            position = NoteInsertPosition.BEFORE,
            template = NotePageTemplate.DOTS,
            widthPt = 595f,
            heightPt = 842f
        )
        manifest = r3.manifest
        assertEquals(3, r3.insertedRecord.noteId)
        assertEquals(2, r3.insertedDisplayIndex)
        assertEquals(
            listOf(1_000_002, 0, 1_000_003, 1_000_001, 1, 2),
            manifest.buildSlots(3).map { it.storagePageId }
        )

        // Remove Note3 -> Note1 stays at gap 0 cleanly, nextNoteId remains 4 (monotonic, never reused!)
        val removed = manifest.removeNote(pdfPageCount = 3, noteId = 3)
        assertNotNull(removed)
        manifest = removed!!.manifest
        assertEquals(4, manifest.nextNoteId)
        assertNull(manifest.removeNote(pdfPageCount = 3, noteId = 99))

        val r4 = manifest.insertNote(
            pdfPageCount = 3,
            referenceDisplayIndex = 4, // Pdf2 (last page)
            position = NoteInsertPosition.AFTER,
            template = NotePageTemplate.BLANK,
            widthPt = 612f,
            heightPt = 792f
        )
        manifest = r4.manifest
        assertEquals(4, r4.insertedRecord.noteId)
        assertEquals(
            listOf(1_000_002, 0, 1_000_001, 1, 2, 1_000_004),
            manifest.buildSlots(3).map { it.storagePageId }
        )
        assertTrue(VirtualNoteManifest.isVirtualStorageId(r4.insertedRecord.storagePageId))
        assertFalse(VirtualNoteManifest.isVirtualStorageId(0))
        assertFalse(VirtualNoteManifest.isVirtualStorageId(999_999))
    }

    @Test
    fun manifestSerializationClampingAndTemplateGeometryAreConsistent() {
        var manifest = VirtualNoteManifest.EMPTY
        manifest = manifest.insertNote(10, 0, NoteInsertPosition.BEFORE, NotePageTemplate.LINED, 595f, 842f).manifest
        manifest = manifest.insertNote(10, 9, NoteInsertPosition.AFTER, NotePageTemplate.GRID, 700f, 900f).manifest

        val encoded = VirtualNoteManifest.encode(manifest)
        val decoded = VirtualNoteManifest.decode(encoded)
        assertEquals(manifest, decoded)

        // When a PDF shrinks or changes count, out-of-range gaps safely clamp to end
        val clampedSlots = decoded.buildSlots(pdfPageCount = 2)
        assertEquals(4, clampedSlots.size)
        assertTrue(clampedSlots.first() is PageSlot.NotePage)
        assertTrue(clampedSlots.last() is PageSlot.NotePage)

        // Malformed manifest header returns EMPTY cleanly
        assertEquals(VirtualNoteManifest.EMPTY, VirtualNoteManifest.decode("WRONG_HEADER\nN\t1"))

        // Template geometry helpers produce ascending coordinates inside page bounds
        val linedYs = NoteTemplateGeometry.computeLinedHorizontalYs(842f)
        assertTrue(linedYs.isNotEmpty())
        assertEquals(NoteTemplateGeometry.LINED_TOP_MARGIN_PT, linedYs.first(), 0.01f)
        assertTrue(linedYs.last() <= 842f - 24f + 0.01f)

        val gridXs = NoteTemplateGeometry.computeGridXs(595f)
        val dotYs = NoteTemplateGeometry.computeDotYs(842f)
        assertTrue(gridXs.size > 10 && dotYs.size > 20)
    }

    @Test
    fun sidecarRepositoryPersistsNoteManifestVirtualInkAndRelinkMigration() {
        val sidecarDir = tempFolder.newFolder("sidecars_notes")
        val repo = InkSidecarRepository(sidecarDir)
        val oldKey = "doc_notes_old"
        val newKey = "doc_notes_new"

        assertTrue(repo.loadNoteManifest(oldKey).isEmpty)

        val inserted = VirtualNoteManifest.EMPTY.insertNote(
            pdfPageCount = 4,
            referenceDisplayIndex = 1,
            position = NoteInsertPosition.AFTER,
            template = NotePageTemplate.DOTS,
            widthPt = 595f,
            heightPt = 842f
        )
        assertTrue(repo.saveNoteManifest(oldKey, inserted.manifest))
        assertTrue(repo.getNoteManifestFile(oldKey).isFile)
        assertEquals(inserted.manifest, repo.loadNoteManifest(oldKey))

        // Save ink on virtual note storage ID (1_000_001) + PDF bookmark
        val virtualId = inserted.insertedRecord.storagePageId
        val buf = InkStrokeBuffer(4)
        buf.begin(1L, virtualId, PenType.FOUNTAIN, 0xFF1D4ED8.toInt(), 2.5f, 1000L)
        buf.addPoint(40f, 50f, 0.8f, 1000L, minDistancePt = 0f)
        buf.addPoint(140f, 150f, 0.9f, 1020L, minDistancePt = 0f)
        assertTrue(repo.savePage(oldKey, virtualId, listOf(buf.toImmutableStroke())))
        assertTrue(repo.saveBookmarks(oldKey, setOf(1, virtualId)))

        // Relink migrates note_pages.v1, bookmarks.v1, and page_1000001.cpink
        assertTrue(repo.migrateDocumentSidecars(oldKey, newKey))
        assertFalse(repo.getDocumentDir(oldKey).exists())
        assertEquals(inserted.manifest, repo.loadNoteManifest(newKey))
        assertEquals(setOf(1, virtualId), repo.loadBookmarks(newKey))
        assertEquals(1, repo.loadPage(newKey, virtualId).size)

        // Clearing empty manifest deletes file safely
        assertTrue(repo.saveNoteManifest(newKey, VirtualNoteManifest.EMPTY))
        assertFalse(repo.getNoteManifestFile(newKey).exists())
    }
}
