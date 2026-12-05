package com.cpdf.app.storage

import com.cpdf.app.export.ExportPageRange
import com.cpdf.app.export.PdfVectorExporter
import com.cpdf.app.ink.DocumentInkStore
import com.cpdf.app.ink.InkStroke
import com.cpdf.app.ink.InkStrokeBuffer
import com.cpdf.app.model.PenType
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SidecarBinaryCodecTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private fun buildTestStroke(
        id: Long,
        pageIndex: Int,
        penType: PenType,
        colorArgb: Int,
        widthPt: Float,
        pointCount: Int
    ): InkStroke {
        val buf = InkStrokeBuffer(pointCount.coerceAtLeast(16))
        val startTime = 5000L + id * 17L
        buf.begin(id, pageIndex, penType, colorArgb, widthPt, startTime)
        for (i in 0 until pointCount) {
            val x = 25f + i * 1.5f + cos(i * 0.2).toFloat() * 4f
            val y = 40f + i * 0.8f + sin(i * 0.3).toFloat() * 6f
            val pressure = 0.25f + ((i % 10) * 0.08f)
            buf.addPoint(x, y, pressure, startTime + i * 8L, minDistancePt = 0f)
        }
        return buf.toImmutableStroke()
    }

    @Test
    fun codecRoundTripPreservesAllPenTypesSinglePointAndLargeStrokes() {
        val pageIndex = 42
        val dotStroke = buildTestStroke(1L, pageIndex, PenType.BALLPOINT, 0xFF0F172A.toInt(), 2.2f, 1)
        val fountainStroke = buildTestStroke(2L, pageIndex, PenType.FOUNTAIN, 0xFF1D4ED8.toInt(), 3.4f, 64)
        val largeHighlighter = buildTestStroke(3L, pageIndex, PenType.HIGHLIGHTER, 0xFFFACC15.toInt(), 16.0f, 1500)
        val inputStrokes = listOf(dotStroke, fountainStroke, largeHighlighter)

        val encoded = SidecarBinaryCodec.encodePage(pageIndex, inputStrokes)
        val decoded = SidecarBinaryCodec.decodePage(encoded, expectedPageIndex = pageIndex)

        assertEquals(inputStrokes.size, decoded.size)
        for (sIdx in inputStrokes.indices) {
            val expected = inputStrokes[sIdx]
            val actual = decoded[sIdx]
            assertEquals(expected.id, actual.id)
            assertEquals(expected.pageIndex, actual.pageIndex)
            assertEquals(expected.penType, actual.penType)
            assertEquals(expected.colorArgb, actual.colorArgb)
            assertEquals(expected.strokeWidthPt, actual.strokeWidthPt, 0.0001f)
            assertEquals(expected.startTimeMs, actual.startTimeMs)
            assertEquals(expected.pointCount, actual.pointCount)
            assertEquals(expected.minX, actual.minX, 0.0001f)
            assertEquals(expected.minY, actual.minY, 0.0001f)
            assertEquals(expected.maxX, actual.maxX, 0.0001f)
            assertEquals(expected.maxY, actual.maxY, 0.0001f)
            for (p in 0 until expected.pointCount) {
                assertEquals(expected.xPoints[p], actual.xPoints[p], 0.0001f)
                assertEquals(expected.yPoints[p], actual.yPoints[p], 0.0001f)
                assertEquals(expected.pressures[p], actual.pressures[p], 0.0001f)
                assertEquals(expected.timestamps[p], actual.timestamps[p], 0.0001f)
            }
        }

        // Stream writePage / readPage round-trip
        val baos = ByteArrayOutputStream()
        SidecarBinaryCodec.writePage(pageIndex, inputStrokes, baos)
        val streamDecoded = SidecarBinaryCodec.readPage(
            ByteArrayInputStream(baos.toByteArray()),
            expectedPageIndex = pageIndex
        )
        assertEquals(3, streamDecoded.size)
        assertEquals(1500, streamDecoded[2].pointCount)
    }

    @Test
    fun codecHandlesEmptyPageAndRejectsCorruptedPayloads() {
        val emptyBytes = SidecarBinaryCodec.encodePage(7, emptyList())
        assertTrue(SidecarBinaryCodec.decodePage(emptyBytes, expectedPageIndex = 7).isEmpty())

        assertThrowsSidecarException {
            SidecarBinaryCodec.decodePage(byteArrayOf(1, 2, 3))
        }

        val valid = SidecarBinaryCodec.encodePage(7, listOf(buildTestStroke(1L, 7, PenType.BALLPOINT, 0xFF000000.toInt(), 2f, 5)))

        // Bad magic
        val badMagic = valid.copyOf()
        badMagic[0] = 0x00
        assertThrowsSidecarException { SidecarBinaryCodec.decodePage(badMagic) }

        // Unsupported version
        val badVersion = valid.copyOf()
        badVersion[5] = 99
        assertThrowsSidecarException { SidecarBinaryCodec.decodePage(badVersion) }

        // Page index mismatch
        assertThrowsSidecarException { SidecarBinaryCodec.decodePage(valid, expectedPageIndex = 8) }

        // Truncated point payload
        val truncated = valid.copyOf(valid.size - 12)
        assertThrowsSidecarException { SidecarBinaryCodec.decodePage(truncated, expectedPageIndex = 7) }
    }

    @Test
    fun repositoryWritesOnlyDirtyPagesAndDeletesClearedPages() {
        val repo = InkSidecarRepository(tempFolder.newFolder("sidecars"))
        val docKey = InkSidecarRepository.computeDocumentKey("content://docs/large_2000_pages.pdf")
        val store = DocumentInkStore()

        store.getOrCreatePage(0).addStroke(buildTestStroke(store.nextStrokeId(), 0, PenType.BALLPOINT, 0xFF0F172A.toInt(), 2f, 10))
        store.getOrCreatePage(15).addStroke(buildTestStroke(store.nextStrokeId(), 15, PenType.FOUNTAIN, 0xFF1D4ED8.toInt(), 3f, 20))
        store.getOrCreatePage(250).addStroke(buildTestStroke(store.nextStrokeId(), 250, PenType.HIGHLIGHTER, 0xFFFACC15.toInt(), 12f, 12))

        val initialResult = repo.saveDirtyPages(docKey, store)
        assertEquals(setOf(0, 15, 250), initialResult.savedPages)
        assertTrue(initialResult.deletedPages.isEmpty())
        assertFalse(initialResult.hasFailures)
        assertEquals(3, repo.getAnnotatedPageCount(docKey))
        assertEquals(setOf(0, 15, 250), repo.listSavedPageIndices(docKey))

        // Set fixed sentinel mtimes on pages 0 and 250 to verify they are NOT rewritten
        val file0 = repo.getPageFile(docKey, 0)
        val file250 = repo.getPageFile(docKey, 250)
        assertTrue(file0.setLastModified(1_000_000L))
        assertTrue(file250.setLastModified(1_000_000L))

        // Mutate ONLY page 15
        store.getOrCreatePage(15).addStroke(buildTestStroke(store.nextStrokeId(), 15, PenType.BALLPOINT, 0xFFDC2626.toInt(), 2.5f, 8))
        val secondResult = repo.saveDirtyPages(docKey, store)
        assertEquals(setOf(15), secondResult.savedPages)
        assertEquals(1_000_000L, file0.lastModified())
        assertEquals(1_000_000L, file250.lastModified())
        assertEquals(2, repo.loadPage(docKey, 15).size)

        // Clearing page 15 removes its sidecar file on save
        store.getOrCreatePage(15).clear()
        val thirdResult = repo.saveDirtyPages(docKey, store)
        assertEquals(setOf(15), thirdResult.deletedPages)
        assertFalse(repo.getPageFile(docKey, 15).exists())
        assertEquals(setOf(0, 250), repo.listSavedPageIndices(docKey))
        assertEquals(2, repo.getAnnotatedPageCount(docKey))
    }

    @Test
    fun revisionTrackingPreventsDroppingConcurrentEditsAndLazyLoadPreservesCleanState() {
        val repo = InkSidecarRepository(tempFolder.newFolder("sidecars_rev"))
        val docKey = InkSidecarRepository.computeDocumentKey("content://docs/concurrent.pdf")
        val store = DocumentInkStore()

        val s1 = buildTestStroke(store.nextStrokeId(), 5, PenType.BALLPOINT, 0xFF0F172A.toInt(), 2f, 6)
        val layer = store.getOrCreatePage(5)
        layer.addStroke(s1)
        val snapshotTasks = repo.snapshotDirtyTasks(store)
        assertEquals(1L, snapshotTasks[0].revision)

        // Simulate user drawing a second stroke BEFORE background IO completes
        val s2 = buildTestStroke(store.nextStrokeId(), 5, PenType.FOUNTAIN, 0xFF1D4ED8.toInt(), 3f, 8)
        layer.addStroke(s2)
        assertEquals(2L, layer.revision)

        val (_, savedRevs) = repo.persistTasks(docKey, snapshotTasks)
        layer.markSaved(savedRevs[5]!!)

        // Page must STILL be dirty because s2 (revision 2) hasn't been persisted yet
        assertTrue(layer.isDirty)
        assertEquals(1L, layer.savedRevision)

        // Flush remaining revision 2
        val finalResult = repo.saveDirtyPages(docKey, store)
        assertEquals(setOf(5), finalResult.savedPages)
        assertFalse(layer.isDirty)

        // Fresh document session: lazy-loading keeps isDirty == false
        val freshStore = DocumentInkStore()
        val persisted = repo.loadPage(docKey, 5)
        val freshPage = freshStore.getOrCreatePage(5)
        freshPage.loadPersistedStrokes(persisted)
        assertFalse(freshPage.isDirty)
        assertEquals(2, freshPage.strokeCount)

        // If a stroke was drawn before lazy load finished, both strokes merge without losing dirty flag
        val raceStore = DocumentInkStore()
        val racePage = raceStore.getOrCreatePage(5)
        val localStroke = buildTestStroke(99L, 5, PenType.BALLPOINT, 0xFFDC2626.toInt(), 2f, 4)
        racePage.addStroke(localStroke)
        racePage.loadPersistedStrokes(persisted)
        assertTrue(racePage.isDirty)
        assertEquals(listOf(s1.id, s2.id, 99L), racePage.getStrokes().map { it.id })
    }

    @Test
    fun documentKeyAndExportHelpersValidateProperly() {
        val k1 = InkSidecarRepository.computeDocumentKey("content://com.android/document/1")
        val k1Again = InkSidecarRepository.computeDocumentKey("content://com.android/document/1")
        val k2 = InkSidecarRepository.computeDocumentKey("content://com.android/document/2")
        assertEquals(32, k1.length)
        assertEquals(k1, k1Again)
        assertNotEquals(k1, k2)

        assertEquals("DersNotlari_notlu.pdf", PdfVectorExporter.buildSuggestedFileName("DersNotlari.pdf"))
        assertEquals("Sunum_notlu.pdf", PdfVectorExporter.buildSuggestedFileName("Sunum.PDF"))
        assertEquals("Taslak_notlu.pdf", PdfVectorExporter.buildSuggestedFileName("Taslak"))

        val fullRange = ExportPageRange.create(1, 10, 10)
        assertNotNull(fullRange)
        assertEquals(0, fullRange!!.startPage)
        assertEquals(9, fullRange.endPage)
        assertEquals(10, fullRange.pageCount)

        assertNull(ExportPageRange.create(0, 5, 10))
        assertNull(ExportPageRange.create(5, 3, 10))
        assertNull(ExportPageRange.create(1, 11, 10))
    }

    private inline fun assertThrowsSidecarException(block: () -> Unit) {
        var threw = false
        try {
            block()
        } catch (_: SidecarFormatException) {
            threw = true
        }
        assertTrue("Expected SidecarFormatException", threw)
    }
}
