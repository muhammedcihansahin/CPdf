package com.cpdf.app.ink

import com.cpdf.app.model.PenType
import kotlin.math.PI
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LassoToolTest {

    private fun makePolyStroke(
        id: Long,
        pageIndex: Int = 0,
        penType: PenType = PenType.BALLPOINT,
        colorArgb: Int = 0xFF1D4ED8.toInt(),
        widthPt: Float = 2.5f,
        pts: List<Pair<Float, Float>>
    ): InkStroke {
        val buf = InkStrokeBuffer(pts.size.coerceAtLeast(16))
        buf.begin(id, pageIndex, penType, colorArgb, widthPt, 100L)
        for ((i, pt) in pts.withIndex()) {
            buf.addPoint(pt.first, pt.second, 0.9f, 100L + i * 10L, minDistancePt = 0f)
        }
        return buf.toImmutableStroke()
    }

    @Test
    fun pointInPolygonAndFindStrokesSelectInsideAndTapFallbackAccurately() {
        // Convex square [20..120, 20..120]
        val polyX = floatArrayOf(20f, 120f, 120f, 20f)
        val polyY = floatArrayOf(20f, 20f, 120f, 120f)

        assertTrue(LassoGeometry.isPointInPolygon(50f, 50f, polyX, polyY, 4))
        assertFalse(LassoGeometry.isPointInPolygon(10f, 50f, polyX, polyY, 4))
        assertFalse(LassoGeometry.isPointInPolygon(150f, 150f, polyX, polyY, 4))

        // Concave L-shape polygon
        val lX = floatArrayOf(0f, 100f, 100f, 40f, 40f, 0f)
        val lY = floatArrayOf(0f, 0f, 40f, 40f, 100f, 100f)
        assertTrue(LassoGeometry.isPointInPolygon(20f, 80f, lX, lY, 6))
        assertFalse(LassoGeometry.isPointInPolygon(70f, 70f, lX, lY, 6))

        val insideStroke = makePolyStroke(
            id = 1L,
            pts = listOf(40f to 40f, 70f to 70f, 100f to 90f)
        )
        val outsideStroke = makePolyStroke(
            id = 2L,
            pts = listOf(160f to 160f, 210f to 200f)
        )
        val mostlyOutsideStroke = makePolyStroke(
            id = 3L,
            pts = listOf(10f to 10f, 15f to 15f, 140f to 140f, 180f to 180f, 220f to 220f, 260f to 260f)
        )

        val selected = LassoGeometry.findStrokesInLasso(
            strokes = listOf(insideStroke, outsideStroke, mostlyOutsideStroke),
            polyX = polyX,
            polyY = polyY,
            polyCount = 4
        )
        assertEquals(listOf(1L), selected.map { it.id })

        // Single-tap fallback (< 3 points)
        val tapX = floatArrayOf(70f)
        val tapY = floatArrayOf(70f)
        val tapSelected = LassoGeometry.findStrokesInLasso(
            strokes = listOf(insideStroke, outsideStroke),
            polyX = tapX,
            polyY = tapY,
            polyCount = 1,
            tapRadiusPt = 14f
        )
        assertEquals(listOf(1L), tapSelected.map { it.id })
    }

    @Test
    fun translateScaleRotateRestyleAndPastePreserveGeometryAndBounds() {
        val stroke = makePolyStroke(
            id = 10L,
            pageIndex = 0,
            penType = PenType.BALLPOINT,
            colorArgb = 0xFF1D4ED8.toInt(),
            widthPt = 2.0f,
            pts = listOf(100f to 100f, 140f to 100f)
        )
        var nextId = 100L

        // Translate clamped to page bounds (595 x 842)
        val translated = LassoTransformer.translateStrokes(
            strokes = listOf(stroke),
            dxPt = 1000f,
            dyPt = -500f,
            pageWidthPt = 595f,
            pageHeightPt = 842f,
            nextId = { nextId++ }
        )
        assertEquals(1, translated.size)
        assertNotEquals(stroke.id, translated[0].id)
        assertEquals(555f, translated[0].minX, 0.01f) // 595 - 40 width
        assertEquals(595f, translated[0].maxX, 0.01f)
        assertEquals(0f, translated[0].minY, 0.01f)

        // Scale 2x around center (120, 100) + rotate 90 degrees -> vertical segment (120, 60)..(120, 140), width 4.0
        val transformed = LassoTransformer.transformStrokes(
            strokes = listOf(stroke),
            pivotX = 120f,
            pivotY = 100f,
            scaleX = 2.0f,
            scaleY = 2.0f,
            rotationRad = (PI / 2.0).toFloat(),
            nextId = { nextId++ }
        )
        assertEquals(120f, transformed[0].xPoints[0], 0.1f)
        assertEquals(60f, transformed[0].yPoints[0], 0.1f)
        assertEquals(120f, transformed[0].xPoints[1], 0.1f)
        assertEquals(140f, transformed[0].yPoints[1], 0.1f)
        assertEquals(4.0f, transformed[0].strokeWidthPt, 0.01f)

        // Restyle color & width (clamped for ballpoint max 10pt)
        val restyled = LassoTransformer.restyleStrokes(
            strokes = listOf(stroke),
            newColorArgb = 0xFFDC2626.toInt(),
            newWidthPt = 18.0f,
            nextId = { nextId++ }
        )
        assertEquals(0xFFDC2626.toInt(), restyled[0].colorArgb)
        assertEquals(PenPresets.maxWidthPt(PenType.BALLPOINT), restyled[0].strokeWidthPt, 0.01f)

        // Clipboard clone onto page 3 centered around (300, 400)
        val bounds = LassoGeometry.computeSelectionBounds(listOf(stroke), setOf(stroke.id))!!
        val clipboard = InkClipboard(listOf(stroke), bounds)
        val pasted = LassoTransformer.cloneForPaste(
            clipboard = clipboard,
            targetPageIndex = 3,
            targetCenterX = 300f,
            targetCenterY = 400f,
            pageWidthPt = 595f,
            pageHeightPt = 842f,
            nextId = { nextId++ }
        )
        assertEquals(3, pasted[0].pageIndex)
        assertEquals(280f, pasted[0].minX, 0.01f)
        assertEquals(320f, pasted[0].maxX, 0.01f)
        assertEquals(400f, pasted[0].minY, 0.01f)
    }

    @Test
    fun lassoCommandHelperOperationsUndoAndRedoCleanly() {
        val store = DocumentInkStore()
        val stack = InkCommandStack()
        val page = store.getOrCreatePage(0)

        val s1 = makePolyStroke(store.nextStrokeId(), pts = listOf(10f to 10f, 30f to 10f))
        val s2 = makePolyStroke(store.nextStrokeId(), pts = listOf(50f to 50f, 90f to 50f))
        page.addStroke(s1)
        page.addStroke(s2)

        // Move s2 via replaceSelectedStrokes
        val movedIds = LassoCommandHelper.replaceSelectedStrokes(
            pageIndex = 0,
            store = store,
            commandStack = stack,
            selectedIds = setOf(s2.id)
        ) { selected ->
            LassoTransformer.translateStrokes(selected, 20f, 30f, 595f, 842f, store::nextStrokeId)
        }
        assertEquals(1, movedIds.size)
        val movedStroke = page.getStrokes().first { it.id in movedIds }
        assertEquals(70f, movedStroke.minX, 0.01f)
        assertEquals(80f, movedStroke.minY, 0.01f)
        assertEquals(listOf(s1.id, movedStroke.id), page.getStrokes().map { it.id })

        // Undo restores exact original s2
        assertTrue(stack.undo(0, store))
        assertEquals(listOf(s1.id, s2.id), page.getStrokes().map { it.id })
        assertEquals(50f, page.getStrokes()[1].minX, 0.01f)

        // Redo reapplies move
        assertTrue(stack.redo(0, store))
        assertEquals(70f, page.getStrokes()[1].minX, 0.01f)

        // Delete s1 + Undo restores s1
        assertEquals(1, LassoCommandHelper.deleteSelectedStrokes(0, store, stack, setOf(s1.id)))
        assertEquals(listOf(movedStroke.id), page.getStrokes().map { it.id })
        assertTrue(stack.undo(0, store))
        assertEquals(listOf(s1.id, movedStroke.id), page.getStrokes().map { it.id })

        // Paste onto page 2 + Undo clears page 2
        val bounds = LassoGeometry.computeSelectionBounds(page.getStrokes(), setOf(s1.id))!!
        val pastedList = LassoTransformer.cloneForPaste(
            InkClipboard(listOf(s1), bounds),
            targetPageIndex = 2,
            targetCenterX = 200f,
            targetCenterY = 200f,
            pageWidthPt = 595f,
            pageHeightPt = 842f,
            nextId = store::nextStrokeId
        )
        val pastedIds = LassoCommandHelper.pasteStrokes(2, store, stack, pastedList)
        assertEquals(1, pastedIds.size)
        assertEquals(1, store.getPageOrNull(2)?.strokeCount)
        assertNotNull(store.getPageOrNull(2))
        assertTrue(stack.undo(2, store))
        assertEquals(0, store.getPageOrNull(2)?.strokeCount)
        assertTrue(abs(page.getStrokes()[0].minX - 10f) < 0.01f)
    }
}
