package com.cpdf.app.library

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

class LibraryRepositoryTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun folderCreateRenameDeleteAndUnicodePersistenceWorkCleanly() {
        val libDir = tempFolder.newFolder("lib")
        val repo = LibraryRepository(libDir)

        assertNull(repo.createFolder("   "))
        val math = repo.createFolder("Matematik & Çözümler", nowMs = 100L)
        assertNotNull(math)
        val phys = repo.createFolder("Fizik\tÖzel%100", nowMs = 200L)
        assertNotNull(phys)

        assertTrue(repo.renameFolder(math!!.id, "Matematik İleri"))
        assertFalse(repo.renameFolder(math.id, "  "))

        val doc = repo.upsertOpenedDocument(
            uriString = "content://docs/analiz_1.pdf?name=a%20b",
            displayName = "Analiz_I_Öğrenci.pdf",
            pageCount = 320,
            folderId = math.id,
            nowMs = 500L
        )
        assertEquals(math.id, doc.folderId)

        // Reload with fresh repository instance to verify persistence
        val reloaded = LibraryRepository(libDir)
        val snap = reloaded.load()
        assertEquals(2, snap.folders.size)
        assertEquals("Matematik İleri", snap.folders.first { it.id == math.id }.name)
        assertEquals("Fizik\tÖzel%100", snap.folders.first { it.id == phys!!.id }.name)
        assertEquals("Analiz_I_Öğrenci.pdf", snap.documents[0].displayName)
        assertEquals("content://docs/analiz_1.pdf?name=a%20b", snap.documents[0].uriString)

        // Deleting folder moves documents back to root (folderId == null)
        assertTrue(reloaded.deleteFolder(math.id))
        val afterDelete = reloaded.load()
        assertEquals(1, afterDelete.folders.size)
        assertNull(afterDelete.documents[0].folderId)
    }

    @Test
    fun readingProgressAndRelinkMigrateSidecarStrokesCleanly() {
        val libDir = tempFolder.newFolder("lib_relink")
        val sidecarDir = tempFolder.newFolder("sidecar_relink")
        val libRepo = LibraryRepository(libDir)
        val sidecarRepo = InkSidecarRepository(sidecarDir)

        val folder = libRepo.createFolder("Dersler", nowMs = 10L)!!
        val oldUri = "content://provider/old/notlar.pdf"
        val doc = libRepo.upsertOpenedDocument(
            uriString = oldUri,
            displayName = "Notlar.pdf",
            pageCount = 150,
            folderId = folder.id,
            nowMs = 100L
        )

        // Write a stroke onto page 12 under old key
        val buf = InkStrokeBuffer(8)
        buf.begin(1L, 12, PenType.BALLPOINT, 0xFF1D4ED8.toInt(), 2.2f, 50L)
        buf.addPoint(10f, 10f, 1f, 50L, minDistancePt = 0f)
        buf.addPoint(60f, 40f, 1f, 70L, minDistancePt = 0f)
        assertTrue(sidecarRepo.savePage(doc.documentKey, 12, listOf(buf.toImmutableStroke())))

        assertTrue(
            libRepo.updateReadingProgress(
                documentKey = doc.documentKey,
                lastPageIndex = 44,
                pageCount = 150,
                annotatedPageCount = 1,
                touchedInk = true,
                nowMs = 200L
            )
        )

        val newUri = "content://provider/new/notlar_tasindi.pdf"
        val relinked = libRepo.relinkDocumentUri(
            oldDocumentKey = doc.documentKey,
            newUriString = newUri,
            newDisplayName = "Notlar_Tasindi.pdf",
            sidecarRepository = sidecarRepo,
            nowMs = 300L
        )
        assertNotNull(relinked)
        assertEquals(InkSidecarRepository.computeDocumentKey(newUri), relinked!!.documentKey)
        assertEquals(44, relinked.lastPageIndex)
        assertEquals(folder.id, relinked.folderId)
        assertEquals(1, relinked.annotatedPageCount)

        // Old sidecar dir cleared; new sidecar key holds the stroke intact
        assertTrue(sidecarRepo.listSavedPageIndices(doc.documentKey).isEmpty())
        val migratedStrokes = sidecarRepo.loadPage(relinked.documentKey, 12)
        assertEquals(1, migratedStrokes.size)
        assertEquals(60f, migratedStrokes[0].xPoints[1], 0.01f)
    }

    @Test
    fun queryVisibleItemsHandlesRecentLimitFoldersSearchAndSorting() {
        val libDir = tempFolder.newFolder("lib_query")
        val sidecarDir = tempFolder.newFolder("sidecar_query")
        val libRepo = LibraryRepository(libDir)
        val sidecarRepo = InkSidecarRepository(sidecarDir)

        val fBio = libRepo.createFolder("Biyoloji", nowMs = 1L)!!
        val fHist = libRepo.createFolder("Tarih", nowMs = 2L)!!

        val d1 = libRepo.upsertOpenedDocument("content://1", "Zebra.pdf", 10, fBio.id, 1, nowMs = 100L)
        val d2 = libRepo.upsertOpenedDocument("content://2", "Alfa.pdf", 20, fBio.id, 5, nowMs = 200L)
        val d3 = libRepo.upsertOpenedDocument("content://3", "Orta.pdf", 30, fHist.id, 2, nowMs = 300L)
        val d4 = libRepo.upsertOpenedDocument("content://4", "Beta.pdf", 40, null, 0, nowMs = 400L)

        // Root view sorted by RECENT
        val rootRecent = libRepo.queryVisibleItems(null, "", LibrarySortOrder.RECENT)
        val recentHeader = rootRecent.first() as LibraryListItem.SectionHeader
        assertEquals(LibrarySectionKind.RECENT, recentHeader.kind)
        assertEquals(3, recentHeader.count) // capped at 3

        val folderItems = rootRecent.filterIsInstance<LibraryListItem.FolderItem>()
        assertEquals(2, folderItems.size)
        assertEquals(2, folderItems.first { it.folder.id == fBio.id }.documentCount)
        assertEquals(1, folderItems.first { it.folder.id == fHist.id }.documentCount)

        // Sort by NAME_ASC
        val byName = libRepo.queryVisibleItems(null, "", LibrarySortOrder.NAME_ASC)
        val allDocsStartIdx = byName.indexOfFirst {
            it is LibraryListItem.SectionHeader && it.kind == LibrarySectionKind.DOCUMENTS
        }
        val sortedNames = byName.drop(allDocsStartIdx + 1)
            .filterIsInstance<LibraryListItem.DocumentItem>()
            .map { it.document.displayName }
        assertEquals(listOf("Alfa.pdf", "Beta.pdf", "Orta.pdf", "Zebra.pdf"), sortedNames)

        // Sort by ANNOTATED_DESC
        val byAnnotated = libRepo.queryVisibleItems(null, "", LibrarySortOrder.ANNOTATED_DESC)
        val annStartIdx = byAnnotated.indexOfFirst {
            it is LibraryListItem.SectionHeader && it.kind == LibrarySectionKind.DOCUMENTS
        }
        val sortedAnn = byAnnotated.drop(annStartIdx + 1)
            .filterIsInstance<LibraryListItem.DocumentItem>()
            .map { it.document.documentKey }
        assertEquals(listOf(d2.documentKey, d3.documentKey, d1.documentKey, d4.documentKey), sortedAnn)

        // Folder filter
        val inBio = libRepo.queryVisibleItems(fBio.id, "", LibrarySortOrder.NAME_ASC)
            .filterIsInstance<LibraryListItem.DocumentItem>()
            .map { it.document.documentKey }
        assertEquals(listOf(d2.documentKey, d1.documentKey), inBio)

        // Search by folder name returns matching folder + its docs
        val searchBio = libRepo.queryVisibleItems(null, "biyo", LibrarySortOrder.RECENT)
        assertEquals(1, searchBio.filterIsInstance<LibraryListItem.FolderItem>().size)
        assertEquals(2, searchBio.filterIsInstance<LibraryListItem.DocumentItem>().size)

        // refreshAnnotatedCounts syncs to actual sidecar disk files
        val refreshed = libRepo.refreshAnnotatedCounts(sidecarRepo)
        assertTrue(refreshed.documents.all { it.annotatedPageCount == 0 })
    }

    @Test
    fun folderColorPersistenceV1BackwardCompatibilityAndDocumentColorWork() {
        val libDir = tempFolder.newFolder("lib_colors")
        val repo = LibraryRepository(libDir)

        val blueFolder = repo.createFolder("Fizik", color = FolderColor.BLUE, nowMs = 10L)!!
        assertEquals(FolderColor.BLUE, blueFolder.color)
        val doc = repo.upsertOpenedDocument("content://phys/ch1.pdf", "Fizik1.pdf", 25, blueFolder.id, nowMs = 20L)

        // Update name and color together
        assertTrue(repo.updateFolder(blueFolder.id, "Fizik İleri", FolderColor.VIOLET))
        assertTrue(repo.updateFolderColor(blueFolder.id, FolderColor.EMERALD))

        val reloaded = LibraryRepository(libDir).load()
        assertEquals(FolderColor.EMERALD, reloaded.folders.first { it.id == blueFolder.id }.color)

        val visible = LibraryRepository(libDir).queryVisibleItems(null, "", LibrarySortOrder.RECENT)
        val docItems = visible.filterIsInstance<LibraryListItem.DocumentItem>()
            .filter { it.document.documentKey == doc.documentKey }
        assertTrue(docItems.isNotEmpty())
        assertTrue(docItems.all { it.folderName == "Fizik İleri" && it.folderColor == FolderColor.EMERALD })

        // Write a legacy v1.0 4-column TSV folder record and verify default AMBER fallback
        val legacyDir = tempFolder.newFolder("lib_legacy_v1")
        val indexFile = java.io.File(legacyDir, "library_index.v1")
        indexFile.writeText(
            "CPDF_LIB_V1\n" +
                "F\tfld_legacy\tEski Klasör\t123456\n",
            java.nio.charset.StandardCharsets.UTF_8
        )
        val legacySnap = LibraryRepository(legacyDir).load()
        assertEquals(1, legacySnap.folders.size)
        assertEquals("Eski Klasör", legacySnap.folders[0].name)
        assertEquals(FolderColor.AMBER, legacySnap.folders[0].color)
    }
}
