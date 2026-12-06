package com.cpdf.app.pdf

import android.graphics.Canvas
import android.graphics.Paint

class NotePageTemplateRenderer {

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
    }

    private val marginPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
        strokeWidth = 0.8f
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    fun drawTemplate(
        canvas: Canvas,
        template: NotePageTemplate,
        widthPt: Float,
        heightPt: Float,
        filterMode: ReadingFilterMode
    ) {
        if (template == NotePageTemplate.BLANK || widthPt <= 0f || heightPt <= 0f) return

        val lineColor: Int
        val marginColor: Int
        val dotColor: Int
        when (filterMode) {
            ReadingFilterMode.NORMAL -> {
                lineColor = 0xFFD5DFEC.toInt()
                marginColor = 0xFFE8B4BC.toInt()
                dotColor = 0xFFB8C5D6.toInt()
            }
            ReadingFilterMode.SEPIA -> {
                lineColor = 0xFFD6C3A1.toInt()
                marginColor = 0xFFD4A194.toInt()
                dotColor = 0xFFBBA682.toInt()
            }
            ReadingFilterMode.NIGHT -> {
                lineColor = 0xFF2B3548.toInt()
                marginColor = 0xFF4C3040.toInt()
                dotColor = 0xFF3E4B63.toInt()
            }
        }

        when (template) {
            NotePageTemplate.BLANK -> Unit
            NotePageTemplate.LINED -> {
                linePaint.color = lineColor
                linePaint.strokeWidth = 0.65f
                val ys = NoteTemplateGeometry.computeLinedHorizontalYs(heightPt)
                for (i in ys.indices) {
                    val y = ys[i]
                    canvas.drawLine(0f, y, widthPt, y, linePaint)
                }
                if (widthPt > NoteTemplateGeometry.LINED_MARGIN_X_PT * 2f) {
                    marginPaint.color = marginColor
                    val mx = NoteTemplateGeometry.LINED_MARGIN_X_PT
                    canvas.drawLine(mx, 0f, mx, heightPt, marginPaint)
                }
            }
            NotePageTemplate.GRID -> {
                linePaint.color = lineColor
                linePaint.strokeWidth = 0.55f
                val xs = NoteTemplateGeometry.computeGridXs(widthPt)
                for (i in xs.indices) {
                    val x = xs[i]
                    canvas.drawLine(x, 0f, x, heightPt, linePaint)
                }
                val ys = NoteTemplateGeometry.computeGridYs(heightPt)
                for (i in ys.indices) {
                    val y = ys[i]
                    canvas.drawLine(0f, y, widthPt, y, linePaint)
                }
            }
            NotePageTemplate.DOTS -> {
                dotPaint.color = dotColor
                val xs = NoteTemplateGeometry.computeDotXs(widthPt)
                val ys = NoteTemplateGeometry.computeDotYs(heightPt)
                val radius = NoteTemplateGeometry.DOT_RADIUS_PT
                for (yi in ys.indices) {
                    val y = ys[yi]
                    for (xi in xs.indices) {
                        canvas.drawCircle(xs[xi], y, radius, dotPaint)
                    }
                }
            }
        }
    }
}
