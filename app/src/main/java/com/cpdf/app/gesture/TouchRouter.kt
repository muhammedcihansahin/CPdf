package com.cpdf.app.gesture

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import com.cpdf.app.model.GestureAction
import com.cpdf.app.model.GestureConfig
import kotlin.math.hypot
import kotlin.math.max

interface TouchCallbacks : GestureListener {
    fun onPanFling(velocityX: Float, velocityY: Float) {}
}

class TouchRouter(
    context: Context,
    initialConfig: GestureConfig,
    private val callbacks: TouchCallbacks
) {
    private val viewConfig = ViewConfiguration.get(context)
    private val density = context.resources.displayMetrics.density
    private val minFlingVelocity = viewConfig.scaledMinimumFlingVelocity.toFloat()
    private val maxFlingVelocity = viewConfig.scaledMaximumFlingVelocity.toFloat()

    private val handler = Handler(Looper.getMainLooper())
    private var velocityTracker: VelocityTracker? = null
    private var isPanning = false

    private val listenerProxy = object : GestureListener {
        override fun onActionChanged(action: GestureAction, isStylus: Boolean) {
            callbacks.onActionChanged(action, isStylus)
        }

        override fun onGraceWindowChanged(active: Boolean, remainingMs: Long) {
            callbacks.onGraceWindowChanged(active, remainingMs)
        }

        override fun onPanStart(x: Float, y: Float) {
            isPanning = true
            callbacks.onPanStart(x, y)
        }

        override fun onPanMove(dx: Float, dy: Float) {
            callbacks.onPanMove(dx, dy)
        }

        override fun onPanEnd(cancelled: Boolean) {
            val wasPanning = isPanning
            isPanning = false
            callbacks.onPanEnd(cancelled)
            if (!cancelled && wasPanning) {
                velocityTracker?.let { vt ->
                    vt.computeCurrentVelocity(1000, maxFlingVelocity)
                    val vx = vt.xVelocity
                    val vy = vt.yVelocity
                    if (hypot(vx, vy) >= minFlingVelocity) {
                        callbacks.onPanFling(vx, vy)
                    }
                }
            }
        }

        override fun onDrawStart(
            x: Float,
            y: Float,
            pressure: Float,
            timeMs: Long,
            isStylus: Boolean
        ) {
            callbacks.onDrawStart(x, y, pressure, timeMs, isStylus)
        }

        override fun onDrawMove(x: Float, y: Float, pressure: Float, timeMs: Long) {
            callbacks.onDrawMove(x, y, pressure, timeMs)
        }

        override fun onDrawEnd(x: Float, y: Float, timeMs: Long) {
            callbacks.onDrawEnd(x, y, timeMs)
        }

        override fun onDrawCancel() {
            callbacks.onDrawCancel()
        }

        override fun onEraseStart(x: Float, y: Float, timeMs: Long, isStylus: Boolean) {
            callbacks.onEraseStart(x, y, timeMs, isStylus)
        }

        override fun onEraseMove(x: Float, y: Float, timeMs: Long) {
            callbacks.onEraseMove(x, y, timeMs)
        }

        override fun onEraseEnd(x: Float, y: Float, timeMs: Long) {
            callbacks.onEraseEnd(x, y, timeMs)
        }

        override fun onPinchStart(focusX: Float, focusY: Float) {
            callbacks.onPinchStart(focusX, focusY)
        }

        override fun onPinchMove(
            scaleFactor: Float,
            focusX: Float,
            focusY: Float,
            panDx: Float,
            panDy: Float
        ) {
            callbacks.onPinchMove(scaleFactor, focusX, focusY, panDx, panDy)
        }

        override fun onPinchEnd() {
            callbacks.onPinchEnd()
        }

        override fun onUndo() {
            callbacks.onUndo()
        }

        override fun onRedo() {
            callbacks.onRedo()
        }
    }

    val stateMachine = GestureStateMachine(
        config = initialConfig,
        listener = listenerProxy,
        touchSlopPx = viewConfig.scaledTouchSlop.toFloat(),
        tapSlopPx = max(viewConfig.scaledDoubleTapSlop.toFloat(), 48f * density),
        multiTapSlopPx = max(viewConfig.scaledTouchSlop.toFloat() * 1.6f, 24f * density)
    )

    private val tickRunnable = Runnable {
        stateMachine.onTick(SystemClock.uptimeMillis())
        scheduleNextTick()
    }

    fun updateConfig(config: GestureConfig) {
        stateMachine.config = config
        scheduleNextTick()
    }

    fun onHoverEvent(event: MotionEvent): Boolean {
        if (event.pointerCount == 0) return false
        val toolType = event.getToolType(0)
        if (!isStylusToolType(toolType)) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER,
            MotionEvent.ACTION_HOVER_MOVE -> {
                stateMachine.onStylusHover(hovering = true, timeMs = event.eventTime)
                return true
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                stateMachine.onStylusHover(hovering = false, timeMs = event.eventTime)
                return true
            }
        }
        return false
    }

    fun onTouchEvent(event: MotionEvent): Boolean {
        when (val action = event.actionMasked) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                val pointerId = event.getPointerId(idx)
                val toolType = event.getToolType(idx)
                val isStylus = isStylusToolType(toolType)
                val isStylusEraser = isStylusEraserTool(event, idx, toolType)
                val isPalm = isFlagCanceled(event)

                if (action == MotionEvent.ACTION_DOWN) {
                    resetVelocityTracker()
                    if (!isStylus && !isPalm) {
                        ensureVelocityTracker().addMovement(event)
                    }
                }

                stateMachine.onPointerDown(
                    pointerId = pointerId,
                    x = event.getX(idx),
                    y = event.getY(idx),
                    pressure = event.getPressure(idx),
                    timeMs = event.eventTime,
                    isStylus = isStylus,
                    isStylusEraser = isStylusEraser,
                    isPalm = isPalm
                )
                scheduleNextTick()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!stateMachine.isStylusActive && event.pointerCount == 1) {
                    velocityTracker?.addMovement(event)
                }

                val currentAction = stateMachine.currentAction
                if (currentAction == GestureAction.DRAW_PEN || currentAction == GestureAction.ERASE) {
                    val activeIdx = if (stateMachine.isStylusActive) {
                        findStylusPointerIndex(event)
                    } else {
                        0
                    }
                    if (activeIdx >= 0 && activeIdx < event.pointerCount) {
                        val pointerId = event.getPointerId(activeIdx)
                        val historySize = event.historySize
                        for (h in 0 until historySize) {
                            stateMachine.onMove(
                                pointerId = pointerId,
                                x = event.getHistoricalX(activeIdx, h),
                                y = event.getHistoricalY(activeIdx, h),
                                pressure = event.getHistoricalPressure(activeIdx, h),
                                timeMs = event.getHistoricalEventTime(h)
                            )
                        }
                        stateMachine.onMove(
                            pointerId = pointerId,
                            x = event.getX(activeIdx),
                            y = event.getY(activeIdx),
                            pressure = event.getPressure(activeIdx),
                            timeMs = event.eventTime
                        )
                    }
                } else {
                    for (i in 0 until event.pointerCount) {
                        stateMachine.updatePointerPosition(
                            pointerId = event.getPointerId(i),
                            x = event.getX(i),
                            y = event.getY(i)
                        )
                    }
                    val primaryPressure = if (event.pointerCount > 0) event.getPressure(0) else 1f
                    stateMachine.onMoveBatchComplete(event.eventTime, primaryPressure)
                }
                scheduleNextTick()
                return true
            }

            MotionEvent.ACTION_POINTER_UP,
            MotionEvent.ACTION_UP -> {
                val idx = event.actionIndex
                val pointerId = event.getPointerId(idx)
                val isStylus = isStylusToolType(event.getToolType(idx))
                if (action == MotionEvent.ACTION_POINTER_UP && isFlagCanceled(event) && !isStylus) {
                    stateMachine.onCancel(event.eventTime)
                    scheduleNextTick()
                    return true
                }
                stateMachine.onPointerUp(
                    pointerId = pointerId,
                    x = event.getX(idx),
                    y = event.getY(idx),
                    timeMs = event.eventTime,
                    isStylus = isStylus
                )
                if (action == MotionEvent.ACTION_UP) {
                    recycleVelocityTracker()
                }
                scheduleNextTick()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                stateMachine.onCancel(event.eventTime)
                recycleVelocityTracker()
                cancelScheduledTick()
                return true
            }
        }
        return false
    }

    fun reset() {
        cancelScheduledTick()
        recycleVelocityTracker()
        isPanning = false
        stateMachine.onCancel(SystemClock.uptimeMillis())
    }

    fun detach() {
        cancelScheduledTick()
        recycleVelocityTracker()
        isPanning = false
    }

    private fun scheduleNextTick() {
        handler.removeCallbacks(tickRunnable)
        val delayMs = stateMachine.nextScheduledTickDelayMs(SystemClock.uptimeMillis())
        if (delayMs >= 0L) {
            handler.postDelayed(tickRunnable, delayMs)
        }
    }

    private fun cancelScheduledTick() {
        handler.removeCallbacks(tickRunnable)
    }

    private fun ensureVelocityTracker(): VelocityTracker {
        val existing = velocityTracker
        if (existing != null) return existing
        val created = VelocityTracker.obtain()
        velocityTracker = created
        return created
    }

    private fun resetVelocityTracker() {
        velocityTracker?.clear()
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun findStylusPointerIndex(event: MotionEvent): Int {
        for (i in 0 until event.pointerCount) {
            if (isStylusToolType(event.getToolType(i))) return i
        }
        return -1
    }

    companion object {
        private fun isStylusToolType(toolType: Int): Boolean {
            return toolType == MotionEvent.TOOL_TYPE_STYLUS ||
                toolType == MotionEvent.TOOL_TYPE_ERASER
        }

        private fun isStylusEraserTool(event: MotionEvent, pointerIndex: Int, toolType: Int): Boolean {
            if (toolType == MotionEvent.TOOL_TYPE_ERASER) return true
            if (toolType == MotionEvent.TOOL_TYPE_STYLUS) {
                return (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
            }
            return false
        }

        private fun isFlagCanceled(event: MotionEvent): Boolean {
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                (event.flags and MotionEvent.FLAG_CANCELED) != 0
        }
    }
}
