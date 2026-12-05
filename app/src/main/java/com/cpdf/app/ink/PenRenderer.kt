package com.cpdf.app.ink

import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.LruCache
import com.cpdf.app.model.PenType
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

class PenRenderer {

    private val pathCache = LruCache<Long, Path>(512)
    private val livePath = Path()

    private var scratchLeftX = FloatArray(256)
    private var scratchLeftY = FloatArray(256)
    private var scratchRightX = FloatArray(256)
    private var scratchRightY = FloatArray(256)
    private var scratchRadii = FloatArray(256)

    // Pre-allocated paints (zero-GC during draw)
    private val ballpointStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val ballpointFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val fountainFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val highlighterStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.SQUARE
        strokeJoin = Paint.Join.BEVEL
        blendMode = BlendMode.MULTIPLY
    }

    private val highlighterFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        blendMode = BlendMode.MULTIPLY
    }

    fun setNightPaperMode(enabled: Boolean) {
        val mode = if (enabled) BlendMode.SCREEN else BlendMode.MULTIPLY
        highlighterStrokePaint.blendMode = mode
        highlighterFillPaint.blendMode = mode
    }

    fun drawPageStrokes(
        canvas: Canvas,
        strokes: List<InkStroke>,
        visLeftPt: Float,
        visTopPt: Float,
        visRightPt: Float,
        visBottomPt: Float
    ) {
        for (i in strokes.indices) {
            val stroke = strokes[i]
            if (!stroke.intersectsBounds(visLeftPt, visTopPt, visRightPt, visBottomPt)) {
                continue
            }
            drawCommittedStroke(canvas, stroke)
        }
    }

    fun drawCommittedStroke(canvas: Canvas, stroke: InkStroke) {
        val count = stroke.pointCount
        if (count <= 0) return

        if (count == 1) {
            drawSinglePoint(
                canvas = canvas,
                x = stroke.xPoints[0],
                y = stroke.yPoints[0],
                pressure = stroke.pressures[0],
                penType = stroke.penType,
                colorArgb = stroke.colorArgb,
                widthPt = stroke.strokeWidthPt
            )
            return
        }

        var path = pathCache.get(stroke.id)
        if (path == null) {
            path = Path()
            when (stroke.penType) {
                PenType.BALLPOINT,
                PenType.HIGHLIGHTER -> buildCenterlinePath(stroke.xPoints, stroke.yPoints, count, path)
                PenType.FOUNTAIN -> buildFountainRibbonPath(
                    stroke.xPoints,
                    stroke.yPoints,
                    stroke.pressures,
                    stroke.timestamps,
                    count,
                    stroke.strokeWidthPt,
                    path
                )
            }
            pathCache.put(stroke.id, path)
        }

        drawBuiltPath(
            canvas = canvas,
            path = path,
            penType = stroke.penType,
            colorArgb = stroke.colorArgb,
            widthPt = stroke.strokeWidthPt
        )
    }

    fun drawLiveStroke(canvas: Canvas, buffer: InkStrokeBuffer) {
        val count = buffer.pointCount
        if (count <= 0) return

        if (count == 1) {
            drawSinglePoint(
                canvas = canvas,
                x = buffer.xPoints[0],
                y = buffer.yPoints[0],
                pressure = buffer.pressures[0],
                penType = buffer.penType,
                colorArgb = buffer.colorArgb,
                widthPt = buffer.strokeWidthPt
            )
            return
        }

        when (buffer.penType) {
            PenType.BALLPOINT,
            PenType.HIGHLIGHTER -> buildCenterlinePath(
                buffer.xPoints,
                buffer.yPoints,
                count,
                livePath
            )
            PenType.FOUNTAIN -> buildFountainRibbonPath(
                buffer.xPoints,
                buffer.yPoints,
                buffer.pressures,
                buffer.timestamps,
                count,
                buffer.strokeWidthPt,
                livePath
            )
        }

        drawBuiltPath(
            canvas = canvas,
            path = livePath,
            penType = buffer.penType,
            colorArgb = buffer.colorArgb,
            widthPt = buffer.strokeWidthPt
        )
    }

    fun drawPreviewCurve(
        canvas: Canvas,
        viewWidth: Float,
        viewHeight: Float,
        penType: PenType,
        colorArgb: Int,
        widthPt: Float,
        displayScale: Float
    ) {
        if (viewWidth <= 0f || viewHeight <= 0f) return
        val sampleCount = 24
        ensureScratchCapacity(sampleCount)
        val padX = 24f * displayScale / 2.2f
        val startX = padX.coerceAtMost(viewWidth * 0.15f)
        val endX = (viewWidth - startX).coerceAtLeast(startX + 10f)
        val midY = viewHeight * 0.5f
        val ampY = viewHeight * 0.24f

        val xs = FloatArray(sampleCount)
        val ys = FloatArray(sampleCount)
        val ps = FloatArray(sampleCount)
        val ts = FloatArray(sampleCount)
        for (i in 0 until sampleCount) {
            val t = i.toFloat() / (sampleCount - 1)
            xs[i] = startX + (endX - startX) * t
            ys[i] = midY - sin(t * Math.PI * 2.0).toFloat() * ampY
            ps[i] = 0.45f + 0.6f * sin(t * Math.PI).toFloat()
            ts[i] = i * 16f
        }

        val scaledWidth = (widthPt * displayScale).coerceIn(2f, viewHeight * 0.65f)
        when (penType) {
            PenType.BALLPOINT,
            PenType.HIGHLIGHTER -> buildCenterlinePath(xs, ys, sampleCount, livePath)
            PenType.FOUNTAIN -> buildFountainRibbonPath(
                xs,
                ys,
                ps,
                ts,
                sampleCount,
                scaledWidth,
                livePath
            )
        }
        drawBuiltPath(canvas, livePath, penType, colorArgb, scaledWidth)
    }

    fun evictStroke(strokeId: Long) {
        pathCache.remove(strokeId)
    }

    fun clearCache() {
        pathCache.evictAll()
    }

    private fun drawSinglePoint(
        canvas: Canvas,
        x: Float,
        y: Float,
        pressure: Float,
        penType: PenType,
        colorArgb: Int,
        widthPt: Float
    ) {
        when (penType) {
            PenType.BALLPOINT -> {
                ballpointFillPaint.color = colorArgb
                canvas.drawCircle(x, y, widthPt * 0.5f, ballpointFillPaint)
            }
            PenType.FOUNTAIN -> {
                fountainFillPaint.color = colorArgb
                val pFactor = (0.45f + 0.70f * pressure.coerceIn(0.1f, 1.25f))
                canvas.drawCircle(x, y, (widthPt * 0.5f * pFactor).coerceAtLeast(0.3f), fountainFillPaint)
            }
            PenType.HIGHLIGHTER -> {
                highlighterFillPaint.color = colorArgb
                highlighterFillPaint.alpha = computeHighlighterAlpha(colorArgb)
                val half = widthPt * 0.5f
                canvas.drawRect(x - half, y - half, x + half, y + half, highlighterFillPaint)
            }
        }
    }

    private fun drawBuiltPath(
        canvas: Canvas,
        path: Path,
        penType: PenType,
        colorArgb: Int,
        widthPt: Float
    ) {
        when (penType) {
            PenType.BALLPOINT -> {
                ballpointStrokePaint.color = colorArgb
                ballpointStrokePaint.strokeWidth = widthPt
                canvas.drawPath(path, ballpointStrokePaint)
            }
            PenType.FOUNTAIN -> {
                fountainFillPaint.color = colorArgb
                canvas.drawPath(path, fountainFillPaint)
            }
            PenType.HIGHLIGHTER -> {
                highlighterStrokePaint.color = colorArgb
                highlighterStrokePaint.alpha = computeHighlighterAlpha(colorArgb)
                highlighterStrokePaint.strokeWidth = widthPt
                canvas.drawPath(path, highlighterStrokePaint)
            }
        }
    }

    private fun buildCenterlinePath(
        xs: FloatArray,
        ys: FloatArray,
        count: Int,
        outPath: Path
    ) {
        outPath.reset()
        outPath.fillType = Path.FillType.WINDING
        outPath.moveTo(xs[0], ys[0])
        if (count == 2) {
            outPath.lineTo(xs[1], ys[1])
        } else {
            for (i in 1 until count - 1) {
                val midX = (xs[i] + xs[i + 1]) * 0.5f
                val midY = (ys[i] + ys[i + 1]) * 0.5f
                outPath.quadTo(xs[i], ys[i], midX, midY)
            }
            outPath.lineTo(xs[count - 1], ys[count - 1])
        }
    }

    private fun buildFountainRibbonPath(
        xs: FloatArray,
        ys: FloatArray,
        pressures: FloatArray,
        timestamps: FloatArray,
        count: Int,
        baseWidthPt: Float,
        outPath: Path
    ) {
        ensureScratchCapacity(count)
        val halfBase = baseWidthPt * 0.5f
        var emaVel = 0f

        for (i in 0 until count) {
            val pressureFactor = 0.45f + 0.70f * pressures[i].coerceIn(0.1f, 1.25f)
            val speedFactor = if (i == 0) {
                1.05f
            } else {
                val dt = max(1f, timestamps[i] - timestamps[i - 1])
                val dist = hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
                val vel = dist / dt
                emaVel = if (i == 1) vel else emaVel * 0.65f + vel * 0.35f
                (1.18f - 0.55f * (emaVel / 1.5f)).coerceIn(0.55f, 1.22f)
            }
            val taper = if (count >= 6) {
                when (i) {
                    0 -> 0.72f
                    1 -> 0.88f
                    count - 1 -> 0.65f
                    count - 2 -> 0.85f
                    else -> 1.0f
                }
            } else {
                1.0f
            }
            scratchRadii[i] = (halfBase * pressureFactor * speedFactor * taper)
                .coerceIn(0.25f, baseWidthPt * 1.15f)
        }

        var lastNx = 0f
        var lastNy = -1f
        for (i in 0 until count) {
            val tx: Float
            val ty: Float
            when (i) {
                0 -> {
                    tx = xs[1] - xs[0]
                    ty = ys[1] - ys[0]
                }
                count - 1 -> {
                    tx = xs[count - 1] - xs[count - 2]
                    ty = ys[count - 1] - ys[count - 2]
                }
                else -> {
                    tx = xs[i + 1] - xs[i - 1]
                    ty = ys[i + 1] - ys[i - 1]
                }
            }
            val len = hypot(tx, ty)
            val nx: Float
            val ny: Float
            if (len > 1e-4f) {
                nx = -ty / len
                ny = tx / len
                lastNx = nx
                lastNy = ny
            } else {
                nx = lastNx
                ny = lastNy
            }

            val r = scratchRadii[i]
            scratchLeftX[i] = xs[i] + nx * r
            scratchLeftY[i] = ys[i] + ny * r
            scratchRightX[i] = xs[i] - nx * r
            scratchRightY[i] = ys[i] - ny * r
        }

        outPath.reset()
        outPath.fillType = Path.FillType.WINDING
        outPath.moveTo(scratchLeftX[0], scratchLeftY[0])
        if (count == 2) {
            outPath.lineTo(scratchLeftX[1], scratchLeftY[1])
            outPath.lineTo(scratchRightX[1], scratchRightY[1])
            outPath.lineTo(scratchRightX[0], scratchRightY[0])
        } else {
            for (i in 1 until count - 1) {
                val midX = (scratchLeftX[i] + scratchLeftX[i + 1]) * 0.5f
                val midY = (scratchLeftY[i] + scratchLeftY[i + 1]) * 0.5f
                outPath.quadTo(scratchLeftX[i], scratchLeftY[i], midX, midY)
            }
            outPath.lineTo(scratchLeftX[count - 1], scratchLeftY[count - 1])
            outPath.lineTo(scratchRightX[count - 1], scratchRightY[count - 1])

            for (i in (count - 2) downTo 1) {
                val midX = (scratchRightX[i] + scratchRightX[i - 1]) * 0.5f
                val midY = (scratchRightY[i] + scratchRightY[i - 1]) * 0.5f
                outPath.quadTo(scratchRightX[i], scratchRightY[i], midX, midY)
            }
            outPath.lineTo(scratchRightX[0], scratchRightY[0])
        }
        outPath.close()

        outPath.addCircle(xs[0], ys[0], scratchRadii[0], Path.Direction.CW)
        outPath.addCircle(xs[count - 1], ys[count - 1], scratchRadii[count - 1], Path.Direction.CW)
    }

    private fun ensureScratchCapacity(required: Int) {
        if (required <= scratchLeftX.size) return
        val newCap = max(required, scratchLeftX.size * 2)
        scratchLeftX = FloatArray(newCap)
        scratchLeftY = FloatArray(newCap)
        scratchRightX = FloatArray(newCap)
        scratchRightY = FloatArray(newCap)
        scratchRadii = FloatArray(newCap)
    }

    companion object {
        private fun computeHighlighterAlpha(colorArgb: Int): Int {
            val base = Color.alpha(colorArgb)
            return (base * 0.45f).roundToInt().coerceIn(40, 145)
        }
    }
}
