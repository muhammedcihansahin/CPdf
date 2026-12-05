package com.cpdf.app.library

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CoverThumbnailStoreTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun computeThumbnailDimensionsHandlesPortraitLandscapeExtremesAndInvalid() {
        val store = CoverThumbnailStore(tempFolder.newFolder("covers_math"))

        // Portrait A4 (~595 x 842)
        val (pw, ph) = store.computeThumbnailDimensions(595, 842, maxEdgePx = 360)
        assertEquals(360, ph)
        assertEquals(254, pw)

        // Landscape slide (1920 x 1080)
        val (lw, lh) = store.computeThumbnailDimensions(1920, 1080, maxEdgePx = 360)
        assertEquals(360, lw)
        assertEquals(203, lh)

        // Extreme thin banner clamps short edge >= 96
        val (ew, eh) = store.computeThumbnailDimensions(2000, 100, maxEdgePx = 360)
        assertEquals(360, ew)
        assertEquals(96, eh)

        // Invalid page dimensions return safe 3:4 fallback
        assertEquals(256 to 340, store.computeThumbnailDimensions(0, 800))
        assertEquals(256 to 340, store.computeThumbnailDimensions(600, -10))
    }

    @Test
    fun coverMigrationDeletionAndOrphanPruningWorkCleanly() {
        val root = tempFolder.newFolder("covers_disk")
        val store = CoverThumbnailStore(root)

        val kOld = "doc_old/key:1"
        val kNew = "doc_new_key_2"
        val kOrphan = "doc_orphan_3"

        val oldFile = store.fileFor(kOld)
        store.ensureDir()
        oldFile.writeBytes(byteArrayOf(1, 2, 3, 4))
        store.fileFor(kOrphan).writeBytes(byteArrayOf(5, 6, 7))
        val tmpFile = File(root, "stale.jpg.tmp")
        tmpFile.writeBytes(byteArrayOf(9, 9))

        assertTrue(store.hasCover(kOld))
        assertTrue(store.migrateCover(kOld, kNew))
        assertFalse(store.hasCover(kOld))
        assertTrue(store.hasCover(kNew))
        assertEquals(4L, store.fileFor(kNew).length())

        // Same-key migration returns true when present
        assertTrue(store.migrateCover(kNew, kNew))
        // Missing old cover returns false
        assertFalse(store.migrateCover("nonexistent_key", "target_key"))

        // Prune orphans keeps kNew and removes kOrphan + stale.jpg.tmp
        val deleted = store.pruneOrphans(setOf(kNew))
        assertEquals(2, deleted)
        assertTrue(store.hasCover(kNew))
        assertFalse(store.hasCover(kOrphan))
        assertFalse(tmpFile.exists())

        assertTrue(store.deleteCover(kNew))
        assertFalse(store.hasCover(kNew))
    }
}
