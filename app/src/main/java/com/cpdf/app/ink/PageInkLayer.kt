package com.cpdf.app.ink

import kotlin.math.min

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

    var revision: Long = 0L
        private set

    var savedRevision: Long = 0L
        private set

    var isDirty: Boolean
        get() = revision != savedRevision
        set(value) {
            if (value) {
                if (revision == savedRevision) {
                    revision++
                }
            } else {
                savedRevision = revision
            }
        }

    val strokeCount: Int
        get() = strokes.size

    fun getStrokes(): List<InkStroke> = strokes

    fun addStroke(stroke: InkStroke) {
        strokes.add(stroke)
        revision++
    }

    fun addStrokeAt(index: Int, stroke: InkStroke) {
        val clamped = index.coerceIn(0, strokes.size)
        strokes.add(clamped, stroke)
        revision++
    }

    fun removeStrokeById(strokeId: Long): IndexedStroke? {
        for (i in strokes.indices) {
            if (strokes[i].id == strokeId) {
                val removed = strokes.removeAt(i)
                revision++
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
            revision++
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
        revision++
    }

    fun replaceStroke(oldStrokeId: Long, replacements: List<InkStroke>): ReplaceStrokeResult? {
        for (i in strokes.indices) {
            if (strokes[i].id == oldStrokeId) {
                val old = strokes.removeAt(i)
                for (j in replacements.indices) {
                    strokes.add(i + j, replacements[j])
                }
                revision++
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
        revision++
    }

    fun markSaved(persistedRevision: Long) {
        if (persistedRevision > savedRevision) {
            savedRevision = min(persistedRevision, revision)
        }
    }

    fun loadPersistedStrokes(loaded: List<InkStroke>) {
        if (loaded.isEmpty()) return
        if (strokes.isEmpty() && revision == 0L) {
            strokes.addAll(loaded)
            return
        }
        val existingIds = HashSet<Long>(strokes.size)
        for (i in strokes.indices) {
            existingIds.add(strokes[i].id)
        }
        val toPrepend = ArrayList<InkStroke>(loaded.size)
        for (i in loaded.indices) {
            val item = loaded[i]
            if (item.id !in existingIds) {
                toPrepend.add(item)
            }
        }
        if (toPrepend.isNotEmpty()) {
            strokes.addAll(0, toPrepend)
            if (revision == savedRevision) {
                revision++
            }
        }
    }

    fun clear() {
        if (strokes.isNotEmpty()) {
            strokes.clear()
            revision++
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

    fun getDirtyPageIndices(): List<Int> {
        val dirty = ArrayList<Int>()
        for ((pageIndex, layer) in pages) {
            if (layer.isDirty) {
                dirty.add(pageIndex)
            }
        }
        return dirty
    }

    fun ensureStrokeIdFloor(minNextId: Long) {
        if (minNextId > nextId) {
            nextId = minNextId
        }
    }

    fun nextStrokeId(): Long = nextId++

    fun removePage(pageIndex: Int) {
        pages.remove(pageIndex)
    }

    fun clearAll() {
        pages.clear()
        nextId = 1L
    }
}
