package com.cpdf.app.ink

import com.cpdf.app.model.PenType
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class StrokeBounds(
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float
) {
    val width: Float get() = maxX - minX
    val height: Float get() = maxY - minY
    val centerX: Float get() = (minX + maxX) * 0.5f
    val centerY: Float get() = (minY + maxY) * 0.5f

    fun contains(x: Float, y: Float, pad: Float = 0f): Boolean {
        return x >= minX - pad &&
            x <= maxX + pad &&
            y >= minY - pad &&
            y <= maxY + pad
    }
}

data class LassoSelection(
    val pageIndex: Int,
    val strokeIds: Set<Long>,
    val bounds: StrokeBounds
)

data class InkClipboard(
    val strokes: List<InkStroke>,
    val sourceBounds: StrokeBounds
)

object LassoGeometry {

    fun isPointInPolygon(
        px: Float,
        py: Float,
        polyX: FloatArray,
        polyY: FloatArray,
        polyCount: Int
    ): Boolean {
        if (polyCount < 3 || polyX.size < polyCount || polyY.size < polyCount) return false
        var inside = false
        var j = polyCount - 1
        for (i in 0 until polyCount) {
            val xi = polyX[i]
            val yi = polyY[i]
            val xj = polyX[j]
            val yj = polyY[j]
            val crossesY = (yi > py) != (yj > py)
            if (crossesY) {
                val intersectX = (xj - xi) * (py - yi) / ((yj - yi).let { if (abs(it) < 1e-6f) 1e-6f else it }) + xi
                if (px < intersectX) {
                    inside = !inside
                }
            }
            j = i
        }
        return inside
    }

    fun findStrokesInLasso(
        strokes: List<InkStroke>,
        polyX: FloatArray,
        polyY: FloatArray,
        polyCount: Int,
        tapRadiusPt: Float = 14f
    ): List<InkStroke> {
        if (strokes.isEmpty() || polyCount <= 0) return emptyList()

        var pMinX = Float.POSITIVE_INFINITY
        var pMinY = Float.POSITIVE_INFINITY
        var pMaxX = Float.NEGATIVE_INFINITY
        var pMaxY = Float.NEGATIVE_INFINITY
        for (i in 0 until polyCount) {
            val x = polyX[i]
            val y = polyY[i]
            if (x < pMinX) pMinX = x
            if (x > pMaxX) pMaxX = x
            if (y < pMinY) pMinY = y
            if (y > pMaxY) pMaxY = y
        }
        val polyDiag = hypot(pMaxX - pMinX, pMaxY - pMinY)

        if (polyCount < 3 || polyDiag < 6f) {
            val tapX = polyX[0]
            val tapY = polyY[0]
            val hit = ArrayList<InkStroke>()
            for (i in strokes.indices) {
                val stroke = strokes[i]
                if (stroke.intersectsCircle(tapX, tapY, tapRadiusPt)) {
                    hit.add(stroke)
                }
            }
            return hit
        }

        val selected = ArrayList<InkStroke>()
        for (sIdx in strokes.indices) {
            val stroke = strokes[sIdx]
            if (!stroke.intersectsBounds(pMinX, pMinY, pMaxX, pMaxY, padding = 1f)) {
                continue
            }
            val count = stroke.pointCount
            val stride = max(1, count / 32)
            var sampled = 0
            var insideCount = 0
            var idx = 0
            while (idx < count) {
                sampled++
                if (isPointInPolygon(stroke.xPoints[idx], stroke.yPoints[idx], polyX, polyY, polyCount)) {
                    insideCount++
                }
                idx += stride
            }
            if ((count - 1) % stride != 0) {
                sampled++
                if (isPointInPolygon(stroke.xPoints[count - 1], stroke.yPoints[count - 1], polyX, polyY, polyCount)) {
                    insideCount++
                }
            }
            if (insideCount > 0 && insideCount * 3 >= sampled) {
                selected.add(stroke)
            }
        }
        return selected
    }

    fun computeSelectionBounds(
        strokes: List<InkStroke>,
        selectedIds: Set<Long>
    ): StrokeBounds? {
        if (selectedIds.isEmpty()) return null
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var any = false
        for (i in strokes.indices) {
            val s = strokes[i]
            if (s.id !in selectedIds) continue
            val half = s.strokeWidthPt * 0.5f
            minX = min(minX, s.minX - half)
            minY = min(minY, s.minY - half)
            maxX = max(maxX, s.maxX + half)
            maxY = max(maxY, s.maxY + half)
            any = true
        }
        return if (any) StrokeBounds(minX, minY, maxX, maxY) else null
    }
}

object LassoTransformer {

    fun translateStrokes(
        strokes: List<InkStroke>,
        dxPt: Float,
        dyPt: Float,
        pageWidthPt: Float,
        pageHeightPt: Float,
        nextId: () -> Long
    ): List<InkStroke> {
        if (strokes.isEmpty()) return emptyList()

        var gMinX = Float.POSITIVE_INFINITY
        var gMinY = Float.POSITIVE_INFINITY
        var gMaxX = Float.NEGATIVE_INFINITY
        var gMaxY = Float.NEGATIVE_INFINITY
        for (s in strokes) {
            gMinX = min(gMinX, s.minX)
            gMinY = min(gMinY, s.minY)
            gMaxX = max(gMaxX, s.maxX)
            gMaxY = max(gMaxY, s.maxY)
        }

        val clampedDx = if (pageWidthPt > 0f && gMaxX - gMinX <= pageWidthPt) {
            dxPt.coerceIn(-gMinX, pageWidthPt - gMaxX)
        } else {
            dxPt
        }
        val clampedDy = if (pageHeightPt > 0f && gMaxY - gMinY <= pageHeightPt) {
            dyPt.coerceIn(-gMinY, pageHeightPt - gMaxY)
        } else {
            dyPt
        }

        return strokes.map { src ->
            val count = src.pointCount
            val newX = FloatArray(count)
            val newY = FloatArray(count)
            for (i in 0 until count) {
                newX[i] = src.xPoints[i] + clampedDx
                newY[i] = src.yPoints[i] + clampedDy
            }
            InkStroke(
                id = nextId(),
                pageIndex = src.pageIndex,
                penType = src.penType,
                colorArgb = src.colorArgb,
                strokeWidthPt = src.strokeWidthPt,
                startTimeMs = src.startTimeMs,
                xPoints = newX,
                yPoints = newY,
                pressures = src.pressures.copyOf(count),
                timestamps = src.timestamps.copyOf(count),
                pointCount = count,
                minX = src.minX + clampedDx,
                minY = src.minY + clampedDy,
                maxX = src.maxX + clampedDx,
                maxY = src.maxY + clampedDy
            )
        }
    }

    fun transformStrokes(
        strokes: List<InkStroke>,
        pivotX: Float,
        pivotY: Float,
        scaleX: Float,
        scaleY: Float,
        rotationRad: Float = 0f,
        translateX: Float = 0f,
        translateY: Float = 0f,
        nextId: () -> Long
    ): List<InkStroke> {
        if (strokes.isEmpty()) return emptyList()
        val sx = scaleX.coerceIn(0.15f, 8.0f)
        val sy = scaleY.coerceIn(0.15f, 8.0f)
        val widthScale = ((abs(sx) + abs(sy)) * 0.5f)
        val cosR = cos(rotationRad)
        val sinR = sin(rotationRad)

        return strokes.map { src ->
            val count = src.pointCount
            val newX = FloatArray(count)
            val newY = FloatArray(count)
            var loX = Float.POSITIVE_INFINITY
            var loY = Float.POSITIVE_INFINITY
            var hiX = Float.NEGATIVE_INFINITY
            var hiY = Float.NEGATIVE_INFINITY
            for (i in 0 until count) {
                val dx = (src.xPoints[i] - pivotX) * sx
                val dy = (src.yPoints[i] - pivotY) * sy
                val nx = pivotX + dx * cosR - dy * sinR + translateX
                val ny = pivotY + dx * sinR + dy * cosR + translateY
                newX[i] = nx
                newY[i] = ny
                loX = min(loX, nx)
                hiX = max(hiX, nx)
                loY = min(loY, ny)
                hiY = max(hiY, ny)
            }
            val newWidth = (src.strokeWidthPt * widthScale).coerceIn(0.5f, 40f)
            InkStroke(
                id = nextId(),
                pageIndex = src.pageIndex,
                penType = src.penType,
                colorArgb = src.colorArgb,
                strokeWidthPt = newWidth,
                startTimeMs = src.startTimeMs,
                xPoints = newX,
                yPoints = newY,
                pressures = src.pressures.copyOf(count),
                timestamps = src.timestamps.copyOf(count),
                pointCount = count,
                minX = loX,
                minY = loY,
                maxX = hiX,
                maxY = hiY
            )
        }
    }

    fun restyleStrokes(
        strokes: List<InkStroke>,
        newColorArgb: Int? = null,
        newWidthPt: Float? = null,
        nextId: () -> Long
    ): List<InkStroke> {
        if (strokes.isEmpty()) return emptyList()
        return strokes.map { src ->
            val count = src.pointCount
            val resolvedWidth = if (newWidthPt != null) {
                clampWidthForPen(src.penType, newWidthPt)
            } else {
                src.strokeWidthPt
            }
            InkStroke(
                id = nextId(),
                pageIndex = src.pageIndex,
                penType = src.penType,
                colorArgb = newColorArgb ?: src.colorArgb,
                strokeWidthPt = resolvedWidth,
                startTimeMs = src.startTimeMs,
                xPoints = src.xPoints.copyOf(count),
                yPoints = src.yPoints.copyOf(count),
                pressures = src.pressures.copyOf(count),
                timestamps = src.timestamps.copyOf(count),
                pointCount = count,
                minX = src.minX,
                minY = src.minY,
                maxX = src.maxX,
                maxY = src.maxY
            )
        }
    }

    fun cloneForPaste(
        clipboard: InkClipboard,
        targetPageIndex: Int,
        targetCenterX: Float,
        targetCenterY: Float,
        pageWidthPt: Float,
        pageHeightPt: Float,
        nextId: () -> Long
    ): List<InkStroke> {
        if (clipboard.strokes.isEmpty()) return emptyList()
        val bounds = clipboard.sourceBounds
        var dx = targetCenterX - bounds.centerX
        var dy = targetCenterY - bounds.centerY

        if (pageWidthPt > 0f && bounds.width <= pageWidthPt) {
            dx = dx.coerceIn(-bounds.minX, pageWidthPt - bounds.maxX)
        }
        if (pageHeightPt > 0f && bounds.height <= pageHeightPt) {
            dy = dy.coerceIn(-bounds.minY, pageHeightPt - bounds.maxY)
        }

        return clipboard.strokes.map { src ->
            val count = src.pointCount
            val newX = FloatArray(count)
            val newY = FloatArray(count)
            for (i in 0 until count) {
                newX[i] = src.xPoints[i] + dx
                newY[i] = src.yPoints[i] + dy
            }
            InkStroke(
                id = nextId(),
                pageIndex = targetPageIndex,
                penType = src.penType,
                colorArgb = src.colorArgb,
                strokeWidthPt = src.strokeWidthPt,
                startTimeMs = src.startTimeMs,
                xPoints = newX,
                yPoints = newY,
                pressures = src.pressures.copyOf(count),
                timestamps = src.timestamps.copyOf(count),
                pointCount = count,
                minX = src.minX + dx,
                minY = src.minY + dy,
                maxX = src.maxX + dx,
                maxY = src.maxY + dy
            )
        }
    }

    private fun clampWidthForPen(penType: PenType, requestedPt: Float): Float {
        return requestedPt.coerceIn(
            PenPresets.minWidthPt(penType),
            PenPresets.maxWidthPt(penType)
        )
    }
}

object LassoCommandHelper {

    fun replaceSelectedStrokes(
        pageIndex: Int,
        store: DocumentInkStore,
        commandStack: InkCommandStack,
        selectedIds: Set<Long>,
        transformSelected: (List<InkStroke>) -> List<InkStroke>
    ): Set<Long> {
        if (selectedIds.isEmpty()) return emptySet()
        val layer = store.getPageOrNull(pageIndex) ?: return emptySet()
        val before = ArrayList(layer.getStrokes())
        val selectedList = before.filter { it.id in selectedIds }
        if (selectedList.isEmpty()) return emptySet()

        val transformed = transformSelected(selectedList)
        val newIds = LinkedHashSet<Long>(transformed.size)
        val after = ArrayList<InkStroke>(before.size)
        var insertedTransformed = false

        // Preserve relative Z-order slot: place transformed strokes at the last selected position
        var lastSelectedIdx = -1
        for (i in before.indices) {
            if (before[i].id in selectedIds) {
                lastSelectedIdx = i
            }
        }
        for (i in before.indices) {
            val s = before[i]
            if (s.id in selectedIds) {
                if (i == lastSelectedIdx && !insertedTransformed) {
                    for (t in transformed) {
                        after.add(t)
                        newIds.add(t.id)
                    }
                    insertedTransformed = true
                }
            } else {
                after.add(s)
            }
        }
        if (!insertedTransformed) {
            for (t in transformed) {
                after.add(t)
                newIds.add(t.id)
            }
        }

        layer.setStrokes(after)
        commandStack.pushExecuted(
            InkCommand.PageSnapshotDelta(
                pageIndex = pageIndex,
                beforeStrokes = before,
                afterStrokes = after
            )
        )
        return newIds
    }

    fun deleteSelectedStrokes(
        pageIndex: Int,
        store: DocumentInkStore,
        commandStack: InkCommandStack,
        selectedIds: Set<Long>
    ): Int {
        if (selectedIds.isEmpty()) return 0
        val layer = store.getPageOrNull(pageIndex) ?: return 0
        val before = ArrayList(layer.getStrokes())
        val after = ArrayList<InkStroke>(before.size)
        var removedCount = 0
        for (s in before) {
            if (s.id in selectedIds) {
                removedCount++
            } else {
                after.add(s)
            }
        }
        if (removedCount <= 0) return 0

        layer.setStrokes(after)
        commandStack.pushExecuted(
            InkCommand.PageSnapshotDelta(
                pageIndex = pageIndex,
                beforeStrokes = before,
                afterStrokes = after
            )
        )
        return removedCount
    }

    fun pasteStrokes(
        pageIndex: Int,
        store: DocumentInkStore,
        commandStack: InkCommandStack,
        pastedStrokes: List<InkStroke>
    ): Set<Long> {
        if (pastedStrokes.isEmpty()) return emptySet()
        val layer = store.getOrCreatePage(pageIndex)
        val before = ArrayList(layer.getStrokes())
        val after = ArrayList<InkStroke>(before.size + pastedStrokes.size)
        after.addAll(before)
        after.addAll(pastedStrokes)

        layer.setStrokes(after)
        commandStack.pushExecuted(
            InkCommand.PageSnapshotDelta(
                pageIndex = pageIndex,
                beforeStrokes = before,
                afterStrokes = after
            )
        )
        return pastedStrokes.mapTo(LinkedHashSet(pastedStrokes.size)) { it.id }
    }
}
