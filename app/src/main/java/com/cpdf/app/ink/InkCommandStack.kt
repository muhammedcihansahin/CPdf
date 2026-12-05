package com.cpdf.app.ink

sealed interface InkCommand {
    val pageIndex: Int

    data class AddStroke(
        override val pageIndex: Int,
        val stroke: InkStroke
    ) : InkCommand

    data class RemoveStrokes(
        override val pageIndex: Int,
        val removed: List<IndexedStroke>
    ) : InkCommand

    data class ReplaceStroke(
        override val pageIndex: Int,
        val original: IndexedStroke,
        val replacements: List<InkStroke>
    ) : InkCommand

    data class PageSnapshotDelta(
        override val pageIndex: Int,
        val beforeStrokes: List<InkStroke>,
        val afterStrokes: List<InkStroke>
    ) : InkCommand
}

class InkCommandStack(private val maxDepthPerPage: Int = 100) {

    init {
        require(maxDepthPerPage > 0) { "maxDepthPerPage must be positive" }
    }

    private class PageHistory {
        val undoStack = ArrayDeque<InkCommand>()
        val redoStack = ArrayDeque<InkCommand>()
    }

    private val histories = HashMap<Int, PageHistory>()

    fun executeAndPush(command: InkCommand, store: DocumentInkStore) {
        applyForward(command, store)
        pushExecuted(command)
    }

    fun pushExecuted(command: InkCommand) {
        val history = histories.getOrPut(command.pageIndex) { PageHistory() }
        history.undoStack.addLast(command)
        while (history.undoStack.size > maxDepthPerPage) {
            history.undoStack.removeFirst()
        }
        history.redoStack.clear()
    }

    fun undo(pageIndex: Int, store: DocumentInkStore): Boolean {
        val history = histories[pageIndex] ?: return false
        if (history.undoStack.isEmpty()) return false
        val command = history.undoStack.removeLast()
        applyReverse(command, store)
        history.redoStack.addLast(command)
        return true
    }

    fun redo(pageIndex: Int, store: DocumentInkStore): Boolean {
        val history = histories[pageIndex] ?: return false
        if (history.redoStack.isEmpty()) return false
        val command = history.redoStack.removeLast()
        applyForward(command, store)
        history.undoStack.addLast(command)
        return true
    }

    fun canUndo(pageIndex: Int): Boolean {
        return histories[pageIndex]?.undoStack?.isNotEmpty() == true
    }

    fun canRedo(pageIndex: Int): Boolean {
        return histories[pageIndex]?.redoStack?.isNotEmpty() == true
    }

    fun clearPage(pageIndex: Int) {
        histories.remove(pageIndex)
    }

    fun clearAll() {
        histories.clear()
    }

    private fun applyForward(command: InkCommand, store: DocumentInkStore) {
        val page = store.getOrCreatePage(command.pageIndex)
        when (command) {
            is InkCommand.AddStroke -> {
                page.addStroke(command.stroke)
            }
            is InkCommand.RemoveStrokes -> {
                if (command.removed.isNotEmpty()) {
                    val ids = HashSet<Long>(command.removed.size)
                    for (entry in command.removed) {
                        ids.add(entry.stroke.id)
                    }
                    page.removeStrokesByIds(ids)
                }
            }
            is InkCommand.ReplaceStroke -> {
                page.replaceStroke(command.original.stroke.id, command.replacements)
            }
            is InkCommand.PageSnapshotDelta -> {
                page.setStrokes(command.afterStrokes)
            }
        }
    }

    private fun applyReverse(command: InkCommand, store: DocumentInkStore) {
        val page = store.getOrCreatePage(command.pageIndex)
        when (command) {
            is InkCommand.AddStroke -> {
                page.removeStrokeById(command.stroke.id)
            }
            is InkCommand.RemoveStrokes -> {
                page.insertStrokes(command.removed)
            }
            is InkCommand.ReplaceStroke -> {
                if (command.replacements.isNotEmpty()) {
                    val replacementIds = HashSet<Long>(command.replacements.size)
                    for (r in command.replacements) {
                        replacementIds.add(r.id)
                    }
                    page.removeStrokesByIds(replacementIds)
                }
                page.addStrokeAt(command.original.index, command.original.stroke)
            }
            is InkCommand.PageSnapshotDelta -> {
                page.setStrokes(command.beforeStrokes)
            }
        }
    }
}
