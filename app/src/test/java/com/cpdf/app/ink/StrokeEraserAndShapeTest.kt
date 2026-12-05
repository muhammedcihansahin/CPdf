package com.cpdf.app.ink

import com.cpdf.app.model.EraserMode
import com.cpdf.app.model.PenType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokeEraserAndShapeTest {

    private fun buildStroke(
        id: Long,
        xs: FloatArray,
        ys: FloatArray,
        penType: PenType = PenType.FOUNTAIN,
        colorArgb: Int = 0xFF0F172A.toInt(),
        widthPt: Float = 3.0f,
        pageIndex: Int = 0
    ): InkStroke {
        val buf = InkStrokeBuffer(xs.size.coerceAtLeast(16))
        buf.begin(id, pageIndex, penType, colorArgb, widthPt, 1000L)
        for (i in xs.indices) {
            buf.addPoint(
                x = xs[i],
                y = ys[i],
                pressure = 0.4f + 0.5f * (i.toFloat() / (xs.size.coerceAtLeast(2) - 1)),
                timeMs = 1000L + i * 15L,
                minDistancePt = 0f
            )
        }
        return buf.toImmutableStroke()
    }

    @Test
    fun strokeModeErasesWholeStrokeAndFastSegmentSweepHitsPerpendicularLine() {
        val store = DocumentInkStore()
        val layer = store.getOrCreatePage(0)
        val s1 = buildStroke(store.nextStrokeId(), floatArrayOf(50f, 50f), floatArrayOf(10f, 120f))
        val s2 = buildStroke(store.nextStrokeId(), floatArrayOf(200f, 200f), floatArrayOf(10f, 120f))
        layer.addStroke(s1)
        layer.addStroke(s2)

        val removed = ArrayList<Long>()
        val changed = StrokeEraser.eraseAlongSegment(
            layer = layer,
            x0 = 0f,
            y0 = 60f,
            x1 = 100f,
            y1 = 60f,
            radiusPt = 8f,
            mode = EraserMode.STROKE,
            nextStrokeId = store::nextStrokeId,
            outRemovedIds = removed
        )

        assertTrue(changed)
        assertEquals(listOf(s1.id), removed)
        assertEquals(listOf(s2.id), layer.getStrokes().map { it.id })
    }

    @Test
    fun areaEraserSplitsMultiPointStrokeAndTwoPointLineCleanly() {
        var nextId = 100L
        val nextIdGen = { nextId++ }

        // Multi-point horizontal stroke from x=0 to x=100 at y=50
        val multiXs = FloatArray(11) { it * 10f }
        val multiYs = FloatArray(11) { 50f }
        val multiStroke = buildStroke(
            1L,
            multiXs,
            multiYs,
            penType = PenType.HIGHLIGHTER,
            colorArgb = 0xFFFACC15.toInt(),
            widthPt = 12f
        )

        // Non-intersecting circle returns Unchanged
        val miss = StrokeEraser.splitStrokeByCircle(multiStroke, 50f, 120f, 10f, nextIdGen)
        assertTrue(miss is AreaSplitResult.Unchanged)

        // Erase circle at center (50, 50) radius 15
        val hitMulti = StrokeEraser.splitStrokeByCircle(multiStroke, 50f, 50f, 15f, nextIdGen)
        assertTrue(hitMulti is AreaSplitResult.Modified)
        val multiParts = (hitMulti as AreaSplitResult.Modified).replacements
        assertEquals(2, multiParts.size)
        assertEquals(0f, multiParts[0].xPoints.first(), 0.01f)
        assertEquals(35f, multiParts[0].xPoints.last(), 0.2f)
        assertEquals(65f, multiParts[1].xPoints.first(), 0.2f)
        assertEquals(100f, multiParts[1].xPoints.last(), 0.01f)
        assertEquals(PenType.HIGHLIGHTER, multiParts[0].penType)
        assertEquals(12f, multiParts[1].strokeWidthPt, 0.01f)

        // 2-point straight line split in the middle (0 < t1 < t2 < 1)
        val lineStroke = buildStroke(2L, floatArrayOf(0f, 100f), floatArrayOf(20f, 20f))
        val hitLine = StrokeEraser.splitStrokeByCircle(lineStroke, 50f, 20f, 10f, nextIdGen)
        assertTrue(hitLine is AreaSplitResult.Modified)
        val lineParts = (hitLine as AreaSplitResult.Modified).replacements
        assertEquals(2, lineParts.size)
        assertEquals(0f, lineParts[0].xPoints.first(), 0.01f)
        assertEquals(40f, lineParts[0].xPoints.last(), 0.1f)
        assertEquals(60f, lineParts[1].xPoints.first(), 0.1f)
        assertEquals(100f, lineParts[1].xPoints.last(), 0.01f)

        // Tail trim at start leaves 1 shortened stroke
        val hitStart = StrokeEraser.splitStrokeByCircle(lineStroke, 0f, 20f, 25f, nextIdGen)
        assertTrue(hitStart is AreaSplitResult.Modified)
        val startParts = (hitStart as AreaSplitResult.Modified).replacements
        assertEquals(1, startParts.size)
        assertEquals(25f, startParts[0].xPoints.first(), 0.1f)
        assertEquals(100f, startParts[0].xPoints.last(), 0.01f)

        // Entirely inside circle yields empty replacements
        val tinyStroke = buildStroke(3L, floatArrayOf(48f, 52f), floatArrayOf(20f, 20f))
        val hitAll = StrokeEraser.splitStrokeByCircle(tinyStroke, 50f, 20f, 15f, nextIdGen)
        assertTrue(hitAll is AreaSplitResult.Modified)
        assertTrue((hitAll as AreaSplitResult.Modified).replacements.isEmpty())
    }

    @Test
    fun areaEraseDragUndoRedoViaPageSnapshotDeltaRestoresOriginalOrder() {
        val store = DocumentInkStore()
        val stack = InkCommandStack()
        val layer = store.getOrCreatePage(0)

        val s0 = buildStroke(store.nextStrokeId(), floatArrayOf(0f, 100f), floatArrayOf(20f, 20f))
        val s1 = buildStroke(store.nextStrokeId(), floatArrayOf(0f, 100f), floatArrayOf(50f, 50f))
        layer.addStroke(s0)
        layer.addStroke(s1)

        val before = ArrayList(layer.getStrokes())
        assertTrue(
            StrokeEraser.eraseAlongSegment(
                layer = layer,
                x0 = 50f,
                y0 = 10f,
                x1 = 50f,
                y1 = 60f,
                radiusPt = 10f,
                mode = EraserMode.AREA,
                nextStrokeId = store::nextStrokeId
            )
        )
        val after = ArrayList(layer.getStrokes())
        assertEquals(4, after.size)

        stack.pushExecuted(InkCommand.PageSnapshotDelta(0, before, after))

        assertTrue(stack.undo(0, store))
        assertEquals(listOf(s0.id, s1.id), layer.getStrokes().map { it.id })

        assertTrue(stack.redo(0, store))
        assertEquals(after.map { it.id }, layer.getStrokes().map { it.id })
    }

    @Test
    fun shapeRecognizerDetectsLinesWithAxisAlignment() {
        // Near-horizontal hand-drawn line (slight ~2 deg tilt + tiny wobble)
        val n = 20
        val xs = FloatArray(n) { 40f + it * 10f }
        val ys = FloatArray(n) { 100f + sin(it * 0.5).toFloat() * 1.5f + it * 0.15f }

        val recognized = ShapeRecognizer.recognize(xs, ys, n)
        assertNotNull(recognized)
        assertEquals(ShapeType.LINE, recognized!!.type)
        // Snapped horizontal: all y coordinates equal startY
        for (y in recognized.yPoints) {
            assertEquals(100f, y, 0.01f)
        }

        // Diagonal line keeps diagonal angle
        val diagX = FloatArray(n) { 20f + it * 8f }
        val diagY = FloatArray(n) { 30f + it * 6f }
        val diag = ShapeRecognizer.recognize(diagX, diagY, n)
        assertNotNull(diag)
        assertEquals(ShapeType.LINE, diag!!.type)
        assertEquals(20f, diag.xPoints.first(), 0.1f)
        assertEquals(20f + 19 * 8f, diag.xPoints.last(), 0.1f)
        assertEquals(30f + 19 * 6f, diag.yPoints.last(), 0.1f)
    }

    @Test
    fun shapeRecognizerDetectsCircleAndEllipse() {
        val count = 48
        val cx = 200f
        val cy = 220f
        val r = 60f
        val circleX = FloatArray(count)
        val circleY = FloatArray(count)
        for (i in 0 until count) {
            val angle = (2.0 * PI * i) / (count - 1)
            val wobble = 2.0f * sin(angle * 3.0).toFloat()
            circleX[i] = cx + (r + wobble) * cos(angle).toFloat()
            circleY[i] = cy + (r - wobble) * sin(angle).toFloat()
        }

        val circle = ShapeRecognizer.recognize(circleX, circleY, count)
        assertNotNull(circle)
        assertEquals(ShapeType.CIRCLE, circle!!.type)
        assertEquals(circle.xPoints.first(), circle.xPoints.last(), 0.01f)

        // Elongated ellipse (rx = 110, ry = 50)
        val ovalX = FloatArray(count)
        val ovalY = FloatArray(count)
        for (i in 0 until count) {
            val angle = (2.0 * PI * i) / (count - 1)
            ovalX[i] = cx + 110f * cos(angle).toFloat()
            ovalY[i] = cy + 50f * sin(angle).toFloat()
        }
        val ellipse = ShapeRecognizer.recognize(ovalX, ovalY, count)
        assertNotNull(ellipse)
        assertEquals(ShapeType.ELLIPSE, ellipse!!.type)
    }

    @Test
    fun shapeRecognizerDetectsRectanglesStartingAtCornerOrMidEdge() {
        // Rectangle starting at top-left corner
        val cornerPts = samplePolygon(
            floatArrayOf(50f, 210f, 210f, 50f),
            floatArrayOf(60f, 60f, 160f, 160f),
            stepsPerEdge = 10
        )
        val rect1 = ShapeRecognizer.recognize(cornerPts.first, cornerPts.second, cornerPts.first.size)
        assertNotNull(rect1)
        assertEquals(ShapeType.RECTANGLE, rect1!!.type)

        // Rectangle starting in the middle of top edge (creates RDP seam!)
        val midEdgePts = samplePolygon(
            floatArrayOf(130f, 210f, 210f, 50f, 50f, 128f),
            floatArrayOf(60f, 60f, 160f, 160f, 60f, 61f),
            stepsPerEdge = 8,
            closed = false
        )
        val rect2 = ShapeRecognizer.recognize(midEdgePts.first, midEdgePts.second, midEdgePts.first.size)
        assertNotNull(rect2)
        assertEquals(ShapeType.RECTANGLE, rect2!!.type)

        // Rotated 45-degree square
        val tiltedPts = samplePolygon(
            floatArrayOf(200f, 270f, 200f, 130f),
            floatArrayOf(100f, 170f, 240f, 170f),
            stepsPerEdge = 10
        )
        val rect3 = ShapeRecognizer.recognize(tiltedPts.first, tiltedPts.second, tiltedPts.first.size)
        assertNotNull(rect3)
        assertEquals(ShapeType.RECTANGLE, rect3!!.type)
    }

    @Test
    fun shapeRecognizerDetectsTriangleAndRejectsOpenScribbles() {
        val triPts = samplePolygon(
            floatArrayOf(150f, 240f, 60f),
            floatArrayOf(50f, 200f, 200f),
            stepsPerEdge = 10
        )
        val tri = ShapeRecognizer.recognize(triPts.first, triPts.second, triPts.first.size)
        assertNotNull(tri)
        assertEquals(ShapeType.TRIANGLE, tri!!.type)

        // snapStroke preserves metadata and updates id
        val rawStroke = buildStroke(77L, triPts.first, triPts.second, penType = PenType.BALLPOINT, widthPt = 2.5f, pageIndex = 4)
        val snapped = ShapeRecognizer.snapStroke(rawStroke, 88L)
        assertNotNull(snapped)
        assertEquals(88L, snapped!!.id)
        assertEquals(4, snapped.pageIndex)
        assertEquals(PenType.BALLPOINT, snapped.penType)

        // Open S-wave scribble should NOT snap
        val waveX = FloatArray(30) { 20f + it * 8f }
        val waveY = FloatArray(30) { 100f + sin(it * 0.6).toFloat() * 45f }
        assertNull(ShapeRecognizer.recognize(waveX, waveY, waveX.size))

        // Tiny stroke should NOT snap
        assertNull(ShapeRecognizer.recognize(floatArrayOf(0f, 5f), floatArrayOf(0f, 5f), 2))
    }

    @Test
    fun penPresetsRoundTripAndMalformedFallback() {
        val defaults = PenPresets.defaultFavorites()
        val encoded = PenPresets.encode(defaults)
        val decoded = PenPresets.decode(encoded)
        assertEquals(defaults.size, decoded.size)
        for (i in defaults.indices) {
            assertEquals(defaults[i].id, decoded[i].id)
            assertEquals(defaults[i].penType, decoded[i].penType)
            assertEquals(defaults[i].colorArgb, decoded[i].colorArgb)
            assertTrue(abs(defaults[i].widthPt - decoded[i].widthPt) < 0.01f)
        }

        // Blank or corrupt string falls back safely
        assertEquals(defaults, PenPresets.decode(""))
        assertEquals(defaults, PenPresets.decode("bad,entry;1,UNKNOWN,0,2.0"))
        assertFalse(PenPresets.decode(null).isEmpty())
    }

    private fun samplePolygon(
        vx: FloatArray,
        vy: FloatArray,
        stepsPerEdge: Int,
        closed: Boolean = true
    ): Pair<FloatArray, FloatArray> {
        val edgeCount = if (closed) vx.size else vx.size - 1
        val total = edgeCount * stepsPerEdge + 1
        val outX = FloatArray(total)
        val outY = FloatArray(total)
        var idx = 0
        for (e in 0 until edgeCount) {
            val ne = if (closed) (e + 1) % vx.size else e + 1
            for (s in 0 until stepsPerEdge) {
                val t = s.toFloat() / stepsPerEdge
                outX[idx] = vx[e] + (vx[ne] - vx[e]) * t
                outY[idx] = vy[e] + (vy[ne] - vy[e]) * t
                idx++
            }
        }
        val lastIdx = if (closed) 0 else vx.lastIndex
        outX[idx] = vx[lastIdx]
        outY[idx] = vy[lastIdx]
        return outX to outY
    }
}
