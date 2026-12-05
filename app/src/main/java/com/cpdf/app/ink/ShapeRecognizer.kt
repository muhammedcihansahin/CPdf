package com.cpdf.app.ink

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class ShapeType {
    LINE,
    CIRCLE,
    ELLIPSE,
    TRIANGLE,
    RECTANGLE
}

data class RecognizedShape(
    val type: ShapeType,
    val xPoints: FloatArray,
    val yPoints: FloatArray,
    val confidence: Float
)

object ShapeRecognizer {

    private const val RESAMPLE_COUNT = 64
    private const val LINE_SAMPLE_COUNT = 24
    private const val CIRCLE_SEGMENTS = 64
    private const val EDGE_SUBDIVISIONS = 12

    fun recognize(
        xPoints: FloatArray,
        yPoints: FloatArray,
        pointCount: Int
    ): RecognizedShape? {
        if (pointCount < 2 || xPoints.size < pointCount || yPoints.size < pointCount) {
            return null
        }

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var totalLength = 0f

        for (i in 0 until pointCount) {
            val x = xPoints[i]
            val y = yPoints[i]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            if (i > 0) {
                totalLength += hypot(x - xPoints[i - 1], y - yPoints[i - 1])
            }
        }

        val bboxW = maxX - minX
        val bboxH = maxY - minY
        val bboxDiag = hypot(bboxW, bboxH)
        if (totalLength < 18f || bboxDiag < 15f) {
            return null
        }

        val startX = xPoints[0]
        val startY = yPoints[0]
        val endX = xPoints[pointCount - 1]
        val endY = yPoints[pointCount - 1]
        val endDist = hypot(endX - startX, endY - startY)
        val straightness = endDist / totalLength

        // 1. Line candidate
        if (straightness >= 0.88f && endDist >= 15f) {
            var maxPerp = 0f
            for (i in 1 until pointCount - 1) {
                val dev = pointToSegmentDistance(
                    xPoints[i],
                    yPoints[i],
                    startX,
                    startY,
                    endX,
                    endY
                )
                if (dev > maxPerp) maxPerp = dev
            }
            if (maxPerp <= max(6f, endDist * 0.09f)) {
                return buildLineShape(startX, startY, endX, endY, straightness)
            }
        }

        // 2. Closed-loop check
        if (totalLength < bboxDiag * 1.75f || pointCount < 6) {
            return null
        }

        val resampledX = FloatArray(RESAMPLE_COUNT)
        val resampledY = FloatArray(RESAMPLE_COUNT)
        resamplePolyline(xPoints, yPoints, pointCount, totalLength, resampledX, resampledY)

        // Check closure (allow slight gap or slight end overlap)
        val window = 8
        var bestGap = endDist
        var bestStartIdx = 0
        var bestEndIdx = RESAMPLE_COUNT - 1
        for (i in 0 until window) {
            for (j in (RESAMPLE_COUNT - window) until RESAMPLE_COUNT) {
                val gap = hypot(resampledX[j] - resampledX[i], resampledY[j] - resampledY[i])
                if (gap < bestGap) {
                    bestGap = gap
                    bestStartIdx = i
                    bestEndIdx = j
                }
            }
        }
        val maxAllowedGap = max(24f, bboxDiag * 0.35f)
        if (bestGap > maxAllowedGap) {
            return null
        }

        // Trim overlapping tails if an internal overlap was significantly tighter than endpoints
        val loopStart: Int
        val loopEnd: Int
        if (bestGap + 3f < endDist && (bestEndIdx - bestStartIdx) >= RESAMPLE_COUNT / 2) {
            loopStart = bestStartIdx
            loopEnd = bestEndIdx
        } else {
            loopStart = 0
            loopEnd = RESAMPLE_COUNT - 1
        }
        val loopCount = loopEnd - loopStart + 1
        val loopX = FloatArray(loopCount)
        val loopY = FloatArray(loopCount)
        var lMinX = Float.POSITIVE_INFINITY
        var lMinY = Float.POSITIVE_INFINITY
        var lMaxX = Float.NEGATIVE_INFINITY
        var lMaxY = Float.NEGATIVE_INFINITY
        for (k in 0 until loopCount) {
            val lx = resampledX[loopStart + k]
            val ly = resampledY[loopStart + k]
            loopX[k] = lx
            loopY[k] = ly
            if (lx < lMinX) lMinX = lx
            if (lx > lMaxX) lMaxX = lx
            if (ly < lMinY) lMinY = ly
            if (ly > lMaxY) lMaxY = ly
        }
        val lBboxW = max(1f, lMaxX - lMinX)
        val lBboxH = max(1f, lMaxY - lMinY)
        val lBboxDiag = hypot(lBboxW, lBboxH)

        // 3. Evaluate Ellipse / Circle fit
        val cx = (lMinX + lMaxX) * 0.5f
        val cy = (lMinY + lMaxY) * 0.5f
        val rx = max(1f, lBboxW * 0.5f)
        val ry = max(1f, lBboxH * 0.5f)
        val avgRadius = sqrt(rx * ry)

        var sumRadErr = 0f
        var maxRadErr = 0f
        var octantMask = 0
        for (k in 0 until loopCount) {
            val dx = loopX[k] - cx
            val dy = loopY[k] - cy
            val rNorm = hypot(dx / rx, dy / ry)
            val err = abs(rNorm - 1f)
            sumRadErr += err
            if (err > maxRadErr) maxRadErr = err
            var angle = atan2(dy, dx)
            if (angle < 0f) angle += (2.0 * PI).toFloat()
            val oct = ((angle / (2.0 * PI)) * 8.0).toInt().coerceIn(0, 7)
            octantMask = octantMask or (1 shl oct)
        }
        val octantsCovered = Integer.bitCount(octantMask)
        val meanRadErr = sumRadErr / loopCount
        val ellipseEuclidMeanErr = meanRadErr * avgRadius
        val isEllipseValid = octantsCovered >= 7 && meanRadErr <= 0.14f && maxRadErr <= 0.30f

        // 4. Evaluate Polygon (Triangle / Rectangle) fit
        val polyFit = evaluatePolygonFit(loopX, loopY, loopCount, lBboxW, lBboxH, lBboxDiag)

        // 5. Choose best shape candidate
        if (polyFit != null) {
            val polyBeatsEllipse = !isEllipseValid || polyFit.meanEdgeError <= ellipseEuclidMeanErr * 0.90f
            if (polyBeatsEllipse) {
                return when (polyFit.type) {
                    ShapeType.TRIANGLE -> buildTriangleShape(polyFit.vx, polyFit.vy, polyFit.confidence)
                    ShapeType.RECTANGLE -> buildRectangleShape(
                        polyFit.vx,
                        polyFit.vy,
                        loopX,
                        loopY,
                        loopCount,
                        lMinX,
                        lMinY,
                        lMaxX,
                        lMaxY,
                        polyFit.confidence
                    )
                    else -> null
                }
            }
        }

        if (isEllipseValid) {
            val aspectRatio = min(rx, ry) / max(rx, ry)
            val confidence = (1f - meanRadErr).coerceIn(0f, 1f)
            return if (aspectRatio >= 0.82f) {
                val r = (rx + ry) * 0.5f
                buildEllipseShape(ShapeType.CIRCLE, cx, cy, r, r, confidence)
            } else {
                buildEllipseShape(ShapeType.ELLIPSE, cx, cy, rx, ry, confidence)
            }
        }

        return null
    }

    fun snapStroke(stroke: InkStroke, newStrokeId: Long): InkStroke? {
        val recognized = recognize(stroke.xPoints, stroke.yPoints, stroke.pointCount) ?: return null
        val count = recognized.xPoints.size
        val pressures = FloatArray(count) { 0.85f }
        val timestamps = FloatArray(count)
        val totalDuration = if (stroke.pointCount > 0) {
            max(1f, stroke.timestamps[stroke.pointCount - 1])
        } else {
            count * 8f
        }
        val denom = max(1, count - 1)

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (i in 0 until count) {
            val x = recognized.xPoints[i]
            val y = recognized.yPoints[i]
            timestamps[i] = totalDuration * (i.toFloat() / denom)
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }

        return InkStroke(
            id = newStrokeId,
            pageIndex = stroke.pageIndex,
            penType = stroke.penType,
            colorArgb = stroke.colorArgb,
            strokeWidthPt = stroke.strokeWidthPt,
            startTimeMs = stroke.startTimeMs,
            xPoints = recognized.xPoints,
            yPoints = recognized.yPoints,
            pressures = pressures,
            timestamps = timestamps,
            pointCount = count,
            minX = minX,
            minY = minY,
            maxX = maxX,
            maxY = maxY
        )
    }

    private class PolyFitCandidate(
        val type: ShapeType,
        val vx: FloatArray,
        val vy: FloatArray,
        val meanEdgeError: Float,
        val confidence: Float
    )

    private fun evaluatePolygonFit(
        loopX: FloatArray,
        loopY: FloatArray,
        loopCount: Int,
        bboxW: Float,
        bboxH: Float,
        bboxDiag: Float
    ): PolyFitCandidate? {
        val eps = max(5f, bboxDiag * 0.055f)
        val rdpIndices = douglasPeucker(loopX, loopY, loopCount, eps)
        if (rdpIndices.size < 3) return null

        val vertsX = ArrayList<Float>(rdpIndices.size)
        val vertsY = ArrayList<Float>(rdpIndices.size)
        for (idx in rdpIndices) {
            vertsX.add(loopX[idx])
            vertsY.add(loopY[idx])
        }

        // Remove duplicate closing point if RDP kept both endpoints close together
        val mergeDist = bboxDiag * 0.14f
        var changed = true
        while (changed && vertsX.size > 3) {
            changed = false
            for (i in vertsX.indices) {
                val next = (i + 1) % vertsX.size
                val d = hypot(vertsX[next] - vertsX[i], vertsY[next] - vertsY[i])
                if (d < mergeDist) {
                    vertsX[i] = (vertsX[i] + vertsX[next]) * 0.5f
                    vertsY[i] = (vertsY[i] + vertsY[next]) * 0.5f
                    vertsX.removeAt(next)
                    vertsY.removeAt(next)
                    changed = true
                    break
                }
            }
        }

        // Prune nearly collinear seam vertices (e.g., start/end falling mid-edge)
        while (vertsX.size > 3) {
            var largestAngle = 0f
            var largestIdx = -1
            for (i in vertsX.indices) {
                val angleDeg = interiorAngleDeg(vertsX, vertsY, i)
                if (angleDeg > largestAngle) {
                    largestAngle = angleDeg
                    largestIdx = i
                }
            }
            val thresholdDeg = if (vertsX.size == 5 || vertsX.size == 4) 148f else 156f
            if (largestIdx >= 0 && largestAngle >= thresholdDeg) {
                vertsX.removeAt(largestIdx)
                vertsY.removeAt(largestIdx)
            } else {
                break
            }
        }

        val vCount = vertsX.size
        if (vCount != 3 && vCount != 4) return null

        val vx = FloatArray(vCount) { vertsX[it] }
        val vy = FloatArray(vCount) { vertsY[it] }

        // Measure fit of all loop samples to polygon edges
        var sumDist = 0f
        var maxDist = 0f
        for (k in 0 until loopCount) {
            val px = loopX[k]
            val py = loopY[k]
            var bestEdgeDist = Float.POSITIVE_INFINITY
            for (e in 0 until vCount) {
                val ne = (e + 1) % vCount
                val d = pointToSegmentDistance(px, py, vx[e], vy[e], vx[ne], vy[ne])
                if (d < bestEdgeDist) bestEdgeDist = d
            }
            sumDist += bestEdgeDist
            if (bestEdgeDist > maxDist) maxDist = bestEdgeDist
        }
        val meanEdgeDist = sumDist / loopCount
        if (meanEdgeDist > bboxDiag * 0.065f || maxDist > bboxDiag * 0.16f) {
            return null
        }

        if (vCount == 3) {
            val area = polygonArea(vx, vy)
            if (area / (bboxW * bboxH) < 0.18f) return null
            val confidence = (1f - meanEdgeDist / bboxDiag).coerceIn(0f, 1f)
            return PolyFitCandidate(ShapeType.TRIANGLE, vx, vy, meanEdgeDist, confidence)
        }

        // Rectangle: verify convexity and interior angles near 90 degrees
        if (!isConvexQuad(vx, vy)) return null
        var sumAngleDev = 0f
        for (i in 0 until 4) {
            val angle = interiorAngleDeg(vertsX, vertsY, i)
            if (angle < 58f || angle > 122f) return null
            sumAngleDev += abs(angle - 90f)
        }
        if (sumAngleDev / 4f > 18f) return null

        val confidence = (1f - meanEdgeDist / bboxDiag).coerceIn(0f, 1f)
        return PolyFitCandidate(ShapeType.RECTANGLE, vx, vy, meanEdgeDist, confidence)
    }

    private fun buildLineShape(
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        straightness: Float
    ): RecognizedShape {
        var endX = x1
        var endY = y1
        val dx = endX - x0
        val dy = endY - y0
        val angleDeg = abs(Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))).toFloat()
        if (angleDeg <= 5f || angleDeg >= 175f) {
            endY = y0
        } else if (abs(angleDeg - 90f) <= 5f) {
            endX = x0
        }

        val outX = FloatArray(LINE_SAMPLE_COUNT)
        val outY = FloatArray(LINE_SAMPLE_COUNT)
        val denom = (LINE_SAMPLE_COUNT - 1).toFloat()
        for (i in 0 until LINE_SAMPLE_COUNT) {
            val t = i / denom
            outX[i] = x0 + (endX - x0) * t
            outY[i] = y0 + (endY - y0) * t
        }
        return RecognizedShape(ShapeType.LINE, outX, outY, straightness.coerceIn(0f, 1f))
    }

    private fun buildEllipseShape(
        type: ShapeType,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        confidence: Float
    ): RecognizedShape {
        val count = CIRCLE_SEGMENTS + 1
        val outX = FloatArray(count)
        val outY = FloatArray(count)
        for (k in 0 until count) {
            val angle = (2.0 * PI * (k % CIRCLE_SEGMENTS)) / CIRCLE_SEGMENTS
            outX[k] = cx + rx * cos(angle).toFloat()
            outY[k] = cy + ry * sin(angle).toFloat()
        }
        return RecognizedShape(type, outX, outY, confidence)
    }

    private fun buildTriangleShape(
        vx: FloatArray,
        vy: FloatArray,
        confidence: Float
    ): RecognizedShape {
        return sampleClosedPolygon(ShapeType.TRIANGLE, vx, vy, confidence)
    }

    private fun buildRectangleShape(
        vx: FloatArray,
        vy: FloatArray,
        loopX: FloatArray,
        loopY: FloatArray,
        loopCount: Int,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        confidence: Float
    ): RecognizedShape {
        // Determine dominant orientation from longest quad edge
        var bestLen = 0f
        var bestAngleRad = 0.0
        for (i in 0 until 4) {
            val ni = (i + 1) % 4
            val dx = vx[ni] - vx[i]
            val dy = vy[ni] - vy[i]
            val len = hypot(dx, dy)
            if (len > bestLen) {
                bestLen = len
                bestAngleRad = atan2(dy.toDouble(), dx.toDouble())
            }
        }
        var mod90Deg = abs(Math.toDegrees(bestAngleRad)) % 90.0
        if (mod90Deg > 45.0) mod90Deg = 90.0 - mod90Deg

        val rectX: FloatArray
        val rectY: FloatArray
        if (mod90Deg <= 12.0) {
            rectX = floatArrayOf(minX, maxX, maxX, minX)
            rectY = floatArrayOf(minY, minY, maxY, maxY)
        } else {
            val ux = cos(bestAngleRad).toFloat()
            val uy = sin(bestAngleRad).toFloat()
            val normX = -uy
            val normY = ux
            var minU = Float.POSITIVE_INFINITY
            var maxU = Float.NEGATIVE_INFINITY
            var minV = Float.POSITIVE_INFINITY
            var maxV = Float.NEGATIVE_INFINITY
            for (k in 0 until loopCount) {
                val u = loopX[k] * ux + loopY[k] * uy
                val v = loopX[k] * normX + loopY[k] * normY
                if (u < minU) minU = u
                if (u > maxU) maxU = u
                if (v < minV) minV = v
                if (v > maxV) maxV = v
            }
            rectX = floatArrayOf(
                minU * ux + minV * normX,
                maxU * ux + minV * normX,
                maxU * ux + maxV * normX,
                minU * ux + maxV * normX
            )
            rectY = floatArrayOf(
                minU * uy + minV * normY,
                maxU * uy + minV * normY,
                maxU * uy + maxV * normY,
                minU * uy + maxV * normY
            )
        }
        return sampleClosedPolygon(ShapeType.RECTANGLE, rectX, rectY, confidence)
    }

    private fun sampleClosedPolygon(
        type: ShapeType,
        vx: FloatArray,
        vy: FloatArray,
        confidence: Float
    ): RecognizedShape {
        val sides = vx.size
        val totalPts = sides * EDGE_SUBDIVISIONS + 1
        val outX = FloatArray(totalPts)
        val outY = FloatArray(totalPts)
        var outIdx = 0
        for (s in 0 until sides) {
            val ns = (s + 1) % sides
            val x0 = vx[s]
            val y0 = vy[s]
            val x1 = vx[ns]
            val y1 = vy[ns]
            for (step in 0 until EDGE_SUBDIVISIONS) {
                val t = step.toFloat() / EDGE_SUBDIVISIONS
                outX[outIdx] = x0 + (x1 - x0) * t
                outY[outIdx] = y0 + (y1 - y0) * t
                outIdx++
            }
        }
        outX[outIdx] = vx[0]
        outY[outIdx] = vy[0]
        return RecognizedShape(type, outX, outY, confidence)
    }

    private fun resamplePolyline(
        xs: FloatArray,
        ys: FloatArray,
        count: Int,
        totalLength: Float,
        outX: FloatArray,
        outY: FloatArray
    ) {
        val m = outX.size
        val step = totalLength / max(1, m - 1)
        outX[0] = xs[0]
        outY[0] = ys[0]

        var prevX = xs[0]
        var prevY = ys[0]
        var accDist = 0f
        var outIdx = 1
        var srcIdx = 1

        while (srcIdx < count && outIdx < m) {
            val currX = xs[srcIdx]
            val currY = ys[srcIdx]
            val segLen = hypot(currX - prevX, currY - prevY)
            if (accDist + segLen >= step && segLen > 1e-6f) {
                val t = (step - accDist) / segLen
                val nx = prevX + (currX - prevX) * t
                val ny = prevY + (currY - prevY) * t
                outX[outIdx] = nx
                outY[outIdx] = ny
                outIdx++
                prevX = nx
                prevY = ny
                accDist = 0f
            } else {
                accDist += segLen
                prevX = currX
                prevY = currY
                srcIdx++
            }
        }

        while (outIdx < m) {
            outX[outIdx] = xs[count - 1]
            outY[outIdx] = ys[count - 1]
            outIdx++
        }
    }

    private fun douglasPeucker(
        xs: FloatArray,
        ys: FloatArray,
        count: Int,
        epsilon: Float
    ): List<Int> {
        if (count <= 2) return (0 until count).toList()
        val keep = BooleanArray(count)
        keep[0] = true
        keep[count - 1] = true

        val stackStart = IntArray(count)
        val stackEnd = IntArray(count)
        var top = 0
        stackStart[0] = 0
        stackEnd[0] = count - 1

        while (top >= 0) {
            val s = stackStart[top]
            val e = stackEnd[top]
            top--
            if (e - s <= 1) continue

            var maxDist = 0f
            var splitIdx = -1
            for (i in s + 1 until e) {
                val d = pointToSegmentDistance(xs[i], ys[i], xs[s], ys[s], xs[e], ys[e])
                if (d > maxDist) {
                    maxDist = d
                    splitIdx = i
                }
            }

            if (splitIdx != -1 && maxDist > epsilon) {
                keep[splitIdx] = true
                top++
                stackStart[top] = s
                stackEnd[top] = splitIdx
                top++
                stackStart[top] = splitIdx
                stackEnd[top] = e
            }
        }

        val indices = ArrayList<Int>(count)
        for (i in 0 until count) {
            if (keep[i]) indices.add(i)
        }
        return indices
    }

    private fun interiorAngleDeg(vx: List<Float>, vy: List<Float>, idx: Int): Float {
        val n = vx.size
        val prev = (idx - 1 + n) % n
        val next = (idx + 1) % n
        val ax = vx[prev] - vx[idx]
        val ay = vy[prev] - vy[idx]
        val bx = vx[next] - vx[idx]
        val by = vy[next] - vy[idx]
        val lenA = hypot(ax, ay)
        val lenB = hypot(bx, by)
        if (lenA <= 1e-4f || lenB <= 1e-4f) return 180f
        val dot = ((ax * bx + ay * by) / (lenA * lenB)).coerceIn(-1f, 1f)
        return Math.toDegrees(acos(dot.toDouble())).toFloat()
    }

    private fun polygonArea(vx: FloatArray, vy: FloatArray): Float {
        var sum = 0f
        val n = vx.size
        for (i in 0 until n) {
            val ni = (i + 1) % n
            sum += vx[i] * vy[ni] - vx[ni] * vy[i]
        }
        return abs(sum) * 0.5f
    }

    private fun isConvexQuad(vx: FloatArray, vy: FloatArray): Boolean {
        var sign = 0
        for (i in 0 until 4) {
            val i1 = (i + 1) % 4
            val i2 = (i + 2) % 4
            val cross = (vx[i1] - vx[i]) * (vy[i2] - vy[i1]) -
                (vy[i1] - vy[i]) * (vx[i2] - vx[i1])
            if (abs(cross) > 1e-4f) {
                val s = if (cross > 0f) 1 else -1
                if (sign == 0) {
                    sign = s
                } else if (sign != s) {
                    return false
                }
            }
        }
        return sign != 0
    }

    private fun pointToSegmentDistance(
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
        if (lenSq <= 1e-6f) return hypot(px - ax, py - ay)
        val t = (((px - ax) * abx + (py - ay) * aby) / lenSq).coerceIn(0f, 1f)
        return hypot(px - (ax + t * abx), py - (ay + t * aby))
    }
}
