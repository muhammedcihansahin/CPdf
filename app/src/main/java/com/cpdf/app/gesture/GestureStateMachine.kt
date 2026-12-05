package com.cpdf.app.gesture

import com.cpdf.app.model.GestureAction
import com.cpdf.app.model.GestureConfig
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

interface GestureListener {
    fun onActionChanged(action: GestureAction, isStylus: Boolean) {}
    fun onGraceWindowChanged(active: Boolean, remainingMs: Long) {}
    fun onPanStart(x: Float, y: Float) {}
    fun onPanMove(dx: Float, dy: Float) {}
    fun onPanEnd(cancelled: Boolean) {}
    fun onDrawStart(x: Float, y: Float, pressure: Float, timeMs: Long, isStylus: Boolean) {}
    fun onDrawMove(x: Float, y: Float, pressure: Float, timeMs: Long) {}
    fun onDrawEnd(x: Float, y: Float, timeMs: Long) {}
    fun onDrawCancel() {}
    fun onEraseStart(x: Float, y: Float, timeMs: Long, isStylus: Boolean) {}
    fun onEraseMove(x: Float, y: Float, timeMs: Long) {}
    fun onEraseEnd(x: Float, y: Float, timeMs: Long) {}
    fun onPinchStart(focusX: Float, focusY: Float) {}
    fun onPinchMove(scaleFactor: Float, focusX: Float, focusY: Float, panDx: Float, panDy: Float) {}
    fun onPinchEnd() {}
    fun onUndo() {}
    fun onRedo() {}
}

class GestureStateMachine(
    config: GestureConfig = GestureConfig(),
    private val listener: GestureListener,
    private val touchSlopPx: Float = 18f,
    private val tapSlopPx: Float = 96f,
    private val multiTapSlopPx: Float = 28f,
    private val multiTapMaxDurationMs: Long = 350L,
    private val palmRejectionWindowMs: Long = 350L
) {
    private enum class InternalState {
        IDLE,
        PENDING_SINGLE,
        PENDING_DOUBLE,
        PENDING_TRIPLE,
        PAN_SCROLL,
        DRAW_PEN,
        DRAW_GRACE,
        ERASE,
        MULTI_TOUCH_PENDING,
        PINCH_ZOOM
    }

    var config: GestureConfig = config
        set(value) {
            field = value
            if (value.drawGraceWindowMs == 0L && internalState == InternalState.DRAW_GRACE) {
                graceDeadlineMs = 0L
                internalState = InternalState.IDLE
                tapCount = 0
                listener.onGraceWindowChanged(active = false, remainingMs = 0L)
                notifyActionIfChanged()
            }
        }

    private var internalState: InternalState = InternalState.IDLE
    private var lastReportedAction: GestureAction = GestureAction.IDLE
    private var lastReportedStylus: Boolean = false

    private var activeStylusPointerId: Int = INVALID_POINTER_ID
    private var activeGestureIsStylus: Boolean = false
    private var lastStylusActivityTimeMs: Long = Long.MIN_VALUE / 4
    private var pendingStylusX: Float = 0f
    private var pendingStylusY: Float = 0f
    private var hasPendingStylusMove: Boolean = false

    var isStylusHovering: Boolean = false
        private set

    val isStylusActive: Boolean
        get() = activeStylusPointerId != INVALID_POINTER_ID

    val currentAction: GestureAction
        get() = mapToExternalAction(internalState)

    // Tracked finger pointers (zero-GC primitive arrays)
    private val pointerIds = IntArray(MAX_POINTERS) { INVALID_POINTER_ID }
    private val pointerDownX = FloatArray(MAX_POINTERS)
    private val pointerDownY = FloatArray(MAX_POINTERS)
    private val pointerCurrX = FloatArray(MAX_POINTERS)
    private val pointerCurrY = FloatArray(MAX_POINTERS)
    private var activePointerCount: Int = 0

    // Single/Double/Triple tap & stroke tracking
    private var tapCount: Int = 0
    private var lastTapUpTimeMs: Long = Long.MIN_VALUE / 4
    private var lastTapX: Float = 0f
    private var lastTapY: Float = 0f

    private var downX: Float = 0f
    private var downY: Float = 0f
    private var lastX: Float = 0f
    private var lastY: Float = 0f
    private var downTimeMs: Long = 0L
    private var downPressure: Float = 1f

    private var strokeStartTimeMs: Long = 0L
    private var maxStrokeDispPx: Float = 0f
    private var graceDeadlineMs: Long = 0L

    // Multi-touch (Undo / Redo / Pinch) tracking
    private var multiTouchStartTimeMs: Long = 0L
    private var maxPointerCount: Int = 0
    private var multiTouchMoved: Boolean = false
    private var initialSpan: Float = 0f
    private var prevSpan: Float = 0f
    private var prevFocusX: Float = 0f
    private var prevFocusY: Float = 0f

    fun graceRemainingMs(nowMs: Long): Long {
        if (internalState != InternalState.DRAW_GRACE) return 0L
        return max(0L, graceDeadlineMs - nowMs)
    }

    fun nextScheduledTickDelayMs(nowMs: Long): Long {
        return when (internalState) {
            InternalState.PENDING_DOUBLE,
            InternalState.PENDING_TRIPLE -> {
                max(0L, downTimeMs + config.doubleTapTimeoutMs - nowMs)
            }
            InternalState.DRAW_GRACE -> {
                val remaining = graceDeadlineMs - nowMs
                if (remaining <= 0L) 0L else min(remaining, GRACE_TICK_INTERVAL_MS)
            }
            else -> -1L
        }
    }

    fun onStylusHover(hovering: Boolean, timeMs: Long) {
        if (hovering || isStylusHovering) {
            lastStylusActivityTimeMs = timeMs
        }
        isStylusHovering = hovering
    }

    fun onPointerDown(
        pointerId: Int,
        x: Float,
        y: Float,
        pressure: Float,
        timeMs: Long,
        isStylus: Boolean,
        isStylusEraser: Boolean,
        isPalm: Boolean = false
    ) {
        if (isPalm) return

        val treatAsStylus = isStylus && config.stylusDirectWrite
        if (treatAsStylus) {
            handleStylusDown(pointerId, x, y, pressure, timeMs, isStylusEraser)
            return
        }

        // Palm rejection for finger touches during/around stylus usage
        if (!isStylus) {
            if (activeStylusPointerId != INVALID_POINTER_ID ||
                isStylusHovering ||
                (timeMs - lastStylusActivityTimeMs) < palmRejectionWindowMs
            ) {
                return
            }
        }

        checkGraceExpiry(timeMs)

        if (activePointerCount == 0) {
            if (internalState == InternalState.DRAW_GRACE) {
                addTrackedPointer(pointerId, x, y)
                graceDeadlineMs = 0L
                listener.onGraceWindowChanged(active = false, remainingMs = 0L)
                internalState = InternalState.DRAW_PEN
                activeGestureIsStylus = false
                downX = x
                downY = y
                lastX = x
                lastY = y
                downTimeMs = timeMs
                downPressure = pressure
                strokeStartTimeMs = timeMs
                maxStrokeDispPx = 0f
                notifyActionIfChanged()
                listener.onDrawStart(x, y, pressure, timeMs, isStylus = false)
                return
            }

            val withinTapWindow = tapCount > 0 &&
                (timeMs - lastTapUpTimeMs) <= config.doubleTapTimeoutMs &&
                distance(x, y, lastTapX, lastTapY) <= tapSlopPx
            val tapNumber = if (withinTapWindow) min(tapCount + 1, 3) else 1
            if (!withinTapWindow) {
                tapCount = 0
            }

            addTrackedPointer(pointerId, x, y)
            downX = x
            downY = y
            lastX = x
            lastY = y
            downTimeMs = timeMs
            downPressure = pressure
            activeGestureIsStylus = false

            internalState = when (tapNumber) {
                1 -> InternalState.PENDING_SINGLE
                2 -> InternalState.PENDING_DOUBLE
                else -> InternalState.PENDING_TRIPLE
            }
            notifyActionIfChanged()
        } else {
            if (findPointerIndex(pointerId) >= 0) return

            tapCount = 0
            when (internalState) {
                InternalState.PAN_SCROLL -> listener.onPanEnd(cancelled = true)
                InternalState.DRAW_PEN -> {
                    val isTentativeTap = (timeMs - strokeStartTimeMs) <= TENTATIVE_STROKE_CANCEL_MS &&
                        maxStrokeDispPx <= touchSlopPx * 3f
                    if (isTentativeTap) {
                        listener.onDrawCancel()
                    } else {
                        listener.onDrawEnd(lastX, lastY, timeMs)
                    }
                }
                InternalState.ERASE -> listener.onEraseEnd(lastX, lastY, timeMs)
                else -> Unit
            }

            addTrackedPointer(pointerId, x, y)

            when (internalState) {
                InternalState.MULTI_TOUCH_PENDING -> {
                    maxPointerCount = max(maxPointerCount, activePointerCount)
                    recomputeMultiTouchMetrics(resetInitialSpan = true)
                }
                InternalState.PINCH_ZOOM -> {
                    recomputeMultiTouchMetrics(resetInitialSpan = false)
                }
                else -> {
                    internalState = InternalState.MULTI_TOUCH_PENDING
                    multiTouchStartTimeMs = min(downTimeMs, timeMs)
                    maxPointerCount = activePointerCount
                    multiTouchMoved = false
                    recomputeMultiTouchMetrics(resetInitialSpan = true)
                    notifyActionIfChanged()
                }
            }
        }
    }

    fun updatePointerPosition(pointerId: Int, x: Float, y: Float) {
        if (activeGestureIsStylus && pointerId == activeStylusPointerId) {
            pendingStylusX = x
            pendingStylusY = y
            hasPendingStylusMove = true
            return
        }
        if (activeStylusPointerId != INVALID_POINTER_ID) return
        val idx = findPointerIndex(pointerId)
        if (idx >= 0) {
            pointerCurrX[idx] = x
            pointerCurrY[idx] = y
        }
    }

    fun onMoveBatchComplete(timeMs: Long, primaryPressure: Float = 1f) {
        if (activeGestureIsStylus && activeStylusPointerId != INVALID_POINTER_ID) {
            if (hasPendingStylusMove) {
                hasPendingStylusMove = false
                lastX = pendingStylusX
                lastY = pendingStylusY
                lastStylusActivityTimeMs = timeMs
                when (internalState) {
                    InternalState.DRAW_PEN -> {
                        listener.onDrawMove(lastX, lastY, primaryPressure, timeMs)
                    }
                    InternalState.ERASE -> {
                        listener.onEraseMove(lastX, lastY, timeMs)
                    }
                    else -> Unit
                }
            }
            return
        }

        if (activeStylusPointerId != INVALID_POINTER_ID || activePointerCount == 0) return

        val currX = pointerCurrX[0]
        val currY = pointerCurrY[0]

        when (internalState) {
            InternalState.PENDING_SINGLE -> {
                if (distance(currX, currY, downX, downY) >= touchSlopPx) {
                    tapCount = 0
                    internalState = InternalState.PAN_SCROLL
                    notifyActionIfChanged()
                    listener.onPanStart(downX, downY)
                    val dx = downX - currX
                    val dy = downY - currY
                    if (dx != 0f || dy != 0f) {
                        listener.onPanMove(dx, dy)
                    }
                    lastX = currX
                    lastY = currY
                }
            }
            InternalState.PENDING_DOUBLE -> {
                val dist = distance(currX, currY, downX, downY)
                if (dist >= touchSlopPx) {
                    tapCount = 0
                    internalState = InternalState.DRAW_PEN
                    strokeStartTimeMs = downTimeMs
                    maxStrokeDispPx = dist
                    notifyActionIfChanged()
                    listener.onDrawStart(downX, downY, downPressure, downTimeMs, isStylus = false)
                    listener.onDrawMove(currX, currY, primaryPressure, timeMs)
                    lastX = currX
                    lastY = currY
                }
            }
            InternalState.PENDING_TRIPLE -> {
                if (distance(currX, currY, downX, downY) >= touchSlopPx) {
                    tapCount = 0
                    internalState = InternalState.ERASE
                    notifyActionIfChanged()
                    listener.onEraseStart(downX, downY, downTimeMs, isStylus = false)
                    listener.onEraseMove(currX, currY, timeMs)
                    lastX = currX
                    lastY = currY
                }
            }
            InternalState.PAN_SCROLL -> {
                val dx = lastX - currX
                val dy = lastY - currY
                if (dx != 0f || dy != 0f) {
                    listener.onPanMove(dx, dy)
                    lastX = currX
                    lastY = currY
                }
            }
            InternalState.DRAW_PEN -> {
                val disp = distance(currX, currY, downX, downY)
                if (disp > maxStrokeDispPx) {
                    maxStrokeDispPx = disp
                }
                listener.onDrawMove(currX, currY, primaryPressure, timeMs)
                lastX = currX
                lastY = currY
            }
            InternalState.ERASE -> {
                listener.onEraseMove(currX, currY, timeMs)
                lastX = currX
                lastY = currY
            }
            InternalState.MULTI_TOUCH_PENDING -> {
                val focusX = computeFocusX()
                val focusY = computeFocusY()
                val span = if (activePointerCount >= 2) computeSpan(focusX, focusY) else 0f
                if (hasAnyPointerExceededSlop(multiTapSlopPx) ||
                    (activePointerCount >= 2 && abs(span - initialSpan) > multiTapSlopPx)
                ) {
                    multiTouchMoved = true
                    internalState = InternalState.PINCH_ZOOM
                    notifyActionIfChanged()
                    listener.onPinchStart(focusX, focusY)
                    if (activePointerCount >= 2) {
                        val scaleFactor = if (prevSpan > 1f && span > 1f) span / prevSpan else 1f
                        val panDx = prevFocusX - focusX
                        val panDy = prevFocusY - focusY
                        listener.onPinchMove(scaleFactor, focusX, focusY, panDx, panDy)
                    }
                    prevFocusX = focusX
                    prevFocusY = focusY
                    prevSpan = span
                }
            }
            InternalState.PINCH_ZOOM -> {
                val focusX = computeFocusX()
                val focusY = computeFocusY()
                if (activePointerCount >= 2) {
                    val span = computeSpan(focusX, focusY)
                    val scaleFactor = if (prevSpan > 1f && span > 1f) span / prevSpan else 1f
                    val panDx = prevFocusX - focusX
                    val panDy = prevFocusY - focusY
                    listener.onPinchMove(scaleFactor, focusX, focusY, panDx, panDy)
                    prevFocusX = focusX
                    prevFocusY = focusY
                    prevSpan = span
                } else {
                    val panDx = prevFocusX - focusX
                    val panDy = prevFocusY - focusY
                    if (panDx != 0f || panDy != 0f) {
                        listener.onPinchMove(1f, focusX, focusY, panDx, panDy)
                        prevFocusX = focusX
                        prevFocusY = focusY
                    }
                }
            }
            InternalState.IDLE,
            InternalState.DRAW_GRACE -> Unit
        }
    }

    fun onMove(
        pointerId: Int,
        x: Float,
        y: Float,
        pressure: Float,
        timeMs: Long
    ) {
        updatePointerPosition(pointerId, x, y)
        onMoveBatchComplete(timeMs, pressure)
    }

    fun onPointerUp(
        pointerId: Int,
        x: Float,
        y: Float,
        timeMs: Long,
        isStylus: Boolean
    ) {
        if (activeGestureIsStylus && pointerId == activeStylusPointerId) {
            lastStylusActivityTimeMs = timeMs
            val wasErasing = internalState == InternalState.ERASE
            activeStylusPointerId = INVALID_POINTER_ID
            activeGestureIsStylus = false
            hasPendingStylusMove = false
            internalState = InternalState.IDLE
            tapCount = 0
            if (wasErasing) {
                listener.onEraseEnd(x, y, timeMs)
            } else {
                listener.onDrawEnd(x, y, timeMs)
            }
            notifyActionIfChanged()
            return
        }

        if (isStylus && activeStylusPointerId != INVALID_POINTER_ID) return
        if (activeStylusPointerId != INVALID_POINTER_ID) return

        val idx = findPointerIndex(pointerId)
        if (idx < 0) return
        pointerCurrX[idx] = x
        pointerCurrY[idx] = y
        removeTrackedPointerAt(idx)

        if (activePointerCount > 0) {
            if (internalState == InternalState.PINCH_ZOOM) {
                recomputeMultiTouchMetrics(resetInitialSpan = false)
            } else if (internalState == InternalState.MULTI_TOUCH_PENDING) {
                prevFocusX = computeFocusX()
                prevFocusY = computeFocusY()
                prevSpan = if (activePointerCount >= 2) computeSpan(prevFocusX, prevFocusY) else 0f
            }
            return
        }

        when (internalState) {
            InternalState.PENDING_SINGLE -> {
                if ((timeMs - downTimeMs) <= config.doubleTapTimeoutMs) {
                    tapCount = 1
                    lastTapUpTimeMs = timeMs
                    lastTapX = downX
                    lastTapY = downY
                } else {
                    tapCount = 0
                }
                internalState = InternalState.IDLE
                notifyActionIfChanged()
            }
            InternalState.PENDING_DOUBLE -> {
                if ((timeMs - downTimeMs) <= config.doubleTapTimeoutMs) {
                    tapCount = 2
                    lastTapUpTimeMs = timeMs
                    lastTapX = downX
                    lastTapY = downY
                } else {
                    tapCount = 0
                }
                internalState = InternalState.IDLE
                notifyActionIfChanged()
            }
            InternalState.PENDING_TRIPLE -> {
                tapCount = 0
                internalState = InternalState.IDLE
                notifyActionIfChanged()
            }
            InternalState.PAN_SCROLL -> {
                tapCount = 0
                internalState = InternalState.IDLE
                listener.onPanEnd(cancelled = false)
                notifyActionIfChanged()
            }
            InternalState.DRAW_PEN -> {
                tapCount = 0
                listener.onDrawEnd(x, y, timeMs)
                if (config.drawGraceWindowMs > 0L) {
                    internalState = InternalState.DRAW_GRACE
                    graceDeadlineMs = timeMs + config.drawGraceWindowMs
                    notifyActionIfChanged()
                    listener.onGraceWindowChanged(active = true, remainingMs = config.drawGraceWindowMs)
                } else {
                    internalState = InternalState.IDLE
                    graceDeadlineMs = 0L
                    notifyActionIfChanged()
                }
            }
            InternalState.ERASE -> {
                tapCount = 0
                internalState = InternalState.IDLE
                listener.onEraseEnd(x, y, timeMs)
                notifyActionIfChanged()
            }
            InternalState.MULTI_TOUCH_PENDING -> {
                val duration = timeMs - multiTouchStartTimeMs
                val peakPointers = maxPointerCount
                val moved = multiTouchMoved
                tapCount = 0
                maxPointerCount = 0
                internalState = InternalState.IDLE
                if (!moved && duration <= multiTapMaxDurationMs) {
                    if (peakPointers == 2) {
                        listener.onUndo()
                    } else if (peakPointers >= 3) {
                        listener.onRedo()
                    }
                }
                notifyActionIfChanged()
            }
            InternalState.PINCH_ZOOM -> {
                tapCount = 0
                maxPointerCount = 0
                internalState = InternalState.IDLE
                listener.onPinchEnd()
                notifyActionIfChanged()
            }
            InternalState.IDLE,
            InternalState.DRAW_GRACE -> {
                internalState = InternalState.IDLE
                notifyActionIfChanged()
            }
        }
    }

    fun onCancel(timeMs: Long) {
        if (activeGestureIsStylus) {
            if (internalState == InternalState.DRAW_PEN) {
                listener.onDrawCancel()
            } else if (internalState == InternalState.ERASE) {
                listener.onEraseEnd(lastX, lastY, timeMs)
            }
        } else {
            cancelActiveFingerGesture(timeMs)
        }
        activeStylusPointerId = INVALID_POINTER_ID
        activeGestureIsStylus = false
        hasPendingStylusMove = false
        isStylusHovering = false
        activePointerCount = 0
        tapCount = 0
        maxPointerCount = 0
        graceDeadlineMs = 0L
        internalState = InternalState.IDLE
        notifyActionIfChanged()
    }

    fun onTick(nowMs: Long) {
        when (internalState) {
            InternalState.PENDING_DOUBLE -> {
                if ((nowMs - downTimeMs) >= config.doubleTapTimeoutMs) {
                    tapCount = 0
                    internalState = InternalState.DRAW_PEN
                    strokeStartTimeMs = downTimeMs
                    maxStrokeDispPx = 0f
                    notifyActionIfChanged()
                    listener.onDrawStart(downX, downY, downPressure, downTimeMs, isStylus = false)
                }
            }
            InternalState.PENDING_TRIPLE -> {
                if ((nowMs - downTimeMs) >= config.doubleTapTimeoutMs) {
                    tapCount = 0
                    internalState = InternalState.ERASE
                    notifyActionIfChanged()
                    listener.onEraseStart(downX, downY, downTimeMs, isStylus = false)
                }
            }
            InternalState.DRAW_GRACE -> {
                val remaining = graceDeadlineMs - nowMs
                if (remaining <= 0L) {
                    internalState = InternalState.IDLE
                    graceDeadlineMs = 0L
                    tapCount = 0
                    listener.onGraceWindowChanged(active = false, remainingMs = 0L)
                    notifyActionIfChanged()
                } else {
                    listener.onGraceWindowChanged(active = true, remainingMs = remaining)
                }
            }
            else -> Unit
        }
    }

    private fun handleStylusDown(
        pointerId: Int,
        x: Float,
        y: Float,
        pressure: Float,
        timeMs: Long,
        isStylusEraser: Boolean
    ) {
        lastStylusActivityTimeMs = timeMs
        if (activeStylusPointerId != INVALID_POINTER_ID) return

        cancelActiveFingerGesture(timeMs)
        activePointerCount = 0
        tapCount = 0
        maxPointerCount = 0
        graceDeadlineMs = 0L

        activeStylusPointerId = pointerId
        activeGestureIsStylus = true
        hasPendingStylusMove = false
        downX = x
        downY = y
        lastX = x
        lastY = y
        downTimeMs = timeMs
        downPressure = pressure

        if (isStylusEraser) {
            internalState = InternalState.ERASE
            notifyActionIfChanged()
            listener.onEraseStart(x, y, timeMs, isStylus = true)
        } else {
            internalState = InternalState.DRAW_PEN
            notifyActionIfChanged()
            listener.onDrawStart(x, y, pressure, timeMs, isStylus = true)
        }
    }

    private fun cancelActiveFingerGesture(timeMs: Long) {
        when (internalState) {
            InternalState.DRAW_GRACE -> {
                graceDeadlineMs = 0L
                listener.onGraceWindowChanged(active = false, remainingMs = 0L)
            }
            InternalState.DRAW_PEN -> listener.onDrawCancel()
            InternalState.ERASE -> listener.onEraseEnd(lastX, lastY, timeMs)
            InternalState.PAN_SCROLL -> listener.onPanEnd(cancelled = true)
            InternalState.PINCH_ZOOM -> listener.onPinchEnd()
            else -> Unit
        }
    }

    private fun checkGraceExpiry(nowMs: Long) {
        if (internalState == InternalState.DRAW_GRACE && nowMs >= graceDeadlineMs) {
            internalState = InternalState.IDLE
            graceDeadlineMs = 0L
            tapCount = 0
            listener.onGraceWindowChanged(active = false, remainingMs = 0L)
            notifyActionIfChanged()
        }
    }

    private fun addTrackedPointer(pointerId: Int, x: Float, y: Float) {
        if (activePointerCount >= MAX_POINTERS) return
        val idx = activePointerCount++
        pointerIds[idx] = pointerId
        pointerDownX[idx] = x
        pointerDownY[idx] = y
        pointerCurrX[idx] = x
        pointerCurrY[idx] = y
    }

    private fun findPointerIndex(pointerId: Int): Int {
        for (i in 0 until activePointerCount) {
            if (pointerIds[i] == pointerId) return i
        }
        return -1
    }

    private fun removeTrackedPointerAt(index: Int) {
        val last = activePointerCount - 1
        for (i in index until last) {
            pointerIds[i] = pointerIds[i + 1]
            pointerDownX[i] = pointerDownX[i + 1]
            pointerDownY[i] = pointerDownY[i + 1]
            pointerCurrX[i] = pointerCurrX[i + 1]
            pointerCurrY[i] = pointerCurrY[i + 1]
        }
        pointerIds[last] = INVALID_POINTER_ID
        activePointerCount = last
    }

    private fun hasAnyPointerExceededSlop(slopPx: Float): Boolean {
        val slopSq = slopPx * slopPx
        for (i in 0 until activePointerCount) {
            val dx = pointerCurrX[i] - pointerDownX[i]
            val dy = pointerCurrY[i] - pointerDownY[i]
            if (dx * dx + dy * dy > slopSq) return true
        }
        return false
    }

    private fun recomputeMultiTouchMetrics(resetInitialSpan: Boolean) {
        val focusX = computeFocusX()
        val focusY = computeFocusY()
        val span = if (activePointerCount >= 2) computeSpan(focusX, focusY) else 0f
        prevFocusX = focusX
        prevFocusY = focusY
        prevSpan = span
        if (resetInitialSpan) {
            initialSpan = span
        }
    }

    private fun computeFocusX(): Float {
        if (activePointerCount == 0) return 0f
        var sum = 0f
        for (i in 0 until activePointerCount) sum += pointerCurrX[i]
        return sum / activePointerCount
    }

    private fun computeFocusY(): Float {
        if (activePointerCount == 0) return 0f
        var sum = 0f
        for (i in 0 until activePointerCount) sum += pointerCurrY[i]
        return sum / activePointerCount
    }

    private fun computeSpan(focusX: Float, focusY: Float): Float {
        if (activePointerCount < 2) return 0f
        var sumDist = 0f
        for (i in 0 until activePointerCount) {
            sumDist += hypot(pointerCurrX[i] - focusX, pointerCurrY[i] - focusY)
        }
        return (sumDist / activePointerCount) * 2f
    }

    private fun notifyActionIfChanged() {
        val external = mapToExternalAction(internalState)
        val stylus = activeGestureIsStylus &&
            (external == GestureAction.DRAW_PEN || external == GestureAction.ERASE)
        if (external != lastReportedAction || stylus != lastReportedStylus) {
            lastReportedAction = external
            lastReportedStylus = stylus
            listener.onActionChanged(external, stylus)
        }
    }

    private fun mapToExternalAction(state: InternalState): GestureAction {
        return when (state) {
            InternalState.IDLE,
            InternalState.PENDING_SINGLE,
            InternalState.PENDING_DOUBLE,
            InternalState.PENDING_TRIPLE,
            InternalState.MULTI_TOUCH_PENDING -> GestureAction.IDLE
            InternalState.PAN_SCROLL -> GestureAction.PAN_SCROLL
            InternalState.DRAW_PEN -> GestureAction.DRAW_PEN
            InternalState.DRAW_GRACE -> GestureAction.DRAW_GRACE
            InternalState.ERASE -> GestureAction.ERASE
            InternalState.PINCH_ZOOM -> GestureAction.PINCH_ZOOM
        }
    }

    companion object {
        private const val INVALID_POINTER_ID = -1
        private const val MAX_POINTERS = 5
        private const val TENTATIVE_STROKE_CANCEL_MS = 200L
        private const val GRACE_TICK_INTERVAL_MS = 100L

        private fun distance(ax: Float, ay: Float, bx: Float, by: Float): Float {
            return hypot(ax - bx, ay - by)
        }
    }
}
