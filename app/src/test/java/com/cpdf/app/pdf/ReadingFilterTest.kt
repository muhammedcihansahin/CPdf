package com.cpdf.app.pdf

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingFilterTest {

    @Test
    fun fromKeyResolvesKnownAndUnknownSafely() {
        assertEquals(ReadingFilterMode.NORMAL, ReadingFilterMode.fromKey(null))
        assertEquals(ReadingFilterMode.NORMAL, ReadingFilterMode.fromKey(""))
        assertEquals(ReadingFilterMode.NIGHT, ReadingFilterMode.fromKey("night"))
        assertEquals(ReadingFilterMode.NIGHT, ReadingFilterMode.fromKey(" NIGHT "))
        assertEquals(ReadingFilterMode.SEPIA, ReadingFilterMode.fromKey("sepia"))
        assertEquals(ReadingFilterMode.NORMAL, ReadingFilterMode.fromKey("unknown_filter"))
    }

    @Test
    fun nightAndSepiaColorMatricesPreserveTextReadabilityContrast() {
        assertNull(ReadingFilterMatrix.colorMatrixValues(ReadingFilterMode.NORMAL))

        val nightMatrix = ReadingFilterMatrix.colorMatrixValues(ReadingFilterMode.NIGHT)
        assertNotNull(nightMatrix)
        // White paper -> dark slate
        val (nrW, ngW, nbW) = ReadingFilterMatrix.applyMatrixToRgb(nightMatrix!!, 255, 255, 255)
        assertTrue("Night white bg should be dark, got ($nrW,$ngW,$nbW)", nrW < 45 && ngW < 45 && nbW < 60)
        // Black ink -> bright readable light gray
        val (nrB, ngB, nbB) = ReadingFilterMatrix.applyMatrixToRgb(nightMatrix, 0, 0, 0)
        assertTrue("Night black text should be bright, got ($nrB,$ngB,$nbB)", nrB > 210 && ngB > 210 && nbB > 210)

        val sepiaMatrix = ReadingFilterMatrix.colorMatrixValues(ReadingFilterMode.SEPIA)
        assertNotNull(sepiaMatrix)
        // White paper -> warm parchment (R > G > B)
        val (srW, sgW, sbW) = ReadingFilterMatrix.applyMatrixToRgb(sepiaMatrix!!, 255, 255, 255)
        assertTrue("Sepia white bg should be warm R>G>B, got ($srW,$sgW,$sbW)", srW > sgW && sgW > sbW && srW > 220)
        // Black ink stays dark warm tone
        val (srB, sgB, sbB) = ReadingFilterMatrix.applyMatrixToRgb(sepiaMatrix, 0, 0, 0)
        assertTrue("Sepia black text should remain dark, got ($srB,$sgB,$sbB)", srB < 40 && sgB < 40 && sbB < 40)
    }

    @Test
    fun paperBackdropAndBorderColorsDifferProperlyPerMode() {
        val defBackdrop = 0xFFE2E8F0.toInt()
        val defBorder = 0xFFCBD5E1.toInt()

        assertEquals(Color.WHITE, ReadingFilterMatrix.paperFallbackColor(ReadingFilterMode.NORMAL))
        assertEquals(defBackdrop, ReadingFilterMatrix.backdropColor(ReadingFilterMode.NORMAL, defBackdrop, false))
        assertEquals(defBorder, ReadingFilterMatrix.pageBorderColor(ReadingFilterMode.NORMAL, defBorder))

        assertTrue(ReadingFilterMatrix.paperFallbackColor(ReadingFilterMode.NIGHT) != Color.WHITE)
        assertTrue(
            ReadingFilterMatrix.backdropColor(ReadingFilterMode.SEPIA, defBackdrop, isSystemDark = false) !=
                ReadingFilterMatrix.backdropColor(ReadingFilterMode.SEPIA, defBackdrop, isSystemDark = true)
        )
    }
}
