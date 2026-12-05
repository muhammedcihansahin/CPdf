package com.cpdf.app.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfViewportMathTest {

    @Test
    fun buildLayout_mixedPortraitAndLandscape_centersNarrowerPagesAndComputesGaps() {
        val layout = PdfViewportMath.buildLayout(
            pageSizes = listOf(
                PageSize(595f, 842f),
                PageSize(842f, 595f),
                PageSize(400f, 600f)
            ),
            confirmedCount = 2,
            pageGapPt = 20f
        )

        assertEquals(3, layout.pageCount)
        assertEquals(842f, layout.maxWidthPt, 0.01f)
        // Page 0: top=0, left=(842-595)/2 = 123.5
        assertEquals(0f, layout.pages[0].topPt, 0.01f)
        assertEquals(123.5f, layout.pages[0].leftPt, 0.01f)
        assertTrue(layout.pages[0].dimensionsConfirmed)
        // Page 1: top=842+20=862, left=0
        assertEquals(862f, layout.pages[1].topPt, 0.01f)
        assertEquals(0f, layout.pages[1].leftPt, 0.01f)
        assertTrue(layout.pages[1].dimensionsConfirmed)
        // Page 2: top=862+595+20=1477, left=(842-400)/2 = 221
        assertEquals(1477f, layout.pages[2].topPt, 0.01f)
        assertEquals(221f, layout.pages[2].leftPt, 0.01f)
        assertFalse(layout.pages[2].dimensionsConfirmed)
        assertEquals(1477f + 600f, layout.totalHeightPt, 0.01f)
    }

    @Test
    fun findVisiblePageRange_2000Pages_matchesLinearScanAcrossAllSlices() {
        val sizes = List(2000) { idx ->
            if (idx % 7 == 0) PageSize(800f, 600f) else PageSize(595f, 842f)
        }
        val layout = PdfViewportMath.buildLayout(sizes, confirmedCount = 16, pageGapPt = 16f)

        val probes = listOf(
            -200f to -50f,
            -50f to 100f,
            0f to 900f,
            5000f to 6500f,
            850_000f to 855_000f,
            layout.totalHeightPt - 500f to layout.totalHeightPt + 200f,
            layout.totalHeightPt + 50f to layout.totalHeightPt + 500f
        )

        for ((visTop, visBottom) in probes) {
            val binaryResult = PdfViewportMath.findVisiblePageRange(layout, visTop, visBottom)
            val expectedIndices = layout.pages
                .filter { it.bottomPt >= visTop && it.topPt <= visBottom }
                .map { it.index }
            val expectedRange = if (expectedIndices.isEmpty()) {
                IntRange.EMPTY
            } else {
                expectedIndices.first()..expectedIndices.last()
            }
            assertEquals("Mismatch for [$visTop, $visBottom]", expectedRange, binaryResult)
        }
    }

    @Test
    fun pageAtDocumentY_handlesTopMiddleGapsAndBottom() {
        val layout = PdfViewportMath.buildLayout(
            pageSizes = listOf(
                PageSize(595f, 100f),
                PageSize(595f, 100f),
                PageSize(595f, 100f)
            ),
            pageGapPt = 20f
        )
        // Page 0: [0..100], Page 1: [120..220], Page 2: [240..340]
        assertEquals(0, PdfViewportMath.pageAtDocumentY(layout, -50f))
        assertEquals(0, PdfViewportMath.pageAtDocumentY(layout, 50f))
        assertEquals(0, PdfViewportMath.pageAtDocumentY(layout, 105f)) // closer to page 0 bottom
        assertEquals(1, PdfViewportMath.pageAtDocumentY(layout, 115f)) // closer to page 1 top
        assertEquals(1, PdfViewportMath.pageAtDocumentY(layout, 170f))
        assertEquals(2, PdfViewportMath.pageAtDocumentY(layout, 500f))
    }

    @Test
    fun computeTileGrid_emitsVisibleTilesWithEdgeClamping() {
        // 1200 x 1600 page, 512px tile size -> 3x4 grid
        val tiles = PdfViewportMath.computeTileGrid(
            pageWidthPx = 1200,
            pageHeightPx = 1600,
            visibleLeftPx = 400f,
            visibleTopPx = 520f,
            visibleRightPx = 1300f,
            visibleBottomPx = 1650f,
            tileSizePx = 512
        )

        // Cols 0, 1, 2; Rows 1, 2, 3 -> 9 tiles
        assertEquals(9, tiles.size)
        val lastTile = tiles.last()
        assertEquals(2, lastTile.col)
        assertEquals(3, lastTile.row)
        assertEquals(1024, lastTile.leftPx)
        assertEquals(1536, lastTile.topPx)
        assertEquals(176, lastTile.widthPx) // 1200 - 1024
        assertEquals(64, lastTile.heightPx) // 1600 - 1536
    }

    @Test
    fun computeTileGrid_outsidePageReturnsEmpty() {
        val tiles = PdfViewportMath.computeTileGrid(
            pageWidthPx = 1000,
            pageHeightPx = 1000,
            visibleLeftPx = 1050f,
            visibleTopPx = 0f,
            visibleRightPx = 1400f,
            visibleBottomPx = 500f
        )
        assertTrue(tiles.isEmpty())
    }

    @Test
    fun computeZoomScaleBucket_quantizesQuarterStepsAndPreventsZero() {
        assertEquals(250, PdfViewportMath.computeZoomScaleBucket(0.05f))
        assertEquals(1000, PdfViewportMath.computeZoomScaleBucket(1.02f))
        assertEquals(1000, PdfViewportMath.computeZoomScaleBucket(1.10f))
        assertEquals(1500, PdfViewportMath.computeZoomScaleBucket(1.50f))
        assertEquals(3000, PdfViewportMath.computeZoomScaleBucket(3.00f))
    }

    @Test
    fun clampScroll_centersNarrowContentAndClampsWideContent() {
        val centered = PdfViewportMath.clampScroll(
            scrollX = 999f,
            scrollY = 500f,
            contentWidthPx = 800f,
            contentHeightPx = 600f,
            viewportWidthPx = 1080,
            viewportHeightPx = 1920,
            paddingPx = 24f
        )
        assertEquals(-140f, centered.scrollX, 0.01f)
        assertEquals(-660f, centered.scrollY, 0.01f)

        val clamped = PdfViewportMath.clampScroll(
            scrollX = 5000f,
            scrollY = -200f,
            contentWidthPx = 2500f,
            contentHeightPx = 4000f,
            viewportWidthPx = 1000,
            viewportHeightPx = 1800,
            paddingPx = 24f
        )
        assertEquals(1524f, clamped.scrollX, 0.01f)
        assertEquals(-24f, clamped.scrollY, 0.01f)
    }

    @Test
    fun computePinchAnchorScroll_keepsFocalDocumentPointStationary() {
        val oldScrollX = 200f
        val oldScrollY = 450f
        val oldScale = 1.5f
        val newScale = 3.0f
        val focusX = 540f
        val focusY = 960f

        val oldDocX = (focusX + oldScrollX) / oldScale
        val oldDocY = (focusY + oldScrollY) / oldScale

        val result = PdfViewportMath.computePinchAnchorScroll(
            oldScrollX = oldScrollX,
            oldScrollY = oldScrollY,
            oldScale = oldScale,
            newScale = newScale,
            focusX = focusX,
            focusY = focusY
        )

        val newDocX = (focusX + result.scrollX) / newScale
        val newDocY = (focusY + result.scrollY) / newScale
        assertEquals(oldDocX, newDocX, 0.001f)
        assertEquals(oldDocY, newDocY, 0.001f)
    }

    @Test
    fun withUpdatedPageSize_shiftsDownstreamPagesWhenLazyPageHeightDiffers() {
        val initial = PdfViewportMath.buildLayout(
            pageSizes = listOf(
                PageSize(595f, 842f),
                PageSize(595f, 842f),
                PageSize(595f, 842f)
            ),
            confirmedCount = 1,
            pageGapPt = 16f
        )

        val updated = PdfViewportMath.withUpdatedPageSize(
            layout = initial,
            pageIndex = 1,
            widthPt = 842f,
            heightPt = 595f
        )

        assertEquals(842f, updated.maxWidthPt, 0.01f)
        assertTrue(updated.pages[1].dimensionsConfirmed)
        assertEquals(858f, updated.pages[1].topPt, 0.01f)
        assertEquals(858f + 595f + 16f, updated.pages[2].topPt, 0.01f)
        assertEquals(123.5f, updated.pages[0].leftPt, 0.01f)
        assertEquals(0f, updated.pages[1].leftPt, 0.01f)
    }

    @Test
    fun clampScroll_withLockHorizontal_alwaysCentersEvenWhenWide() {
        val locked = PdfViewportMath.clampScroll(
            scrollX = 720f,
            scrollY = 300f,
            contentWidthPx = 2200f,
            contentHeightPx = 4000f,
            viewportWidthPx = 1000,
            viewportHeightPx = 1800,
            paddingPx = 24f,
            lockHorizontal = true
        )
        // -(1000 - 2200) * 0.5f = +600f centered horizontally regardless of scrollX=720f
        assertEquals(600f, locked.scrollX, 0.01f)
        assertEquals(300f, locked.scrollY, 0.01f)
    }

    @Test
    fun scrollFractionAndPageIndexConversionRoundTripAccurately() {
        val contentH = 10_000f
        val viewportH = 2_000
        val padding = 24f
        // minY = -24f, maxY = 10_000 - 2_000 + 24 = 8_024f, span = 8_048f
        assertEquals(0f, PdfViewportMath.computeScrollFraction(-24f, contentH, viewportH, padding), 0.001f)
        assertEquals(1f, PdfViewportMath.computeScrollFraction(8024f, contentH, viewportH, padding), 0.001f)
        assertEquals(0.5f, PdfViewportMath.computeScrollFraction(4000f, contentH, viewportH, padding), 0.001f)

        val roundTripY = PdfViewportMath.computeScrollYForFraction(0.35f, contentH, viewportH, padding)
        val roundTripFraction = PdfViewportMath.computeScrollFraction(roundTripY, contentH, viewportH, padding)
        assertEquals(0.35f, roundTripFraction, 0.001f)

        // Fits inside viewport -> fraction 0f, centered Y
        assertEquals(0f, PdfViewportMath.computeScrollFraction(100f, 1200f, viewportH, padding), 0.001f)
        assertEquals(-400f, PdfViewportMath.computeScrollYForFraction(0.8f, 1200f, viewportH, padding), 0.01f)

        assertEquals(0, PdfViewportMath.pageIndexForFraction(1, 0.7f))
        assertEquals(0, PdfViewportMath.pageIndexForFraction(101, 0f))
        assertEquals(50, PdfViewportMath.pageIndexForFraction(101, 0.5f))
        assertEquals(100, PdfViewportMath.pageIndexForFraction(101, 1f))
    }
}
