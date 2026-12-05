package com.cpdf.app.ink

data class IndexedStroke(
    val index: Int,
    val stroke: InkStroke
)

data class ReplaceStrokeResult(
    val original: IndexedStroke,
    val replacements: List<InkStroke>
)

class PageInkLayer(val pageIndex: Int) {
    private val strokes = ArrayList<InkStroke>()

    var isDirty: Boolean = false

    val strokeCount: Int
        get() = strokes.size

    fun getStrokes(): List<InkStroke> = strokes

    fun addStroke(stroke: InkStroke) {
        strokes.add(stroke)
        isDirty = true
    }

    fun addStrokeAt(index: Int, stroke: InkStroke) {
        val clamped = index.coerceIn(0, strokes.size)
        strokes.add(clamped, stroke)
        isDirty = true
    }

    fun removeStrokeById(strokeId: Long): IndexedStroke? {
        for (i in strokes.indices) {
            if (strokes[i].id == strokeId) {
                val removed = strokes.removeAt(i)
                isDirty = true
                return IndexedStroke(i, removed)
            }
        }
        return null
    }

    fun removeStrokesByIds(ids: Set<Long>): List<IndexedStroke> {
        if (ids.isEmpty() || strokes.isEmpty()) return emptyList()
        val removed = ArrayList<IndexedStroke>(ids.size)
        for (i in strokes.indices.reversed()) {
            val stroke = strokes[i]
            if (stroke.id in ids) {
                strokes.removeAt(i)
                removed.add(IndexedStroke(i, stroke))
            }
        }
        if (removed.isNotEmpty()) {
            isDirty = true
            removed.reverse()
        }
        return removed
    }

    /**
     * Re-inserts previously removed strokes in list order (such as the list returned by
     * [removeStrokesByIds] or chronological [removeStrokeById] calls reversed).
     */
    fun insertStrokes(entries: List<IndexedStroke>) {
        if (entries.isEmpty()) return
        for (entry in entries) {
            val idx = entry.index.coerceIn(0, strokes.size)
            strokes.add(idx, entry.stroke)
        }
        isDirty = true
    }

    fun replaceStroke(oldStrokeId: Long, replacements: List<InkStroke>): ReplaceStrokeResult? {
        for (i in strokes.indices) {
            if (strokes[i].id == oldStrokeId) {
                val old = strokes.removeAt(i)
                for (j in replacements.indices) {
                    strokes.add(i + j, replacements[j])
                }
                isDirty = true
                return ReplaceStrokeResult(
                    original = IndexedStroke(i, old),
                    replacements = replacements
                )
            }
        }
        return null
    }

    fun findHitStrokes(xPt: Float, yPt: Float, radiusPt: Float, out: MutableList<InkStroke>) {
        out.clear()
        for (i in strokes.indices) {
            val stroke = strokes[i]
            if (stroke.intersectsCircle(xPt, yPt, radiusPt)) {
                out.add(stroke)
            }
        }
    }

    fun setStrokes(newStrokes: List<InkStroke>) {
        strokes.clear()
        strokes.addAll(newStrokes)
        isDirty = true
    }

    fun clear() {
        if (strokes.isNotEmpty()) {
            strokes.clear()
            isDirty = true
        }
    }
}

class DocumentInkStore {
    private val pages = HashMap<Int, PageInkLayer>()
    private var nextId = 1L

    fun getPageOrNull(pageIndex: Int): PageInkLayer? = pages[pageIndex]

    fun getOrCreatePage(pageIndex: Int): PageInkLayer {
        return pages.getOrPut(pageIndex) { PageInkLayer(pageIndex) }
    }

    fun getAllocatedPageIndices(): Set<Int> = pages.keys

    fun nextStrokeId(): Long = nextId++

    fun clearAll() {
        pages.clear()
        nextId = 1L
    }
}
