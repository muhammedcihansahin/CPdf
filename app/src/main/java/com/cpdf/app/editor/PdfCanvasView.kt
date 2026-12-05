package com.cpdf.app.editor

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.OverScroller
import androidx.core.content.ContextCompat
import com.cpdf.app.R
import com.cpdf.app.gesture.TouchCallbacks
import com.cpdf.app.gesture.TouchRouter
import com.cpdf.app.ink.DocumentInkStore
import com.cpdf.app.ink.InkCommand
import com.cpdf.app.ink.InkCommandStack
import com.cpdf.app.ink.InkStroke
import com.cpdf.app.ink.InkStrokeBuffer
import com.cpdf.app.ink.PenPreset
import com.cpdf.app.ink.PenRenderer
import com.cpdf.app.ink.ShapeRecognizer
import com.cpdf.app.ink.ShapeType
import com.cpdf.app.ink.StrokeEraser
import com.cpdf.app.model.EraserMode
import com.cpdf.app.model.GestureAction
import com.cpdf.app.model.GestureConfig
import com.cpdf.app.model.PenType
import com.cpdf.app.pdf.DocumentLayout
import com.cpdf.app.pdf.PageLayout
import com.cpdf.app.pdf.PdfDocumentSession
import com.cpdf.app.pdf.PdfRenderCoordinator
import com.cpdf.app.pdf.PdfTileCache
import com.cpdf.app.pdf.PdfTileKey
import com.cpdf.app.pdf.PdfViewportMath
import com.cpdf.app.pdf.ReadingFilterMatrix
import com.cpdf.app.pdf.ReadingFilterMode
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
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
        fun onScrollProgressChanged(
            fraction: Float,
            currentPage: Int,
            pageCount: Int,
            userScrolling: Boolean
        ) {}
    }

    interface PageOverlayDrawer {
        fun drawPageOverlay(canvas: Canvas, page: PageLayout, effectiveScale: Float)
    }

    interface InteractionListener {
        fun onInteractionModeChanged(action: GestureAction, isStylus: Boolean, graceRemainingMs: Long)
        fun onUndoRedoApplied(isUndo: Boolean, applied: Boolean)
        fun onShapeSnapped(shapeType: ShapeType) {}
        fun onVisiblePagesChanged(visibleRange: IntRange) {}
        fun onInkModified(pageIndex: Int) {}
    }

    var viewportListener: ViewportListener? = null
    var pageOverlayDrawer: PageOverlayDrawer? = null
    var interactionListener: InteractionListener? = null
    var externalTouchInterceptor: ((MotionEvent) -> Boolean)? = null

    var inkStore: DocumentInkStore = DocumentInkStore()
        private set
    var commandStack: InkCommandStack = InkCommandStack()
        private set

    var activePenType: PenType = PenType.BALLPOINT
    var activePenColor: Int = InkStroke.DEFAULT_INK_COLOR
    var activePenWidthPt: Float = InkStroke.DEFAULT_STROKE_WIDTH_PT
    var activeEraserMode: EraserMode = EraserMode.STROKE
        set(value) {
            field = value
            updateEraserRingColors()
        }
    var eraserRadiusPt: Float = DEFAULT_ERASER_RADIUS_PT

    var readingFilterMode: ReadingFilterMode = ReadingFilterMode.NORMAL
        set(value) {
            field = value
            val matrix = ReadingFilterMatrix.colorMatrixValues(value)
            bitmapPaint.colorFilter = matrix?.let { ColorMatrixColorFilter(ColorMatrix(it)) }
            pagePaperPaint.color = ReadingFilterMatrix.paperFallbackColor(value)
            pageBorderPaint.color = ReadingFilterMatrix.pageBorderColor(value, defaultBorderColor)
            val isSysDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            activeBackdropColor = ReadingFilterMatrix.backdropColor(
                mode = value,
                defaultBackdropColor = defaultBackdropColor,
                isSystemDark = isSysDark
            )
            penRenderer.setNightPaperMode(value == ReadingFilterMode.NIGHT)
            invalidate()
        }

    var fitToWidthLocked: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value) {
                if (!scroller.isFinished) scroller.abortAnimation()
                if (layout.pageCount > 0 && width > 0 && height > 0) {
                    val centerDocY = (scrollYPos + height * 0.5f) / getEffectiveScale()
                    zoomFactor = 1f
                    recomputeFitScale(preserveCenter = false)
                    scrollYPos = centerDocY * getEffectiveScale() - height * 0.5f
                    clampCurrentScroll()
                    notifyViewportChanged(force = true)
                    scheduleRenderTasks()
                } else {
                    zoomFactor = 1f
                }
                invalidate()
            }
        }

    private var session: PdfDocumentSession? = null
    private var tileCache: PdfTileCache? = null
    private var renderCoordinator: PdfRenderCoordinator? = null

    private var layout: DocumentLayout = DocumentLayout.EMPTY

    private val density = resources.displayMetrics.density
    private val horizontalMarginPx = 12f * density
    private val verticalPaddingPx = 24f * density
    private val shapeHoldMoveSlopPx = 8f * density

    private var fitScale = 1f
    private var zoomFactor = 1f
    private var scrollXPos = 0f
    private var scrollYPos = 0f

    private var lastReportedPage = -1
    private var lastReportedPageCount = -1
    private var lastReportedZoom = -1
    private var lastReportedVisibleFirst = -1
    private var lastReportedVisibleLast = -1
    private var lastInkPageIndex = -1

    private var currentGestureAction = GestureAction.IDLE
    private var currentGestureIsStylus = false
    private var renderSchedulePending = false

    private val scroller = OverScroller(context)
    private val penRenderer = PenRenderer()

    // Pre-allocated live stroke & erase buffers (zero GC on move/draw)
    private val activeStrokeBuffer = InkStrokeBuffer(256)
    private val tempPagePt = FloatArray(2)

    private var shapeHoldAnchorX = 0f
    private var shapeHoldAnchorY = 0f
    private var shapeSnappedForCurrentStroke = false

    private val eraseBeforeSnapshots = HashMap<Int, List<InkStroke>>(4)
    private val removedIdsTemp = ArrayList<Long>(16)

    private var isErasing = false
    private var eraserScreenX = 0f
    private var eraserScreenY = 0f
    private var prevEraseScreenX = 0f
    private var prevEraseScreenY = 0f

    // Pre-allocated drawing primitives to keep onDraw allocation-free
    private val pageRectF = RectF()
    private val tileDstRectF = RectF()
    private val srcRect = Rect()
    private val defaultBackdropColor = ContextCompat.getColor(context, R.color.cpdf_canvas_backdrop)
    private val defaultBorderColor = ContextCompat.getColor(context, R.color.cpdf_page_border)
    private var activeBackdropColor = defaultBackdropColor
    private val pageShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.cpdf_page_shadow)
        style = Paint.Style.FILL
    }
    private val pagePaperPaint = Paint().apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val pageBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = defaultBorderColor
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val eraserRingFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x26EF4444.toInt()
    }
    private val eraserRingStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.75f * density
        color = 0xCCDC2626.toInt()
    }

    private val renderScheduleRunnable = Runnable {
        renderSchedulePending = false
        dispatchRenderTasks()
    }

    private val shapeHoldRunnable = Runnable {
        trySnapActiveStroke()
    }

    private val touchCallbacks: TouchCallbacks = object : TouchCallbacks {
        override fun onActionChanged(action: GestureAction, isStylus: Boolean) {
            currentGestureAction = action
            currentGestureIsStylus = isStylus
            val graceRemaining = if (action == GestureAction.DRAW_GRACE) {
                touchRouter.stateMachine.config.drawGraceWindowMs
            } else {
                0L
            }
            interactionListener?.onInteractionModeChanged(action, isStylus, graceRemaining)
        }

        override fun onGraceWindowChanged(active: Boolean, remainingMs: Long) {
            if (active) {
                interactionListener?.onInteractionModeChanged(
                    GestureAction.DRAW_GRACE,
                    false,
                    remainingMs
                )
            } else if (currentGestureAction == GestureAction.DRAW_GRACE) {
                interactionListener?.onInteractionModeChanged(GestureAction.IDLE, false, 0L)
            }
        }

        override fun onPanStart(x: Float, y: Float) {
            if (!scroller.isFinished) {
                scroller.abortAnimation()
            }
        }

        override fun onPanMove(dx: Float, dy: Float) {
            panBy(dx, dy)
        }

        override fun onPanFling(velocityX: Float, velocityY: Float) {
            fling(-velocityX, -velocityY)
        }

        override fun onDrawStart(
            x: Float,
            y: Float,
            pressure: Float,
            timeMs: Long,
            isStylus: Boolean
        ) {
            if (!scroller.isFinished) {
                scroller.abortAnimation()
            }
            removeCallbacks(shapeHoldRunnable)
            shapeSnappedForCurrentStroke = false

            val pageIndex = screenToPageForDraw(x, y, lockedPageIndex = -1, outPt = tempPagePt)
            if (pageIndex < 0) {
                activeStrokeBuffer.clear()
                return
            }
            val px = tempPagePt[0]
            val py = tempPagePt[1]
            activeStrokeBuffer.begin(
                id = inkStore.nextStrokeId(),
                pageIndex = pageIndex,
                penType = activePenType,
                colorArgb = activePenColor,
                strokeWidthPt = activePenWidthPt,
                startTimeMs = timeMs
            )
            activeStrokeBuffer.addPoint(px, py, pressure, timeMs, minDistancePt = 0f)
            shapeHoldAnchorX = x
            shapeHoldAnchorY = y
            scheduleShapeHoldCheck()
            lastInkPageIndex = pageIndex
            invalidate()
        }

        override fun onDrawMove(x: Float, y: Float, pressure: Float, timeMs: Long) {
            val lockedPage = activeStrokeBuffer.pageIndex
            if (lockedPage < 0 || shapeSnappedForCurrentStroke) return

            val resolved = screenToPageForDraw(x, y, lockedPageIndex = lockedPage, outPt = tempPagePt)
            if (resolved < 0) return

            val px = tempPagePt[0]
            val py = tempPagePt[1]
            if (activeStrokeBuffer.addPoint(px, py, pressure, timeMs)) {
                invalidate()
            }

            if (hypot(x - shapeHoldAnchorX, y - shapeHoldAnchorY) > shapeHoldMoveSlopPx) {
                shapeHoldAnchorX = x
                shapeHoldAnchorY = y
                scheduleShapeHoldCheck()
            }
        }

        override fun onDrawEnd(x: Float, y: Float, timeMs: Long) {
            removeCallbacks(shapeHoldRunnable)
            val lockedPage = activeStrokeBuffer.pageIndex
            if (lockedPage < 0 || activeStrokeBuffer.pointCount <= 0) {
                shapeSnappedForCurrentStroke = false
                activeStrokeBuffer.clear()
                return
            }
            if (!shapeSnappedForCurrentStroke) {
                val resolved = screenToPageForDraw(x, y, lockedPageIndex = lockedPage, outPt = tempPagePt)
                if (resolved >= 0) {
                    activeStrokeBuffer.addPoint(tempPagePt[0], tempPagePt[1], 1f, timeMs)
                }
            }
            val committed = activeStrokeBuffer.toImmutableStroke()
            inkStore.getOrCreatePage(committed.pageIndex).addStroke(committed)
            commandStack.pushExecuted(InkCommand.AddStroke(committed.pageIndex, committed))
            lastInkPageIndex = committed.pageIndex
            shapeSnappedForCurrentStroke = false
            activeStrokeBuffer.clear()
            invalidate()
            interactionListener?.onInkModified(committed.pageIndex)
        }

        override fun onDrawCancel() {
            removeCallbacks(shapeHoldRunnable)
            shapeSnappedForCurrentStroke = false
            if (activeStrokeBuffer.pageIndex >= 0 || activeStrokeBuffer.pointCount > 0) {
                activeStrokeBuffer.clear()
                invalidate()
            }
        }

        override fun onEraseStart(x: Float, y: Float, timeMs: Long, isStylus: Boolean) {
            if (!scroller.isFinished) {
                scroller.abortAnimation()
            }
            isErasing = true
            eraserScreenX = x
            eraserScreenY = y
            prevEraseScreenX = x
            prevEraseScreenY = y
            eraseBeforeSnapshots.clear()
            eraseSegmentOnCanvas(x, y, x, y)
            invalidate()
        }

        override fun onEraseMove(x: Float, y: Float, timeMs: Long) {
            eraserScreenX = x
            eraserScreenY = y
            eraseSegmentOnCanvas(prevEraseScreenX, prevEraseScreenY, x, y)
            prevEraseScreenX = x
            prevEraseScreenY = y
            invalidate()
        }

        override fun onEraseEnd(x: Float, y: Float, timeMs: Long) {
            if (isErasing) {
                eraseSegmentOnCanvas(prevEraseScreenX, prevEraseScreenY, x, y)
            }
            val modifiedPages = ArrayList<Int>(eraseBeforeSnapshots.size)
            for ((pageIndex, beforeList) in eraseBeforeSnapshots) {
                val afterList = ArrayList(inkStore.getOrCreatePage(pageIndex).getStrokes())
                if (beforeList != afterList) {
                    commandStack.pushExecuted(
                        InkCommand.PageSnapshotDelta(
                            pageIndex = pageIndex,
                            beforeStrokes = beforeList,
                            afterStrokes = afterList
                        )
                    )
                    lastInkPageIndex = pageIndex
                    modifiedPages.add(pageIndex)
                }
            }
            eraseBeforeSnapshots.clear()
            isErasing = false
            invalidate()
            for (i in modifiedPages.indices) {
                interactionListener?.onInkModified(modifiedPages[i])
            }
        }

        override fun onPinchStart(focusX: Float, focusY: Float) {
            if (!scroller.isFinished) {
                scroller.abortAnimation()
            }
        }

        override fun onPinchMove(
            scaleFactor: Float,
            focusX: Float,
            focusY: Float,
            panDx: Float,
            panDy: Float
        ) {
            if (abs(scaleFactor - 1f) > 0.0005f) {
                zoomAround(scaleFactor, focusX, focusY)
            }
            if (abs(panDx) > 0.01f || abs(panDy) > 0.01f) {
                panBy(panDx, panDy)
            }
        }

        override fun onUndo() {
            val applied = undo()
            interactionListener?.onUndoRedoApplied(isUndo = true, applied = applied)
        }

        override fun onRedo() {
            val applied = redo()
            interactionListener?.onUndoRedoApplied(isUndo = false, applied = applied)
        }
    }

    private val touchRouter: TouchRouter = TouchRouter(context, GestureConfig(), touchCallbacks)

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
        this.lastInkPageIndex = -1
        this.lastReportedVisibleFirst = -1
        this.lastReportedVisibleLast = -1
        this.isErasing = false
        this.shapeSnappedForCurrentStroke = false
        removeCallbacks(shapeHoldRunnable)
        eraseBeforeSnapshots.clear()
        activeStrokeBuffer.clear()
        penRenderer.clearCache()
        touchRouter.reset()
        recomputeFitScale(preserveCenter = false)
        clampCurrentScroll()
        notifyViewportChanged(force = true)
        scheduleRenderTasks()
        invalidate()
    }

    fun updateGestureConfig(config: GestureConfig) {
        touchRouter.updateConfig(config)
    }

    fun applyPenPreset(preset: PenPreset) {
        activePenType = preset.penType
        activePenColor = preset.colorArgb
        activePenWidthPt = preset.widthPt
    }

    fun setInkState(store: DocumentInkStore, stack: InkCommandStack) {
        inkStore = store
        commandStack = stack
        lastInkPageIndex = -1
        lastReportedVisibleFirst = -1
        lastReportedVisibleLast = -1
        shapeSnappedForCurrentStroke = false
        removeCallbacks(shapeHoldRunnable)
        activeStrokeBuffer.clear()
        eraseBeforeSnapshots.clear()
        penRenderer.clearCache()
        invalidate()
    }

    fun notifySidecarPageLoaded(pageIndex: Int) {
        if (pageIndex in lastReportedVisibleFirst..lastReportedVisibleLast ||
            lastReportedVisibleFirst < 0
        ) {
            invalidate()
        }
    }

    fun undo(): Boolean {
        val pageIndex = resolveUndoRedoPageIndex(isUndo = true)
        if (pageIndex < 0) return false
        val applied = commandStack.undo(pageIndex, inkStore)
        if (applied) {
            lastInkPageIndex = pageIndex
            penRenderer.clearCache()
            invalidate()
            interactionListener?.onInkModified(pageIndex)
        }
        return applied
    }

    fun redo(): Boolean {
        val pageIndex = resolveUndoRedoPageIndex(isUndo = false)
        if (pageIndex < 0) return false
        val applied = commandStack.redo(pageIndex, inkStore)
        if (applied) {
            lastInkPageIndex = pageIndex
            penRenderer.clearCache()
            invalidate()
            interactionListener?.onInkModified(pageIndex)
        }
        return applied
    }

    fun getDocumentLayout(): DocumentLayout = layout

    fun getEffectiveScale(): Float = (fitScale * zoomFactor).coerceAtLeast(0.01f)

    fun getZoomPercent(): Int = (zoomFactor * 100f).roundToInt()

    fun screenToDocumentX(screenX: Float): Float = (screenX + scrollXPos) / getEffectiveScale()

    fun screenToDocumentY(screenY: Float): Float = (screenY + scrollYPos) / getEffectiveScale()

    fun panBy(dxPx: Float, dyPx: Float) {
        if (layout.pageCount == 0) return
        if (!fitToWidthLocked) {
            scrollXPos += dxPx
        }
        scrollYPos += dyPx
        clampCurrentScroll()
        notifyViewportChanged(userScrolling = true)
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
        if (fitToWidthLocked || contentW <= width) {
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
            if (fitToWidthLocked) 0 else velocityX.roundToInt(),
            velocityY.roundToInt(),
            minX,
            maxX,
            minY,
            maxY
        )
        postInvalidateOnAnimation()
    }

    fun zoomAround(scaleFactor: Float, focusX: Float, focusY: Float) {
        if (fitToWidthLocked || layout.pageCount == 0 || scaleFactor <= 0f) return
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
        if (fitToWidthLocked) return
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
        notifyViewportChanged(userScrolling = true)
        scheduleRenderTasks()
        invalidate()
    }

    fun getScrollFraction(): Float {
        if (layout.pageCount == 0 || height <= 0) return 0f
        return PdfViewportMath.computeScrollFraction(
            scrollY = scrollYPos,
            contentHeightPx = layout.totalHeightPt * getEffectiveScale(),
            viewportHeightPx = height,
            paddingPx = verticalPaddingPx
        )
    }

    fun scrollToFraction(fraction: Float) {
        if (layout.pageCount == 0 || height <= 0) return
        if (!scroller.isFinished) scroller.abortAnimation()
        scrollYPos = PdfViewportMath.computeScrollYForFraction(
            fraction = fraction,
            contentHeightPx = layout.totalHeightPt * getEffectiveScale(),
            viewportHeightPx = height,
            paddingPx = verticalPaddingPx
        )
        clampCurrentScroll()
        notifyViewportChanged(userScrolling = true)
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
        return touchRouter.onTouchEvent(event) || super.onTouchEvent(event)
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (touchRouter.onHoverEvent(event)) {
            return true
        }
        return super.onHoverEvent(event)
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollXPos = scroller.currX.toFloat()
            scrollYPos = scroller.currY.toFloat()
            clampCurrentScroll()
            notifyViewportChanged(userScrolling = true)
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
        removeCallbacks(shapeHoldRunnable)
        touchRouter.detach()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(activeBackdropColor)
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

            drawPageInkLayer(canvas, page, scale, leftPx, topPx)

            pageOverlayDrawer?.drawPageOverlay(canvas, page, scale)

            // Crisp page border
            canvas.drawRect(pageRectF, pageBorderPaint)
        }

        if (isErasing) {
            val radiusPx = eraserRadiusPt * scale
            canvas.drawCircle(eraserScreenX, eraserScreenY, radiusPx, eraserRingFillPaint)
            canvas.drawCircle(eraserScreenX, eraserScreenY, radiusPx, eraserRingStrokePaint)
        }
    }

    private fun drawPageInkLayer(
        canvas: Canvas,
        page: PageLayout,
        scale: Float,
        leftPx: Float,
        topPx: Float
    ) {
        val pageInkLayer = inkStore.getPageOrNull(page.index)
        val hasLiveOnPage = activeStrokeBuffer.pageIndex == page.index &&
            activeStrokeBuffer.pointCount > 0
        if ((pageInkLayer == null || pageInkLayer.strokeCount == 0) && !hasLiveOnPage) return

        val visLeftPagePt = max(0f, (0f - leftPx) / scale)
        val visTopPagePt = max(0f, (0f - topPx) / scale)
        val visRightPagePt = min(page.widthPt, (width.toFloat() - leftPx) / scale)
        val visBottomPagePt = min(page.heightPt, (height.toFloat() - topPx) / scale)

        canvas.save()
        canvas.clipRect(pageRectF)
        canvas.translate(leftPx, topPx)
        canvas.scale(scale, scale)

        if (pageInkLayer != null && pageInkLayer.strokeCount > 0) {
            penRenderer.drawPageStrokes(
                canvas = canvas,
                strokes = pageInkLayer.getStrokes(),
                visLeftPt = visLeftPagePt,
                visTopPt = visTopPagePt,
                visRightPt = visRightPagePt,
                visBottomPt = visBottomPagePt
            )
        }

        if (hasLiveOnPage) {
            penRenderer.drawLiveStroke(canvas, activeStrokeBuffer)
        }

        canvas.restore()
    }

    private fun scheduleShapeHoldCheck() {
        removeCallbacks(shapeHoldRunnable)
        val timeoutMs = touchRouter.stateMachine.config.shapeHoldTimeoutMs
        postDelayed(shapeHoldRunnable, timeoutMs)
    }

    private fun trySnapActiveStroke() {
        if (activeStrokeBuffer.pageIndex < 0 ||
            activeStrokeBuffer.pointCount < 4 ||
            shapeSnappedForCurrentStroke
        ) {
            return
        }
        val recognized = ShapeRecognizer.recognize(
            activeStrokeBuffer.xPoints,
            activeStrokeBuffer.yPoints,
            activeStrokeBuffer.pointCount
        ) ?: return

        activeStrokeBuffer.replacePoints(
            recognized.xPoints,
            recognized.yPoints,
            recognized.xPoints.size
        )
        shapeSnappedForCurrentStroke = true
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        interactionListener?.onShapeSnapped(recognized.type)
        invalidate()
    }

    private fun screenToPageForDraw(
        screenX: Float,
        screenY: Float,
        lockedPageIndex: Int,
        outPt: FloatArray
    ): Int {
        if (layout.pageCount == 0) return -1
        val docX = screenToDocumentX(screenX)
        val docY = screenToDocumentY(screenY)
        if (lockedPageIndex >= 0) {
            val page = layout.pages.getOrNull(lockedPageIndex) ?: return -1
            outPt[0] = (docX - page.leftPt).coerceIn(0f, page.widthPt)
            outPt[1] = (docY - page.topPt).coerceIn(0f, page.heightPt)
            return lockedPageIndex
        }
        val candidate = PdfViewportMath.pageAtDocumentY(layout, docY)
        val page = layout.pages.getOrNull(candidate) ?: return -1
        if (docX < page.leftPt - 8f || docX > page.rightPt + 8f ||
            docY < page.topPt - 8f || docY > page.bottomPt + 8f
        ) {
            return -1
        }
        outPt[0] = (docX - page.leftPt).coerceIn(0f, page.widthPt)
        outPt[1] = (docY - page.topPt).coerceIn(0f, page.heightPt)
        return candidate
    }

    private fun eraseSegmentOnCanvas(sx0: Float, sy0: Float, sx1: Float, sy1: Float) {
        if (layout.pageCount == 0) return
        val dx = sx1 - sx0
        val dy = sy1 - sy0
        val dist = hypot(dx, dy)
        val stepPx = max(4f, eraserRadiusPt * getEffectiveScale() * 0.45f)
        val steps = if (dist <= stepPx) 0 else ceil(dist / stepPx).toInt().coerceIn(1, 48)

        removedIdsTemp.clear()
        for (s in 0..steps) {
            val t = if (steps == 0) 1f else s.toFloat() / steps
            val sx = sx0 + dx * t
            val sy = sy0 + dy * t
            val docX = screenToDocumentX(sx)
            val docY = screenToDocumentY(sy)
            val pageIndex = PdfViewportMath.pageAtDocumentY(layout, docY)
            val page = layout.pages.getOrNull(pageIndex) ?: continue
            if (docX < page.leftPt - eraserRadiusPt || docX > page.rightPt + eraserRadiusPt ||
                docY < page.topPt - eraserRadiusPt || docY > page.bottomPt + eraserRadiusPt
            ) {
                continue
            }
            val layer = inkStore.getPageOrNull(pageIndex) ?: continue
            if (layer.strokeCount == 0) continue

            if (!eraseBeforeSnapshots.containsKey(pageIndex)) {
                eraseBeforeSnapshots[pageIndex] = ArrayList(layer.getStrokes())
            }
            val pageX = (docX - page.leftPt).coerceIn(0f, page.widthPt)
            val pageY = (docY - page.topPt).coerceIn(0f, page.heightPt)
            StrokeEraser.eraseAtPoint(
                layer = layer,
                pageX = pageX,
                pageY = pageY,
                radiusPt = eraserRadiusPt,
                mode = activeEraserMode,
                nextStrokeId = inkStore::nextStrokeId,
                outRemovedIds = removedIdsTemp
            )
        }

        for (i in removedIdsTemp.indices) {
            penRenderer.evictStroke(removedIdsTemp[i])
        }
        removedIdsTemp.clear()
    }

    private fun updateEraserRingColors() {
        if (activeEraserMode == EraserMode.AREA) {
            eraserRingFillPaint.color = 0x262563EB.toInt()
            eraserRingStrokePaint.color = 0xCC1D4ED8.toInt()
        } else {
            eraserRingFillPaint.color = 0x26EF4444.toInt()
            eraserRingStrokePaint.color = 0xCCDC2626.toInt()
        }
    }

    private fun resolveUndoRedoPageIndex(isUndo: Boolean): Int {
        if (layout.pageCount == 0) return -1
        val visTopPt = screenToDocumentY(0f)
        val visBottomPt = screenToDocumentY(height.toFloat())
        val visibleRange = PdfViewportMath.findVisiblePageRange(layout, visTopPt, visBottomPt)
        if (lastInkPageIndex in visibleRange) {
            val hasHistory = if (isUndo) {
                commandStack.canUndo(lastInkPageIndex)
            } else {
                commandStack.canRedo(lastInkPageIndex)
            }
            if (hasHistory) return lastInkPageIndex
        }
        val current = getCurrentPageIndex()
        if (current in 0 until layout.pageCount) {
            val hasHistory = if (isUndo) {
                commandStack.canUndo(current)
            } else {
                commandStack.canRedo(current)
            }
            if (hasHistory) return current
        }
        for (p in visibleRange) {
            val has = if (isUndo) commandStack.canUndo(p) else commandStack.canRedo(p)
            if (has) return p
        }
        return current.coerceIn(0, layout.pageCount - 1)
    }

    private fun recomputeFitScale(preserveCenter: Boolean) {
        if (width <= 0 || layout.pageCount == 0) return
        val oldEffective = getEffectiveScale()
        val centerDocX = if (preserveCenter) {
            (scrollXPos + width * 0.5f) / oldEffective
        } else {
            layout.maxWidthPt * 0.5f
        }
        val centerDocY = if (preserveCenter) {
            (scrollYPos + height * 0.5f) / oldEffective
        } else {
            0f
        }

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
            paddingPx = verticalPaddingPx,
            lockHorizontal = fitToWidthLocked
        )
        scrollXPos = clamped.scrollX
        scrollYPos = clamped.scrollY
    }

    private fun notifyViewportChanged(force: Boolean = false, userScrolling: Boolean = false) {
        val pageCount = layout.pageCount
        val currentPage = getCurrentPageIndex().coerceAtLeast(0)
        val zoomPercent = getZoomPercent()
        val listener = viewportListener
        if (listener != null && (force ||
                currentPage != lastReportedPage ||
                pageCount != lastReportedPageCount ||
                zoomPercent != lastReportedZoom)
        ) {
            lastReportedPage = currentPage
            lastReportedPageCount = pageCount
            lastReportedZoom = zoomPercent
            listener.onViewportChanged(currentPage, pageCount, zoomPercent)
        }
        if (listener != null && pageCount > 0) {
            listener.onScrollProgressChanged(
                fraction = getScrollFraction(),
                currentPage = currentPage,
                pageCount = pageCount,
                userScrolling = userScrolling
            )
        }

        if (width > 0 && height > 0 && pageCount > 0) {
            val visTopPt = screenToDocumentY(0f)
            val visBottomPt = screenToDocumentY(height.toFloat())
            val visiblePages = PdfViewportMath.findVisiblePageRange(layout, visTopPt, visBottomPt)
            if (!visiblePages.isEmpty() &&
                (force ||
                    visiblePages.first != lastReportedVisibleFirst ||
                    visiblePages.last != lastReportedVisibleLast)
            ) {
                lastReportedVisibleFirst = visiblePages.first
                lastReportedVisibleLast = visiblePages.last
                interactionListener?.onVisiblePagesChanged(visiblePages)
            }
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
        const val DEFAULT_ERASER_RADIUS_PT = 14f
        private const val TILE_ZOOM_THRESHOLD = 1.25f
    }
}
