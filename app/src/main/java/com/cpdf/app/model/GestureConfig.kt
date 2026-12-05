package com.cpdf.app.model

enum class PenType {
    BALLPOINT,
    FOUNTAIN,
    HIGHLIGHTER
}

enum class EraserMode {
    STROKE,
    AREA
}

enum class GestureAction {
    IDLE,
    PAN_SCROLL,
    DRAW_PEN,
    DRAW_GRACE,
    ERASE,
    PINCH_ZOOM
}

data class GestureConfig(
    val doubleTapTimeoutMs: Long = 280L,
    val drawGraceWindowMs: Long = 800L,
    val shapeHoldTimeoutMs: Long = 450L,
    val defaultEraserMode: EraserMode = EraserMode.STROKE,
    val stylusDirectWrite: Boolean = true
) {
    init {
        require(doubleTapTimeoutMs in 100L..1000L) {
            "doubleTapTimeoutMs must be between 100 and 1000 ms"
        }
        require(drawGraceWindowMs in 0L..5000L) {
            "drawGraceWindowMs must be between 0 and 5000 ms"
        }
        require(shapeHoldTimeoutMs in 150L..2000L) {
            "shapeHoldTimeoutMs must be between 150 and 2000 ms"
        }
    }
}
