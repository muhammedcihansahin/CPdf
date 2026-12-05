package com.cpdf.app.gesture

import com.cpdf.app.model.GestureAction
import com.cpdf.app.model.GestureConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureStateMachineTest {

    private class RecordingListener : GestureListener {
        val actions = ArrayList<Pair<GestureAction, Boolean>>()
        val graceEvents = ArrayList<Pair<Boolean, Long>>()
        val panStarts = ArrayList<Pair<Float, Float>>()
        val panMoves = ArrayList<Pair<Float, Float>>()
        val panEnds = ArrayList<Boolean>()
        val drawStarts = ArrayList<DrawStartEvent>()
        val drawMoves = ArrayList<DrawPointEvent>()
        val drawEnds = ArrayList<Pair<Float, Float>>()
        var drawCancelCount = 0
        val eraseStarts = ArrayList<EraseStartEvent>()
        val eraseMoves = ArrayList<Pair<Float, Float>>()
        val eraseEnds = ArrayList<Pair<Float, Float>>()
        val pinchStarts = ArrayList<Pair<Float, Float>>()
        val pinchMoves = ArrayList<PinchMoveEvent>()
        var pinchEndCount = 0
        var undoCount = 0
        var redoCount = 0

        data class DrawStartEvent(
            val x: Float,
            val y: Float,
            val pressure: Float,
            val timeMs: Long,
            val isStylus: Boolean
        )

        data class DrawPointEvent(
            val x: Float,
            val y: Float,
            val pressure: Float,
            val timeMs: Long
        )

        data class EraseStartEvent(
            val x: Float,
            val y: Float,
            val timeMs: Long,
            val isStylus: Boolean
        )

        data class PinchMoveEvent(
            val scaleFactor: Float,
            val focusX: Float,
            val focusY: Float,
            val panDx: Float,
            val panDy: Float
        )

        override fun onActionChanged(action: GestureAction, isStylus: Boolean) {
            actions.add(action to isStylus)
        }

        override fun onGraceWindowChanged(active: Boolean, remainingMs: Long) {
            graceEvents.add(active to remainingMs)
        }

        override fun onPanStart(x: Float, y: Float) {
            panStarts.add(x to y)
        }

        override fun onPanMove(dx: Float, dy: Float) {
            panMoves.add(dx to dy)
        }

        override fun onPanEnd(cancelled: Boolean) {
            panEnds.add(cancelled)
        }

        override fun onDrawStart(
            x: Float,
            y: Float,
            pressure: Float,
            timeMs: Long,
            isStylus: Boolean
        ) {
            drawStarts.add(DrawStartEvent(x, y, pressure, timeMs, isStylus))
        }

        override fun onDrawMove(x: Float, y: Float, pressure: Float, timeMs: Long) {
            drawMoves.add(DrawPointEvent(x, y, pressure, timeMs))
        }

        override fun onDrawEnd(x: Float, y: Float, timeMs: Long) {
            drawEnds.add(x to y)
        }

        override fun onDrawCancel() {
            drawCancelCount++
        }

        override fun onEraseStart(x: Float, y: Float, timeMs: Long, isStylus: Boolean) {
            eraseStarts.add(EraseStartEvent(x, y, timeMs, isStylus))
        }

        override fun onEraseMove(x: Float, y: Float, timeMs: Long) {
            eraseMoves.add(x to y)
        }

        override fun onEraseEnd(x: Float, y: Float, timeMs: Long) {
            eraseEnds.add(x to y)
        }

        override fun onPinchStart(focusX: Float, focusY: Float) {
            pinchStarts.add(focusX to focusY)
        }

        override fun onPinchMove(
            scaleFactor: Float,
            focusX: Float,
            focusY: Float,
            panDx: Float,
            panDy: Float
        ) {
            pinchMoves.add(PinchMoveEvent(scaleFactor, focusX, focusY, panDx, panDy))
        }

        override fun onPinchEnd() {
            pinchEndCount++
        }

        override fun onUndo() {
            undoCount++
        }

        override fun onRedo() {
            redoCount++
        }
    }

    private fun createMachine(
        listener: RecordingListener,
        config: GestureConfig = GestureConfig()
    ): GestureStateMachine {
        return GestureStateMachine(
            config = config,
            listener = listener,
            touchSlopPx = 15f,
            tapSlopPx = 80f,
            multiTapSlopPx = 25f,
            multiTapMaxDurationMs = 350L,
            palmRejectionWindowMs = 350L
        )
    }

    private fun fingerDown(sm: GestureStateMachine, id: Int, x: Float, y: Float, t: Long) {
        sm.onPointerDown(
            pointerId = id,
            x = x,
            y = y,
            pressure = 1f,
            timeMs = t,
            isStylus = false,
            isStylusEraser = false,
            isPalm = false
        )
    }

    private fun fingerUp(sm: GestureStateMachine, id: Int, x: Float, y: Float, t: Long) {
        sm.onPointerUp(pointerId = id, x = x, y = y, timeMs = t, isStylus = false)
    }

    @Test
    fun singleFingerDragTriggersImmediatePanScroll() {
        val listener = RecordingListener()
        val sm = createMachine(listener)

        fingerDown(sm, 0, 100f, 200f, 0L)
        assertEquals(GestureAction.IDLE, sm.currentAction)

        sm.onMove(0, 105f, 205f, 1f, 10L)
        assertEquals(GestureAction.IDLE, sm.currentAction)

        sm.onMove(0, 100f, 150f, 1f, 25L)
        assertEquals(GestureAction.PAN_SCROLL, sm.currentAction)
        assertEquals(1, listener.panStarts.size)
        assertEquals(100f to 200f, listener.panStarts[0])
        assertEquals(0f, listener.panMoves[0].first, 0.01f)
        assertEquals(50f, listener.panMoves[0].second, 0.01f)

        sm.onMove(0, 80f, 130f, 1f, 40L)
        assertEquals(20f, listener.panMoves[1].first, 0.01f)
        assertEquals(20f, listener.panMoves[1].second, 0.01f)

        fingerUp(sm, 0, 80f, 130f, 60L)
        assertEquals(listOf(false), listener.panEnds)
        assertEquals(GestureAction.IDLE, sm.currentAction)
        assertTrue(listener.drawStarts.isEmpty())
    }

    @Test
    fun doubleTapHoldDragImmediatelyDrawsWithoutWaitingForThirdTap() {
        val listener = RecordingListener()
        val sm = createMachine(listener)

        // Tap 1
        fingerDown(sm, 0, 200f, 300f, 0L)
        fingerUp(sm, 0, 200f, 300f, 50L)

        // Tap 2 + drag immediately
        fingerDown(sm, 0, 205f, 305f, 120L)
        sm.onMove(0, 235f, 325f, 0.8f, 140L)

        assertEquals(GestureAction.DRAW_PEN, sm.currentAction)
        assertEquals(1, listener.drawStarts.size)
        assertEquals(205f, listener.drawStarts[0].x, 0.01f)
        assertEquals(305f, listener.drawStarts[0].y, 0.01f)
        assertFalse(listener.drawStarts[0].isStylus)
        assertEquals(1, listener.drawMoves.size)
        assertEquals(235f, listener.drawMoves[0].x, 0.01f)
        assertEquals(325f, listener.drawMoves[0].y, 0.01f)

        fingerUp(sm, 0, 260f, 340f, 200L)
        assertEquals(1, listener.drawEnds.size)
        assertEquals(GestureAction.DRAW_GRACE, sm.currentAction)
    }

    @Test
    fun doubleTapStationaryHoldEntersDrawViaTick() {
        val listener = RecordingListener()
        val sm = createMachine(listener)

        fingerDown(sm, 0, 200f, 300f, 0L)
        fingerUp(sm, 0, 200f, 300f, 40L)

        fingerDown(sm, 0, 204f, 302f, 110L)
        assertEquals(GestureAction.IDLE, sm.currentAction)
        assertTrue(sm.nextScheduledTickDelayMs(110L) > 0L)

        sm.onTick(110L + 280L)
        assertEquals(GestureAction.DRAW_PEN, sm.currentAction)
        assertEquals(1, listener.drawStarts.size)
    }

    @Test
    fun graceWindowAllowsContinuedWritingAndResetsDeadline() {
        val listener = RecordingListener()
        val sm = createMachine(listener, GestureConfig(drawGraceWindowMs = 800L))

        // Enter draw via double-tap + drag
        fingerDown(sm, 0, 100f, 100f, 0L)
        fingerUp(sm, 0, 100f, 100f, 40L)
        fingerDown(sm, 0, 102f, 102f, 100L)
        sm.onMove(0, 150f, 102f, 1f, 130L)
        fingerUp(sm, 0, 180f, 102f, 200L)

        assertEquals(GestureAction.DRAW_GRACE, sm.currentAction)
        assertEquals(800L, sm.graceRemainingMs(200L))

        // Tick midway through grace
        sm.onTick(600L)
        assertEquals(GestureAction.DRAW_GRACE, sm.currentAction)
        assertEquals(400L, sm.graceRemainingMs(600L))

        // Single touch at t = 700ms immediately resumes drawing
        fingerDown(sm, 0, 300f, 300f, 700L)
        assertEquals(GestureAction.DRAW_PEN, sm.currentAction)
        assertEquals(2, listener.drawStarts.size)

        sm.onMove(0, 340f, 320f, 1f, 750L)
        fingerUp(sm, 0, 360f, 330f, 800L)

        // Deadline reset to 800 + 800 = 1600ms
        assertEquals(GestureAction.DRAW_GRACE, sm.currentAction)
        assertEquals(800L, sm.graceRemainingMs(800L))

        // Still in grace at 1500ms, expires at 1600ms
        sm.onTick(1500L)
        assertEquals(GestureAction.DRAW_GRACE, sm.currentAction)
        sm.onTick(1600L)
        assertEquals(GestureAction.IDLE, sm.currentAction)
        assertEquals(0L, sm.graceRemainingMs(1600L))
    }

    @Test
    fun lazyGraceExpiryOnNextTouchReturnsToPanScroll() {
        val listener = RecordingListener()
        val sm = createMachine(listener, GestureConfig(drawGraceWindowMs = 800L))

        fingerDown(sm, 0, 100f, 100f, 0L)
        fingerUp(sm, 0, 100f, 100f, 40L)
        fingerDown(sm, 0, 102f, 102f, 100L)
        sm.onMove(0, 150f, 102f, 1f, 130L)
        fingerUp(sm, 0, 180f, 102f, 200L)
        assertEquals(GestureAction.DRAW_GRACE, sm.currentAction)

        // No onTick fired; next touch arrives at t = 1100ms (> 200 + 800)
        fingerDown(sm, 0, 400f, 400f, 1100L)
        sm.onMove(0, 400f, 460f, 1f, 1120L)

        assertEquals(GestureAction.PAN_SCROLL, sm.currentAction)
        assertEquals(1, listener.panStarts.size)
        assertEquals(1, listener.drawStarts.size)
    }

    @Test
    fun zeroGraceWindowDisablesDrawGrace() {
        val listener = RecordingListener()
        val sm = createMachine(listener, GestureConfig(drawGraceWindowMs = 0L))

        fingerDown(sm, 0, 100f, 100f, 0L)
        fingerUp(sm, 0, 100f, 100f, 40L)
        fingerDown(sm, 0, 102f, 102f, 100L)
        sm.onMove(0, 150f, 102f, 1f, 130L)
        fingerUp(sm, 0, 180f, 102f, 200L)

        assertEquals(GestureAction.IDLE, sm.currentAction)
        assertTrue(listener.graceEvents.isEmpty())
    }

    @Test
    fun tripleTapHoldDragImmediatelyErasesAndReturnsToIdle() {
        val listener = RecordingListener()
        val sm = createMachine(listener)

        fingerDown(sm, 0, 200f, 200f, 0L)
        fingerUp(sm, 0, 200f, 200f, 40L)
        fingerDown(sm, 0, 202f, 202f, 100L)
        fingerUp(sm, 0, 202f, 202f, 140L)

        // 3rd tap + drag
        fingerDown(sm, 0, 204f, 204f, 200L)
        sm.onMove(0, 240f, 210f, 1f, 220L)

        assertEquals(GestureAction.ERASE, sm.currentAction)
        assertEquals(1, listener.eraseStarts.size)
        assertFalse(listener.eraseStarts[0].isStylus)
        assertEquals(1, listener.eraseMoves.size)
        assertTrue(listener.drawStarts.isEmpty())

        fingerUp(sm, 0, 270f, 220f, 300L)
        assertEquals(1, listener.eraseEnds.size)
        assertEquals(GestureAction.IDLE, sm.currentAction)
    }

    @Test
    fun tripleTapStationaryHoldEntersEraseViaTick() {
        val listener = RecordingListener()
        val sm = createMachine(listener)

        fingerDown(sm, 0, 200f, 200f, 0L)
        fingerUp(sm, 0, 200f, 200f, 40L)
        fingerDown(sm, 0, 202f, 202f, 100L)
        fingerUp(sm, 0, 202f, 202f, 140L)

        fingerDown(sm, 0, 204f, 204f, 200L)
        assertEquals(GestureAction.IDLE, sm.currentAction)

        sm.onTick(200L + 280L)
        assertEquals(GestureAction.ERASE, sm.currentAction)
        assertEquals(1, listener.eraseStarts.size)
    }

    @Test
    fun twoFingerTapTriggersUndoAndThreeFingerTapTriggersRedo() {
        val listener = RecordingListener()
        val sm = createMachine(listener)

        // 2-finger tap
        fingerDown(sm, 0, 100f, 200f, 0L)
        fingerDown(sm, 1, 200f, 200f, 15L)
        fingerUp(sm, 1, 202f, 201f, 80L)
        fingerUp(sm, 0, 101f, 202f, 90L)

        assertEquals(1, listener.undoCount)
        assertEquals(0, listener.redoCount)
        assertTrue(listener.pinchStarts.isEmpty())

        // 3-finger tap
        fingerDown(sm, 0, 100f, 200f, 300L)
        fingerDown(sm, 1, 200f, 200f, 315L)
        fingerDown(sm, 2, 300f, 200f, 330L)
        fingerUp(sm, 2, 300f, 200f, 400L)
        fingerUp(sm, 1, 200f, 200f, 410L)
        fingerUp(sm, 0, 100f, 200f, 420L)

        assertEquals(1, listener.undoCount)
        assertEquals(1, listener.redoCount)

        // Holding > multiTapMaxDurationMs does NOT fire Undo
        fingerDown(sm, 0, 100f, 200f, 1000L)
        fingerDown(sm, 1, 200f, 200f, 1015L)
        fingerUp(sm, 1, 200f, 200f, 1500L)
        fingerUp(sm, 0, 100f, 200f, 1510L)
        assertEquals(1, listener.undoCount)
    }

    @Test
    fun twoFingerPinchEmitsScaleAndPanWithoutUndo() {
        val listener = RecordingListener()
        val sm = createMachine(listener)

        // Initial span = 100 (pointers at 100,200 and 200,200 -> focus 150,200)
        fingerDown(sm, 0, 100f, 200f, 0L)
        fingerDown(sm, 1, 200f, 200f, 10L)

        // Spread out to span = 200 (pointers at 50,220 and 250,220 -> focus 150,220)
        sm.updatePointerPosition(0, 50f, 220f)
        sm.updatePointerPosition(1, 250f, 220f)
        sm.onMoveBatchComplete(40L)

        assertEquals(GestureAction.PINCH_ZOOM, sm.currentAction)
        assertEquals(1, listener.pinchStarts.size)
        assertEquals(1, listener.pinchMoves.size)
        assertEquals(2.0f, listener.pinchMoves[0].scaleFactor, 0.01f)
        assertEquals(0f, listener.pinchMoves[0].panDx, 0.01f)
        assertEquals(-20f, listener.pinchMoves[0].panDy, 0.01f)

        // Lift 1 finger then lift remaining finger -> no sudden jump, clean pinchEnd
        fingerUp(sm, 1, 250f, 220f, 80L)
        fingerUp(sm, 0, 50f, 220f, 100L)

        assertEquals(1, listener.pinchEndCount)
        assertEquals(0, listener.undoCount)
        assertEquals(GestureAction.IDLE, sm.currentAction)
    }

    @Test
    fun pinchAndUndoDuringGraceWindowCancelTentativeStrokeAndGrace() {
        val listener = RecordingListener()
        val sm = createMachine(listener, GestureConfig(drawGraceWindowMs = 800L))

        // Put state machine into DRAW_GRACE
        fingerDown(sm, 0, 100f, 100f, 0L)
        fingerUp(sm, 0, 100f, 100f, 40L)
        fingerDown(sm, 0, 100f, 100f, 100L)
        sm.onMove(0, 150f, 100f, 1f, 120L)
        fingerUp(sm, 0, 180f, 100f, 200L)
        assertEquals(GestureAction.DRAW_GRACE, sm.currentAction)

        // 2-finger pinch lands at t = 400ms (1st finger triggers tentative draw, 2nd cancels it)
        fingerDown(sm, 0, 200f, 300f, 400L)
        assertEquals(GestureAction.DRAW_PEN, sm.currentAction)
        fingerDown(sm, 1, 300f, 300f, 420L)
        assertEquals(1, listener.drawCancelCount)

        sm.updatePointerPosition(0, 150f, 300f)
        sm.updatePointerPosition(1, 350f, 300f)
        sm.onMoveBatchComplete(450L)
        assertEquals(GestureAction.PINCH_ZOOM, sm.currentAction)

        fingerUp(sm, 1, 350f, 300f, 500L)
        fingerUp(sm, 0, 150f, 300f, 510L)
        assertEquals(GestureAction.IDLE, sm.currentAction)
        assertEquals(0L, sm.graceRemainingMs(510L))

        // Now test 2-finger tap Undo during DRAW_GRACE
        fingerDown(sm, 0, 100f, 100f, 1000L)
        fingerUp(sm, 0, 100f, 100f, 1040L)
        fingerDown(sm, 0, 100f, 100f, 1100L)
        sm.onMove(0, 160f, 100f, 1f, 1120L)
        fingerUp(sm, 0, 190f, 100f, 1180L)
        assertEquals(GestureAction.DRAW_GRACE, sm.currentAction)

        fingerDown(sm, 0, 220f, 220f, 1300L)
        fingerDown(sm, 1, 320f, 220f, 1320L)
        fingerUp(sm, 1, 320f, 220f, 1380L)
        fingerUp(sm, 0, 220f, 220f, 1390L)

        assertEquals(2, listener.drawCancelCount)
        assertEquals(1, listener.undoCount)
        assertEquals(GestureAction.IDLE, sm.currentAction)
    }

    @Test
    fun stylusWritesDirectlyWithPressureAndEraserWithoutGraceWindow() {
        val listener = RecordingListener()
        val sm = createMachine(listener)

        sm.onPointerDown(
            pointerId = 10,
            x = 120f,
            y = 140f,
            pressure = 0.65f,
            timeMs = 0L,
            isStylus = true,
            isStylusEraser = false
        )
        assertEquals(GestureAction.DRAW_PEN, sm.currentAction)
        assertTrue(sm.isStylusActive)
        assertEquals(1, listener.drawStarts.size)
        assertTrue(listener.drawStarts[0].isStylus)
        assertEquals(0.65f, listener.drawStarts[0].pressure, 0.001f)

        sm.onMove(10, 160f, 180f, 0.9f, 20L)
        assertEquals(1, listener.drawMoves.size)
        assertEquals(0.9f, listener.drawMoves[0].pressure, 0.001f)

        sm.onPointerUp(10, 160f, 180f, 40L, isStylus = true)
        assertEquals(1, listener.drawEnds.size)
        assertFalse(sm.isStylusActive)
        assertEquals(GestureAction.IDLE, sm.currentAction)

        // Stylus eraser / button
        sm.onPointerDown(
            pointerId = 11,
            x = 200f,
            y = 200f,
            pressure = 0.5f,
            timeMs = 500L,
            isStylus = true,
            isStylusEraser = true
        )
        assertEquals(GestureAction.ERASE, sm.currentAction)
        assertEquals(1, listener.eraseStarts.size)
        assertTrue(listener.eraseStarts[0].isStylus)
        sm.onPointerUp(11, 210f, 210f, 540L, isStylus = true)
        assertEquals(1, listener.eraseEnds.size)
        assertEquals(GestureAction.IDLE, sm.currentAction)
    }

    @Test
    fun palmRejectionBlocksFingersAroundStylusAndCancelsAccidentalPalm() {
        val listener = RecordingListener()
        val sm = createMachine(listener)

        // 1. Stylus hovering blocks finger down
        sm.onStylusHover(hovering = true, timeMs = 100L)
        fingerDown(sm, 0, 50f, 50f, 120L)
        sm.onMove(0, 50f, 150f, 1f, 140L)
        assertEquals(GestureAction.IDLE, sm.currentAction)
        assertTrue(listener.panStarts.isEmpty())

        // 2. Stylus touches down while resting palm/finger was panning -> cancels finger pan cleanly
        sm.onStylusHover(hovering = false, timeMs = 600L)
        fingerDown(sm, 0, 50f, 50f, 1000L)
        sm.onMove(0, 50f, 120f, 1f, 1020L)
        assertEquals(GestureAction.PAN_SCROLL, sm.currentAction)

        sm.onPointerDown(
            pointerId = 9,
            x = 250f,
            y = 250f,
            pressure = 0.8f,
            timeMs = 1030L,
            isStylus = true,
            isStylusEraser = false
        )
        assertEquals(listOf(true), listener.panEnds)
        assertEquals(GestureAction.DRAW_PEN, sm.currentAction)

        // Finger down while stylus is active is ignored
        fingerDown(sm, 1, 80f, 80f, 1050L)
        sm.onMove(1, 80f, 160f, 1f, 1070L)
        assertEquals(GestureAction.DRAW_PEN, sm.currentAction)

        sm.onPointerUp(9, 280f, 280f, 1100L, isStylus = true)
        assertEquals(GestureAction.IDLE, sm.currentAction)

        // 3. Finger within palmRejectionWindowMs (350ms) after stylus lift is ignored
        fingerDown(sm, 2, 100f, 100f, 1250L)
        sm.onMove(2, 100f, 160f, 1f, 1270L)
        assertEquals(GestureAction.IDLE, sm.currentAction)

        // 4. Explicit palm toolType is always ignored
        sm.onPointerDown(
            pointerId = 3,
            x = 100f,
            y = 100f,
            pressure = 1f,
            timeMs = 2000L,
            isStylus = false,
            isStylusEraser = false,
            isPalm = true
        )
        assertEquals(GestureAction.IDLE, sm.currentAction)

        // 5. After palmRejectionWindowMs expires, finger pan works normally again
        fingerDown(sm, 4, 100f, 100f, 2000L)
        sm.onMove(4, 100f, 150f, 1f, 2020L)
        assertEquals(GestureAction.PAN_SCROLL, sm.currentAction)
        assertEquals(2, listener.panStarts.size)
    }
}
