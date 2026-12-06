package com.cpdf.app.pdf

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class PageSize(
    val widthPt: Float,
    val heightPt: Float
)

data class PageLayout(
    val index: Int,
    val widthPt: Float,
    val heightPt: Float,
    val leftPt: Float,
    val topPt: Float,
    val dimensionsConfirmed: Boolean
) {
    val rightPt: Float get() = leftPt + widthPt
    val bottomPt: Float get() = topPt + heightPt
}

data class DocumentLayout(
    val pages: List<PageLayout>,
    val maxWidthPt: Float,
    val totalHeightPt: Float,
    val pageGapPt: Float
) {
    val pageCount: Int get() = pages.size

    companion object {
        val EMPTY = DocumentLayout(
            pages = emptyList(),
            maxWidthPt = 595f,
            totalHeightPt = 0f,
            pageGapPt = PdfViewportMath.DEFAULT_PAGE_GAP_PT
        )
    }
}

data class TileSpec(
    val col: Int,
    val row: Int,
    val leftPx: Int,
    val topPx: Int,
    val widthPx: Int,
    val heightPx: Int
)

data class ScrollClampResult(
    val scrollX: Float,
    val scrollY: Float
)

object PdfViewportMath {

    const val DEFAULT_PAGE_GAP_PT = 16f
    const val DEFAULT_TILE_SIZE_PX = 512

    fun buildLayout(
        pageSizes: List<PageSize>,
        confirmedCount: Int = pageSizes.size,
        pageGapPt: Float = DEFAULT_PAGE_GAP_PT
    ): DocumentLayout {
        val flags = BooleanArray(pageSizes.size) { idx -> idx < confirmedCount }
        return buildLayout(
            pageSizes = pageSizes,
            confirmedFlags = flags,
            pageGapPt = pageGapPt
        )
    }

    fun buildLayout(
        pageSizes: List<PageSize>,
        confirmedFlags: BooleanArray,
        pageGapPt: Float = DEFAULT_PAGE_GAP_PT
    ): DocumentLayout {
        if (pageSizes.isEmpty()) {
            return DocumentLayout(
                pages = emptyList(),
                maxWidthPt = 595f,
                totalHeightPt = 0f,
                pageGapPt = pageGapPt
            )
        }

        val maxWidthPt = pageSizes.maxOf { it.widthPt.coerceAtLeast(1f) }
        val layouts = ArrayList<PageLayout>(pageSizes.size)
        var currentTop = 0f
        for (index in pageSizes.indices) {
            val size = pageSizes[index]
            val w = size.widthPt.coerceAtLeast(1f)
            val h = size.heightPt.coerceAtLeast(1f)
            val left = (maxWidthPt - w) * 0.5f
            val confirmed = index < confirmedFlags.size && confirmedFlags[index]
            layouts.add(
                PageLayout(
                    index = index,
                    widthPt = w,
                    heightPt = h,
                    leftPt = left,
                    topPt = currentTop,
                    dimensionsConfirmed = confirmed
                )
            )
            currentTop += h
            if (index < pageSizes.lastIndex) {
                currentTop += pageGapPt
            }
        }
        return DocumentLayout(
            pages = layouts,
            maxWidthPt = maxWidthPt,
            totalHeightPt = currentTop,
            pageGapPt = pageGapPt
        )
    }

    fun withUpdatedPageSize(
        layout: DocumentLayout,
        pageIndex: Int,
        widthPt: Float,
        heightPt: Float
    ): DocumentLayout {
        if (pageIndex !in layout.pages.indices) return layout
        val existing = layout.pages[pageIndex]
        val clampedW = widthPt.coerceAtLeast(1f)
        val clampedH = heightPt.coerceAtLeast(1f)
        val sameSize = kotlin.math.abs(existing.widthPt - clampedW) < 0.5f &&
            kotlin.math.abs(existing.heightPt - clampedH) < 0.5f
        if (sameSize && existing.dimensionsConfirmed) {
            return layout
        }
        if (sameSize) {
            val updated = layout.pages.toMutableList()
            updated[pageIndex] = existing.copy(dimensionsConfirmed = true)
            return layout.copy(pages = updated)
        }

        val maxWidthPt = max(layout.maxWidthPt, clampedW)
        val rebuilt = ArrayList<PageLayout>(layout.pages.size)
        var currentTop = 0f
        var actualMaxW = 1f
        for (i in layout.pages.indices) {
            val p = layout.pages[i]
            val w = if (i == pageIndex) clampedW else p.widthPt
            val h = if (i == pageIndex) clampedH else p.heightPt
            actualMaxW = max(actualMaxW, w)
            val confirmed = if (i == pageIndex) true else p.dimensionsConfirmed
            rebuilt.add(
                PageLayout(
                    index = i,
                    widthPt = w,
                    heightPt = h,
                    leftPt = (maxWidthPt - w) * 0.5f,
                    topPt = currentTop,
                    dimensionsConfirmed = confirmed
                )
            )
            currentTop += h
            if (i < layout.pages.lastIndex) {
                currentTop += layout.pageGapPt
            }
        }

        // Re-center if maxWidth changed downward when pageIndex was the widest
        val finalPages = if (kotlin.math.abs(actualMaxW - maxWidthPt) > 0.5f) {
            rebuilt.map { it.copy(leftPt = (actualMaxW - it.widthPt) * 0.5f) }
        } else {
            rebuilt
        }

        return DocumentLayout(
            pages = finalPages,
            maxWidthPt = actualMaxW,
            totalHeightPt = currentTop,
            pageGapPt = layout.pageGapPt
        )
    }

    fun findVisiblePageRange(
        layout: DocumentLayout,
        visibleTopPt: Float,
        visibleBottomPt: Float
    ): IntRange {
        val pages = layout.pages
        if (pages.isEmpty() || visibleBottomPt < 0f || visibleTopPt > layout.totalHeightPt) {
            return IntRange.EMPTY
        }

        // First page whose bottomPt >= visibleTopPt
        var low = 0
        var high = pages.lastIndex
        var firstVisible = pages.size
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (pages[mid].bottomPt >= visibleTopPt) {
                firstVisible = mid
                high = mid - 1
            } else {
                low = mid + 1
            }
        }
        if (firstVisible >= pages.size) return IntRange.EMPTY

        // Last page whose topPt <= visibleBottomPt
        low = firstVisible
        high = pages.lastIndex
        var lastVisible = firstVisible - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (pages[mid].topPt <= visibleBottomPt) {
                lastVisible = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }

        return if (firstVisible <= lastVisible) {
            firstVisible..lastVisible
        } else {
            IntRange.EMPTY
        }
    }

    fun pageAtDocumentY(layout: DocumentLayout, docY: Float): Int {
        val pages = layout.pages
        if (pages.isEmpty()) return -1
        if (docY <= 0f) return 0
        if (docY >= layout.totalHeightPt) return pages.lastIndex

        var low = 0
        var high = pages.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val page = pages[mid]
            when {
                docY < page.topPt -> high = mid - 1
                docY > page.bottomPt -> low = mid + 1
                else -> return mid
            }
        }
        // docY fell inside a gap between high and low; pick the closer boundary
        val upperIdx = low.coerceIn(0, pages.lastIndex)
        val lowerIdx = high.coerceIn(0, pages.lastIndex)
        val distLower = kotlin.math.abs(docY - pages[lowerIdx].bottomPt)
        val distUpper = kotlin.math.abs(pages[upperIdx].topPt - docY)
        return if (distLower <= distUpper) lowerIdx else upperIdx
    }

    fun computeZoomScaleBucket(effectiveScale: Float): Int {
        val safeScale = effectiveScale.coerceAtLeast(0.1f)
        val quantizedQuarterSteps = (safeScale * 4f).roundToInt().coerceAtLeast(1)
        return quantizedQuarterSteps * 250
    }

    fun computeTileGrid(
        pageWidthPx: Int,
        pageHeightPx: Int,
        visibleLeftPx: Float,
        visibleTopPx: Float,
        visibleRightPx: Float,
        visibleBottomPx: Float,
        tileSizePx: Int = DEFAULT_TILE_SIZE_PX
    ): List<TileSpec> {
        if (pageWidthPx <= 0 || pageHeightPx <= 0 || tileSizePx <= 0) return emptyList()
        val clLeft = max(0f, visibleLeftPx)
        val clTop = max(0f, visibleTopPx)
        val clRight = min(pageWidthPx.toFloat(), visibleRightPx)
        val clBottom = min(pageHeightPx.toFloat(), visibleBottomPx)
        if (clRight <= clLeft || clBottom <= clTop) return emptyList()

        val maxCol = (pageWidthPx - 1) / tileSizePx
        val maxRow = (pageHeightPx - 1) / tileSizePx
        val startCol = (floor(clLeft / tileSizePx).toInt()).coerceIn(0, maxCol)
        val endCol = (floor((clRight - 0.001f) / tileSizePx).toInt()).coerceIn(startCol, maxCol)
        val startRow = (floor(clTop / tileSizePx).toInt()).coerceIn(0, maxRow)
        val endRow = (floor((clBottom - 0.001f) / tileSizePx).toInt()).coerceIn(startRow, maxRow)

        val result = ArrayList<TileSpec>((endCol - startCol + 1) * (endRow - startRow + 1))
        for (row in startRow..endRow) {
            val topPx = row * tileSizePx
            val heightPx = min(tileSizePx, pageHeightPx - topPx)
            if (heightPx <= 0) continue
            for (col in startCol..endCol) {
                val leftPx = col * tileSizePx
                val widthPx = min(tileSizePx, pageWidthPx - leftPx)
                if (widthPx <= 0) continue
                result.add(
                    TileSpec(
                        col = col,
                        row = row,
                        leftPx = leftPx,
                        topPx = topPx,
                        widthPx = widthPx,
                        heightPx = heightPx
                    )
                )
            }
        }
        return result
    }

    fun clampScroll(
        scrollX: Float,
        scrollY: Float,
        contentWidthPx: Float,
        contentHeightPx: Float,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
        paddingPx: Float = 0f,
        lockHorizontal: Boolean = false
    ): ScrollClampResult {
        val clampedX = if (lockHorizontal || contentWidthPx <= viewportWidthPx) {
            -(viewportWidthPx - contentWidthPx) * 0.5f
        } else {
            val minX = -paddingPx
            val maxX = contentWidthPx - viewportWidthPx + paddingPx
            scrollX.coerceIn(minX, maxX)
        }

        val clampedY = if (contentHeightPx <= viewportHeightPx) {
            -(viewportHeightPx - contentHeightPx) * 0.5f
        } else {
            val minY = -paddingPx
            val maxY = contentHeightPx - viewportHeightPx + paddingPx
            scrollY.coerceIn(minY, maxY)
        }

        return ScrollClampResult(clampedX, clampedY)
    }

    fun computeScrollFraction(
        scrollY: Float,
        contentHeightPx: Float,
        viewportHeightPx: Int,
        paddingPx: Float = 0f
    ): Float {
        if (viewportHeightPx <= 0 || contentHeightPx <= viewportHeightPx) return 0f
        val minY = -paddingPx
        val maxY = contentHeightPx - viewportHeightPx + paddingPx
        val span = maxY - minY
        if (span <= 0.5f) return 0f
        return ((scrollY - minY) / span).coerceIn(0f, 1f)
    }

    fun computeScrollYForFraction(
        fraction: Float,
        contentHeightPx: Float,
        viewportHeightPx: Int,
        paddingPx: Float = 0f
    ): Float {
        if (contentHeightPx <= viewportHeightPx) {
            return -(viewportHeightPx - contentHeightPx) * 0.5f
        }
        val minY = -paddingPx
        val maxY = contentHeightPx - viewportHeightPx + paddingPx
        val span = maxY - minY
        return minY + fraction.coerceIn(0f, 1f) * span
    }

    fun pageIndexForFraction(pageCount: Int, fraction: Float): Int {
        if (pageCount <= 1) return 0
        return (fraction.coerceIn(0f, 1f) * (pageCount - 1)).roundToInt().coerceIn(0, pageCount - 1)
    }

    fun computePinchAnchorScroll(
        oldScrollX: Float,
        oldScrollY: Float,
        oldScale: Float,
        newScale: Float,
        focusX: Float,
        focusY: Float
    ): ScrollClampResult {
        val safeOldScale = oldScale.coerceAtLeast(0.001f)
        val docX = (focusX + oldScrollX) / safeOldScale
        val docY = (focusY + oldScrollY) / safeOldScale
        val newScrollX = docX * newScale - focusX
        val newScrollY = docY * newScale - focusY
        return ScrollClampResult(newScrollX, newScrollY)
    }
}
