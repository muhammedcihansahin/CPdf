package com.cpdf.app.editor

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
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
import com.cpdf.app.ink.InkClipboard
import com.cpdf.app.ink.InkCommand
import com.cpdf.app.ink.InkCommandStack
import com.cpdf.app.ink.InkStroke
import com.cpdf.app.ink.InkStrokeBuffer
import com.cpdf.app.ink.LassoCommandHelper
import com.cpdf.app.ink.LassoGeometry
import com.cpdf.app.ink.LassoSelection
import com.cpdf.app.ink.LassoTransformer
import com.cpdf.app.ink.PenPreset
import com.cpdf.app.ink.PenRenderer
import com.cpdf.app.ink.ShapeRecognizer
import com.cpdf.app.ink.ShapeType
import com.cpdf.app.ink.StrokeBounds
import com.cpdf.app.ink.StrokeEraser
import com.cpdf.app.model.EraserMode
import com.cpdf.app.model.GestureAction
import com.cpdf.app.model.GestureConfig
import com.cpdf.app.model.PenType
import com.cpdf.app.pdf.DocumentLayout
import com.cpdf.app.pdf.NotePageTemplateRenderer
import com.cpdf.app.pdf.PageLayout
import com.cpdf.app.pdf.PageSlot
import com.cpdf.app.pdf.PdfDocumentSession
import com.cpdf.app.pdf.PdfRenderCoordinator
import com.cpdf.app.pdf.PdfTileCache
import com.cpdf.app.pdf.PdfTileKey
import com.cpdf.app.pdf.PdfViewportMath
import com.cpdf.app.pdf.ReadingFilterMatrix
import com.cpdf.app.pdf.ReadingFilterMode
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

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
        fun onLassoStateChanged(active: Boolean, selectedCount: Int, hasClipboard: Boolean) {}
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

    var lassoModeEnabled: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) {
                resetLassoDragOnly()
                activeSelection = null
                lassoMultiTouchBypass = false
            }
            notifyLassoStateChanged()
            invalidate()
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
    private val noteTemplateRenderer = NotePageTemplateRenderer()

    // Pre-allocated live stroke & erase buffers (zero GC on move/draw)
    private val activeStrokeBuffer = InkStrokeBuffer(256)
    private var activeStrokeDisplayPage = -1
    private val tempPagePt = FloatArray(2)

    private var shapeHoldAnchorX = 0f
    private var shapeHoldAnchorY = 0f
    private var shapeSnappedForCurrentStroke = false

    private val eraseBeforeSnapshots = HashMap<Int, List<InkStroke>>(4)
    private val removedIdsTemp = ArrayList<Long>(16)

    private enum class LassoDragMode {
        NONE,
        DRAWING_LOOP,
        MOVING,
        SCALING,
        ROTATING
    }

    private var activeSelection: LassoSelection? = null
    private var clipboard: InkClipboard? = null
    private var lassoDragMode = LassoDragMode.NONE
    private var lassoMultiTouchBypass = false
    private var lassoPageIndex = -1
    private var lassoPolyX = FloatArray(256)
    private var lassoPolyY = FloatArray(256)
    private var lassoPolyCount = 0
    private var lassoMovedDuringDown = false
    private var lassoStartScreenX = 0f
    private var lassoStartScreenY = 0f
    private var liveDxPt = 0f
    private var liveDyPt = 0f
    private var liveScale = 1f
    private var liveRotRad = 0f
    private var dragStartPivotAngleRad = 0f
    private var dragStartPivotDistPt = 1f
    private val lassoQuadTemp = FloatArray(10)

    private var isErasing = false
    private var eraserScreenX = 0f
    private var eraserScreenY = 0f
    private var prevEraseScreenX = 0f
    private var prevEraseScreenY = 0f

    // Pre-allocated drawing primitives to keep onDraw allocation-free
    private val pageRectF = RectF()
    private val tileDstRectF = RectF()
    private val srcRect = Rect()
    private val lassoDrawPath = Path()
    private val primaryAccentColor = ContextCompat.getColor(context, R.color.cpdf_primary)
    private val lassoStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = primaryAccentColor
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2f * density
        pathEffect = DashPathEffect(floatArrayOf(10f * density, 7f * density), 0f)
    }
    private val selectionFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = (primaryAccentColor and 0x00FFFFFF) or 0x1A000000
    }
    private val selectionBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        color = primaryAccentColor
        pathEffect = DashPathEffect(floatArrayOf(8f * density, 6f * density), 0f)
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = primaryAccentColor
    }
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

            val displayPageIndex = screenToPageForDraw(x, y, lockedPageIndex = -1, outPt = tempPagePt)
            if (displayPageIndex < 0) {
                activeStrokeDisplayPage = -1
                activeStrokeBuffer.clear()
                return
            }
            val storagePageId = storagePageIdFor(displayPageIndex)
            val px = tempPagePt[0]
            val py = tempPagePt[1]
            activeStrokeDisplayPage = displayPageIndex
            activeStrokeBuffer.begin(
                id = inkStore.nextStrokeId(),
                pageIndex = storagePageId,
                penType = activePenType,
                colorArgb = activePenColor,
                strokeWidthPt = activePenWidthPt,
                startTimeMs = timeMs
            )
            activeStrokeBuffer.addPoint(px, py, pressure, timeMs, minDistancePt = 0f)
            shapeHoldAnchorX = x
            shapeHoldAnchorY = y
            scheduleShapeHoldCheck()
            lastInkPageIndex = storagePageId
            invalidate()
        }

        override fun onDrawMove(x: Float, y: Float, pressure: Float, timeMs: Long) {
            val lockedDisplayPage = activeStrokeDisplayPage
            if (lockedDisplayPage < 0 || activeStrokeBuffer.pageIndex < 0 || shapeSnappedForCurrentStroke) return

            val resolved = screenToPageForDraw(x, y, lockedPageIndex = lockedDisplayPage, outPt = tempPagePt)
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
            val lockedDisplayPage = activeStrokeDisplayPage
            if (lockedDisplayPage < 0 || activeStrokeBuffer.pageIndex < 0 || activeStrokeBuffer.pointCount <= 0) {
                shapeSnappedForCurrentStroke = false
                activeStrokeDisplayPage = -1
                activeStrokeBuffer.clear()
                return
            }
            if (!shapeSnappedForCurrentStroke) {
                val resolved = screenToPageForDraw(x, y, lockedPageIndex = lockedDisplayPage, outPt = tempPagePt)
                if (resolved >= 0) {
                    activeStrokeBuffer.addPoint(tempPagePt[0], tempPagePt[1], 1f, timeMs)
                }
            }
            val committed = activeStrokeBuffer.toImmutableStroke()
            inkStore.getOrCreatePage(committed.pageIndex).addStroke(committed)
            commandStack.pushExecuted(InkCommand.AddStroke(committed.pageIndex, committed))
            lastInkPageIndex = committed.pageIndex
            shapeSnappedForCurrentStroke = false
            activeStrokeDisplayPage = -1
            activeStrokeBuffer.clear()
            invalidate()
            interactionListener?.onInkModified(committed.pageIndex)
        }

        override fun onDrawCancel() {
            removeCallbacks(shapeHoldRunnable)
            shapeSnappedForCurrentStroke = false
            activeStrokeDisplayPage = -1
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
        this.activeStrokeDisplayPage = -1
        removeCallbacks(shapeHoldRunnable)
        eraseBeforeSnapshots.clear()
        activeStrokeBuffer.clear()
        resetLassoDragOnly()
        activeSelection = null
        penRenderer.clearCache()
        touchRouter.reset()
        recomputeFitScale(preserveCenter = false)
        clampCurrentScroll()
        notifyViewportChanged(force = true)
        notifyLassoStateChanged()
        scheduleRenderTasks()
        invalidate()
    }

    fun refreshDocumentLayout(targetDisplayIndex: Int = -1) {
        val currentSession = session ?: return
        if (!scroller.isFinished) scroller.abortAnimation()
        removeCallbacks(shapeHoldRunnable)
        shapeSnappedForCurrentStroke = false
        activeStrokeDisplayPage = -1
        activeStrokeBuffer.clear()
        eraseBeforeSnapshots.clear()
        isErasing = false
        resetLassoDragOnly()
        activeSelection = null
        touchRouter.reset()

        renderCoordinator?.updateDesiredTasks(emptyList())
        tileCache?.clear()

        val oldAnchorDisplay = getCurrentPageIndex().coerceAtLeast(0)
        layout = currentSession.layout
        lastReportedPage = -1
        lastReportedPageCount = -1
        lastReportedVisibleFirst = -1
        lastReportedVisibleLast = -1
        recomputeFitScale(preserveCenter = false)

        val resolvedTarget = if (targetDisplayIndex in layout.pages.indices) {
            targetDisplayIndex
        } else {
            oldAnchorDisplay.coerceIn(0, (layout.pageCount - 1).coerceAtLeast(0))
        }
        if (resolvedTarget in layout.pages.indices) {
            scrollToPage(resolvedTarget)
        } else {
            clampCurrentScroll()
            notifyViewportChanged(force = true)
            scheduleRenderTasks()
            invalidate()
        }
        notifyLassoStateChanged()
    }

    private fun storagePageIdFor(displayIndex: Int): Int {
        return session?.storagePageIdFor(displayIndex) ?: displayIndex
    }

    private fun displayIndexForStorageId(storagePageId: Int): Int {
        val currentSession = session ?: return storagePageId
        return currentSession.displayIndexForStorageId(storagePageId)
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
        activeStrokeDisplayPage = -1
        removeCallbacks(shapeHoldRunnable)
        activeStrokeBuffer.clear()
        eraseBeforeSnapshots.clear()
        resetLassoDragOnly()
        activeSelection = null
        penRenderer.clearCache()
        notifyLassoStateChanged()
        invalidate()
    }

    fun notifySidecarPageLoaded(pageIndex: Int) {
        val displayIdx = displayIndexForStorageId(pageIndex)
        if (displayIdx < 0) return
        if (displayIdx in lastReportedVisibleFirst..lastReportedVisibleLast ||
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
            if (activeSelection != null) {
                clearLassoSelection()
            } else {
                invalidate()
            }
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
            if (activeSelection != null) {
                clearLassoSelection()
            } else {
                invalidate()
            }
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
        if (lassoModeEnabled) {
            val action = event.actionMasked
            if (lassoMultiTouchBypass) {
                touchRouter.onTouchEvent(event)
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    lassoMultiTouchBypass = false
                    touchRouter.reset()
                }
                return true
            }
            if (event.pointerCount >= 2 || action == MotionEvent.ACTION_POINTER_DOWN) {
                resetLassoDragOnly()
                invalidate()
                lassoMultiTouchBypass = true
                touchRouter.reset()
                val actionIdx = event.actionIndex
                for (i in 0 until event.pointerCount) {
                    if (i != actionIdx) {
                        val toolType = event.getToolType(i)
                        val isStylus = toolType == MotionEvent.TOOL_TYPE_STYLUS ||
                            toolType == MotionEvent.TOOL_TYPE_ERASER
                        touchRouter.stateMachine.onPointerDown(
                            pointerId = event.getPointerId(i),
                            x = event.getX(i),
                            y = event.getY(i),
                            pressure = event.getPressure(i),
                            timeMs = event.eventTime,
                            isStylus = isStylus,
                            isStylusEraser = false,
                            isPalm = false
                        )
                    }
                }
                touchRouter.onTouchEvent(event)
                return true
            }
            return handleLassoTouch(event)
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

            val slot = session?.getPageSlot(page.index)
            if (slot is PageSlot.NotePage) {
                canvas.save()
                canvas.clipRect(pageRectF)
                canvas.translate(leftPx, topPx)
                canvas.scale(scale, scale)
                noteTemplateRenderer.drawTemplate(
                    canvas = canvas,
                    template = slot.record.template,
                    widthPt = page.widthPt,
                    heightPt = page.heightPt,
                    filterMode = readingFilterMode
                )
                canvas.restore()
            } else {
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
            }

            drawPageInkLayer(canvas, page, scale, leftPx, topPx)

            drawPageLassoOverlay(canvas, page, scale, leftPx, topPx)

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
        val storageId = storagePageIdFor(page.index)
        val pageInkLayer = inkStore.getPageOrNull(storageId)
        val hasLiveOnPage = activeStrokeDisplayPage == page.index &&
            activeStrokeBuffer.pageIndex == storageId &&
            activeStrokeBuffer.pointCount > 0
        if ((pageInkLayer == null || pageInkLayer.strokeCount == 0) && !hasLiveOnPage) return

        val visLeftPagePt = max(0f, (0f - leftPx) / scale)
        val visTopPagePt = max(0f, (0f - topPx) / scale)
        val visRightPagePt = min(page.widthPt, (width.toFloat() - leftPx) / scale)
        val visBottomPagePt = min(page.heightPt, (height.toFloat() - topPx) / scale)

        val sel = activeSelection
        val hasLiveLassoTransform = sel != null &&
            sel.pageIndex == page.index &&
            sel.strokeIds.isNotEmpty() &&
            (liveDxPt != 0f || liveDyPt != 0f || liveScale != 1f || liveRotRad != 0f)

        canvas.save()
        canvas.clipRect(pageRectF)
        canvas.translate(leftPx, topPx)
        canvas.scale(scale, scale)

        if (pageInkLayer != null && pageInkLayer.strokeCount > 0) {
            val strokes = pageInkLayer.getStrokes()
            if (hasLiveLassoTransform) {
                for (i in strokes.indices) {
                    val stroke = strokes[i]
                    if (stroke.id !in sel.strokeIds &&
                        stroke.intersectsBounds(visLeftPagePt, visTopPagePt, visRightPagePt, visBottomPagePt)
                    ) {
                        penRenderer.drawCommittedStroke(canvas, stroke)
                    }
                }
                canvas.save()
                canvas.translate(liveDxPt, liveDyPt)
                canvas.rotate(
                    Math.toDegrees(liveRotRad.toDouble()).toFloat(),
                    sel.bounds.centerX,
                    sel.bounds.centerY
                )
                canvas.scale(liveScale, liveScale, sel.bounds.centerX, sel.bounds.centerY)
                for (i in strokes.indices) {
                    val stroke = strokes[i]
                    if (stroke.id in sel.strokeIds) {
                        penRenderer.drawCommittedStroke(canvas, stroke)
                    }
                }
                canvas.restore()
            } else {
                penRenderer.drawPageStrokes(
                    canvas = canvas,
                    strokes = strokes,
                    visLeftPt = visLeftPagePt,
                    visTopPt = visTopPagePt,
                    visRightPt = visRightPagePt,
                    visBottomPt = visBottomPagePt
                )
            }
        }

        if (hasLiveOnPage) {
            penRenderer.drawLiveStroke(canvas, activeStrokeBuffer)
        }

        canvas.restore()
    }

    private fun drawPageLassoOverlay(
        canvas: Canvas,
        page: PageLayout,
        scale: Float,
        leftPx: Float,
        topPx: Float
    ) {
        if (!lassoModeEnabled) return

        if (lassoDragMode == LassoDragMode.DRAWING_LOOP &&
            lassoPageIndex == page.index &&
            lassoPolyCount >= 2
        ) {
            lassoDrawPath.reset()
            lassoDrawPath.moveTo(
                leftPx + lassoPolyX[0] * scale,
                topPx + lassoPolyY[0] * scale
            )
            for (i in 1 until lassoPolyCount) {
                lassoDrawPath.lineTo(
                    leftPx + lassoPolyX[i] * scale,
                    topPx + lassoPolyY[i] * scale
                )
            }
            canvas.drawPath(lassoDrawPath, lassoStrokePaint)
        }

        val sel = activeSelection ?: return
        if (sel.pageIndex != page.index) return
        val visual = computeVisualSelectionBounds(sel.bounds)
        computeTransformedScreenQuad(
            visual = visual,
            pivotX = sel.bounds.centerX,
            pivotY = sel.bounds.centerY,
            scale = scale,
            leftPx = leftPx,
            topPx = topPx,
            outQuad = lassoQuadTemp
        )

        val tlX = lassoQuadTemp[0]
        val tlY = lassoQuadTemp[1]
        val trX = lassoQuadTemp[2]
        val trY = lassoQuadTemp[3]
        val brX = lassoQuadTemp[4]
        val brY = lassoQuadTemp[5]
        val blX = lassoQuadTemp[6]
        val blY = lassoQuadTemp[7]
        val tmX = (tlX + trX) * 0.5f
        val tmY = (tlY + trY) * 0.5f
        val rotX = lassoQuadTemp[8]
        val rotY = lassoQuadTemp[9]

        lassoDrawPath.reset()
        lassoDrawPath.moveTo(tlX, tlY)
        lassoDrawPath.lineTo(trX, trY)
        lassoDrawPath.lineTo(brX, brY)
        lassoDrawPath.lineTo(blX, blY)
        lassoDrawPath.close()

        canvas.drawPath(lassoDrawPath, selectionFillPaint)
        canvas.drawPath(lassoDrawPath, selectionBorderPaint)
        canvas.drawLine(tmX, tmY, rotX, rotY, handleStrokePaint)

        val cornerRadiusPx = 5.5f * density
        val cornersX = floatArrayOf(tlX, trX, brX, blX)
        val cornersY = floatArrayOf(tlY, trY, brY, blY)
        for (i in 0 until 4) {
            canvas.drawCircle(cornersX[i], cornersY[i], cornerRadiusPx, handleFillPaint)
            canvas.drawCircle(cornersX[i], cornersY[i], cornerRadiusPx, handleStrokePaint)
        }

        val rotateRadiusPx = 6.5f * density
        canvas.drawCircle(rotX, rotY, rotateRadiusPx, handleFillPaint)
        canvas.drawCircle(rotX, rotY, rotateRadiusPx, handleStrokePaint)
    }

    private fun computeVisualSelectionBounds(bounds: StrokeBounds): StrokeBounds {
        val padX = max(4f, (MIN_VISUAL_BOX_PT - bounds.width) * 0.5f)
        val padY = max(4f, (MIN_VISUAL_BOX_PT - bounds.height) * 0.5f)
        return StrokeBounds(
            minX = bounds.minX - padX,
            minY = bounds.minY - padY,
            maxX = bounds.maxX + padX,
            maxY = bounds.maxY + padY
        )
    }

    private fun computeTransformedScreenQuad(
        visual: StrokeBounds,
        pivotX: Float,
        pivotY: Float,
        scale: Float,
        leftPx: Float,
        topPx: Float,
        outQuad: FloatArray
    ) {
        val cosR = cos(liveRotRad)
        val sinR = sin(liveRotRad)

        fun mapCorner(px: Float, py: Float, outIdx: Int) {
            val dx = (px - pivotX) * liveScale
            val dy = (py - pivotY) * liveScale
            val docPx = pivotX + dx * cosR - dy * sinR + liveDxPt
            val docPy = pivotY + dx * sinR + dy * cosR + liveDyPt
            outQuad[outIdx] = leftPx + docPx * scale
            outQuad[outIdx + 1] = topPx + docPy * scale
        }

        mapCorner(visual.minX, visual.minY, 0)
        mapCorner(visual.maxX, visual.minY, 2)
        mapCorner(visual.maxX, visual.maxY, 4)
        mapCorner(visual.minX, visual.maxY, 6)

        val tmX = (outQuad[0] + outQuad[2]) * 0.5f
        val tmY = (outQuad[1] + outQuad[3]) * 0.5f
        // Normal pointing outward above top edge (rotated top-mid up vector = (sinR, -cosR))
        val offsetPx = ROTATE_HANDLE_OFFSET_DP * density
        outQuad[8] = tmX + sinR * offsetPx
        outQuad[9] = tmY - cosR * offsetPx
    }

    fun clearLassoSelection() {
        val hadSelection = activeSelection != null || lassoDragMode != LassoDragMode.NONE
        resetLassoDragOnly()
        activeSelection = null
        if (hadSelection) {
            notifyLassoStateChanged()
            invalidate()
        }
    }

    fun recolorLassoSelection(colorArgb: Int): Boolean {
        val sel = activeSelection ?: return false
        val storageId = storagePageIdFor(sel.pageIndex)
        val newIds = LassoCommandHelper.replaceSelectedStrokes(
            pageIndex = storageId,
            store = inkStore,
            commandStack = commandStack,
            selectedIds = sel.strokeIds
        ) { selected ->
            LassoTransformer.restyleStrokes(
                strokes = selected,
                newColorArgb = colorArgb,
                newWidthPt = null,
                nextId = inkStore::nextStrokeId
            )
        }
        if (newIds.isEmpty()) return false
        lastInkPageIndex = storageId
        penRenderer.clearCache()
        val strokes = inkStore.getPageOrNull(storageId)?.getStrokes().orEmpty()
        val updatedBounds = LassoGeometry.computeSelectionBounds(strokes, newIds)
        activeSelection = updatedBounds?.let { LassoSelection(sel.pageIndex, newIds, it) }
        notifyLassoStateChanged()
        invalidate()
        interactionListener?.onInkModified(storageId)
        return true
    }

    fun restyleLassoSelectionWidth(widthPt: Float): Boolean {
        val sel = activeSelection ?: return false
        val storageId = storagePageIdFor(sel.pageIndex)
        val newIds = LassoCommandHelper.replaceSelectedStrokes(
            pageIndex = storageId,
            store = inkStore,
            commandStack = commandStack,
            selectedIds = sel.strokeIds
        ) { selected ->
            LassoTransformer.restyleStrokes(
                strokes = selected,
                newColorArgb = null,
                newWidthPt = widthPt,
                nextId = inkStore::nextStrokeId
            )
        }
        if (newIds.isEmpty()) return false
        lastInkPageIndex = storageId
        penRenderer.clearCache()
        val strokes = inkStore.getPageOrNull(storageId)?.getStrokes().orEmpty()
        val updatedBounds = LassoGeometry.computeSelectionBounds(strokes, newIds)
        activeSelection = updatedBounds?.let { LassoSelection(sel.pageIndex, newIds, it) }
        notifyLassoStateChanged()
        invalidate()
        interactionListener?.onInkModified(storageId)
        return true
    }

    fun deleteLassoSelection(): Int {
        val sel = activeSelection ?: return 0
        val storageId = storagePageIdFor(sel.pageIndex)
        val removed = LassoCommandHelper.deleteSelectedStrokes(
            pageIndex = storageId,
            store = inkStore,
            commandStack = commandStack,
            selectedIds = sel.strokeIds
        )
        if (removed > 0) {
            lastInkPageIndex = storageId
            penRenderer.clearCache()
            activeSelection = null
            resetLassoDragOnly()
            notifyLassoStateChanged()
            invalidate()
            interactionListener?.onInkModified(storageId)
        }
        return removed
    }

    fun copyLassoSelection(): Int {
        val sel = activeSelection ?: return 0
        val storageId = storagePageIdFor(sel.pageIndex)
        val layer = inkStore.getPageOrNull(storageId) ?: return 0
        val selectedList = layer.getStrokes().filter { it.id in sel.strokeIds }
        if (selectedList.isEmpty()) return 0
        clipboard = InkClipboard(
            strokes = selectedList,
            sourceBounds = sel.bounds
        )
        notifyLassoStateChanged()
        return selectedList.size
    }

    fun pasteLassoClipboard(): Int {
        val clip = clipboard ?: return 0
        if (layout.pageCount == 0 || clip.strokes.isEmpty()) return 0
        val targetDisplayIdx = getCurrentPageIndex().coerceIn(0, layout.pageCount - 1)
        val targetStorageId = storagePageIdFor(targetDisplayIdx)
        val page = layout.pages[targetDisplayIdx]
        val centerX = (screenToDocumentX(width * 0.5f) - page.leftPt).coerceIn(0f, page.widthPt)
        val centerY = (screenToDocumentY(height * 0.5f) - page.topPt).coerceIn(0f, page.heightPt)

        val pasted = LassoTransformer.cloneForPaste(
            clipboard = clip,
            targetPageIndex = targetStorageId,
            targetCenterX = centerX,
            targetCenterY = centerY,
            pageWidthPt = page.widthPt,
            pageHeightPt = page.heightPt,
            nextId = inkStore::nextStrokeId
        )
        val pastedIds = LassoCommandHelper.pasteStrokes(
            pageIndex = targetStorageId,
            store = inkStore,
            commandStack = commandStack,
            pastedStrokes = pasted
        )
        if (pastedIds.isEmpty()) return 0

        lastInkPageIndex = targetStorageId
        lassoModeEnabled = true
        val bounds = LassoGeometry.computeSelectionBounds(pasted, pastedIds)
        activeSelection = bounds?.let { LassoSelection(targetDisplayIdx, pastedIds, it) }
        resetLassoDragOnly()
        notifyLassoStateChanged()
        invalidate()
        interactionListener?.onInkModified(targetStorageId)
        return pastedIds.size
    }

    private fun handleLassoTouch(event: MotionEvent): Boolean {
        if (layout.pageCount == 0) return false
        val sx = event.x
        val sy = event.y
        val scale = getEffectiveScale()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!scroller.isFinished) scroller.abortAnimation()
                resetLassoDragOnly()
                lassoStartScreenX = sx
                lassoStartScreenY = sy
                lassoMovedDuringDown = false

                val sel = activeSelection
                if (sel != null) {
                    val page = layout.pages.getOrNull(sel.pageIndex)
                    if (page != null) {
                        val hitMode = hitTestSelectionAction(sel, page, scale, sx, sy)
                        if (hitMode != LassoDragMode.DRAWING_LOOP) {
                            lassoDragMode = hitMode
                            lassoPageIndex = sel.pageIndex
                            val leftPx = page.leftPt * scale - scrollXPos
                            val topPx = page.topPt * scale - scrollYPos
                            val pivotSx = leftPx + sel.bounds.centerX * scale
                            val pivotSy = topPx + sel.bounds.centerY * scale
                            dragStartPivotAngleRad = kotlin.math.atan2(sy - pivotSy, sx - pivotSx)
                            dragStartPivotDistPt = max(12f, hypot(sx - pivotSx, sy - pivotSy) / scale)
                            return true
                        }
                    }
                }

                val targetPage = screenToPageForDraw(sx, sy, lockedPageIndex = -1, outPt = tempPagePt)
                if (targetPage < 0) {
                    if (activeSelection != null) {
                        clearLassoSelection()
                    }
                    return true
                }
                lassoDragMode = LassoDragMode.DRAWING_LOOP
                lassoPageIndex = targetPage
                appendLassoPoint(tempPagePt[0], tempPagePt[1], minDistPt = 0f)
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val pageIdx = lassoPageIndex
                val page = layout.pages.getOrNull(pageIdx) ?: return true
                if (hypot(sx - lassoStartScreenX, sy - lassoStartScreenY) > shapeHoldMoveSlopPx) {
                    lassoMovedDuringDown = true
                }

                when (lassoDragMode) {
                    LassoDragMode.DRAWING_LOOP -> {
                        val resolved = screenToPageForDraw(sx, sy, lockedPageIndex = pageIdx, outPt = tempPagePt)
                        if (resolved >= 0 && appendLassoPoint(tempPagePt[0], tempPagePt[1], minDistPt = 2f)) {
                            invalidate()
                        }
                    }
                    LassoDragMode.MOVING -> {
                        liveDxPt = (sx - lassoStartScreenX) / scale
                        liveDyPt = (sy - lassoStartScreenY) / scale
                        invalidate()
                    }
                    LassoDragMode.SCALING -> {
                        val sel = activeSelection ?: return true
                        val leftPx = page.leftPt * scale - scrollXPos
                        val topPx = page.topPt * scale - scrollYPos
                        val pivotSx = leftPx + sel.bounds.centerX * scale
                        val pivotSy = topPx + sel.bounds.centerY * scale
                        val curDistPt = hypot(sx - pivotSx, sy - pivotSy) / scale
                        liveScale = (curDistPt / dragStartPivotDistPt).coerceIn(0.25f, 4.0f)
                        invalidate()
                    }
                    LassoDragMode.ROTATING -> {
                        val sel = activeSelection ?: return true
                        val leftPx = page.leftPt * scale - scrollXPos
                        val topPx = page.topPt * scale - scrollYPos
                        val pivotSx = leftPx + sel.bounds.centerX * scale
                        val pivotSy = topPx + sel.bounds.centerY * scale
                        val curAngle = kotlin.math.atan2(sy - pivotSy, sx - pivotSx)
                        liveRotRad = curAngle - dragStartPivotAngleRad
                        invalidate()
                    }
                    LassoDragMode.NONE -> Unit
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                val mode = lassoDragMode
                val pageIdx = lassoPageIndex
                when (mode) {
                    LassoDragMode.DRAWING_LOOP -> {
                        val storageId = storagePageIdFor(pageIdx)
                        val strokes = inkStore.getPageOrNull(storageId)?.getStrokes().orEmpty()
                        if (!lassoMovedDuringDown && activeSelection != null && lassoPolyCount < 3) {
                            activeSelection = null
                        } else {
                            val selected = LassoGeometry.findStrokesInLasso(
                                strokes = strokes,
                                polyX = lassoPolyX,
                                polyY = lassoPolyY,
                                polyCount = lassoPolyCount,
                                tapRadiusPt = 14f
                            )
                            val ids = selected.mapTo(LinkedHashSet(selected.size)) { it.id }
                            val bounds = LassoGeometry.computeSelectionBounds(strokes, ids)
                            activeSelection = if (ids.isNotEmpty() && bounds != null) {
                                LassoSelection(pageIdx, ids, bounds)
                            } else {
                                null
                            }
                        }
                        resetLassoDragOnly()
                        notifyLassoStateChanged()
                        invalidate()
                    }
                    LassoDragMode.MOVING,
                    LassoDragMode.SCALING,
                    LassoDragMode.ROTATING -> {
                        commitLassoTransform(mode)
                    }
                    LassoDragMode.NONE -> resetLassoDragOnly()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                resetLassoDragOnly()
                invalidate()
                return true
            }
        }
        return true
    }

    private fun hitTestSelectionAction(
        sel: LassoSelection,
        page: PageLayout,
        scale: Float,
        sx: Float,
        sy: Float
    ): LassoDragMode {
        val leftPx = page.leftPt * scale - scrollXPos
        val topPx = page.topPt * scale - scrollYPos
        val visual = computeVisualSelectionBounds(sel.bounds)
        val hitRadiusPx = HANDLE_HIT_RADIUS_DP * density

        val rotSx = leftPx + visual.centerX * scale
        val rotSy = topPx + visual.minY * scale - ROTATE_HANDLE_OFFSET_DP * density
        if (hypot(sx - rotSx, sy - rotSy) <= hitRadiusPx) {
            return LassoDragMode.ROTATING
        }

        val minSx = leftPx + visual.minX * scale
        val maxSx = leftPx + visual.maxX * scale
        val minSy = topPx + visual.minY * scale
        val maxSy = topPx + visual.maxY * scale
        if (hypot(sx - minSx, sy - minSy) <= hitRadiusPx ||
            hypot(sx - maxSx, sy - minSy) <= hitRadiusPx ||
            hypot(sx - maxSx, sy - maxSy) <= hitRadiusPx ||
            hypot(sx - minSx, sy - maxSy) <= hitRadiusPx
        ) {
            return LassoDragMode.SCALING
        }

        val pageX = (sx - leftPx) / scale
        val pageY = (sy - topPx) / scale
        if (visual.contains(pageX, pageY, pad = 10f / scale)) {
            return LassoDragMode.MOVING
        }
        return LassoDragMode.DRAWING_LOOP
    }

    private fun appendLassoPoint(px: Float, py: Float, minDistPt: Float): Boolean {
        if (lassoPolyCount > 0 && minDistPt > 0f) {
            val dx = px - lassoPolyX[lassoPolyCount - 1]
            val dy = py - lassoPolyY[lassoPolyCount - 1]
            if (dx * dx + dy * dy < minDistPt * minDistPt) {
                return false
            }
        }
        if (lassoPolyCount >= lassoPolyX.size) {
            val newCap = lassoPolyX.size * 2
            lassoPolyX = lassoPolyX.copyOf(newCap)
            lassoPolyY = lassoPolyY.copyOf(newCap)
        }
        lassoPolyX[lassoPolyCount] = px
        lassoPolyY[lassoPolyCount] = py
        lassoPolyCount++
        return true
    }

    private fun commitLassoTransform(mode: LassoDragMode) {
        val sel = activeSelection
        if (sel == null) {
            resetLassoDragOnly()
            return
        }
        val page = layout.pages.getOrNull(sel.pageIndex)
        if (page == null) {
            resetLassoDragOnly()
            return
        }

        val meaningful = when (mode) {
            LassoDragMode.MOVING -> hypot(liveDxPt, liveDyPt) > 0.5f
            LassoDragMode.SCALING -> abs(liveScale - 1f) > 0.01f
            LassoDragMode.ROTATING -> abs(liveRotRad) > 0.01f
            else -> false
        }

        if (!meaningful) {
            resetLassoDragOnly()
            invalidate()
            return
        }

        val dx = liveDxPt
        val dy = liveDyPt
        val sc = liveScale
        val rot = liveRotRad
        resetLassoDragOnly()

        val storageId = storagePageIdFor(sel.pageIndex)
        val newIds = LassoCommandHelper.replaceSelectedStrokes(
            pageIndex = storageId,
            store = inkStore,
            commandStack = commandStack,
            selectedIds = sel.strokeIds
        ) { selected ->
            when (mode) {
                LassoDragMode.MOVING -> LassoTransformer.translateStrokes(
                    strokes = selected,
                    dxPt = dx,
                    dyPt = dy,
                    pageWidthPt = page.widthPt,
                    pageHeightPt = page.heightPt,
                    nextId = inkStore::nextStrokeId
                )
                LassoDragMode.SCALING,
                LassoDragMode.ROTATING -> LassoTransformer.transformStrokes(
                    strokes = selected,
                    pivotX = sel.bounds.centerX,
                    pivotY = sel.bounds.centerY,
                    scaleX = sc,
                    scaleY = sc,
                    rotationRad = rot,
                    nextId = inkStore::nextStrokeId
                )
                else -> selected
            }
        }
        if (newIds.isNotEmpty()) {
            lastInkPageIndex = storageId
            penRenderer.clearCache()
            val updatedStrokes = inkStore.getPageOrNull(storageId)?.getStrokes().orEmpty()
            val updatedBounds = LassoGeometry.computeSelectionBounds(updatedStrokes, newIds)
            activeSelection = updatedBounds?.let { LassoSelection(sel.pageIndex, newIds, it) }
            notifyLassoStateChanged()
            interactionListener?.onInkModified(storageId)
        }
        invalidate()
    }

    private fun resetLassoDragOnly() {
        lassoDragMode = LassoDragMode.NONE
        lassoPageIndex = -1
        lassoPolyCount = 0
        lassoMovedDuringDown = false
        liveDxPt = 0f
        liveDyPt = 0f
        liveScale = 1f
        liveRotRad = 0f
    }

    private fun notifyLassoStateChanged() {
        interactionListener?.onLassoStateChanged(
            active = lassoModeEnabled,
            selectedCount = activeSelection?.strokeIds?.size ?: 0,
            hasClipboard = clipboard?.strokes?.isNotEmpty() == true
        )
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
            val storageId = storagePageIdFor(pageIndex)
            val layer = inkStore.getPageOrNull(storageId) ?: continue
            if (layer.strokeCount == 0) continue

            if (!eraseBeforeSnapshots.containsKey(storageId)) {
                eraseBeforeSnapshots[storageId] = ArrayList(layer.getStrokes())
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
        if (lastInkPageIndex >= 0) {
            val lastDisplayIdx = displayIndexForStorageId(lastInkPageIndex)
            if (lastDisplayIdx in visibleRange) {
                val hasHistory = if (isUndo) {
                    commandStack.canUndo(lastInkPageIndex)
                } else {
                    commandStack.canRedo(lastInkPageIndex)
                }
                if (hasHistory) return lastInkPageIndex
            }
        }
        val current = getCurrentPageIndex()
        if (current in 0 until layout.pageCount) {
            val currentStorageId = storagePageIdFor(current)
            val hasHistory = if (isUndo) {
                commandStack.canUndo(currentStorageId)
            } else {
                commandStack.canRedo(currentStorageId)
            }
            if (hasHistory) return currentStorageId
        }
        for (p in visibleRange) {
            val storageId = storagePageIdFor(p)
            val has = if (isUndo) commandStack.canUndo(storageId) else commandStack.canRedo(storageId)
            if (has) return storageId
        }
        return if (current in 0 until layout.pageCount) storagePageIdFor(current) else -1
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
            if (session?.isVirtualNotePage(pageIndex) == true) continue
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
                    if (session?.isVirtualNotePage(pageIndex) == true) continue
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
        if (prevPage >= 0 &&
            session?.isVirtualNotePage(prevPage) != true &&
            !cache.contains(PdfTileKey.basePreview(prevPage))
        ) {
            tasks.add(
                PdfRenderCoordinator.RenderTask.BasePreview(
                    pageIndex = prevPage,
                    targetWidthPx = baseWidthPx,
                    priority = 2
                )
            )
        }
        val nextPage = visiblePages.last + 1
        if (nextPage < layout.pageCount &&
            session?.isVirtualNotePage(nextPage) != true &&
            !cache.contains(PdfTileKey.basePreview(nextPage))
        ) {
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
        private const val MIN_VISUAL_BOX_PT = 24f
        private const val HANDLE_HIT_RADIUS_DP = 22f
        private const val ROTATE_HANDLE_OFFSET_DP = 24f
    }
}
