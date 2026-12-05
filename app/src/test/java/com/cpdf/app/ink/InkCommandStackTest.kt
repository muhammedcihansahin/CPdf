package com.cpdf.app.ink

import com.cpdf.app.model.PenType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InkCommandStackTest {

    private fun makeStroke(
        id: Long,
        pageIndex: Int = 0,
        x0: Float = 10f,
        y0: Float = 10f,
        x1: Float = 50f,
        y1: Float = 10f,
        widthPt: Float = 2f
    ): InkStroke {
        val buf = InkStrokeBuffer(16)
        buf.begin(id, pageIndex, PenType.BALLPOINT, InkStroke.DEFAULT_INK_COLOR, widthPt, 100L)
        buf.addPoint(x0, y0, 0.8f, 100L, minDistancePt = 0f)
        if (x1 != x0 || y1 != y0) {
            buf.addPoint(x1, y1, 0.9f, 120L, minDistancePt = 0f)
        }
        return buf.toImmutableStroke()
    }

    @Test
    fun strokeBufferReusesArraysGrowsOnOverflowAndDedupsJitter() {
        val buf = InkStrokeBuffer(initialCapacity = 16)
        buf.begin(1L, 0, PenType.FOUNTAIN, 0xFF000000.toInt(), 3f, 1000L)

        assertTrue(buf.addPoint(10f, 20f, 0.5f, 1000L))
        // Jitter smaller than default minDistancePt (0.15f) is ignored
        assertFalse(buf.addPoint(10.05f, 20.05f, 0.5f, 1005L))
        assertEquals(1, buf.pointCount)

        // Grow past initial capacity 16
        for (i in 1..40) {
            assertTrue(buf.addPoint(10f + i * 2f, 20f + i, 0.7f, 1000L + i * 10L))
        }
        assertEquals(41, buf.pointCount)
        assertEquals(10f, buf.minX, 0.01f)
        assertEquals(90f, buf.maxX, 0.01f)
        assertEquals(20f, buf.minY, 0.01f)
        assertEquals(60f, buf.maxY, 0.01f)

        val stroke = buf.toImmutableStroke()
        assertEquals(41, stroke.xPoints.size)
        assertEquals(41, stroke.pointCount)

        // Reuse buffer for second stroke cleanly
        buf.clear()
        buf.begin(2L, 3, PenType.HIGHLIGHTER, 0xFFFFFF00.toInt(), 8f, 2000L)
        assertTrue(buf.addPoint(5f, 5f, 1f, 2000L))
        val dotStroke = buf.toImmutableStroke()
        assertEquals(1, dotStroke.pointCount)
        assertEquals(3, dotStroke.pageIndex)
    }

    @Test
    fun strokeHitTestingHandlesSegmentsAndSinglePointDots() {
        val lineStroke = makeStroke(1L, x0 = 10f, y0 = 20f, x1 = 110f, y1 = 20f, widthPt = 4f)
        assertTrue(lineStroke.intersectsCircle(60f, 24f, radius = 3f))
        assertFalse(lineStroke.intersectsCircle(60f, 40f, radius = 5f))
        assertTrue(lineStroke.intersectsBounds(50f, 0f, 70f, 25f))
        assertFalse(lineStroke.intersectsBounds(50f, 30f, 70f, 50f))

        val dotStroke = makeStroke(2L, x0 = 50f, y0 = 50f, x1 = 50f, y1 = 50f, widthPt = 4f)
        assertTrue(dotStroke.intersectsCircle(53f, 50f, radius = 2f))
        assertFalse(dotStroke.intersectsCircle(60f, 50f, radius = 2f))
    }

    @Test
    fun sequentialEraseDragUndoRestoresExactZOrderRegardlessOfEraseDirection() {
        val store = DocumentInkStore()
        val stack = InkCommandStack()
        val s0 = makeStroke(store.nextStrokeId(), pageIndex = 0, x0 = 10f, y0 = 10f, x1 = 20f, y1 = 10f)
        val s1 = makeStroke(store.nextStrokeId(), pageIndex = 0, x0 = 10f, y0 = 20f, x1 = 20f, y1 = 20f)
        val s2 = makeStroke(store.nextStrokeId(), pageIndex = 0, x0 = 10f, y0 = 30f, x1 = 20f, y1 = 30f)

        val page = store.getOrCreatePage(0)
        page.addStroke(s0)
        page.addStroke(s1)
        page.addStroke(s2)

        // Simulate sequential erase drag removing s0 first, then s1 (indices 0 then 0)
        val removedLog = ArrayList<IndexedStroke>()
        removedLog.add(page.removeStrokeById(s0.id)!!)
        removedLog.add(page.removeStrokeById(s1.id)!!)
        assertEquals(listOf(s2.id), page.getStrokes().map { it.id })

        removedLog.reverse()
        stack.pushExecuted(InkCommand.RemoveStrokes(0, removedLog))

        assertTrue(stack.undo(0, store))
        assertEquals(listOf(s0.id, s1.id, s2.id), page.getStrokes().map { it.id })

        assertTrue(stack.redo(0, store))
        assertEquals(listOf(s2.id), page.getStrokes().map { it.id })
    }

    @Test
    fun commandStackIsolatesPagesClearsRedoOnNewActionAndTrimsMaxDepth() {
        val store = DocumentInkStore()
        val stack = InkCommandStack(maxDepthPerPage = 3)

        val p0s1 = makeStroke(store.nextStrokeId(), pageIndex = 0)
        val p0s2 = makeStroke(store.nextStrokeId(), pageIndex = 0)
        val p1s1 = makeStroke(store.nextStrokeId(), pageIndex = 1)

        stack.executeAndPush(InkCommand.AddStroke(0, p0s1), store)
        stack.executeAndPush(InkCommand.AddStroke(0, p0s2), store)
        stack.executeAndPush(InkCommand.AddStroke(1, p1s1), store)

        assertNull(store.getPageOrNull(5))
        assertEquals(2, store.getPageOrNull(0)?.strokeCount)
        assertEquals(1, store.getPageOrNull(1)?.strokeCount)

        // Undo page 0 does not touch page 1
        assertTrue(stack.undo(0, store))
        assertEquals(1, store.getPageOrNull(0)?.strokeCount)
        assertEquals(1, store.getPageOrNull(1)?.strokeCount)
        assertTrue(stack.canRedo(0))
        assertFalse(stack.canRedo(1))

        // New stroke on page 0 clears page 0 redo stack
        val p0s3 = makeStroke(store.nextStrokeId(), pageIndex = 0)
        stack.executeAndPush(InkCommand.AddStroke(0, p0s3), store)
        assertFalse(stack.canRedo(0))

        // ReplaceStroke command round-trip
        val replaced = makeStroke(store.nextStrokeId(), pageIndex = 0, x0 = 0f, y0 = 0f, x1 = 100f, y1 = 0f)
        val original = IndexedStroke(0, p0s1)
        stack.executeAndPush(InkCommand.ReplaceStroke(0, original, listOf(replaced)), store)
        assertEquals(listOf(replaced.id, p0s3.id), store.getPageOrNull(0)?.getStrokes()?.map { it.id })
        assertTrue(stack.undo(0, store))
        assertEquals(listOf(p0s1.id, p0s3.id), store.getPageOrNull(0)?.getStrokes()?.map { it.id })
        assertTrue(stack.redo(0, store))
        assertEquals(listOf(replaced.id, p0s3.id), store.getPageOrNull(0)?.getStrokes()?.map { it.id })

        // Verify maxDepthPerPage = 3 trims oldest commands
        val p2a = makeStroke(store.nextStrokeId(), pageIndex = 2)
        val p2b = makeStroke(store.nextStrokeId(), pageIndex = 2)
        val p2c = makeStroke(store.nextStrokeId(), pageIndex = 2)
        val p2d = makeStroke(store.nextStrokeId(), pageIndex = 2)
        stack.executeAndPush(InkCommand.AddStroke(2, p2a), store)
        stack.executeAndPush(InkCommand.AddStroke(2, p2b), store)
        stack.executeAndPush(InkCommand.AddStroke(2, p2c), store)
        stack.executeAndPush(InkCommand.AddStroke(2, p2d), store)

        assertTrue(stack.undo(2, store))
        assertTrue(stack.undo(2, store))
        assertTrue(stack.undo(2, store))
        assertFalse(stack.undo(2, store))
        assertNotNull(store.getPageOrNull(2))
        assertEquals(1, store.getPageOrNull(2)?.strokeCount)
    }
}
