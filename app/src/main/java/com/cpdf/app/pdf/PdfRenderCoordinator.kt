package com.cpdf.app.pdf

import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PdfRenderCoordinator(
    private val session: PdfDocumentSession,
    private val tileCache: PdfTileCache,
    private val onTileRendered: (PdfDocumentSession.RenderedTile, layoutUpdated: Boolean) -> Unit
) : Closeable {

    sealed class RenderTask(
        val key: PdfTileKey,
        val priority: Int
    ) {
        class BasePreview(
            val pageIndex: Int,
            val targetWidthPx: Int,
            priority: Int
        ) : RenderTask(PdfTileKey.basePreview(pageIndex), priority)

        class HighResTile(
            key: PdfTileKey,
            val spec: TileSpec,
            val renderScale: Float,
            priority: Int
        ) : RenderTask(key, priority)
    }

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "CPdf-RenderWorker").apply {
            priority = Thread.NORM_PRIORITY
        }
    }
    private val renderDispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + renderDispatcher)

    private val desiredTasksRef = AtomicReference<List<RenderTask>>(emptyList())
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var closed = false

    init {
        startWorkerLoop()
    }

    fun updateDesiredTasks(tasks: List<RenderTask>) {
        if (closed) return
        val sorted = if (tasks.size <= 1) tasks else tasks.sortedBy { it.priority }
        desiredTasksRef.set(sorted)
        wakeSignal.trySend(Unit)
    }

    private fun startWorkerLoop() {
        scope.launch {
            while (isActive && !closed) {
                val nextTask = pickNextMissingTask()
                if (nextTask == null) {
                    val result = wakeSignal.receiveCatching()
                    if (result.isClosed) break
                    continue
                }

                val gen = session.layoutGeneration
                val rendered = when (nextTask) {
                    is RenderTask.BasePreview -> session.renderBasePreview(
                        pageIndex = nextTask.pageIndex,
                        targetWidthPx = nextTask.targetWidthPx
                    )
                    is RenderTask.HighResTile -> session.renderTile(
                        key = nextTask.key,
                        spec = nextTask.spec,
                        renderScale = nextTask.renderScale
                    )
                }

                if (rendered != null && !closed && gen == session.layoutGeneration) {
                    tileCache.put(rendered.key, rendered.bitmap)
                    val layoutChanged = session.updateLayoutIfPageSizeChanged(
                        pageIndex = rendered.key.pageIndex,
                        actualWidthPt = rendered.actualPageWidthPt,
                        actualHeightPt = rendered.actualPageHeightPt
                    )
                    withContext(Dispatchers.Main.immediate) {
                        if (!closed && gen == session.layoutGeneration) {
                            onTileRendered(rendered, layoutChanged)
                        }
                    }
                }
            }
        }
    }

    private fun pickNextMissingTask(): RenderTask? {
        val currentList = desiredTasksRef.get()
        for (task in currentList) {
            if (!tileCache.contains(task.key)) {
                return task
            }
        }
        return null
    }

    override fun close() {
        if (closed) return
        closed = true
        desiredTasksRef.set(emptyList())
        wakeSignal.close()
        scope.cancel()
        executor.shutdownNow()
    }
}
