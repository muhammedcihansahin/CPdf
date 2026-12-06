package com.cpdf.app.editor

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.cpdf.app.R
import com.cpdf.app.databinding.ActivityEditorBinding
import com.cpdf.app.export.ExportPageRange
import com.cpdf.app.export.PdfVectorExporter
import com.cpdf.app.ink.DocumentInkStore
import com.cpdf.app.ink.InkCommandStack
import com.cpdf.app.ink.InkStroke
import com.cpdf.app.ink.PenPreset
import com.cpdf.app.ink.PenPresets
import com.cpdf.app.ink.ShapeType
import com.cpdf.app.library.LibraryRepository
import com.cpdf.app.model.EraserMode
import com.cpdf.app.model.GestureAction
import com.cpdf.app.model.GestureConfig
import com.cpdf.app.pdf.NoteInsertPosition
import com.cpdf.app.pdf.NotePageTemplate
import com.cpdf.app.pdf.PdfDocumentSession
import com.cpdf.app.pdf.PdfRenderCoordinator
import com.cpdf.app.pdf.PdfTileCache
import com.cpdf.app.pdf.ReadingFilterMode
import com.cpdf.app.storage.InkSidecarRepository
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityEditorBinding

    private var documentSession: PdfDocumentSession? = null
    private var tileCache: PdfTileCache? = null
    private var renderCoordinator: PdfRenderCoordinator? = null

    private var inkStore = DocumentInkStore()
    private var commandStack = InkCommandStack()
    private var gestureConfig = GestureConfig()

    private var favoritePresets: List<PenPreset> = PenPresets.defaultFavorites()
    private var selectedPenIndex: Int = 0
    private var activeEraserMode: EraserMode = EraserMode.STROKE
    private var eraserRadiusPt: Float = PdfCanvasView.DEFAULT_ERASER_RADIUS_PT

    private var readingFilterMode: ReadingFilterMode = ReadingFilterMode.NORMAL
    private var fitToWidthLocked: Boolean = false
    private var isFullscreen: Boolean = false
    private var lassoActive: Boolean = false
    private var lassoSelectedCount: Int = 0
    private var lassoHasClipboard: Boolean = false
    private var lastSystemBarsInsets: Insets = Insets.NONE

    private val fullscreenBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (isFullscreen) {
                setFullscreen(false)
            }
        }
    }

    private val sidecarRepository by lazy {
        InkSidecarRepository(File(filesDir, InkSidecarRepository.SIDECAR_DIR_NAME))
    }
    private val libraryRepository by lazy {
        LibraryRepository(File(filesDir, LibraryRepository.LIBRARY_DIR_NAME))
    }
    private var currentDocumentKey: String? = null
    private val savedPagesOnDisk = HashSet<Int>()
    private val loadedOrLoadingPages = HashSet<Int>()
    private val bookmarkedPages = LinkedHashSet<Int>()
    private var autoSaveJob: Job? = null
    private var exportJob: Job? = null
    private var pendingExportRange: ExportPageRange? = null
    private var hasModifiedInkInSession = false

    private var totalPages = 0
    private var currentPageIndex = 0

    private var lastModeAction = GestureAction.IDLE
    private var lastModeIsStylus = false
    private var lastModeGraceRemainingMs = 0L
    private var showingTransientNotice = false

    private val restoreModeRunnable = Runnable {
        showingTransientNotice = false
        renderModePill(lastModeAction, lastModeIsStylus, lastModeGraceRemainingMs)
    }

    private val createExportDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { destinationUri ->
        val range = pendingExportRange
        pendingExportRange = null
        if (destinationUri != null && range != null) {
            startPdfExport(destinationUri, range)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        onBackPressedDispatcher.addCallback(this, fullscreenBackCallback)

        ViewCompat.setOnApplyWindowInsetsListener(binding.editorRoot) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            lastSystemBarsInsets = systemBars
            if (isFullscreen) {
                view.setPadding(0, 0, 0, 0)
            } else {
                view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            }
            insets
        }

        loadAndApplyPreferences()
        binding.pdfCanvasView.setInkState(inkStore, commandStack)

        setupUiCallbacks()

        val pdfUri = extractPdfUri(intent)
        if (pdfUri == null) {
            showError(getString(R.string.editor_error_no_uri))
            return
        }
        openPdfAsync(pdfUri)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val pdfUri = extractPdfUri(intent) ?: return
        releaseDocumentResources()
        openPdfAsync(pdfUri)
    }

    override fun onPause() {
        flushDirtyPagesOnPause()
        super.onPause()
    }

    private fun setupUiCallbacks() {
        binding.btnBack.setOnClickListener { finish() }
        binding.btnErrorClose.setOnClickListener { finish() }
        binding.btnZoomReset.setOnClickListener {
            if (fitToWidthLocked) {
                showTransientPillNotice(
                    message = getString(R.string.editor_width_lock_on),
                    bgRes = R.color.cpdf_mode_draw_bg,
                    textRes = R.color.cpdf_mode_draw_text,
                    durationMs = SHAPE_NOTICE_DURATION_MS
                )
            } else {
                binding.pdfCanvasView.resetZoomToFit()
            }
        }
        binding.btnWidthLock.setOnClickListener { toggleWidthLock() }
        binding.btnReadingFilter.setOnClickListener { showReadingFilterMenu(it) }
        binding.btnFullscreen.setOnClickListener { setFullscreen(true) }
        binding.btnExitFullscreen.setOnClickListener { setFullscreen(false) }
        binding.btnMoreOptions.setOnClickListener { showMoreOptionsMenu(it) }
        binding.cardPageIndicator.setOnClickListener { openPageNavigatorSheet() }
        binding.cardBookmarkQuick.setOnClickListener {
            toggleBookmarkForPage(currentPageIndex, showNotice = true)
        }
        binding.cardModeIndicator.setOnClickListener { showGestureSettingsDialog() }

        binding.btnLassoColor.setOnClickListener { showLassoColorDialog() }
        binding.btnLassoWidth.setOnClickListener { showLassoWidthDialog() }
        binding.btnLassoCopy.setOnClickListener {
            val copied = binding.pdfCanvasView.copyLassoSelection()
            if (copied > 0) {
                showTransientPillNotice(
                    message = getString(R.string.lasso_copied_format, copied),
                    bgRes = R.color.cpdf_mode_draw_bg,
                    textRes = R.color.cpdf_mode_draw_text,
                    durationMs = SHAPE_NOTICE_DURATION_MS
                )
            }
        }
        binding.btnLassoPaste.setOnClickListener {
            val pasted = binding.pdfCanvasView.pasteLassoClipboard()
            if (pasted > 0) {
                showTransientPillNotice(
                    message = getString(R.string.lasso_pasted_format, pasted),
                    bgRes = R.color.cpdf_mode_draw_bg,
                    textRes = R.color.cpdf_mode_draw_text,
                    durationMs = SHAPE_NOTICE_DURATION_MS
                )
            }
        }
        binding.btnLassoDelete.setOnClickListener {
            val deleted = binding.pdfCanvasView.deleteLassoSelection()
            if (deleted > 0) {
                showTransientPillNotice(
                    message = getString(R.string.lasso_deleted_format, deleted),
                    bgRes = R.color.cpdf_mode_erase_bg,
                    textRes = R.color.cpdf_mode_erase_text,
                    durationMs = SHAPE_NOTICE_DURATION_MS
                )
            }
        }
        binding.btnLassoDone.setOnClickListener {
            if (lassoSelectedCount > 0) {
                binding.pdfCanvasView.clearLassoSelection()
            } else {
                binding.pdfCanvasView.lassoModeEnabled = false
            }
        }

        binding.fastPageScrubber.listener = object : FastPageScrubberView.Listener {
            override fun onScrubFraction(fraction: Float) {
                binding.pdfCanvasView.scrollToFraction(fraction)
            }
        }

        binding.favoritePensBar.listener = object : FavoritePensBarView.Listener {
            override fun onPenPresetSelected(index: Int, preset: PenPreset) {
                selectedPenIndex = index
                saveToolPreferences()
                binding.pdfCanvasView.applyPenPreset(preset)
            }

            override fun onEditPenPresetRequested(index: Int, preset: PenPreset) {
                openPenSettingsSheet(index)
            }

            override fun onEraserModeToggled(newMode: EraserMode) {
                activeEraserMode = newMode
                saveToolPreferences()
                binding.pdfCanvasView.activeEraserMode = newMode
            }

            override fun onOpenSettingsRequested() {
                openPenSettingsSheet(selectedPenIndex)
            }

            override fun onCollapseToggled(collapsed: Boolean) {
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_PEN_BAR_COLLAPSED, collapsed)
                    .apply()
            }

            override fun onLassoModeToggled(enabled: Boolean) {
                binding.pdfCanvasView.lassoModeEnabled = enabled
            }
        }

        binding.pdfCanvasView.viewportListener = object : PdfCanvasView.ViewportListener {
            override fun onViewportChanged(currentPage: Int, pageCount: Int, zoomPercent: Int) {
                currentPageIndex = currentPage
                totalPages = pageCount
                binding.btnZoomReset.text = getString(R.string.editor_zoom_format, zoomPercent)
                binding.tvPageIndicator.text = getString(
                    R.string.editor_page_indicator_format,
                    currentPage + 1,
                    pageCount
                )
                updateCurrentPageBookmarkUi()
            }

            override fun onScrollProgressChanged(
                fraction: Float,
                currentPage: Int,
                pageCount: Int,
                userScrolling: Boolean
            ) {
                binding.fastPageScrubber.updateProgress(
                    fraction = fraction,
                    currentPage = currentPage,
                    pageCount = pageCount,
                    revealTemporarily = userScrolling
                )
            }
        }

        binding.pdfCanvasView.interactionListener = object : PdfCanvasView.InteractionListener {
            override fun onInteractionModeChanged(
                action: GestureAction,
                isStylus: Boolean,
                graceRemainingMs: Long
            ) {
                lastModeAction = action
                lastModeIsStylus = isStylus
                lastModeGraceRemainingMs = graceRemainingMs
                if (showingTransientNotice) {
                    if (action != GestureAction.IDLE && action != GestureAction.DRAW_GRACE) {
                        binding.tvModeIndicator.removeCallbacks(restoreModeRunnable)
                        showingTransientNotice = false
                        renderModePill(action, isStylus, graceRemainingMs)
                    }
                } else {
                    renderModePill(action, isStylus, graceRemainingMs)
                }
            }

            override fun onUndoRedoApplied(isUndo: Boolean, applied: Boolean) {
                val messageRes = when {
                    isUndo && applied -> R.string.editor_undo_applied
                    !isUndo && applied -> R.string.editor_redo_applied
                    isUndo -> R.string.editor_undo_empty
                    else -> R.string.editor_redo_empty
                }
                val bgRes = if (applied) R.color.cpdf_mode_draw_bg else R.color.cpdf_mode_scroll_bg
                val textRes = if (applied) R.color.cpdf_mode_draw_text else R.color.cpdf_mode_scroll_text
                showTransientPillNotice(
                    message = getString(messageRes),
                    bgRes = bgRes,
                    textRes = textRes,
                    durationMs = UNDO_NOTICE_DURATION_MS
                )
            }

            override fun onShapeSnapped(shapeType: ShapeType) {
                val labelRes = when (shapeType) {
                    ShapeType.LINE -> R.string.shape_snapped_line
                    ShapeType.CIRCLE -> R.string.shape_snapped_circle
                    ShapeType.ELLIPSE -> R.string.shape_snapped_ellipse
                    ShapeType.RECTANGLE -> R.string.shape_snapped_rectangle
                    ShapeType.TRIANGLE -> R.string.shape_snapped_triangle
                }
                showTransientPillNotice(
                    message = getString(labelRes),
                    bgRes = R.color.cpdf_mode_stylus_bg,
                    textRes = R.color.cpdf_mode_stylus_text,
                    durationMs = SHAPE_NOTICE_DURATION_MS
                )
            }

            override fun onVisiblePagesChanged(visibleRange: IntRange) {
                ensurePagesLoadedAround(visibleRange)
            }

            override fun onInkModified(pageIndex: Int) {
                hasModifiedInkInSession = true
                if (pageIndex in savedPagesOnDisk && pageIndex !in loadedOrLoadingPages) {
                    val displayIdx = documentSession?.displayIndexForStorageId(pageIndex) ?: pageIndex
                    if (displayIdx >= 0) {
                        ensurePagesLoadedAround(displayIdx..displayIdx)
                    }
                }
                scheduleAutoSave()
            }

            override fun onLassoStateChanged(
                active: Boolean,
                selectedCount: Int,
                hasClipboard: Boolean
            ) {
                lassoActive = active
                lassoSelectedCount = selectedCount
                lassoHasClipboard = hasClipboard
                binding.favoritePensBar.setLassoActive(active)
                updateLassoActionBarUi()
                if (!showingTransientNotice) {
                    renderModePill(lastModeAction, lastModeIsStylus, lastModeGraceRemainingMs)
                }
            }
        }
    }

    private fun openPenSettingsSheet(editingIndex: Int) {
        val safeIdx = editingIndex.coerceIn(0, favoritePresets.lastIndex)
        PenSettingsSheet(
            context = this,
            presets = favoritePresets,
            editingIndex = safeIdx,
            initialEraserMode = activeEraserMode,
            initialEraserRadiusPt = eraserRadiusPt,
            callbacks = object : PenSettingsSheet.Callbacks {
                override fun onSavePreset(
                    index: Int,
                    updated: PenPreset,
                    eraserMode: EraserMode,
                    eraserRadiusPt: Float
                ) {
                    val mutable = favoritePresets.toMutableList()
                    if (index in mutable.indices) {
                        mutable[index] = updated
                    }
                    applyUpdatedToolState(mutable, index, eraserMode, eraserRadiusPt)
                }

                override fun onAddPreset(
                    created: PenPreset,
                    eraserMode: EraserMode,
                    eraserRadiusPt: Float
                ) {
                    val mutable = favoritePresets.toMutableList()
                    if (mutable.size < PenPresets.MAX_FAVORITES) {
                        mutable.add(created)
                        applyUpdatedToolState(mutable, mutable.lastIndex, eraserMode, eraserRadiusPt)
                    }
                }

                override fun onDeletePreset(
                    index: Int,
                    eraserMode: EraserMode,
                    eraserRadiusPt: Float
                ) {
                    val mutable = favoritePresets.toMutableList()
                    if (mutable.size > 1 && index in mutable.indices) {
                        mutable.removeAt(index)
                    }
                    val nextSelected = index.coerceIn(0, mutable.lastIndex)
                    applyUpdatedToolState(mutable, nextSelected, eraserMode, eraserRadiusPt)
                }
            }
        ).show()
    }

    private fun applyUpdatedToolState(
        newPresets: List<PenPreset>,
        newSelectedIndex: Int,
        newEraserMode: EraserMode,
        newEraserRadiusPt: Float
    ) {
        favoritePresets = newPresets.ifEmpty { PenPresets.defaultFavorites() }
        selectedPenIndex = newSelectedIndex.coerceIn(0, favoritePresets.lastIndex)
        activeEraserMode = newEraserMode
        eraserRadiusPt = newEraserRadiusPt.coerceIn(6f, 32f)

        saveToolPreferences()
        binding.favoritePensBar.setState(favoritePresets, selectedPenIndex, activeEraserMode)
        binding.pdfCanvasView.applyPenPreset(favoritePresets[selectedPenIndex])
        binding.pdfCanvasView.activeEraserMode = activeEraserMode
        binding.pdfCanvasView.eraserRadiusPt = eraserRadiusPt
    }

    private fun renderModePill(
        action: GestureAction,
        isStylus: Boolean,
        graceRemainingMs: Long
    ) {
        val text: String
        val bgColorRes: Int
        val textColorRes: Int

        when (action) {
            GestureAction.DRAW_PEN -> {
                if (isStylus) {
                    text = getString(R.string.editor_mode_stylus)
                    bgColorRes = R.color.cpdf_mode_stylus_bg
                    textColorRes = R.color.cpdf_mode_stylus_text
                } else {
                    text = getString(R.string.editor_mode_draw)
                    bgColorRes = R.color.cpdf_mode_draw_bg
                    textColorRes = R.color.cpdf_mode_draw_text
                }
            }
            GestureAction.DRAW_GRACE -> {
                val seconds = graceRemainingMs.coerceAtLeast(0L) / 1000f
                text = getString(R.string.editor_mode_grace_format, seconds)
                bgColorRes = R.color.cpdf_mode_draw_bg
                textColorRes = R.color.cpdf_mode_draw_text
            }
            GestureAction.ERASE -> {
                text = if (isStylus) {
                    getString(R.string.editor_mode_stylus_erase)
                } else {
                    getString(R.string.editor_mode_erase)
                }
                bgColorRes = R.color.cpdf_mode_erase_bg
                textColorRes = R.color.cpdf_mode_erase_text
            }
            GestureAction.PINCH_ZOOM -> {
                text = getString(R.string.editor_mode_zoom)
                bgColorRes = R.color.cpdf_mode_scroll_bg
                textColorRes = R.color.cpdf_mode_scroll_text
            }
            GestureAction.IDLE,
            GestureAction.PAN_SCROLL -> {
                if (action == GestureAction.IDLE && lassoActive) {
                    text = if (lassoSelectedCount > 0) {
                        getString(R.string.editor_mode_lasso_selected_format, lassoSelectedCount)
                    } else {
                        getString(R.string.editor_mode_lasso)
                    }
                    bgColorRes = R.color.cpdf_mode_draw_bg
                    textColorRes = R.color.cpdf_mode_draw_text
                } else {
                    text = getString(R.string.editor_mode_scroll)
                    bgColorRes = R.color.cpdf_mode_scroll_bg
                    textColorRes = R.color.cpdf_mode_scroll_text
                }
            }
        }

        binding.tvModeIndicator.text = text
        binding.cardModeIndicator.setCardBackgroundColor(ContextCompat.getColor(this, bgColorRes))
        binding.tvModeIndicator.setTextColor(ContextCompat.getColor(this, textColorRes))
        if (documentSession != null) {
            binding.cardModeIndicator.visibility = if (isFullscreen &&
                !showingTransientNotice &&
                action == GestureAction.IDLE &&
                !lassoActive
            ) {
                View.GONE
            } else {
                View.VISIBLE
            }
        }
    }

    private fun showTransientPillNotice(
        message: String,
        bgRes: Int,
        textRes: Int,
        durationMs: Long
    ) {
        binding.tvModeIndicator.removeCallbacks(restoreModeRunnable)
        showingTransientNotice = true
        binding.cardModeIndicator.visibility = View.VISIBLE
        binding.tvModeIndicator.text = message
        binding.cardModeIndicator.setCardBackgroundColor(ContextCompat.getColor(this, bgRes))
        binding.tvModeIndicator.setTextColor(ContextCompat.getColor(this, textRes))
        binding.tvModeIndicator.postDelayed(restoreModeRunnable, durationMs)
    }

    private fun openPdfAsync(uri: Uri) {
        showLoading()
        val docKey = InkSidecarRepository.computeDocumentKey(uri.toString())
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val noteManifest = sidecarRepository.loadNoteManifest(docKey)
                    PdfDocumentSession.open(applicationContext, uri, noteManifest)
                }
            }
            if (isFinishing || isDestroyed) {
                result.getOrNull()?.close()
                return@launch
            }
            result.onSuccess { session ->
                onDocumentOpened(session)
            }.onFailure {
                showError(getString(R.string.editor_error_open_failed))
            }
        }
    }

    private fun onDocumentOpened(session: PdfDocumentSession) {
        val cache = PdfTileCache()
        val coordinator = PdfRenderCoordinator(
            session = session,
            tileCache = cache,
            onTileRendered = { rendered, layoutUpdated ->
                binding.pdfCanvasView.onTileRendered(rendered, layoutUpdated)
            }
        )

        val docKey = InkSidecarRepository.computeDocumentKey(session.uri.toString())
        val requestedInitialPage = intent.getIntExtra(EXTRA_INITIAL_PAGE, -1)
        val requestedFolderId = intent.getStringExtra(EXTRA_FOLDER_ID)

        documentSession = session
        tileCache = cache
        renderCoordinator = coordinator
        currentDocumentKey = docKey
        hasModifiedInkInSession = false
        inkStore = DocumentInkStore()
        commandStack = InkCommandStack()
        savedPagesOnDisk.clear()
        loadedOrLoadingPages.clear()
        bookmarkedPages.clear()
        autoSaveJob?.cancel()

        totalPages = session.pageCount
        currentPageIndex = 0
        lastModeAction = GestureAction.IDLE
        lastModeIsStylus = false
        lastModeGraceRemainingMs = 0L

        binding.tvDocTitle.text = session.displayName
        binding.tvSaveStatus.text = getString(R.string.save_status_ready)
        binding.tvSaveStatus.visibility = View.VISIBLE
        binding.loadingContainer.visibility = View.GONE
        binding.errorContainer.visibility = View.GONE
        binding.pdfCanvasView.visibility = View.VISIBLE
        if (totalPages > 1) {
            binding.fastPageScrubber.updateProgress(0f, 0, totalPages, revealTemporarily = false)
        } else {
            binding.fastPageScrubber.hideImmediately()
        }
        updateCurrentPageBookmarkUi()
        applyEditorChromeVisibility()
        renderModePill(GestureAction.IDLE, isStylus = false, graceRemainingMs = 0L)

        binding.pdfCanvasView.setInkState(inkStore, commandStack)
        binding.pdfCanvasView.attachDocument(session, cache, coordinator)

        lifecycleScope.launch {
            val (diskPages, diskBookmarks, existingDoc) = withContext(Dispatchers.IO) {
                val pages = sidecarRepository.listSavedPageIndices(docKey)
                val bookmarks = sidecarRepository.loadBookmarks(docKey)
                val existing = libraryRepository.getDocument(docKey)
                libraryRepository.upsertOpenedDocument(
                    uriString = session.uri.toString(),
                    displayName = session.displayName,
                    pageCount = session.pageCount,
                    folderId = requestedFolderId,
                    annotatedPageCount = pages.size
                )
                Triple(pages, bookmarks, existing)
            }
            if (isFinishing || isDestroyed || currentDocumentKey != docKey) return@launch
            savedPagesOnDisk.clear()
            savedPagesOnDisk.addAll(diskPages)
            bookmarkedPages.clear()
            bookmarkedPages.addAll(diskBookmarks)
            updateCurrentPageBookmarkUi()
            if (diskPages.isNotEmpty() && inkStore.getDirtyPageIndices().isEmpty()) {
                binding.tvSaveStatus.text = getString(R.string.save_status_saved)
            }

            val resumePage = when {
                requestedInitialPage in 0 until totalPages -> requestedInitialPage
                existingDoc != null && existingDoc.lastPageIndex in 0 until totalPages ->
                    existingDoc.lastPageIndex
                else -> 0
            }
            if (resumePage > 0) {
                currentPageIndex = resumePage
                updateCurrentPageBookmarkUi()
                binding.pdfCanvasView.post {
                    if (!isFinishing && !isDestroyed && currentDocumentKey == docKey) {
                        binding.pdfCanvasView.scrollToPage(resumePage)
                    }
                }
                ensurePagesLoadedAround(resumePage..resumePage)
            } else {
                val initialEnd = min(1, (totalPages - 1).coerceAtLeast(0))
                ensurePagesLoadedAround(0..initialEnd)
            }
        }
    }

    private fun ensurePagesLoadedAround(visibleRange: IntRange) {
        val docKey = currentDocumentKey ?: return
        val session = documentSession ?: return
        if (visibleRange.isEmpty() || totalPages <= 0) return

        val start = (visibleRange.first - 1).coerceAtLeast(0)
        val end = (visibleRange.last + 1).coerceAtMost(totalPages - 1)
        val toLoad = ArrayList<Int>(4)
        for (displayIdx in start..end) {
            val storageId = session.storagePageIdFor(displayIdx)
            if (storageId in savedPagesOnDisk && loadedOrLoadingPages.add(storageId)) {
                toLoad.add(storageId)
            }
        }
        if (toLoad.isEmpty()) return

        lifecycleScope.launch {
            val loadedMap = withContext(Dispatchers.IO) {
                val map = HashMap<Int, List<InkStroke>>(toLoad.size)
                for (storageId in toLoad) {
                    val strokes = sidecarRepository.loadPage(docKey, storageId)
                    if (strokes.isNotEmpty()) {
                        map[storageId] = strokes
                    }
                }
                map
            }
            if (isFinishing || isDestroyed || currentDocumentKey != docKey) return@launch

            var maxStrokeId = 0L
            for ((storageId, strokes) in loadedMap) {
                inkStore.getOrCreatePage(storageId).loadPersistedStrokes(strokes)
                for (i in strokes.indices) {
                    if (strokes[i].id > maxStrokeId) {
                        maxStrokeId = strokes[i].id
                    }
                }
                binding.pdfCanvasView.notifySidecarPageLoaded(storageId)
            }
            if (maxStrokeId > 0L) {
                inkStore.ensureStrokeIdFloor(maxStrokeId + 1L)
            }
        }
    }

    private fun scheduleAutoSave() {
        if (currentDocumentKey == null) return
        binding.tvSaveStatus.text = getString(R.string.save_status_saving)
        autoSaveJob?.cancel()
        autoSaveJob = lifecycleScope.launch {
            delay(AUTO_SAVE_DEBOUNCE_MS)
            flushDirtyPagesInternal()
        }
    }

    private suspend fun flushDirtyPagesInternal() {
        val docKey = currentDocumentKey ?: return
        val tasks = sidecarRepository.snapshotDirtyTasks(inkStore)
        if (tasks.isEmpty()) {
            if (!isFinishing && !isDestroyed && currentDocumentKey == docKey) {
                binding.tvSaveStatus.text = getString(R.string.save_status_saved)
            }
            return
        }

        val (result, savedRevisions) = withContext(Dispatchers.IO) {
            sidecarRepository.persistTasks(docKey, tasks)
        }

        if (currentDocumentKey != docKey) return
        for ((pageIdx, rev) in savedRevisions) {
            inkStore.getPageOrNull(pageIdx)?.markSaved(rev)
        }
        savedPagesOnDisk.addAll(result.savedPages)
        savedPagesOnDisk.removeAll(result.deletedPages)

        val pageIdxSnapshot = currentPageIndex
        val totalSnapshot = totalPages
        val annotatedSnapshot = savedPagesOnDisk.size
        withContext(Dispatchers.IO) {
            libraryRepository.updateReadingProgress(
                documentKey = docKey,
                lastPageIndex = pageIdxSnapshot,
                pageCount = totalSnapshot,
                annotatedPageCount = annotatedSnapshot,
                touchedInk = true
            )
        }

        if (!isFinishing && !isDestroyed) {
            binding.tvSaveStatus.text = getString(
                if (result.hasFailures) R.string.save_status_error else R.string.save_status_saved
            )
        }
    }

    private fun flushDirtyPagesOnPause() {
        autoSaveJob?.cancel()
        val docKey = currentDocumentKey ?: return
        val tasks = sidecarRepository.snapshotDirtyTasks(inkStore)
        val pageIdxSnapshot = currentPageIndex
        val totalSnapshot = totalPages
        val touchedInk = hasModifiedInkInSession || tasks.isNotEmpty()
        val repo = sidecarRepository
        val libRepo = libraryRepository

        lifecycleScope.launch(NonCancellable) {
            val (result, savedRevisions, annotatedCount) = withContext(Dispatchers.IO) {
                val (res, revs) = if (tasks.isNotEmpty()) {
                    repo.persistTasks(docKey, tasks)
                } else {
                    com.cpdf.app.storage.SaveBatchResult(emptySet(), emptySet(), emptySet()) to emptyMap()
                }
                val count = repo.getAnnotatedPageCount(docKey)
                libRepo.updateReadingProgress(
                    documentKey = docKey,
                    lastPageIndex = pageIdxSnapshot,
                    pageCount = totalSnapshot,
                    annotatedPageCount = count,
                    touchedInk = touchedInk
                )
                Triple(res, revs, count)
            }
            if (!isDestroyed && currentDocumentKey == docKey) {
                for ((pageIdx, rev) in savedRevisions) {
                    inkStore.getPageOrNull(pageIdx)?.markSaved(rev)
                }
                savedPagesOnDisk.addAll(result.savedPages)
                savedPagesOnDisk.removeAll(result.deletedPages)
                if (tasks.isNotEmpty()) {
                    binding.tvSaveStatus.text = getString(
                        if (result.hasFailures) R.string.save_status_error else R.string.save_status_saved
                    )
                } else if (annotatedCount > 0) {
                    binding.tvSaveStatus.text = getString(R.string.save_status_saved)
                }
            }
        }
    }

    private fun showExportDialog() {
        val session = documentSession ?: return
        if (totalPages <= 0) return

        val dp = resources.displayMetrics.density
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padH = (24 * dp).roundToInt()
            val padV = (12 * dp).roundToInt()
            setPadding(padH, padV, padH, (4 * dp).roundToInt())
        }

        val radioGroup = RadioGroup(this)
        val rbAll = RadioButton(this).apply {
            id = View.generateViewId()
            text = getString(R.string.export_range_all, totalPages)
        }
        val rbCurrent = RadioButton(this).apply {
            id = View.generateViewId()
            text = getString(R.string.export_range_current, currentPageIndex + 1)
        }
        val rbCustom = RadioButton(this).apply {
            id = View.generateViewId()
            text = getString(R.string.export_range_custom)
        }
        radioGroup.addView(rbAll)
        if (totalPages > 1) {
            radioGroup.addView(rbCurrent)
            radioGroup.addView(rbCustom)
        }
        radioGroup.check(rbAll.id)
        container.addView(radioGroup)

        val customRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            setPadding(0, (8 * dp).roundToInt(), 0, 0)
        }
        val etStart = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.export_range_start_hint)
            setText("1")
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val etEnd = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.export_range_end_hint)
            setText(totalPages.toString())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (12 * dp).roundToInt()
            }
        }
        customRow.addView(etStart)
        customRow.addView(etEnd)
        container.addView(customRow)

        radioGroup.setOnCheckedChangeListener { _, checkedId ->
            customRow.visibility = if (checkedId == rbCustom.id) View.VISIBLE else View.GONE
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.export_dialog_title)
            .setView(container)
            .setPositiveButton(R.string.export_confirm_button) { _, _ ->
                val range = when (radioGroup.checkedRadioButtonId) {
                    rbCurrent.id -> ExportPageRange.create(
                        currentPageIndex + 1,
                        currentPageIndex + 1,
                        totalPages
                    )
                    rbCustom.id -> {
                        val s = etStart.text?.toString()?.trim()?.toIntOrNull() ?: -1
                        val e = etEnd.text?.toString()?.trim()?.toIntOrNull() ?: -1
                        ExportPageRange.create(s, e, totalPages)
                    }
                    else -> ExportPageRange.create(1, totalPages, totalPages)
                }

                if (range == null) {
                    Toast.makeText(
                        this,
                        getString(R.string.export_invalid_range, totalPages),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    pendingExportRange = range
                    val suggestedName = PdfVectorExporter.buildSuggestedFileName(session.displayName)
                    createExportDocumentLauncher.launch(suggestedName)
                }
            }
            .setNegativeButton(R.string.editor_cancel, null)
            .show()
    }

    private fun startPdfExport(destinationUri: Uri, range: ExportPageRange) {
        val session = documentSession ?: return
        val docKey = currentDocumentKey ?: return

        val inMemoryPages = HashMap<Int, List<InkStroke>>()
        for (pageIdx in inkStore.getAllocatedPageIndices()) {
            val layer = inkStore.getPageOrNull(pageIdx) ?: continue
            inMemoryPages[pageIdx] = ArrayList(layer.getStrokes())
        }

        val dp = resources.displayMetrics.density
        val padH = (24 * dp).roundToInt()
        val padV = (16 * dp).roundToInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, (8 * dp).roundToInt())
        }
        val statusText = TextView(this).apply {
            text = getString(R.string.export_progress_preparing)
            textSize = 14f
        }
        val progressBar = LinearProgressIndicator(this).apply {
            isIndeterminate = false
            max = range.pageCount
            progress = 0
            setPadding(0, (14 * dp).roundToInt(), 0, 0)
        }
        container.addView(statusText)
        container.addView(progressBar)

        val progressDialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.export_progress_title)
            .setView(container)
            .setCancelable(false)
            .setNegativeButton(R.string.editor_cancel) { _, _ ->
                exportJob?.cancel()
            }
            .show()

        exportJob?.cancel()
        exportJob = lifecycleScope.launch {
            try {
                flushDirtyPagesInternal()
                val result = PdfVectorExporter.exportToUri(
                    context = applicationContext,
                    session = session,
                    documentKey = docKey,
                    inMemoryPages = inMemoryPages,
                    sidecarRepo = sidecarRepository,
                    destinationUri = destinationUri,
                    pageRange = range,
                    onProgress = { completed, total ->
                        progressBar.progress = completed
                        statusText.text = getString(
                            R.string.export_progress_page_format,
                            completed,
                            total
                        )
                    }
                )
                progressDialog.dismiss()
                Toast.makeText(
                    this@EditorActivity,
                    getString(R.string.export_success_format, result.exportedPages),
                    Toast.LENGTH_LONG
                ).show()
            } catch (_: CancellationException) {
                progressDialog.dismiss()
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching {
                        DocumentsContract.deleteDocument(contentResolver, destinationUri)
                    }
                }
                Toast.makeText(
                    this@EditorActivity,
                    R.string.export_cancelled,
                    Toast.LENGTH_SHORT
                ).show()
            } catch (_: Throwable) {
                progressDialog.dismiss()
                Toast.makeText(
                    this@EditorActivity,
                    R.string.export_failed,
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun showLoading() {
        if (isFullscreen) {
            setFullscreen(false)
        }
        binding.loadingContainer.visibility = View.VISIBLE
        binding.errorContainer.visibility = View.GONE
        binding.tvSaveStatus.visibility = View.GONE
        binding.fastPageScrubber.visibility = View.GONE
        binding.fastPageScrubber.hideImmediately()
        binding.btnExitFullscreen.visibility = View.GONE
        binding.cardModeIndicator.visibility = View.GONE
        binding.cardLassoActions.visibility = View.GONE
        binding.favoritePensBar.visibility = View.GONE
        binding.bottomControls.visibility = View.GONE
    }

    private fun showError(message: String) {
        if (isFullscreen) {
            setFullscreen(false)
        }
        binding.loadingContainer.visibility = View.GONE
        binding.pdfCanvasView.visibility = View.GONE
        binding.tvSaveStatus.visibility = View.GONE
        binding.fastPageScrubber.visibility = View.GONE
        binding.fastPageScrubber.hideImmediately()
        binding.btnExitFullscreen.visibility = View.GONE
        binding.cardModeIndicator.visibility = View.GONE
        binding.cardLassoActions.visibility = View.GONE
        binding.favoritePensBar.visibility = View.GONE
        binding.bottomControls.visibility = View.GONE
        binding.errorContainer.visibility = View.VISIBLE
        binding.tvErrorMessage.text = message
    }

    private fun showGestureSettingsDialog() {
        val dp = resources.displayMetrics.density
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padH = (24 * dp).roundToInt()
            val padV = (16 * dp).roundToInt()
            setPadding(padH, padV, padH, (8 * dp).roundToInt())
        }

        val titleLabel = TextView(this).apply {
            text = getString(R.string.gesture_settings_grace_label)
            textSize = 15f
        }
        val descLabel = TextView(this).apply {
            text = getString(R.string.gesture_settings_grace_desc)
            textSize = 13f
            alpha = 0.78f
            setPadding(0, (4 * dp).roundToInt(), 0, (8 * dp).roundToInt())
        }
        val valueLabel = TextView(this).apply {
            textSize = 14f
            text = formatGraceValue(gestureConfig.drawGraceWindowMs)
        }

        val initialGrace = ((gestureConfig.drawGraceWindowMs.coerceIn(0L, 2500L) / 100f)
            .roundToInt() * 100f)
            .coerceIn(0f, 2500f)
        val slider = Slider(this).apply {
            valueFrom = 0f
            valueTo = 2500f
            stepSize = 100f
            value = initialGrace
            labelBehavior = LabelFormatter.LABEL_GONE
            addOnChangeListener { _, v, _ ->
                valueLabel.text = formatGraceValue(v.roundToLong())
            }
        }

        val stylusSwitch = MaterialSwitch(this).apply {
            text = getString(R.string.gesture_settings_stylus_direct)
            isChecked = gestureConfig.stylusDirectWrite
            setPadding(0, (12 * dp).roundToInt(), 0, 0)
        }

        container.addView(titleLabel)
        container.addView(descLabel)
        container.addView(valueLabel)
        container.addView(slider)
        container.addView(stylusSwitch)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.gesture_settings_title)
            .setView(container)
            .setNeutralButton(R.string.gesture_guide_open_button) { _, _ ->
                openGestureGuideDialog()
            }
            .setPositiveButton(R.string.gesture_settings_save) { _, _ ->
                val newGraceMs = slider.value.roundToLong().coerceIn(0L, 5000L)
                val updated = gestureConfig.copy(
                    drawGraceWindowMs = newGraceMs,
                    stylusDirectWrite = stylusSwitch.isChecked
                )
                gestureConfig = updated
                saveGestureConfig(updated)
                binding.pdfCanvasView.updateGestureConfig(updated)
            }
            .setNegativeButton(R.string.editor_cancel, null)
            .show()
    }

    private fun openGestureGuideDialog() {
        GestureGuideDialog.show(this) { updatedConfig, updatedEraserMode ->
            gestureConfig = updatedConfig
            activeEraserMode = updatedEraserMode
            binding.pdfCanvasView.updateGestureConfig(updatedConfig)
            binding.pdfCanvasView.activeEraserMode = updatedEraserMode
            binding.favoritePensBar.setState(favoritePresets, selectedPenIndex, activeEraserMode)
        }
    }

    private fun formatGraceValue(ms: Long): String {
        return if (ms <= 0L) {
            getString(R.string.gesture_settings_grace_off)
        } else {
            getString(R.string.gesture_settings_grace_seconds, ms / 1000f)
        }
    }

    private fun loadAndApplyPreferences() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val graceMs = prefs.getLong(KEY_DRAW_GRACE_MS, 800L).coerceIn(0L, 5000L)
        val stylusDirect = prefs.getBoolean(KEY_STYLUS_DIRECT, true)
        gestureConfig = GestureConfig(
            drawGraceWindowMs = graceMs,
            stylusDirectWrite = stylusDirect
        )

        favoritePresets = PenPresets.decode(prefs.getString(KEY_FAVORITE_PRESETS, null))
        selectedPenIndex = prefs.getInt(KEY_SELECTED_PEN_INDEX, 0)
            .coerceIn(0, favoritePresets.lastIndex)
        activeEraserMode = runCatching {
            EraserMode.valueOf(
                prefs.getString(KEY_ERASER_MODE, EraserMode.STROKE.name) ?: EraserMode.STROKE.name
            )
        }.getOrDefault(EraserMode.STROKE)
        eraserRadiusPt = prefs.getFloat(KEY_ERASER_RADIUS_PT, PdfCanvasView.DEFAULT_ERASER_RADIUS_PT)
            .coerceIn(6f, 32f)
        val barCollapsed = prefs.getBoolean(KEY_PEN_BAR_COLLAPSED, false)
        readingFilterMode = ReadingFilterMode.fromKey(prefs.getString(KEY_READING_FILTER, null))
        fitToWidthLocked = prefs.getBoolean(KEY_WIDTH_LOCK, false)

        binding.pdfCanvasView.updateGestureConfig(gestureConfig)
        binding.pdfCanvasView.applyPenPreset(favoritePresets[selectedPenIndex])
        binding.pdfCanvasView.activeEraserMode = activeEraserMode
        binding.pdfCanvasView.eraserRadiusPt = eraserRadiusPt
        binding.pdfCanvasView.readingFilterMode = readingFilterMode
        binding.pdfCanvasView.fitToWidthLocked = fitToWidthLocked

        binding.favoritePensBar.setState(favoritePresets, selectedPenIndex, activeEraserMode)
        binding.favoritePensBar.setCollapsed(barCollapsed)
        updateReadingFilterUi()
        updateWidthLockUi()
    }

    private fun saveGestureConfig(config: GestureConfig) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putLong(KEY_DRAW_GRACE_MS, config.drawGraceWindowMs)
            .putBoolean(KEY_STYLUS_DIRECT, config.stylusDirectWrite)
            .apply()
    }

    private fun saveToolPreferences() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString(KEY_FAVORITE_PRESETS, PenPresets.encode(favoritePresets))
            .putInt(KEY_SELECTED_PEN_INDEX, selectedPenIndex)
            .putString(KEY_ERASER_MODE, activeEraserMode.name)
            .putFloat(KEY_ERASER_RADIUS_PT, eraserRadiusPt)
            .apply()
    }

    private fun toggleWidthLock() {
        fitToWidthLocked = !fitToWidthLocked
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_WIDTH_LOCK, fitToWidthLocked)
            .apply()
        binding.pdfCanvasView.fitToWidthLocked = fitToWidthLocked
        updateWidthLockUi()
        showTransientPillNotice(
            message = getString(
                if (fitToWidthLocked) R.string.editor_width_lock_on else R.string.editor_width_lock_off
            ),
            bgRes = if (fitToWidthLocked) R.color.cpdf_mode_draw_bg else R.color.cpdf_mode_scroll_bg,
            textRes = if (fitToWidthLocked) R.color.cpdf_mode_draw_text else R.color.cpdf_mode_scroll_text,
            durationMs = SHAPE_NOTICE_DURATION_MS
        )
    }

    private fun updateWidthLockUi() {
        binding.btnWidthLock.setImageResource(
            if (fitToWidthLocked) R.drawable.ic_width_lock else R.drawable.ic_width_unlock
        )
        val tintColor = if (fitToWidthLocked) {
            ContextCompat.getColor(this, R.color.cpdf_primary)
        } else {
            resolveAttrColor(android.R.attr.textColorPrimary)
        }
        binding.btnWidthLock.setColorFilter(tintColor)
    }

    private fun showReadingFilterMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            val checkPrefix = { mode: ReadingFilterMode ->
                if (readingFilterMode == mode) "✓ " else ""
            }
            menu.add(
                0,
                MENU_FILTER_NORMAL,
                0,
                checkPrefix(ReadingFilterMode.NORMAL) + getString(R.string.editor_filter_normal)
            )
            menu.add(
                0,
                MENU_FILTER_NIGHT,
                1,
                checkPrefix(ReadingFilterMode.NIGHT) + getString(R.string.editor_filter_night)
            )
            menu.add(
                0,
                MENU_FILTER_SEPIA,
                2,
                checkPrefix(ReadingFilterMode.SEPIA) + getString(R.string.editor_filter_sepia)
            )
            setOnMenuItemClickListener { item ->
                val chosen = when (item.itemId) {
                    MENU_FILTER_NIGHT -> ReadingFilterMode.NIGHT
                    MENU_FILTER_SEPIA -> ReadingFilterMode.SEPIA
                    else -> ReadingFilterMode.NORMAL
                }
                if (chosen != readingFilterMode) {
                    readingFilterMode = chosen
                    getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                        .edit()
                        .putString(KEY_READING_FILTER, chosen.key)
                        .apply()
                    binding.pdfCanvasView.readingFilterMode = chosen
                    updateReadingFilterUi()
                }
                true
            }
            show()
        }
    }

    private fun updateReadingFilterUi() {
        val tintColor = if (readingFilterMode != ReadingFilterMode.NORMAL) {
            ContextCompat.getColor(this, R.color.cpdf_primary)
        } else {
            resolveAttrColor(android.R.attr.textColorPrimary)
        }
        binding.btnReadingFilter.setColorFilter(tintColor)
    }

    private fun showMoreOptionsMenu(anchor: View) {
        val session = documentSession
        val isNotePage = session != null && session.isVirtualNotePage(currentPageIndex)
        PopupMenu(this, anchor).apply {
            if (session != null && totalPages > 0) {
                menu.add(0, MENU_MORE_PAGE_GRID, 0, R.string.editor_menu_page_grid)
                menu.add(0, MENU_MORE_INSERT_NOTE, 1, R.string.editor_menu_insert_note_page)
            }
            if (isNotePage) {
                menu.add(0, MENU_MORE_DELETE_NOTE, 2, R.string.editor_menu_delete_note_page)
            }
            if (totalPages > 1) {
                menu.add(0, MENU_MORE_GOTO, 3, R.string.editor_menu_go_to_page)
            }
            if (session != null) {
                menu.add(0, MENU_MORE_EXPORT, 4, R.string.editor_menu_export_pdf)
            }
            menu.add(0, MENU_MORE_GESTURE_SETTINGS, 5, R.string.editor_menu_gesture_settings)
            menu.add(0, MENU_MORE_GESTURE_GUIDE, 6, R.string.editor_menu_gesture_guide)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    MENU_MORE_PAGE_GRID -> {
                        openPageNavigatorSheet()
                        true
                    }
                    MENU_MORE_INSERT_NOTE -> {
                        showInsertNotePageDialog(currentPageIndex)
                        true
                    }
                    MENU_MORE_DELETE_NOTE -> {
                        confirmDeleteVirtualNotePage(currentPageIndex)
                        true
                    }
                    MENU_MORE_GOTO -> {
                        showGoToPageDialog()
                        true
                    }
                    MENU_MORE_EXPORT -> {
                        showExportDialog()
                        true
                    }
                    MENU_MORE_GESTURE_SETTINGS -> {
                        showGestureSettingsDialog()
                        true
                    }
                    MENU_MORE_GESTURE_GUIDE -> {
                        openGestureGuideDialog()
                        true
                    }
                    else -> false
                }
            }
            show()
        }
    }

    private fun openPageNavigatorSheet() {
        val session = documentSession ?: return
        if (totalPages <= 0) return

        val effectiveAnnotatedStorageIds = PageNavigatorFilterMath.resolveEffectiveAnnotatedPages(
            savedOnDisk = savedPagesOnDisk,
            inMemoryStrokeCounts = buildInMemoryStrokeCounts()
        )
        val annotatedDisplayPages = HashSet<Int>(effectiveAnnotatedStorageIds.size)
        for (storageId in effectiveAnnotatedStorageIds) {
            val displayIdx = session.displayIndexForStorageId(storageId)
            if (displayIdx in 0 until totalPages) {
                annotatedDisplayPages.add(displayIdx)
            }
        }

        PageNavigatorSheet(
            context = this,
            session = session,
            tileCache = tileCache,
            currentPageIndex = currentPageIndex.coerceIn(0, totalPages - 1),
            initialBookmarks = getBookmarkedDisplayIndices(),
            annotatedPages = annotatedDisplayPages,
            readingFilterMode = readingFilterMode,
            callbacks = object : PageNavigatorSheet.Callbacks {
                override fun onPageSelected(pageIndex: Int) {
                    binding.pdfCanvasView.scrollToPage(pageIndex)
                }

                override fun onBookmarkToggled(pageIndex: Int): Set<Int> {
                    return toggleBookmarkForPage(pageIndex, showNotice = false)
                }

                override fun onGoToPageRequested() {
                    showGoToPageDialog()
                }

                override fun onInsertNoteRequested() {
                    showInsertNotePageDialog(currentPageIndex)
                }

                override fun onDeleteNoteRequested(pageIndex: Int) {
                    confirmDeleteVirtualNotePage(pageIndex)
                }
            }
        ).show()
    }

    private fun showInsertNotePageDialog(referenceDisplayIndex: Int) {
        val session = documentSession ?: return
        val docKey = currentDocumentKey ?: return
        if (totalPages <= 0) return

        val refDisplay = referenceDisplayIndex.coerceIn(0, totalPages - 1)
        val dp = resources.displayMetrics.density
        val padH = (24 * dp).roundToInt()
        val padV = (12 * dp).roundToInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, (4 * dp).roundToInt())
        }

        val posLabel = TextView(this).apply {
            setText(R.string.note_insert_position_label)
            textSize = 13f
            alpha = 0.78f
            setPadding(0, 0, 0, (4 * dp).roundToInt())
        }
        val posGroup = RadioGroup(this)
        val rbAfter = RadioButton(this).apply {
            id = View.generateViewId()
            text = getString(R.string.note_insert_after_current, refDisplay + 1)
        }
        val rbBefore = RadioButton(this).apply {
            id = View.generateViewId()
            text = getString(R.string.note_insert_before_current, refDisplay + 1)
        }
        posGroup.addView(rbAfter)
        posGroup.addView(rbBefore)
        posGroup.check(rbAfter.id)

        val tmplLabel = TextView(this).apply {
            setText(R.string.note_insert_template_label)
            textSize = 13f
            alpha = 0.78f
            setPadding(0, (12 * dp).roundToInt(), 0, (4 * dp).roundToInt())
        }
        val tmplGroup = RadioGroup(this)
        val rbLined = RadioButton(this).apply {
            id = View.generateViewId()
            setText(R.string.note_template_lined)
        }
        val rbGrid = RadioButton(this).apply {
            id = View.generateViewId()
            setText(R.string.note_template_grid)
        }
        val rbDots = RadioButton(this).apply {
            id = View.generateViewId()
            setText(R.string.note_template_dots)
        }
        val rbBlank = RadioButton(this).apply {
            id = View.generateViewId()
            setText(R.string.note_template_blank)
        }
        tmplGroup.addView(rbLined)
        tmplGroup.addView(rbGrid)
        tmplGroup.addView(rbDots)
        tmplGroup.addView(rbBlank)
        tmplGroup.check(rbLined.id)

        container.addView(posLabel)
        container.addView(posGroup)
        container.addView(tmplLabel)
        container.addView(tmplGroup)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.note_insert_dialog_title)
            .setView(container)
            .setPositiveButton(R.string.note_insert_confirm) { _, _ ->
                val position = if (posGroup.checkedRadioButtonId == rbBefore.id) {
                    NoteInsertPosition.BEFORE
                } else {
                    NoteInsertPosition.AFTER
                }
                val template = when (tmplGroup.checkedRadioButtonId) {
                    rbGrid.id -> NotePageTemplate.GRID
                    rbDots.id -> NotePageTemplate.DOTS
                    rbBlank.id -> NotePageTemplate.BLANK
                    else -> NotePageTemplate.LINED
                }
                val insertResult = session.insertVirtualNotePage(
                    referenceDisplayIndex = refDisplay,
                    position = position,
                    template = template
                )
                hasModifiedInkInSession = true
                totalPages = session.pageCount
                val insertedIdx = insertResult.insertedDisplayIndex
                currentPageIndex = insertedIdx
                val totalSnapshot = totalPages
                if (totalPages > 1 && !isFullscreen) {
                    binding.fastPageScrubber.visibility = View.VISIBLE
                }
                binding.pdfCanvasView.refreshDocumentLayout(insertedIdx)
                updateCurrentPageBookmarkUi()

                lifecycleScope.launch(NonCancellable) {
                    withContext(Dispatchers.IO) {
                        sidecarRepository.saveNoteManifest(docKey, insertResult.manifest)
                        val annotatedCount = sidecarRepository.getAnnotatedPageCount(docKey)
                        libraryRepository.updateReadingProgress(
                            documentKey = docKey,
                            lastPageIndex = insertedIdx,
                            pageCount = totalSnapshot,
                            annotatedPageCount = annotatedCount,
                            touchedInk = true
                        )
                    }
                }

                showTransientPillNotice(
                    message = getString(R.string.note_insert_notice_format, insertedIdx + 1, totalPages),
                    bgRes = R.color.cpdf_mode_draw_bg,
                    textRes = R.color.cpdf_mode_draw_text,
                    durationMs = SHAPE_NOTICE_DURATION_MS
                )
            }
            .setNegativeButton(R.string.editor_cancel, null)
            .show()
    }

    private fun confirmDeleteVirtualNotePage(displayIndex: Int) {
        val session = documentSession ?: return
        val docKey = currentDocumentKey ?: return
        if (!session.isVirtualNotePage(displayIndex)) return

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.note_delete_dialog_title)
            .setMessage(R.string.note_delete_dialog_message)
            .setPositiveButton(R.string.note_delete_confirm) { _, _ ->
                val removedResult = session.removeVirtualNotePage(displayIndex) ?: return@setPositiveButton
                val removedStorageId = removedResult.removedRecord.storagePageId
                inkStore.removePage(removedStorageId)
                commandStack.clearPage(removedStorageId)
                savedPagesOnDisk.remove(removedStorageId)
                loadedOrLoadingPages.remove(removedStorageId)
                val bookmarksChanged = bookmarkedPages.remove(removedStorageId)
                val bookmarksSnapshot = LinkedHashSet(bookmarkedPages)

                hasModifiedInkInSession = true
                totalPages = session.pageCount
                val targetAfterDelete = displayIndex.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                currentPageIndex = targetAfterDelete
                val totalSnapshot = totalPages

                if (totalPages <= 1) {
                    binding.fastPageScrubber.visibility = View.GONE
                    binding.fastPageScrubber.hideImmediately()
                }
                binding.pdfCanvasView.refreshDocumentLayout(targetAfterDelete)
                updateCurrentPageBookmarkUi()

                lifecycleScope.launch(NonCancellable) {
                    withContext(Dispatchers.IO) {
                        sidecarRepository.saveNoteManifest(docKey, removedResult.manifest)
                        sidecarRepository.savePage(docKey, removedStorageId, emptyList())
                        if (bookmarksChanged) {
                            sidecarRepository.saveBookmarks(docKey, bookmarksSnapshot)
                        }
                        val annotatedCount = sidecarRepository.getAnnotatedPageCount(docKey)
                        libraryRepository.updateReadingProgress(
                            documentKey = docKey,
                            lastPageIndex = targetAfterDelete,
                            pageCount = totalSnapshot,
                            annotatedPageCount = annotatedCount,
                            touchedInk = true
                        )
                    }
                }

                showTransientPillNotice(
                    message = getString(R.string.note_delete_notice),
                    bgRes = R.color.cpdf_mode_erase_bg,
                    textRes = R.color.cpdf_mode_erase_text,
                    durationMs = SHAPE_NOTICE_DURATION_MS
                )
            }
            .setNegativeButton(R.string.editor_cancel, null)
            .show()
    }

    private fun getBookmarkedDisplayIndices(): Set<Int> {
        val session = documentSession ?: return emptySet()
        val out = LinkedHashSet<Int>(bookmarkedPages.size)
        for (storageId in bookmarkedPages) {
            val displayIdx = session.displayIndexForStorageId(storageId)
            if (displayIdx in 0 until totalPages) {
                out.add(displayIdx)
            }
        }
        return out
    }

    private fun toggleBookmarkForPage(pageIndex: Int, showNotice: Boolean): Set<Int> {
        val session = documentSession ?: return emptySet()
        if (pageIndex !in 0 until totalPages) return getBookmarkedDisplayIndices()
        val docKey = currentDocumentKey ?: return getBookmarkedDisplayIndices()
        val storageId = session.storagePageIdFor(pageIndex)

        val added = if (!bookmarkedPages.add(storageId)) {
            bookmarkedPages.remove(storageId)
            false
        } else {
            true
        }
        updateCurrentPageBookmarkUi()

        val snapshot = LinkedHashSet(bookmarkedPages)
        lifecycleScope.launch(NonCancellable) {
            withContext(Dispatchers.IO) {
                sidecarRepository.saveBookmarks(docKey, snapshot)
            }
        }

        if (showNotice) {
            showTransientPillNotice(
                message = getString(
                    if (added) R.string.editor_bookmark_added else R.string.editor_bookmark_removed,
                    pageIndex + 1
                ),
                bgRes = if (added) R.color.cpdf_mode_draw_bg else R.color.cpdf_mode_scroll_bg,
                textRes = if (added) R.color.cpdf_mode_draw_text else R.color.cpdf_mode_scroll_text,
                durationMs = SHAPE_NOTICE_DURATION_MS
            )
        }
        return getBookmarkedDisplayIndices()
    }

    private fun updateCurrentPageBookmarkUi() {
        val storageId = documentSession?.storagePageIdFor(currentPageIndex) ?: currentPageIndex
        val isBookmarked = storageId in bookmarkedPages
        binding.ivBookmarkQuick.setImageResource(
            if (isBookmarked) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark_outline
        )
        val tint = if (isBookmarked) {
            0xFFFBBF24.toInt()
        } else {
            ContextCompat.getColor(this, R.color.cpdf_pill_text)
        }
        binding.ivBookmarkQuick.setColorFilter(tint)
    }

    private fun buildInMemoryStrokeCounts(): Map<Int, Int> {
        val allocated = inkStore.getAllocatedPageIndices()
        if (allocated.isEmpty()) return emptyMap()
        val counts = HashMap<Int, Int>(allocated.size)
        for (idx in allocated) {
            val layer = inkStore.getPageOrNull(idx) ?: continue
            counts[idx] = layer.strokeCount
        }
        return counts
    }

    private fun setFullscreen(enabled: Boolean) {
        isFullscreen = enabled
        fullscreenBackCallback.isEnabled = enabled

        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (enabled) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            binding.editorRoot.setPadding(0, 0, 0, 0)
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
            binding.editorRoot.setPadding(
                lastSystemBarsInsets.left,
                lastSystemBarsInsets.top,
                lastSystemBarsInsets.right,
                lastSystemBarsInsets.bottom
            )
        }
        applyEditorChromeVisibility()
    }

    private fun applyEditorChromeVisibility() {
        val hasDoc = documentSession != null
        if (!hasDoc) {
            binding.topBar.visibility = View.VISIBLE
            binding.btnExitFullscreen.visibility = View.GONE
            binding.cardModeIndicator.visibility = View.GONE
            binding.cardLassoActions.visibility = View.GONE
            binding.favoritePensBar.visibility = View.GONE
            binding.bottomControls.visibility = View.GONE
            binding.fastPageScrubber.visibility = View.GONE
            return
        }

        val chromeVis = if (isFullscreen) View.GONE else View.VISIBLE
        binding.topBar.visibility = chromeVis
        binding.favoritePensBar.visibility = chromeVis
        binding.bottomControls.visibility = chromeVis
        binding.btnExitFullscreen.visibility = if (isFullscreen) View.VISIBLE else View.GONE
        binding.fastPageScrubber.visibility = if (totalPages > 1) View.VISIBLE else View.GONE
        binding.cardModeIndicator.visibility = if (isFullscreen && !showingTransientNotice &&
            lastModeAction == GestureAction.IDLE
        ) {
            View.GONE
        } else {
            View.VISIBLE
        }
        updateLassoActionBarUi()
    }

    private fun updateLassoActionBarUi() {
        val shouldShow = documentSession != null &&
            !isFullscreen &&
            lassoActive &&
            (lassoSelectedCount > 0 || lassoHasClipboard)
        if (!shouldShow) {
            binding.cardLassoActions.visibility = View.GONE
            return
        }

        binding.cardLassoActions.visibility = View.VISIBLE
        val hasSelection = lassoSelectedCount > 0
        binding.btnLassoColor.visibility = if (hasSelection) View.VISIBLE else View.GONE
        binding.btnLassoWidth.visibility = if (hasSelection) View.VISIBLE else View.GONE
        binding.btnLassoCopy.visibility = if (hasSelection) View.VISIBLE else View.GONE
        binding.btnLassoDelete.visibility = if (hasSelection) View.VISIBLE else View.GONE
        binding.btnLassoPaste.visibility = if (lassoHasClipboard) View.VISIBLE else View.GONE
        binding.btnLassoDone.visibility = View.VISIBLE
    }

    private fun showLassoColorDialog() {
        if (lassoSelectedCount <= 0) return
        val dp = resources.displayMetrics.density
        val colors = PenPresets.PALETTE_COLORS
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((20 * dp).roundToInt(), (16 * dp).roundToInt(), (20 * dp).roundToInt(), (16 * dp).roundToInt())
        }
        val sizePx = (40 * dp).roundToInt()
        val gapPx = (10 * dp).roundToInt()

        lateinit var dialog: androidx.appcompat.app.AlertDialog
        for (i in colors.indices) {
            val col = colors[i]
            val swatch = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    if (i < colors.lastIndex) marginEnd = gapPx
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(col)
                    setStroke((1.5f * dp).roundToInt(), 0x33000000)
                }
                setOnClickListener {
                    binding.pdfCanvasView.recolorLassoSelection(col)
                    dialog.dismiss()
                }
            }
            row.addView(swatch)
        }

        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }

        dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.lasso_color_dialog_title)
            .setView(scroll)
            .setNegativeButton(R.string.editor_cancel, null)
            .show()
    }

    private fun showLassoWidthDialog() {
        if (lassoSelectedCount <= 0) return
        val dp = resources.displayMetrics.density
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padH = (24 * dp).roundToInt()
            val padV = (16 * dp).roundToInt()
            setPadding(padH, padV, padH, (8 * dp).roundToInt())
        }
        var currentWidthPt = favoritePresets.getOrNull(selectedPenIndex)?.widthPt?.coerceIn(1f, 24f) ?: 2.5f
        val valueLabel = TextView(this).apply {
            textSize = 15f
            text = getString(R.string.pen_settings_width_format, currentWidthPt)
        }
        val slider = Slider(this).apply {
            valueFrom = 1.0f
            valueTo = 24.0f
            stepSize = 0.5f
            value = ((currentWidthPt * 2f).roundToInt() / 2f).coerceIn(1.0f, 24.0f)
            labelBehavior = LabelFormatter.LABEL_GONE
            addOnChangeListener { _, v, _ ->
                currentWidthPt = v
                valueLabel.text = getString(R.string.pen_settings_width_format, v)
            }
        }
        container.addView(valueLabel)
        container.addView(slider)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.lasso_width_dialog_title)
            .setView(container)
            .setPositiveButton(R.string.lasso_apply_button) { _, _ ->
                binding.pdfCanvasView.restyleLassoSelectionWidth(currentWidthPt)
            }
            .setNegativeButton(R.string.editor_cancel, null)
            .show()
    }

    private fun resolveAttrColor(attrRes: Int): Int {
        val typedValue = TypedValue()
        return if (theme.resolveAttribute(attrRes, typedValue, true)) {
            if (typedValue.resourceId != 0) {
                getColor(typedValue.resourceId)
            } else {
                typedValue.data
            }
        } else {
            0xFF0F172A.toInt()
        }
    }

    private fun showGoToPageDialog() {
        if (totalPages <= 1) return
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.editor_go_to_page_hint, totalPages)
            setText((currentPageIndex + 1).toString())
            selectAll()
        }
        val container = FrameLayout(this).apply {
            val padH = (24 * resources.displayMetrics.density).roundToInt()
            val padV = (8 * resources.displayMetrics.density).roundToInt()
            setPadding(padH, padV, padH, 0)
            addView(input)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.editor_go_to_page_title)
            .setView(container)
            .setPositiveButton(R.string.editor_go_to_page_confirm) { _, _ ->
                val pageNumber = input.text?.toString()?.trim()?.toIntOrNull()
                if (pageNumber == null || pageNumber !in 1..totalPages) {
                    Toast.makeText(
                        this,
                        getString(R.string.editor_invalid_page_range, totalPages),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    binding.pdfCanvasView.scrollToPage(pageNumber - 1)
                }
            }
            .setNegativeButton(R.string.editor_cancel, null)
            .show()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        tileCache?.trimMemory(level)
    }

    private fun releaseDocumentResources() {
        binding.tvModeIndicator.removeCallbacks(restoreModeRunnable)
        showingTransientNotice = false
        autoSaveJob?.cancel()
        exportJob?.cancel()

        val docKey = currentDocumentKey
        if (docKey != null && totalPages > 0) {
            val dirtyTasks = sidecarRepository.snapshotDirtyTasks(inkStore)
            val pageIdxSnapshot = currentPageIndex
            val totalSnapshot = totalPages
            val touchedInk = hasModifiedInkInSession || dirtyTasks.isNotEmpty()
            val repo = sidecarRepository
            val libRepo = libraryRepository
            flushScope.launch {
                if (dirtyTasks.isNotEmpty()) {
                    repo.persistTasks(docKey, dirtyTasks)
                }
                val annotatedCount = repo.getAnnotatedPageCount(docKey)
                libRepo.updateReadingProgress(
                    documentKey = docKey,
                    lastPageIndex = pageIdxSnapshot,
                    pageCount = totalSnapshot,
                    annotatedPageCount = annotatedCount,
                    touchedInk = touchedInk
                )
            }
        }
        currentDocumentKey = null
        hasModifiedInkInSession = false
        bookmarkedPages.clear()
        savedPagesOnDisk.clear()
        loadedOrLoadingPages.clear()

        renderCoordinator?.close()
        renderCoordinator = null
        tileCache?.clear()
        tileCache = null
        documentSession?.close()
        documentSession = null
        inkStore.clearAll()
        commandStack.clearAll()
    }

    override fun onDestroy() {
        releaseDocumentResources()
        super.onDestroy()
    }

    private fun extractPdfUri(intent: Intent?): Uri? {
        if (intent == null) return null
        intent.data?.let { return it }
        val extra = intent.getStringExtra(EXTRA_PDF_URI)
        return extra?.takeIf { it.isNotBlank() }?.let(Uri::parse)
    }

    companion object {
        private const val EXTRA_PDF_URI = "extra_pdf_uri"
        private const val EXTRA_INITIAL_PAGE = "extra_initial_page"
        private const val EXTRA_FOLDER_ID = "extra_folder_id"
        private const val PREFS_NAME = "cpdf_prefs"
        private const val KEY_DRAW_GRACE_MS = "draw_grace_window_ms"
        private const val KEY_STYLUS_DIRECT = "stylus_direct_write"
        private const val KEY_FAVORITE_PRESETS = "favorite_pen_presets"
        private const val KEY_SELECTED_PEN_INDEX = "selected_pen_index"
        private const val KEY_ERASER_MODE = "active_eraser_mode"
        private const val KEY_ERASER_RADIUS_PT = "eraser_radius_pt"
        private const val KEY_PEN_BAR_COLLAPSED = "pen_bar_collapsed"
        private const val KEY_READING_FILTER = "reading_filter_mode"
        private const val KEY_WIDTH_LOCK = "fit_to_width_locked"
        private const val MENU_MORE_PAGE_GRID = 0
        private const val MENU_MORE_INSERT_NOTE = 5
        private const val MENU_MORE_DELETE_NOTE = 6
        private const val MENU_MORE_GOTO = 1
        private const val MENU_MORE_EXPORT = 2
        private const val MENU_MORE_GESTURE_SETTINGS = 3
        private const val MENU_MORE_GESTURE_GUIDE = 4
        private const val MENU_FILTER_NORMAL = 10
        private const val MENU_FILTER_NIGHT = 11
        private const val MENU_FILTER_SEPIA = 12
        private const val UNDO_NOTICE_DURATION_MS = 750L
        private const val SHAPE_NOTICE_DURATION_MS = 900L
        private const val AUTO_SAVE_DEBOUNCE_MS = 250L

        private val flushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun createIntent(
            context: Context,
            pdfUri: Uri,
            initialPage: Int = -1,
            folderId: String? = null
        ): Intent {
            return Intent(context, EditorActivity::class.java).apply {
                data = pdfUri
                putExtra(EXTRA_PDF_URI, pdfUri.toString())
                if (initialPage >= 0) {
                    putExtra(EXTRA_INITIAL_PAGE, initialPage)
                }
                if (!folderId.isNullOrBlank()) {
                    putExtra(EXTRA_FOLDER_ID, folderId)
                }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }
}
