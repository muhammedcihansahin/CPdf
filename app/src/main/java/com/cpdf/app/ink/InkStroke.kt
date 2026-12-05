package com.cpdf.app.ink

import com.cpdf.app.model.PenType
import kotlin.math.max
import kotlin.math.min

class InkStroke(
    val id: Long,
    val pageIndex: Int,
    val penType: PenType,
    val colorArgb: Int,
    val strokeWidthPt: Float,
    val startTimeMs: Long,
    val xPoints: FloatArray,
    val yPoints: FloatArray,
    val pressures: FloatArray,
    val timestamps: FloatArray,
    val pointCount: Int,
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float
) {
    init {
        require(pointCount > 0) { "InkStroke must contain at least 1 point" }
        require(
            xPoints.size >= pointCount &&
                yPoints.size >= pointCount &&
                pressures.size >= pointCount &&
                timestamps.size >= pointCount
        ) { "Point buffers must be at least pointCount ($pointCount)" }
    }

    fun intersectsBounds(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        padding: Float = 0f
    ): Boolean {
        val halfStroke = strokeWidthPt * 0.5f + padding
        return maxX + halfStroke >= left &&
            minX - halfStroke <= right &&
            maxY + halfStroke >= top &&
            minY - halfStroke <= bottom
    }

    fun distanceToPointSquared(px: Float, py: Float): Float {
        if (pointCount == 1) {
            val dx = px - xPoints[0]
            val dy = py - yPoints[0]
            return dx * dx + dy * dy
        }
        var bestDistSq = Float.POSITIVE_INFINITY
        for (i in 0 until pointCount - 1) {
            val ax = xPoints[i]
            val ay = yPoints[i]
            val bx = xPoints[i + 1]
            val by = yPoints[i + 1]
            val distSq = pointToSegmentDistanceSquared(px, py, ax, ay, bx, by)
            if (distSq < bestDistSq) {
                bestDistSq = distSq
            }
        }
        return bestDistSq
    }

    fun intersectsCircle(cx: Float, cy: Float, radius: Float): Boolean {
        val effectiveRadius = radius.coerceAtLeast(0f) + strokeWidthPt * 0.5f
        if (!intersectsBounds(cx, cy, cx, cy, padding = radius.coerceAtLeast(0f))) {
            return false
        }
        return distanceToPointSquared(cx, cy) <= effectiveRadius * effectiveRadius
    }

    companion object {
        const val DEFAULT_INK_COLOR: Int = 0xFF1D4ED8.toInt()
        const val DEFAULT_STROKE_WIDTH_PT: Float = 2.4f

        private fun pointToSegmentDistanceSquared(
            px: Float,
            py: Float,
            ax: Float,
            ay: Float,
            bx: Float,
            by: Float
        ): Float {
            val abx = bx - ax
            val aby = by - ay
            val lenSq = abx * abx + aby * aby
            if (lenSq <= 1e-6f) {
                val dx = px - ax
                val dy = py - ay
                return dx * dx + dy * dy
            }
            val t = (((px - ax) * abx + (py - ay) * aby) / lenSq).coerceIn(0f, 1f)
            val projX = ax + t * abx
            val projY = ay + t * aby
            val dx = px - projX
            val dy = py - projY
            return dx * dx + dy * dy
        }
    }
}

class InkStrokeBuffer(initialCapacity: Int = 256) {
    var id: Long = -1L
        private set
    var pageIndex: Int = -1
        private set
    var penType: PenType = PenType.BALLPOINT
        private set
    var colorArgb: Int = InkStroke.DEFAULT_INK_COLOR
        private set
    var strokeWidthPt: Float = InkStroke.DEFAULT_STROKE_WIDTH_PT
        private set
    var startTimeMs: Long = 0L
        private set

    var xPoints: FloatArray = FloatArray(initialCapacity.coerceAtLeast(16))
        private set
    var yPoints: FloatArray = FloatArray(initialCapacity.coerceAtLeast(16))
        private set
    var pressures: FloatArray = FloatArray(initialCapacity.coerceAtLeast(16))
        private set
    var timestamps: FloatArray = FloatArray(initialCapacity.coerceAtLeast(16))
        private set

    var pointCount: Int = 0
        private set
    var minX: Float = 0f
        private set
    var minY: Float = 0f
        private set
    var maxX: Float = 0f
        private set
    var maxY: Float = 0f
        private set

    fun begin(
        id: Long,
        pageIndex: Int,
        penType: PenType,
        colorArgb: Int,
        strokeWidthPt: Float,
        startTimeMs: Long
    ) {
        this.id = id
        this.pageIndex = pageIndex
        this.penType = penType
        this.colorArgb = colorArgb
        this.strokeWidthPt = strokeWidthPt.coerceAtLeast(0.25f)
        this.startTimeMs = startTimeMs
        this.pointCount = 0
        this.minX = Float.POSITIVE_INFINITY
        this.minY = Float.POSITIVE_INFINITY
        this.maxX = Float.NEGATIVE_INFINITY
        this.maxY = Float.NEGATIVE_INFINITY
    }

    fun addPoint(
        x: Float,
        y: Float,
        pressure: Float,
        timeMs: Long,
        minDistancePt: Float = 0.15f
    ): Boolean {
        if (pageIndex < 0) return false
        val count = pointCount
        if (count > 0) {
            val dx = x - xPoints[count - 1]
            val dy = y - yPoints[count - 1]
            if (dx * dx + dy * dy < minDistancePt * minDistancePt) {
                return false
            }
        }
        ensureCapacity(count + 1)
        xPoints[count] = x
        yPoints[count] = y
        pressures[count] = pressure.coerceIn(0.05f, 1.5f)
        timestamps[count] = max(0f, (timeMs - startTimeMs).toFloat())
        pointCount = count + 1

        if (count == 0) {
            minX = x
            maxX = x
            minY = y
            maxY = y
        } else {
            minX = min(minX, x)
            maxX = max(maxX, x)
            minY = min(minY, y)
            maxY = max(maxY, y)
        }
        return true
    }

    fun replacePoints(
        xs: FloatArray,
        ys: FloatArray,
        count: Int,
        pressure: Float = 0.85f
    ) {
        if (pageIndex < 0 || count <= 0) return
        ensureCapacity(count)
        val clampedPressure = pressure.coerceIn(0.05f, 1.5f)
        val totalDuration = if (pointCount > 0) max(1f, timestamps[pointCount - 1]) else (count * 8f)
        var loX = Float.POSITIVE_INFINITY
        var loY = Float.POSITIVE_INFINITY
        var hiX = Float.NEGATIVE_INFINITY
        var hiY = Float.NEGATIVE_INFINITY
        val denom = max(1, count - 1)
        for (i in 0 until count) {
            val px = xs[i]
            val py = ys[i]
            xPoints[i] = px
            yPoints[i] = py
            pressures[i] = clampedPressure
            timestamps[i] = totalDuration * (i.toFloat() / denom)
            loX = min(loX, px)
            hiX = max(hiX, px)
            loY = min(loY, py)
            hiY = max(hiY, py)
        }
        pointCount = count
        minX = loX
        minY = loY
        maxX = hiX
        maxY = hiY
    }

    fun toImmutableStroke(): InkStroke {
        val count = pointCount
        require(count > 0 && pageIndex >= 0) { "Cannot commit empty InkStrokeBuffer" }
        return InkStroke(
            id = id,
            pageIndex = pageIndex,
            penType = penType,
            colorArgb = colorArgb,
            strokeWidthPt = strokeWidthPt,
            startTimeMs = startTimeMs,
            xPoints = xPoints.copyOf(count),
            yPoints = yPoints.copyOf(count),
            pressures = pressures.copyOf(count),
            timestamps = timestamps.copyOf(count),
            pointCount = count,
            minX = minX,
            minY = minY,
            maxX = maxX,
            maxY = maxY
        )
    }

    fun clear() {
        id = -1L
        pageIndex = -1
        pointCount = 0
        minX = 0f
        minY = 0f
        maxX = 0f
        maxY = 0f
    }

    private fun ensureCapacity(required: Int) {
        if (required <= xPoints.size) return
        val newCap = max(required, xPoints.size * 2)
        xPoints = xPoints.copyOf(newCap)
        yPoints = yPoints.copyOf(newCap)
        pressures = pressures.copyOf(newCap)
        timestamps = timestamps.copyOf(newCap)
    }
}
