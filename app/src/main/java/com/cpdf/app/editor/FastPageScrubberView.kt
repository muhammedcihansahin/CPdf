package com.cpdf.app.editor

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import com.cpdf.app.R
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class FastPageScrubberView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    interface Listener {
        fun onScrubFraction(fraction: Float)
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val touchStripWidthPx = 44f * density
    private val thumbWidthPx = 28f * density
    private val thumbHeightPx = 46f * density
    private val thumbRadiusPx = 14f * density
    private val bubbleGapPx = 10f * density
    private val bubblePadHPx = 14f * density
    private val bubblePadVPx = 9f * density
    private val bubbleRadiusPx = 14f * density

    private var scrollFraction = 0f
    private var currentPageIndex = 0
    private var totalPages = 0
    private var isDragging = false
    private var revealAlpha = 0f
    private var lastHapticPage = -1
    private var lastHapticTimeMs = 0L

    private var fadeAnimator: ValueAnimator? = null
    private val autoHideRunnable = Runnable { startFadeOut() }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x2264748B
        style = Paint.Style.FILL
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val gripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.cpdf_pill_text)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.75f * density
    }
    private val bubbleBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.cpdf_pill_bg)
        style = Paint.Style.FILL
    }
    private val bubbleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.cpdf_pill_text)
        textSize = 13.5f * resources.displayMetrics.scaledDensity
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val pillBgColor = ContextCompat.getColor(context, R.color.cpdf_pill_bg)
    private val activeThumbColor = ContextCompat.getColor(context, R.color.cpdf_primary)

    private val thumbRect = RectF()
    private val trackRect = RectF()
    private val bubbleRect = RectF()
    private val textBounds = Rect()
    private val thumbPath = Path()
    private val thumbRadii = floatArrayOf(
        thumbRadiusPx, thumbRadiusPx,
        0f, 0f,
        0f, 0f,
        thumbRadiusPx, thumbRadiusPx
    )

    fun updateProgress(
        fraction: Float,
        currentPage: Int,
        pageCount: Int,
        revealTemporarily: Boolean
    ) {
        totalPages = pageCount
        currentPageIndex = currentPage.coerceAtLeast(0)
        scrollFraction = fraction.coerceIn(0f, 1f)

        if (totalPages <= 1) {
            hideImmediately()
            return
        }

        if (isDragging && currentPageIndex != lastHapticPage) {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastHapticTimeMs >= 35L) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                lastHapticTimeMs = now
            }
            lastHapticPage = currentPageIndex
        }

        if (revealTemporarily || isDragging) {
            revealNow()
        } else {
            invalidate()
        }
    }

    fun hideImmediately() {
        removeCallbacks(autoHideRunnable)
        fadeAnimator?.cancel()
        isDragging = false
        revealAlpha = 0f
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (totalPages <= 1 || width <= 0 || height <= 0) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.x < width - touchStripWidthPx) {
                    return false
                }
                isDragging = true
                lastHapticPage = currentPageIndex
                parent?.requestDisallowInterceptTouchEvent(true)
                revealNow()
                dispatchFractionFromY(event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isDragging) return false
                dispatchFractionFromY(event.y)
                return true
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                if (!isDragging) return false
                isDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                scheduleAutoHide()
                invalidate()
                return true
            }
        }
        return isDragging
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(autoHideRunnable)
        fadeAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (totalPages <= 1 || width <= 0 || height <= 0) return
        if (!isDragging && revealAlpha <= 0.01f) return

        val effectiveAlpha = if (isDragging) 1f else revealAlpha.coerceIn(0f, 1f)
        val topLimit = paddingTop.toFloat()
        val bottomLimit = max(topLimit + thumbHeightPx, height - paddingBottom.toFloat())
        val trackTop = topLimit + thumbHeightPx * 0.5f
        val trackBottom = bottomLimit - thumbHeightPx * 0.5f
        val trackSpan = max(1f, trackBottom - trackTop)
        val thumbCenterY = trackTop + scrollFraction * trackSpan

        if (isDragging) {
            trackRect.set(width - 4f * density, topLimit, width.toFloat(), bottomLimit)
            trackPaint.alpha = (55f * effectiveAlpha).roundToInt()
            canvas.drawRect(trackRect, trackPaint)
        }

        // Thumb flush against the right edge with rounded left corners
        val tLeft = width - thumbWidthPx
        val tTop = thumbCenterY - thumbHeightPx * 0.5f
        val tBottom = thumbCenterY + thumbHeightPx * 0.5f
        thumbRect.set(tLeft, tTop, width.toFloat(), tBottom)
        thumbPath.reset()
        thumbPath.addRoundRect(thumbRect, thumbRadii, Path.Direction.CW)

        val baseThumbColor = if (isDragging) activeThumbColor else pillBgColor
        thumbPaint.color = baseThumbColor
        thumbPaint.alpha = ((if (isDragging) 245 else 210) * effectiveAlpha).roundToInt()
        canvas.drawPath(thumbPath, thumbPaint)

        // 3 horizontal grip bars
        gripPaint.alpha = (235f * effectiveAlpha).roundToInt()
        val barLeft = tLeft + thumbWidthPx * 0.30f
        val barRight = width - thumbWidthPx * 0.24f
        val barGap = 4.5f * density
        for (i in -1..1) {
            val y = thumbCenterY + i * barGap
            canvas.drawLine(barLeft, y, barRight, y, gripPaint)
        }

        // Floating live page preview bubble while actively dragging
        if (isDragging) {
            val pageLabel = context.getString(
                R.string.editor_fast_scroll_page_format,
                (currentPageIndex + 1).coerceIn(1, totalPages),
                totalPages
            )
            bubbleTextPaint.getTextBounds(pageLabel, 0, pageLabel.length, textBounds)
            val textW = bubbleTextPaint.measureText(pageLabel)
            val bubbleW = textW + bubblePadHPx * 2f
            val bubbleH = textBounds.height() + bubblePadVPx * 2f

            val bRight = tLeft - bubbleGapPx
            val bLeft = max(4f * density, bRight - bubbleW)
            val bTop = min(
                bottomLimit - bubbleH,
                max(topLimit, thumbCenterY - bubbleH * 0.5f)
            )
            bubbleRect.set(bLeft, bTop, bRight, bTop + bubbleH)
            bubbleBgPaint.alpha = 240
            canvas.drawRoundRect(bubbleRect, bubbleRadiusPx, bubbleRadiusPx, bubbleBgPaint)

            val baseline = bubbleRect.centerY() - (bubbleTextPaint.descent() + bubbleTextPaint.ascent()) * 0.5f
            bubbleTextPaint.alpha = 255
            canvas.drawText(pageLabel, bLeft + bubblePadHPx, baseline, bubbleTextPaint)
        }
    }

    private fun dispatchFractionFromY(y: Float) {
        val topLimit = paddingTop.toFloat()
        val bottomLimit = max(topLimit + thumbHeightPx, height - paddingBottom.toFloat())
        val trackTop = topLimit + thumbHeightPx * 0.5f
        val trackBottom = bottomLimit - thumbHeightPx * 0.5f
        val span = max(1f, trackBottom - trackTop)
        val fraction = ((y - trackTop) / span).coerceIn(0f, 1f)
        scrollFraction = fraction
        invalidate()
        listener?.onScrubFraction(fraction)
    }

    private fun revealNow() {
        removeCallbacks(autoHideRunnable)
        fadeAnimator?.cancel()
        revealAlpha = 1f
        invalidate()
        if (!isDragging) {
            scheduleAutoHide()
        }
    }

    private fun scheduleAutoHide() {
        removeCallbacks(autoHideRunnable)
        postDelayed(autoHideRunnable, AUTO_HIDE_DELAY_MS)
    }

    private fun startFadeOut() {
        if (isDragging) return
        fadeAnimator?.cancel()
        val startAlpha = revealAlpha
        if (startAlpha <= 0f) return
        fadeAnimator = ValueAnimator.ofFloat(startAlpha, 0f).apply {
            duration = FADE_OUT_DURATION_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                revealAlpha = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    companion object {
        private const val AUTO_HIDE_DELAY_MS = 1600L
        private const val FADE_OUT_DURATION_MS = 260L
    }
}
