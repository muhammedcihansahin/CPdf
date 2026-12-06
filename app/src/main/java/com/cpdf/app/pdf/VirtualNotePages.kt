package com.cpdf.app.pdf

import kotlin.math.max

enum class NotePageTemplate(val key: String) {
    BLANK("blank"),
    LINED("lined"),
    GRID("grid"),
    DOTS("dots");

    companion object {
        fun fromKey(raw: String?): NotePageTemplate {
            val normalized = raw?.trim().orEmpty()
            return entries.firstOrNull { it.key.equals(normalized, ignoreCase = true) } ?: BLANK
        }
    }
}

enum class NoteInsertPosition {
    BEFORE,
    AFTER
}

data class VirtualNotePageRecord(
    val noteId: Int,
    val template: NotePageTemplate,
    val widthPt: Float,
    val heightPt: Float,
    val afterPdfPage: Int,
    val orderInGap: Int
) {
    val storagePageId: Int
        get() = VirtualNoteManifest.VIRTUAL_STORAGE_ID_BASE + noteId
}

sealed class PageSlot {
    abstract val displayIndex: Int
    abstract val storagePageId: Int

    data class PdfPage(
        override val displayIndex: Int,
        val pdfPageIndex: Int
    ) : PageSlot() {
        override val storagePageId: Int
            get() = pdfPageIndex
    }

    data class NotePage(
        override val displayIndex: Int,
        val record: VirtualNotePageRecord
    ) : PageSlot() {
        override val storagePageId: Int
            get() = record.storagePageId
    }
}

data class InsertNoteResult(
    val manifest: VirtualNoteManifest,
    val insertedRecord: VirtualNotePageRecord,
    val insertedDisplayIndex: Int
)

data class RemoveNoteResult(
    val manifest: VirtualNoteManifest,
    val removedRecord: VirtualNotePageRecord,
    val removedDisplayIndex: Int
)

data class VirtualNoteManifest(
    val nextNoteId: Int = 1,
    val notes: List<VirtualNotePageRecord> = emptyList()
) {
    val isEmpty: Boolean
        get() = notes.isEmpty()

    fun buildSlots(pdfPageCount: Int): List<PageSlot> {
        val safePdfCount = pdfPageCount.coerceAtLeast(0)
        val maxGap = (safePdfCount - 1).coerceAtLeast(-1)
        val byGap = HashMap<Int, MutableList<VirtualNotePageRecord>>()
        for (rec in notes) {
            val clampedGap = rec.afterPdfPage.coerceIn(-1, maxGap)
            byGap.getOrPut(clampedGap) { ArrayList() }.add(rec)
        }
        val gapComparator = compareBy<VirtualNotePageRecord>({ it.orderInGap }, { it.noteId })
        for (list in byGap.values) {
            if (list.size > 1) list.sortWith(gapComparator)
        }

        val slots = ArrayList<PageSlot>(safePdfCount + notes.size)
        var displayIdx = 0

        byGap[-1]?.let { gapNotes ->
            for (rec in gapNotes) {
                slots.add(PageSlot.NotePage(displayIdx++, rec))
            }
        }

        for (p in 0 until safePdfCount) {
            slots.add(PageSlot.PdfPage(displayIdx++, p))
            byGap[p]?.let { gapNotes ->
                for (rec in gapNotes) {
                    slots.add(PageSlot.NotePage(displayIdx++, rec))
                }
            }
        }
        return slots
    }

    fun insertNote(
        pdfPageCount: Int,
        referenceDisplayIndex: Int,
        position: NoteInsertPosition,
        template: NotePageTemplate,
        widthPt: Float,
        heightPt: Float
    ): InsertNoteResult {
        val safePdfCount = pdfPageCount.coerceAtLeast(0)
        val maxGap = (safePdfCount - 1).coerceAtLeast(-1)
        val slots = buildSlots(safePdfCount)

        val targetGap: Int
        val insertIndexInGap: Int

        val byGap = HashMap<Int, MutableList<VirtualNotePageRecord>>()
        for (rec in notes) {
            val clampedGap = rec.afterPdfPage.coerceIn(-1, maxGap)
            byGap.getOrPut(clampedGap) { ArrayList() }.add(rec)
        }
        val gapComparator = compareBy<VirtualNotePageRecord>({ it.orderInGap }, { it.noteId })
        for (list in byGap.values) {
            if (list.size > 1) list.sortWith(gapComparator)
        }

        if (slots.isEmpty()) {
            targetGap = -1
            insertIndexInGap = 0
        } else {
            val clampedRef = referenceDisplayIndex.coerceIn(0, slots.lastIndex)
            when (val refSlot = slots[clampedRef]) {
                is PageSlot.PdfPage -> {
                    if (position == NoteInsertPosition.BEFORE) {
                        targetGap = (refSlot.pdfPageIndex - 1).coerceIn(-1, maxGap)
                        insertIndexInGap = byGap[targetGap]?.size ?: 0
                    } else {
                        targetGap = refSlot.pdfPageIndex.coerceIn(-1, maxGap)
                        insertIndexInGap = 0
                    }
                }
                is PageSlot.NotePage -> {
                    val recGap = refSlot.record.afterPdfPage.coerceIn(-1, maxGap)
                    val gapList = byGap[recGap].orEmpty()
                    val posInList = gapList.indexOfFirst { it.noteId == refSlot.record.noteId }
                        .let { if (it >= 0) it else gapList.size }
                    targetGap = recGap
                    insertIndexInGap = if (position == NoteInsertPosition.BEFORE) {
                        posInList
                    } else {
                        (posInList + 1).coerceAtMost(gapList.size)
                    }
                }
            }
        }

        val maxExistingId = notes.maxOfOrNull { it.noteId } ?: 0
        val newId = max(max(1, nextNoteId), maxExistingId + 1)
        val cleanW = if (widthPt.isFinite()) widthPt.coerceAtLeast(72f) else 595f
        val cleanH = if (heightPt.isFinite()) heightPt.coerceAtLeast(72f) else 842f

        val targetList = byGap.getOrPut(targetGap) { ArrayList() }
        val draftRecord = VirtualNotePageRecord(
            noteId = newId,
            template = template,
            widthPt = cleanW,
            heightPt = cleanH,
            afterPdfPage = targetGap,
            orderInGap = 0
        )
        targetList.add(insertIndexInGap.coerceIn(0, targetList.size), draftRecord)

        for (i in targetList.indices) {
            targetList[i] = targetList[i].copy(afterPdfPage = targetGap, orderInGap = i)
        }
        val finalizedRecord = targetList.first { it.noteId == newId }

        val updatedNotes = rebuildNormalizedNotes(byGap)
        val updatedManifest = VirtualNoteManifest(
            nextNoteId = newId + 1,
            notes = updatedNotes
        )
        val insertedDisplayIndex = updatedManifest.buildSlots(safePdfCount)
            .indexOfFirst { it is PageSlot.NotePage && it.record.noteId == newId }
            .coerceAtLeast(0)

        return InsertNoteResult(
            manifest = updatedManifest,
            insertedRecord = finalizedRecord,
            insertedDisplayIndex = insertedDisplayIndex
        )
    }

    fun removeNote(pdfPageCount: Int, noteId: Int): RemoveNoteResult? {
        val slots = buildSlots(pdfPageCount)
        val existingSlot = slots.firstOrNull {
            it is PageSlot.NotePage && it.record.noteId == noteId
        } as? PageSlot.NotePage ?: return null

        val safePdfCount = pdfPageCount.coerceAtLeast(0)
        val maxGap = (safePdfCount - 1).coerceAtLeast(-1)
        val byGap = HashMap<Int, MutableList<VirtualNotePageRecord>>()
        for (rec in notes) {
            if (rec.noteId == noteId) continue
            val clampedGap = rec.afterPdfPage.coerceIn(-1, maxGap)
            byGap.getOrPut(clampedGap) { ArrayList() }.add(rec)
        }
        val gapComparator = compareBy<VirtualNotePageRecord>({ it.orderInGap }, { it.noteId })
        for ((gap, list) in byGap) {
            list.sortWith(gapComparator)
            for (i in list.indices) {
                list[i] = list[i].copy(afterPdfPage = gap, orderInGap = i)
            }
        }

        val updatedManifest = VirtualNoteManifest(
            nextNoteId = max(nextNoteId, (notes.maxOfOrNull { it.noteId } ?: 0) + 1),
            notes = rebuildNormalizedNotes(byGap)
        )
        return RemoveNoteResult(
            manifest = updatedManifest,
            removedRecord = existingSlot.record,
            removedDisplayIndex = existingSlot.displayIndex
        )
    }

    fun mergeWith(incoming: VirtualNoteManifest): VirtualNoteManifest {
        if (incoming.isEmpty) {
            val floor = maxOf(nextNoteId, incoming.nextNoteId, (notes.maxOfOrNull { it.noteId } ?: 0) + 1)
            return if (floor == nextNoteId) this else copy(nextNoteId = floor)
        }
        if (this.isEmpty) return incoming

        val byId = LinkedHashMap<Int, VirtualNotePageRecord>(notes.size + incoming.notes.size)
        for (rec in notes) {
            byId[rec.noteId] = rec
        }
        for (rec in incoming.notes) {
            if (!byId.containsKey(rec.noteId)) {
                byId[rec.noteId] = rec
            }
        }

        val byGap = HashMap<Int, MutableList<VirtualNotePageRecord>>()
        for (rec in byId.values) {
            val safeGap = rec.afterPdfPage.coerceAtLeast(-1)
            byGap.getOrPut(safeGap) { ArrayList() }.add(rec)
        }
        val gapComparator = compareBy<VirtualNotePageRecord>({ it.orderInGap }, { it.noteId })
        for ((gap, list) in byGap) {
            list.sortWith(gapComparator)
            for (i in list.indices) {
                list[i] = list[i].copy(afterPdfPage = gap, orderInGap = i)
            }
        }

        val mergedNotes = rebuildNormalizedNotes(byGap)
        val maxId = mergedNotes.maxOfOrNull { it.noteId } ?: 0
        return VirtualNoteManifest(
            nextNoteId = maxOf(nextNoteId, incoming.nextNoteId, maxId + 1),
            notes = mergedNotes
        )
    }

    private fun rebuildNormalizedNotes(
        byGap: Map<Int, List<VirtualNotePageRecord>>
    ): List<VirtualNotePageRecord> {
        val result = ArrayList<VirtualNotePageRecord>(notes.size + 1)
        val sortedGaps = byGap.keys.sorted()
        for (gap in sortedGaps) {
            byGap[gap]?.let { result.addAll(it) }
        }
        return result
    }

    companion object {
        const val VIRTUAL_STORAGE_ID_BASE = 1_000_000
        const val MANIFEST_FILE_NAME = "note_pages.v1"
        private const val FORMAT_HEADER = "CPDF_NOTES_V1"
        private const val RECORD_NEXT_ID = "NEXT"
        private const val RECORD_NOTE = "N"

        val EMPTY = VirtualNoteManifest()

        fun isVirtualStorageId(storagePageId: Int): Boolean {
            return storagePageId >= VIRTUAL_STORAGE_ID_BASE
        }

        fun encode(manifest: VirtualNoteManifest): String {
            val sb = StringBuilder(128)
            sb.append(FORMAT_HEADER).append('\n')
            val maxId = manifest.notes.maxOfOrNull { it.noteId } ?: 0
            val safeNext = max(manifest.nextNoteId, maxId + 1)
            sb.append(RECORD_NEXT_ID).append('\t').append(safeNext).append('\n')
            for (rec in manifest.notes) {
                sb.append(RECORD_NOTE).append('\t')
                    .append(rec.noteId).append('\t')
                    .append(rec.template.key).append('\t')
                    .append(rec.widthPt).append('\t')
                    .append(rec.heightPt).append('\t')
                    .append(rec.afterPdfPage).append('\t')
                    .append(rec.orderInGap).append('\n')
            }
            return sb.toString()
        }

        fun decode(raw: String): VirtualNoteManifest {
            val lines = raw.lineSequence().toList()
            if (lines.isEmpty() || lines[0].trim() != FORMAT_HEADER) {
                return EMPTY
            }
            var nextId = 1
            val notes = ArrayList<VirtualNotePageRecord>()
            val seenIds = HashSet<Int>()
            for (i in 1 until lines.size) {
                val line = lines[i].trim()
                if (line.isEmpty()) continue
                val parts = line.split('\t')
                when (parts.firstOrNull()) {
                    RECORD_NEXT_ID -> if (parts.size >= 2) {
                        parts[1].toIntOrNull()?.let { parsed ->
                            if (parsed > nextId) nextId = parsed
                        }
                    }
                    RECORD_NOTE -> if (parts.size >= 7) {
                        val noteId = parts[1].toIntOrNull() ?: continue
                        if (noteId <= 0 || !seenIds.add(noteId)) continue
                        val template = NotePageTemplate.fromKey(parts[2])
                        val width = parts[3].toFloatOrNull()?.takeIf { it.isFinite() && it >= 72f } ?: continue
                        val height = parts[4].toFloatOrNull()?.takeIf { it.isFinite() && it >= 72f } ?: continue
                        val afterPdf = parts[5].toIntOrNull()?.coerceAtLeast(-1) ?: continue
                        val orderInGap = parts[6].toIntOrNull()?.coerceAtLeast(0) ?: 0
                        notes.add(
                            VirtualNotePageRecord(
                                noteId = noteId,
                                template = template,
                                widthPt = width,
                                heightPt = height,
                                afterPdfPage = afterPdf,
                                orderInGap = orderInGap
                            )
                        )
                    }
                }
            }
            val maxId = notes.maxOfOrNull { it.noteId } ?: 0
            return VirtualNoteManifest(
                nextNoteId = max(nextId, maxId + 1),
                notes = notes
            )
        }
    }
}

object NoteTemplateGeometry {
    const val LINED_MARGIN_X_PT = 56f
    const val LINED_TOP_MARGIN_PT = 60f
    const val LINED_SPACING_PT = 24f
    const val GRID_SPACING_PT = 20f
    const val DOT_SPACING_PT = 20f
    const val DOT_RADIUS_PT = 1.05f
    private const val HORIZONTAL_EDGE_INSET_PT = 16f

    fun computeLinedHorizontalYs(heightPt: Float): FloatArray {
        val bottomLimit = heightPt - 24f
        if (bottomLimit < LINED_TOP_MARGIN_PT) return FloatArray(0)
        val count = ((bottomLimit - LINED_TOP_MARGIN_PT) / LINED_SPACING_PT).toInt() + 1
        return FloatArray(count) { i -> LINED_TOP_MARGIN_PT + i * LINED_SPACING_PT }
    }

    fun computeGridXs(widthPt: Float): FloatArray {
        val end = widthPt - HORIZONTAL_EDGE_INSET_PT
        if (end < GRID_SPACING_PT) return FloatArray(0)
        val count = ((end - GRID_SPACING_PT) / GRID_SPACING_PT).toInt() + 1
        return FloatArray(count) { i -> GRID_SPACING_PT + i * GRID_SPACING_PT }
    }

    fun computeGridYs(heightPt: Float): FloatArray {
        val end = heightPt - HORIZONTAL_EDGE_INSET_PT
        if (end < GRID_SPACING_PT) return FloatArray(0)
        val count = ((end - GRID_SPACING_PT) / GRID_SPACING_PT).toInt() + 1
        return FloatArray(count) { i -> GRID_SPACING_PT + i * GRID_SPACING_PT }
    }

    fun computeDotXs(widthPt: Float): FloatArray {
        val end = widthPt - HORIZONTAL_EDGE_INSET_PT
        if (end < DOT_SPACING_PT) return FloatArray(0)
        val count = ((end - DOT_SPACING_PT) / DOT_SPACING_PT).toInt() + 1
        return FloatArray(count) { i -> DOT_SPACING_PT + i * DOT_SPACING_PT }
    }

    fun computeDotYs(heightPt: Float): FloatArray {
        val end = heightPt - HORIZONTAL_EDGE_INSET_PT
        if (end < DOT_SPACING_PT) return FloatArray(0)
        val count = ((end - DOT_SPACING_PT) / DOT_SPACING_PT).toInt() + 1
        return FloatArray(count) { i -> DOT_SPACING_PT + i * DOT_SPACING_PT }
    }
}
