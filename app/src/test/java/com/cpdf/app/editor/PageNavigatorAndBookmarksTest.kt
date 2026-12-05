package com.cpdf.app.editor

import com.cpdf.app.ink.InkStrokeBuffer
import com.cpdf.app.model.PenType
import com.cpdf.app.storage.InkSidecarRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PageNavigatorAndBookmarksTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun bookmarkPersistenceToggleCleanupAndRelinkMigrationWorkCleanly() {
        val sidecarDir = tempFolder.newFolder("sidecars_bm")
        val repo = InkSidecarRepository(sidecarDir)

        val oldKey = "doc_old_bm_key"
        val newKey = "doc_new_bm_key"

        assertTrue(repo.loadBookmarks(oldKey).isEmpty())

        // Toggle adds bookmarks sorted, without affecting annotated page count
        val afterFirst = repo.toggleBookmark(oldKey, 14)
        val afterSecond = repo.toggleBookmark(oldKey, 2)
        val afterThird = repo.toggleBookmark(oldKey, 9)
        assertEquals(setOf(14), afterFirst)
        assertEquals(listOf(2, 14), afterSecond.toList())
        assertEquals(listOf(2, 9, 14), afterThird.toList())
        assertEquals(0, repo.getAnnotatedPageCount(oldKey))
        assertTrue(repo.getBookmarksFile(oldKey).isFile)

        // Add a stroke sidecar on page 5 and migrate to newKey
        val buf = InkStrokeBuffer(4)
        buf.begin(1L, 5, PenType.BALLPOINT, 0xFF000000.toInt(), 2f, 100L)
        buf.addPoint(10f, 10f, 1f, 100L, minDistancePt = 0f)
        buf.addPoint(30f, 30f, 1f, 120L, minDistancePt = 0f)
        assertTrue(repo.savePage(oldKey, 5, listOf(buf.toImmutableStroke())))

        assertTrue(repo.migrateDocumentSidecars(oldKey, newKey))
        assertFalse(repo.getDocumentDir(oldKey).exists())
        assertEquals(listOf(2, 9, 14), repo.loadBookmarks(newKey).toList())
        assertEquals(setOf(5), repo.listSavedPageIndices(newKey))

        // Toggle off all bookmarks -> removes bookmarks.v1 while leaving page_5.cpink intact
        repo.toggleBookmark(newKey, 2)
        repo.toggleBookmark(newKey, 9)
        val remaining = repo.toggleBookmark(newKey, 14)
        assertTrue(remaining.isEmpty())
        assertFalse(repo.getBookmarksFile(newKey).exists())
        assertEquals(setOf(5), repo.listSavedPageIndices(newKey))
    }

    @Test
    fun filterMathCombinesDiskAndMemoryAnnotationsAndFiltersEntriesCorrectly() {
        val effective = PageNavigatorFilterMath.resolveEffectiveAnnotatedPages(
            savedOnDisk = setOf(1, 3, 7),
            inMemoryStrokeCounts = mapOf(
                3 to 0, // erased completely in memory
                4 to 2  // newly annotated in memory, not yet flushed
            )
        )
        assertEquals(setOf(1, 4, 7), effective)

        val bookmarks = setOf(2, 4, 8, 99) // 99 out of bounds for 10 pages
        val all = PageNavigatorFilterMath.buildVisibleEntries(
            totalPages = 10,
            currentPageIndex = 4,
            bookmarkedPages = bookmarks,
            annotatedPages = effective,
            filter = PageNavigatorFilter.ALL
        )
        assertEquals(10, all.size)
        assertTrue(all[4].isCurrent)
        assertTrue(all[4].isBookmarked)
        assertTrue(all[4].isAnnotated)
        assertFalse(all[0].isCurrent)

        val onlyBookmarked = PageNavigatorFilterMath.buildVisibleEntries(
            totalPages = 10,
            currentPageIndex = 4,
            bookmarkedPages = bookmarks,
            annotatedPages = effective,
            filter = PageNavigatorFilter.BOOKMARKED
        )
        assertEquals(listOf(2, 4, 8), onlyBookmarked.map { it.pageIndex })
        assertFalse(onlyBookmarked[0].isAnnotated)
        assertTrue(onlyBookmarked[1].isCurrent)

        val onlyAnnotated = PageNavigatorFilterMath.buildVisibleEntries(
            totalPages = 10,
            currentPageIndex = 4,
            bookmarkedPages = bookmarks,
            annotatedPages = effective,
            filter = PageNavigatorFilter.ANNOTATED
        )
        assertEquals(listOf(1, 4, 7), onlyAnnotated.map { it.pageIndex })
        assertTrue(onlyAnnotated[1].isBookmarked)
        assertFalse(onlyAnnotated[0].isBookmarked)
    }
}
