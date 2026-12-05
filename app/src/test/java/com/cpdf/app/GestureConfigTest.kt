package com.cpdf.app

import com.cpdf.app.model.EraserMode
import com.cpdf.app.model.GestureConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureConfigTest {

    @Test
    fun defaultConfig_matchesUserPreferences() {
        val config = GestureConfig()
        assertEquals(280L, config.doubleTapTimeoutMs)
        assertEquals(800L, config.drawGraceWindowMs)
        assertEquals(450L, config.shapeHoldTimeoutMs)
        assertEquals(EraserMode.STROKE, config.defaultEraserMode)
        assertTrue(config.stylusDirectWrite)
    }

    @Test(expected = IllegalArgumentException::class)
    fun negativeGraceWindow_throwsIllegalArgumentException() {
        GestureConfig(drawGraceWindowMs = -1L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun zeroDoubleTapTimeout_throwsIllegalArgumentException() {
        GestureConfig(doubleTapTimeoutMs = 0L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun tooShortShapeHoldTimeout_throwsIllegalArgumentException() {
        GestureConfig(shapeHoldTimeoutMs = 50L)
    }
}
