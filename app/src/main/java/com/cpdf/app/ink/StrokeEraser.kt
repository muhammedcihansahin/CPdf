package com.cpdf.app.ink

import com.cpdf.app.model.EraserMode
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

sealed interface AreaSplitResult {
    data object Unchanged : AreaSplitResult
    data class Modified(val replacements: List<InkStroke>) : AreaSplitResult
}

object StrokeEraser {

    private const val MIN_SUB_STROKE_LENGTH_PT = 0.5f

    fun splitStrokeByCircle(
        stroke: InkStroke,
        cx: Float,
        cy: Float,
        radiusPt: Float,
        nextStrokeId: () -> Long
    ): AreaSplitResult {
        val r = radiusPt.coerceAtLeast(0.5f)
        if (!stroke.intersectsBounds(cx, cy, cx, cy, padding = r)) {
            return AreaSplitResult.Unchanged
        }

        val count = stroke.pointCount
        val xs = stroke.xPoints
        val ys = stroke.yPoints
        val ps = stroke.pressures
        val ts = stroke.timestamps
        val rSq = r * r

        if (count == 1) {
            val dx = xs[0] - cx
            val dy = ys[0] - cy
            return if (dx * dx + dy * dy <= rSq) {
                AreaSplitResult.Modified(emptyList())
            } else {
                AreaSplitResult.Unchanged
            }
        }

        var wasModified = false
        val replacements = ArrayList<InkStroke>(2)
        val builder = SubStrokeBuilder()

        fun flushBuilder() {
            if (builder.count >= 2 && builder.totalLength >= MIN_SUB_STROKE_LENGTH_PT) {
                replacements.add(builder.build(stroke, nextStrokeId()))
            }
            builder.reset()
        }

        for (i in 0 until count - 1) {
            val ax = xs[i]
            val ay = ys[i]
            val ap = ps[i]
            val at = ts[i]

            val bx = xs[i + 1]
            val by = ys[i + 1]
            val bp = ps[i + 1]
            val bt = ts[i + 1]

            val dx = bx - ax
            val dy = by - ay
            val a = dx * dx + dy * dy

            if (a <= 1e-6f) {
                val fx = ax - cx
                val fy = ay - cy
                if (fx * fx + fy * fy <= rSq) {
                    wasModified = true
                    flushBuilder()
                } else {
                    builder.ensurePoint(ax, ay, ap, at)
                }
                continue
            }

            val fx = ax - cx
            val fy = ay - cy
            val b = 2f * (fx * dx + fy * dy)
            val c = fx * fx + fy * fy - rSq
            val disc = b * b - 4f * a * c

            if (disc <= 0f) {
                builder.ensurePoint(ax, ay, ap, at)
                builder.appendPoint(bx, by, bp, bt)
                continue
            }

            val sqrtDisc = sqrt(disc)
            val denom = 2f * a
            val t1 = (-b - sqrtDisc) / denom
            val t2 = (-b + sqrtDisc) / denom

            when {
                // Segment completely outside circle
                t2 <= 0f || t1 >= 1f -> {
                    builder.ensurePoint(ax, ay, ap, at)
                    builder.appendPoint(bx, by, bp, bt)
                }
                // Segment completely inside circle
                t1 <= 0f && t2 >= 1f -> {
                    wasModified = true
                    flushBuilder()
                }
                // Segment crosses through circle: enters at t1, exits at t2
                t1 > 0f && t2 < 1f -> {
                    wasModified = true
                    builder.ensurePoint(ax, ay, ap, at)
                    builder.appendPoint(
                        ax + dx * t1,
                        ay + dy * t1,
                        ap + (bp - ap) * t1,
                        at + (bt - at) * t1
                    )
                    flushBuilder()

                    builder.ensurePoint(
                        ax + dx * t2,
                        ay + dy * t2,
                        ap + (bp - ap) * t2,
                        at + (bt - at) * t2
                    )
                    builder.appendPoint(bx, by, bp, bt)
                }
                // Segment starts outside and enters circle at t1
                t1 > 0f && t2 >= 1f -> {
                    wasModified = true
                    builder.ensurePoint(ax, ay, ap, at)
                    builder.appendPoint(
                        ax + dx * t1,
                        ay + dy * t1,
                        ap + (bp - ap) * t1,
                        at + (bt - at) * t1
                    )
                    flushBuilder()
                }
                // Segment starts inside and exits circle at t2 (t1 <= 0f && t2 < 1f)
                else -> {
                    wasModified = true
                    flushBuilder()
                    builder.ensurePoint(
                        ax + dx * t2,
                        ay + dy * t2,
                        ap + (bp - ap) * t2,
                        at + (bt - at) * t2
                    )
                    builder.appendPoint(bx, by, bp, bt)
                }
            }
        }

        flushBuilder()

        return if (!wasModified) {
            AreaSplitResult.Unchanged
        } else {
            AreaSplitResult.Modified(replacements)
        }
    }

    fun eraseAtPoint(
        layer: PageInkLayer,
        pageX: Float,
        pageY: Float,
        radiusPt: Float,
        mode: EraserMode,
        nextStrokeId: () -> Long,
        outRemovedIds: MutableList<Long>? = null
    ): Boolean {
        if (layer.strokeCount == 0) return false
        var anyModified = false

        when (mode) {
            EraserMode.STROKE -> {
                val strokes = layer.getStrokes()
                for (i in strokes.indices.reversed()) {
                    val stroke = strokes[i]
                    if (stroke.intersectsCircle(pageX, pageY, radiusPt)) {
                        layer.removeStrokeById(stroke.id)
                        outRemovedIds?.add(stroke.id)
                        anyModified = true
                    }
                }
            }
            EraserMode.AREA -> {
                val snapshot = ArrayList(layer.getStrokes())
                for (i in snapshot.indices) {
                    val stroke = snapshot[i]
                    if (!stroke.intersectsBounds(pageX, pageY, pageX, pageY, padding = radiusPt)) {
                        continue
                    }
                    when (val split = splitStrokeByCircle(stroke, pageX, pageY, radiusPt, nextStrokeId)) {
                        is AreaSplitResult.Unchanged -> Unit
                        is AreaSplitResult.Modified -> {
                            layer.replaceStroke(stroke.id, split.replacements)
                            outRemovedIds?.add(stroke.id)
                            anyModified = true
                        }
                    }
                }
            }
        }

        return anyModified
    }

    fun eraseAlongSegment(
        layer: PageInkLayer,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        radiusPt: Float,
        mode: EraserMode,
        nextStrokeId: () -> Long,
        outRemovedIds: MutableList<Long>? = null
    ): Boolean {
        if (layer.strokeCount == 0) return false
        val dx = x1 - x0
        val dy = y1 - y0
        val dist = hypot(dx, dy)
        val step = max(2f, radiusPt * 0.45f)
        val steps = if (dist <= step) 1 else ceil(dist / step).toInt().coerceIn(1, 48)
        var anyModified = false
        for (s in 0..steps) {
            val t = s.toFloat() / steps
            if (eraseAtPoint(
                    layer = layer,
                    pageX = x0 + dx * t,
                    pageY = y0 + dy * t,
                    radiusPt = radiusPt,
                    mode = mode,
                    nextStrokeId = nextStrokeId,
                    outRemovedIds = outRemovedIds
                )
            ) {
                anyModified = true
            }
        }
        return anyModified
    }

    private class SubStrokeBuilder {
        var xs = FloatArray(32)
        var ys = FloatArray(32)
        var ps = FloatArray(32)
        var ts = FloatArray(32)
        var count = 0
        var totalLength = 0f

        fun reset() {
            count = 0
            totalLength = 0f
        }

        fun ensurePoint(x: Float, y: Float, p: Float, t: Float) {
            if (count > 0) {
                val dx = x - xs[count - 1]
                val dy = y - ys[count - 1]
                if (dx * dx + dy * dy <= 1e-6f) return
            }
            appendPoint(x, y, p, t)
        }

        fun appendPoint(x: Float, y: Float, p: Float, t: Float) {
            if (count >= xs.size) {
                val newCap = xs.size * 2
                xs = xs.copyOf(newCap)
                ys = ys.copyOf(newCap)
                ps = ps.copyOf(newCap)
                ts = ts.copyOf(newCap)
            }
            if (count > 0) {
                totalLength += hypot(x - xs[count - 1], y - ys[count - 1])
            }
            xs[count] = x
            ys[count] = y
            ps[count] = p
            ts[count] = t
            count++
        }

        fun build(template: InkStroke, newId: Long): InkStroke {
            var loX = Float.POSITIVE_INFINITY
            var loY = Float.POSITIVE_INFINITY
            var hiX = Float.NEGATIVE_INFINITY
            var hiY = Float.NEGATIVE_INFINITY
            for (i in 0 until count) {
                val x = xs[i]
                val y = ys[i]
                if (x < loX) loX = x
                if (x > hiX) hiX = x
                if (y < loY) loY = y
                if (y > hiY) hiY = y
            }
            return InkStroke(
                id = newId,
                pageIndex = template.pageIndex,
                penType = template.penType,
                colorArgb = template.colorArgb,
                strokeWidthPt = template.strokeWidthPt,
                startTimeMs = template.startTimeMs,
                xPoints = xs.copyOf(count),
                yPoints = ys.copyOf(count),
                pressures = ps.copyOf(count),
                timestamps = ts.copyOf(count),
                pointCount = count,
                minX = loX,
                minY = loY,
                maxX = hiX,
                maxY = hiY
            )
        }
    }
}
