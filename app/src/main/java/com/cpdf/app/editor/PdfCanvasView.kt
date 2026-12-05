package com.cpdf.app.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.OverScroller
import androidx.core.content.ContextCompat
import com.cpdf.app.R
import com.cpdf.app.pdf.DocumentLayout
import com.cpdf.app.pdf.PageLayout
import com.cpdf.app.pdf.PdfDocumentSession
import com.cpdf.app.pdf.PdfRenderCoordinator
import com.cpdf.app.pdf.PdfTileCache
import com.cpdf.app.pdf.PdfTileKey
import com.cpdf.app.pdf.PdfViewportMath
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class PdfCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    interface ViewportListener {
        fun onViewportChanged(currentPage: Int, pageCount: Int, zoomPercent: Int)
    }

    interface PageOverlayDrawer {
        fun drawPageOverlay(canvas: Canvas, page: PageLayout, effectiveScale: Float)
    }

    var viewportListener: ViewportListener? = null
    var pageOverlayDrawer: PageOverlayDrawer? = null
    var externalTouchInterceptor: ((MotionEvent) -> Boolean)? = null

    private var session: PdfDocumentSession? = null
    private var tileCache: PdfTileCache? = null
    private var renderCoordinator: PdfRenderCoordinator? = null

    private var layout: DocumentLayout = DocumentLayout.EMPTY

    private val density = resources.displayMetrics.density
    private val horizontalMarginPx = 12f * density
    private val verticalPaddingPx = 24f * density

    private var fitScale = 1f
    private var zoomFactor = 1f
    private var scrollXPos = 0f
    private var scrollYPos = 0f

    private var lastReportedPage = -1
    private var lastReportedPageCount = -1
    private var lastReportedZoom = -1

    private var wasMultiTouch = false
    private var renderSchedulePending = false

    private val scroller = OverScroller(context)

    // Pre-allocated drawing primitives to keep onDraw allocation-free
    private val pageRectF = RectF()
    private val tileDstRectF = RectF()
    private val srcRect = Rect()
    private val pageShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.cpdf_page_shadow)
        style = Paint.Style.FILL
    }
    private val pagePaperPaint = Paint().apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val pageBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.cpdf_page_border)
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val backdropColor = ContextCompat.getColor(context, R.color.cpdf_canvas_backdrop)

    private val renderScheduleRunnable = Runnable {
        renderSchedulePending = false
        dispatchRenderTasks()
    }

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                if (!scroller.isFinished) {
                    scroller.abortAnimation()
                }
                return true
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                if (wasMultiTouch || scaleDetector.isInProgress) return false
                panBy(distanceX, distanceY)
                return true
            }

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                if (wasMultiTouch || scaleDetector.isInProgress) return false
                fling(-velocityX, -velocityY)
                return true
            }
        }
    )

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                wasMultiTouch = true
                if (!scroller.isFinished) scroller.abortAnimation()
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                zoomAround(detector.scaleFactor, detector.focusX, detector.focusY)
                return true
            }
        }
    )

    fun attachDocument(
        session: PdfDocumentSession,
        cache: PdfTileCache,
        coordinator: PdfRenderCoordinator
    ) {
        this.session = session
        this.tileCache = cache
        this.renderCoordinator = coordinator
        this.layout = session.layout
        this.zoomFactor = 1f
        this.scrollXPos = 0f
        this.scrollYPos = -verticalPaddingPx
        recomputeFitScale(preserveCenter = false)
        clampCurrentScroll()
        notifyViewportChanged(force = true)
        scheduleRenderTasks()
        invalidate()
    }

    fun getDocumentLayout(): DocumentLayout = layout

    fun getEffectiveScale(): Float = (fitScale * zoomFactor).coerceAtLeast(0.01f)

    fun getZoomPercent(): Int = (zoomFactor * 100f).roundToInt()

    fun screenToDocumentX(screenX: Float): Float = (screenX + scrollXPos) / getEffectiveScale()

    fun screenToDocumentY(screenY: Float): Float = (screenY + scrollYPos) / getEffectiveScale()

    fun panBy(dxPx: Float, dyPx: Float) {
        if (layout.pageCount == 0) return
        scrollXPos += dxPx
        scrollYPos += dyPx
        clampCurrentScroll()
        notifyViewportChanged()
        scheduleRenderTasks()
        invalidate()
    }

    fun fling(velocityX: Float, velocityY: Float) {
        if (layout.pageCount == 0 || width <= 0 || height <= 0) return
        val scale = getEffectiveScale()
        val contentW = layout.maxWidthPt * scale
        val contentH = layout.totalHeightPt * scale

        val minX: Int
        val maxX: Int
        if (contentW <= width) {
            val centered = (-(width - contentW) * 0.5f).roundToInt()
            minX = centered
            maxX = centered
        } else {
            minX = 0
            maxX = max(0, (contentW - width).roundToInt())
        }

        val minY: Int
        val maxY: Int
        if (contentH <= height) {
            val centered = (-(height - contentH) * 0.5f).roundToInt()
            minY = centered
            maxY = centered
        } else {
            minY = (-verticalPaddingPx).roundToInt()
            maxY = (contentH - height + verticalPaddingPx).roundToInt()
        }

        scroller.fling(
            scrollXPos.roundToInt(),
            scrollYPos.roundToInt(),
            velocityX.roundToInt(),
            velocityY.roundToInt(),
            minX,
            maxX,
            minY,
            maxY
        )
        postInvalidateOnAnimation()
    }

    fun zoomAround(scaleFactor: Float, focusX: Float, focusY: Float) {
        if (layout.pageCount == 0 || scaleFactor <= 0f) return
        val oldEffective = getEffectiveScale()
        val newZoom = (zoomFactor * scaleFactor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (abs(newZoom - zoomFactor) < 0.0005f) return

        zoomFactor = newZoom
        val newEffective = getEffectiveScale()
        val anchored = PdfViewportMath.computePinchAnchorScroll(
            oldScrollX = scrollXPos,
            oldScrollY = scrollYPos,
            oldScale = oldEffective,
            newScale = newEffective,
            focusX = focusX,
            focusY = focusY
        )
        scrollXPos = anchored.scrollX
        scrollYPos = anchored.scrollY
        clampCurrentScroll()
        notifyViewportChanged()
        scheduleRenderTasks()
        invalidate()
    }

    fun resetZoomToFit() {
        if (layout.pageCount == 0 || width <= 0 || height <= 0) return
        if (!scroller.isFinished) scroller.abortAnimation()
        val factor = 1f / zoomFactor
        zoomAround(factor, width * 0.5f, height * 0.5f)
    }

    fun scrollToPage(pageIndex: Int) {
        if (pageIndex !in layout.pages.indices) return
        if (!scroller.isFinished) scroller.abortAnimation()
        val page = layout.pages[pageIndex]
        val scale = getEffectiveScale()
        scrollYPos = page.topPt * scale - (8f * density)
        clampCurrentScroll()
        notifyViewportChanged()
        scheduleRenderTasks()
        invalidate()
    }

    fun onTileRendered(rendered: PdfDocumentSession.RenderedTile, layoutUpdated: Boolean) {
        val currentSession = session ?: return
        if (layoutUpdated) {
            val anchorPageIdx = getCurrentPageIndex().coerceAtLeast(0)
            val oldPageTop = layout.pages.getOrNull(anchorPageIdx)?.topPt ?: 0f
            val updatedLayout = currentSession.layout
            val newPageTop = updatedLayout.pages.getOrNull(anchorPageIdx)?.topPt ?: oldPageTop
            val deltaDocY = newPageTop - oldPageTop
            layout = updatedLayout
            scrollYPos += deltaDocY * getEffectiveScale()
            recomputeFitScale(preserveCenter = false)
            clampCurrentScroll()
            notifyViewportChanged(force = true)
        }
        invalidate()
    }

    fun getCurrentPageIndex(): Int {
        if (layout.pageCount == 0) return -1
        val centerDocY = screenToDocumentY(height * 0.5f)
        return PdfViewportMath.pageAtDocumentY(layout, centerDocY)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (externalTouchInterceptor?.invoke(event) == true) {
            return true
        }

        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            wasMultiTouch = false
        } else if (event.pointerCount > 1) {
            wasMultiTouch = true
        }

        var handled = scaleDetector.onTouchEvent(event)
        if (!scaleDetector.isInProgress) {
            handled = gestureDetector.onTouchEvent(event) || handled
        }

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            wasMultiTouch = false
        }
        return handled || super.onTouchEvent(event)
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollXPos = scroller.currX.toFloat()
            scrollYPos = scroller.currY.toFloat()
            clampCurrentScroll()
            notifyViewportChanged()
            scheduleRenderTasks()
            postInvalidateOnAnimation()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0 && layout.pageCount > 0) {
            recomputeFitScale(preserveCenter = oldw > 0 && oldh > 0)
            clampCurrentScroll()
            notifyViewportChanged(force = true)
            scheduleRenderTasks()
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(renderScheduleRunnable)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(backdropColor)
        if (layout.pageCount == 0 || width <= 0 || height <= 0) return

        val cache = tileCache
        val scale = getEffectiveScale()
        val visTopPt = screenToDocumentY(0f)
        val visBottomPt = screenToDocumentY(height.toFloat())
        val visiblePages = PdfViewportMath.findVisiblePageRange(layout, visTopPt, visBottomPt)
        if (visiblePages.isEmpty()) return

        val shouldDrawTiles = zoomFactor > TILE_ZOOM_THRESHOLD
        val scaleBucket = if (shouldDrawTiles) {
            PdfViewportMath.computeZoomScaleBucket(scale)
        } else {
            0
        }
        val bucketScale = scaleBucket / 1000f
        val shadowOffset = 2.5f * density

        for (pageIndex in visiblePages) {
            val page = layout.pages[pageIndex]
            val leftPx = page.leftPt * scale - scrollXPos
            val topPx = page.topPt * scale - scrollYPos
            val rightPx = page.rightPt * scale - scrollXPos
            val bottomPx = page.bottomPt * scale - scrollYPos

            // Drop shadow
            pageRectF.set(
                leftPx + shadowOffset,
                topPx + shadowOffset,
                rightPx + shadowOffset,
                bottomPx + shadowOffset
            )
            canvas.drawRect(pageRectF, pageShadowPaint)

            // Crisp paper background
            pageRectF.set(leftPx, topPx, rightPx, bottomPx)
            canvas.drawRect(pageRectF, pagePaperPaint)

            // Tier 0: Base page preview bitmap (always rendered as instant fallback)
            val baseBitmap: Bitmap? = cache?.get(PdfTileKey.basePreview(page.index))
            if (baseBitmap != null) {
                srcRect.set(0, 0, baseBitmap.width, baseBitmap.height)
                canvas.drawBitmap(baseBitmap, srcRect, pageRectF, bitmapPaint)
            }

            // Tier 1: High-res viewport tiles when zoomed in
            if (shouldDrawTiles && cache != null && bucketScale > 0f) {
                val bucketPageW = max(1, (page.widthPt * bucketScale).roundToInt())
                val bucketPageH = max(1, (page.heightPt * bucketScale).roundToInt())
                val visLeftBucketPx = ((0f - leftPx) / scale) * bucketScale
                val visTopBucketPx = ((0f - topPx) / scale) * bucketScale
                val visRightBucketPx = ((width.toFloat() - leftPx) / scale) * bucketScale
                val visBottomBucketPx = ((height.toFloat() - topPx) / scale) * bucketScale

                val tiles = PdfViewportMath.computeTileGrid(
                    pageWidthPx = bucketPageW,
                    pageHeightPx = bucketPageH,
                    visibleLeftPx = visLeftBucketPx,
                    visibleTopPx = visTopBucketPx,
                    visibleRightPx = visRightBucketPx,
                    visibleBottomPx = visBottomBucketPx
                )
                val bucketToScreen = scale / bucketScale
                for (i in tiles.indices) {
                    val spec = tiles[i]
                    val tileBitmap = cache.get(
                        PdfTileKey.tile(page.index, scaleBucket, spec.col, spec.row)
                    ) ?: continue
                    val dstL = leftPx + spec.leftPx * bucketToScreen
                    val dstT = topPx + spec.topPx * bucketToScreen
                    val dstR = leftPx + (spec.leftPx + spec.widthPx) * bucketToScreen
                    val dstB = topPx + (spec.topPx + spec.heightPx) * bucketToScreen
                    srcRect.set(0, 0, tileBitmap.width, tileBitmap.height)
                    tileDstRectF.set(dstL, dstT, dstR, dstB)
                    canvas.drawBitmap(tileBitmap, srcRect, tileDstRectF, bitmapPaint)
                }
            }

            // Extensibility hook for Task 03+ ink & annotation overlays
            pageOverlayDrawer?.drawPageOverlay(canvas, page, scale)

            // Crisp page border
            canvas.drawRect(pageRectF, pageBorderPaint)
        }
    }

    private fun recomputeFitScale(preserveCenter: Boolean) {
        if (width <= 0 || layout.pageCount == 0) return
        val oldEffective = getEffectiveScale()
        val centerDocX = if (preserveCenter) (scrollXPos + width * 0.5f) / oldEffective else layout.maxWidthPt * 0.5f
        val centerDocY = if (preserveCenter) (scrollYPos + height * 0.5f) / oldEffective else 0f

        val availableW = max(1f, width - horizontalMarginPx * 2f)
        fitScale = (availableW / layout.maxWidthPt.coerceAtLeast(1f)).coerceAtLeast(0.01f)

        if (preserveCenter) {
            val newEffective = getEffectiveScale()
            scrollXPos = centerDocX * newEffective - width * 0.5f
            scrollYPos = centerDocY * newEffective - height * 0.5f
        }
    }

    private fun clampCurrentScroll() {
        if (width <= 0 || height <= 0 || layout.pageCount == 0) return
        val scale = getEffectiveScale()
        val clamped = PdfViewportMath.clampScroll(
            scrollX = scrollXPos,
            scrollY = scrollYPos,
            contentWidthPx = layout.maxWidthPt * scale,
            contentHeightPx = layout.totalHeightPt * scale,
            viewportWidthPx = width,
            viewportHeightPx = height,
            paddingPx = verticalPaddingPx
        )
        scrollXPos = clamped.scrollX
        scrollYPos = clamped.scrollY
    }

    private fun notifyViewportChanged(force: Boolean = false) {
        val listener = viewportListener ?: return
        val pageCount = layout.pageCount
        val currentPage = getCurrentPageIndex().coerceAtLeast(0)
        val zoomPercent = getZoomPercent()
        if (force ||
            currentPage != lastReportedPage ||
            pageCount != lastReportedPageCount ||
            zoomPercent != lastReportedZoom
        ) {
            lastReportedPage = currentPage
            lastReportedPageCount = pageCount
            lastReportedZoom = zoomPercent
            listener.onViewportChanged(currentPage, pageCount, zoomPercent)
        }
    }

    private fun scheduleRenderTasks() {
        if (renderSchedulePending) return
        renderSchedulePending = true
        postOnAnimation(renderScheduleRunnable)
    }

    private fun dispatchRenderTasks() {
        val coordinator = renderCoordinator ?: return
        val cache = tileCache ?: return
        if (width <= 0 || height <= 0 || layout.pageCount == 0) return

        val scale = getEffectiveScale()
        val visTopPt = screenToDocumentY(0f)
        val visBottomPt = screenToDocumentY(height.toFloat())
        val visiblePages = PdfViewportMath.findVisiblePageRange(layout, visTopPt, visBottomPt)
        if (visiblePages.isEmpty()) return

        val baseWidthPx = max(480, min(1080, (width - horizontalMarginPx * 2f).roundToInt()))
        val tasks = ArrayList<PdfRenderCoordinator.RenderTask>(16)

        // Priority 0: visible base previews
        for (pageIndex in visiblePages) {
            val baseKey = PdfTileKey.basePreview(pageIndex)
            if (!cache.contains(baseKey)) {
                tasks.add(
                    PdfRenderCoordinator.RenderTask.BasePreview(
                        pageIndex = pageIndex,
                        targetWidthPx = baseWidthPx,
                        priority = 0
                    )
                )
            }
        }

        // Priority 1: visible high-res tiles when zoomed in
        if (zoomFactor > TILE_ZOOM_THRESHOLD) {
            val scaleBucket = PdfViewportMath.computeZoomScaleBucket(scale)
            val bucketScale = scaleBucket / 1000f
            if (bucketScale > 0f) {
                for (pageIndex in visiblePages) {
                    val page = layout.pages[pageIndex]
                    val leftPx = page.leftPt * scale - scrollXPos
                    val topPx = page.topPt * scale - scrollYPos
                    val bucketPageW = max(1, (page.widthPt * bucketScale).roundToInt())
                    val bucketPageH = max(1, (page.heightPt * bucketScale).roundToInt())

                    val tiles = PdfViewportMath.computeTileGrid(
                        pageWidthPx = bucketPageW,
                        pageHeightPx = bucketPageH,
                        visibleLeftPx = ((0f - leftPx) / scale) * bucketScale,
                        visibleTopPx = ((0f - topPx) / scale) * bucketScale,
                        visibleRightPx = ((width.toFloat() - leftPx) / scale) * bucketScale,
                        visibleBottomPx = ((height.toFloat() - topPx) / scale) * bucketScale
                    )
                    for (spec in tiles) {
                        val tileKey = PdfTileKey.tile(page.index, scaleBucket, spec.col, spec.row)
                        if (!cache.contains(tileKey)) {
                            tasks.add(
                                PdfRenderCoordinator.RenderTask.HighResTile(
                                    key = tileKey,
                                    spec = spec,
                                    renderScale = bucketScale,
                                    priority = 1
                                )
                            )
                        }
                    }
                }
            }
        }

        // Priority 2: +-1 adjacent page lookahead base previews for seamless scrolling
        val prevPage = visiblePages.first - 1
        if (prevPage >= 0 && !cache.contains(PdfTileKey.basePreview(prevPage))) {
            tasks.add(
                PdfRenderCoordinator.RenderTask.BasePreview(
                    pageIndex = prevPage,
                    targetWidthPx = baseWidthPx,
                    priority = 2
                )
            )
        }
        val nextPage = visiblePages.last + 1
        if (nextPage < layout.pageCount && !cache.contains(PdfTileKey.basePreview(nextPage))) {
            tasks.add(
                PdfRenderCoordinator.RenderTask.BasePreview(
                    pageIndex = nextPage,
                    targetWidthPx = baseWidthPx,
                    priority = 2
                )
            )
        }

        coordinator.updateDesiredTasks(tasks)
    }

    companion object {
        const val MIN_ZOOM = 0.85f
        const val MAX_ZOOM = 6.0f
        private const val TILE_ZOOM_THRESHOLD = 1.25f
    }
}
