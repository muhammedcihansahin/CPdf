package com.cpdf.app

import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.cpdf.app.databinding.ActivityMainBinding
import com.cpdf.app.editor.EditorActivity
import com.cpdf.app.editor.GestureGuideDialog
import com.cpdf.app.library.CoverThumbnailLoader
import com.cpdf.app.library.CoverThumbnailStore
import com.cpdf.app.library.FolderColor
import com.cpdf.app.library.LibraryAdapter
import com.cpdf.app.library.LibraryDocument
import com.cpdf.app.library.LibraryFolder
import com.cpdf.app.library.LibraryRepository
import com.cpdf.app.library.LibrarySortOrder
import com.cpdf.app.library.LibraryViewMode
import com.cpdf.app.storage.CpinkBackupManager
import com.cpdf.app.storage.InkSidecarRepository
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var libraryAdapter: LibraryAdapter

    private val libraryRepository by lazy {
        LibraryRepository(File(filesDir, LibraryRepository.LIBRARY_DIR_NAME))
    }
    private val sidecarRepository by lazy {
        InkSidecarRepository(File(filesDir, InkSidecarRepository.SIDECAR_DIR_NAME))
    }
    private val coverStore by lazy {
        CoverThumbnailStore(File(cacheDir, CoverThumbnailStore.COVERS_DIR_NAME))
    }
    private val coverLoader by lazy {
        CoverThumbnailLoader(this, coverStore)
    }

    private var currentFolderId: String? = null
    private var currentFolderName: String? = null
    private var currentFolderColor: FolderColor = FolderColor.AMBER
    private var currentSearchQuery: String = ""
    private var currentSortOrder: LibrarySortOrder = LibrarySortOrder.RECENT
    private var currentViewMode: LibraryViewMode = LibraryViewMode.GRID
    private var pendingRelinkDocument: LibraryDocument? = null

    private val backPressedCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (currentFolderId != null) {
                navigateToRootFolder()
            }
        }
    }

    private val openPdfLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        takePersistableReadPermission(uri)
        val targetFolderId = currentFolderId
        lifecycleScope.launch {
            val doc = withContext(Dispatchers.IO) {
                val displayName = resolveDisplayName(uri)
                val docKey = InkSidecarRepository.computeDocumentKey(uri.toString())
                val annotatedCount = sidecarRepository.getAnnotatedPageCount(docKey)
                libraryRepository.upsertOpenedDocument(
                    uriString = uri.toString(),
                    displayName = displayName,
                    folderId = targetFolderId,
                    annotatedPageCount = annotatedCount
                )
            }
            if (!isFinishing && !isDestroyed) {
                startActivity(
                    EditorActivity.createIntent(
                        context = this@MainActivity,
                        pdfUri = uri,
                        initialPage = doc.lastPageIndex,
                        folderId = targetFolderId
                    )
                )
            }
        }
    }

    private val relinkPdfLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { newUri ->
        val oldDoc = pendingRelinkDocument
        pendingRelinkDocument = null
        if (newUri == null || oldDoc == null) return@registerForActivityResult
        takePersistableReadPermission(newUri)

        lifecycleScope.launch {
            val relinked = withContext(Dispatchers.IO) {
                val newName = resolveDisplayName(newUri)
                libraryRepository.relinkDocumentUri(
                    oldDocumentKey = oldDoc.documentKey,
                    newUriString = newUri.toString(),
                    newDisplayName = newName,
                    sidecarRepository = sidecarRepository
                )?.also { migrated ->
                    coverLoader.migrate(oldDoc.documentKey, migrated.documentKey)
                }
            }
            if (isFinishing || isDestroyed) return@launch
            reloadLibrary(refreshFromDisk = false)
            if (relinked != null) {
                Toast.makeText(
                    this@MainActivity,
                    R.string.library_relink_success,
                    Toast.LENGTH_SHORT
                ).show()
                startActivity(
                    EditorActivity.createIntent(
                        context = this@MainActivity,
                        pdfUri = newUri,
                        initialPage = relinked.lastPageIndex,
                        folderId = relinked.folderId
                    )
                )
            }
        }
    }

    private val createBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            startBackupExport(uri)
        }
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            startBackupImport(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.main) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        currentSortOrder = loadSortOrder()
        currentViewMode = loadViewMode()
        onBackPressedDispatcher.addCallback(this, backPressedCallback)

        binding.tvVersion.text = getString(R.string.app_version_format, BuildConfig.VERSION_NAME)
        setupRecyclerView()
        setupUiListeners()

        GestureGuideDialog.showIfFirstLaunch(this)
    }

    override fun onResume() {
        super.onResume()
        coverLoader.clearFailures()
        reloadLibrary(refreshFromDisk = true)
    }

    override fun onDestroy() {
        coverLoader.clearMemory()
        super.onDestroy()
    }

    private fun setupRecyclerView() {
        libraryAdapter = LibraryAdapter(
            listener = object : LibraryAdapter.Listener {
                override fun onFolderClicked(folder: LibraryFolder) {
                    currentFolderId = folder.id
                    currentFolderName = folder.name
                    currentFolderColor = folder.color
                    backPressedCallback.isEnabled = true
                    updateBreadcrumbUi()
                    reloadLibrary(refreshFromDisk = false)
                }

                override fun onFolderMenuClicked(anchor: View, folder: LibraryFolder) {
                    showFolderPopupMenu(anchor, folder)
                }

                override fun onDocumentClicked(document: LibraryDocument) {
                    openLibraryDocument(document)
                }

                override fun onDocumentMenuClicked(anchor: View, document: LibraryDocument) {
                    showDocumentPopupMenu(anchor, document)
                }
            },
            coverLoader = coverLoader,
            coroutineScope = lifecycleScope
        )
        binding.rvLibrary.adapter = libraryAdapter
        applyLayoutManager()
    }

    private fun applyLayoutManager() {
        val density = resources.displayMetrics.density
        val topPad = binding.rvLibrary.paddingTop
        val bottomPad = binding.rvLibrary.paddingBottom

        binding.rvLibrary.recycledViewPool.clear()
        if (currentViewMode == LibraryViewMode.GRID) {
            val span = computeGridSpanCount()
            val glm = GridLayoutManager(this, span)
            glm.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int {
                    return if (libraryAdapter.isFullSpanHeader(position)) span else 1
                }
            }
            binding.rvLibrary.layoutManager = glm
            val padH = (11f * density).roundToInt()
            binding.rvLibrary.setPadding(padH, topPad, padH, bottomPad)
        } else {
            binding.rvLibrary.layoutManager = LinearLayoutManager(this)
            val padH = (16f * density).roundToInt()
            binding.rvLibrary.setPadding(padH, topPad, padH, bottomPad)
        }
        libraryAdapter.setViewMode(currentViewMode)
        updateViewModeButtonUi()
    }

    private fun computeGridSpanCount(): Int {
        val widthDp = resources.configuration.screenWidthDp
        return (widthDp / 172).coerceIn(2, 4)
    }

    private fun updateViewModeButtonUi() {
        if (currentViewMode == LibraryViewMode.GRID) {
            binding.btnViewMode.setImageResource(R.drawable.ic_view_list)
            binding.btnViewMode.contentDescription = getString(R.string.library_view_mode_list_cd)
        } else {
            binding.btnViewMode.setImageResource(R.drawable.ic_view_grid)
            binding.btnViewMode.contentDescription = getString(R.string.library_view_mode_grid_cd)
        }
    }

    private fun setupUiListeners() {
        val openPicker = {
            openPdfLauncher.launch(arrayOf("application/pdf"))
        }
        binding.fabImportPdf.setOnClickListener { openPicker() }
        binding.btnEmptyOpenPdf.setOnClickListener { openPicker() }

        binding.btnEmptyGuide.setOnClickListener { GestureGuideDialog.show(this) }
        binding.btnGestureGuide.setOnClickListener { GestureGuideDialog.show(this) }

        binding.btnCreateFolder.setOnClickListener { showCreateOrRenameFolderDialog(null) }
        binding.btnViewMode.setOnClickListener {
            currentViewMode = if (currentViewMode == LibraryViewMode.GRID) {
                LibraryViewMode.LIST
            } else {
                LibraryViewMode.GRID
            }
            saveViewMode(currentViewMode)
            applyLayoutManager()
        }
        binding.btnSort.setOnClickListener { showSortPopupMenu(it) }
        binding.btnBackup.setOnClickListener { showBackupPopupMenu(it) }
        binding.btnBackRoot.setOnClickListener { navigateToRootFolder() }

        binding.btnClearSearch.setOnClickListener {
            binding.etSearch.setText("")
        }
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                currentSearchQuery = s?.toString().orEmpty()
                binding.btnClearSearch.visibility = if (currentSearchQuery.isNotEmpty()) {
                    View.VISIBLE
                } else {
                    View.GONE
                }
                reloadLibrary(refreshFromDisk = false)
            }
        })
    }

    private fun navigateToRootFolder() {
        currentFolderId = null
        currentFolderName = null
        currentFolderColor = FolderColor.AMBER
        backPressedCallback.isEnabled = false
        updateBreadcrumbUi()
        reloadLibrary(refreshFromDisk = false)
    }

    private fun updateBreadcrumbUi() {
        val name = currentFolderName
        if (currentFolderId != null && !name.isNullOrBlank()) {
            binding.folderBreadcrumbBar.visibility = View.VISIBLE
            binding.ivBreadcrumbFolder.setColorFilter(currentFolderColor.accentArgb(isDarkMode()))
            binding.tvFolderBreadcrumb.text = getString(R.string.library_breadcrumb_format, name)
        } else {
            binding.folderBreadcrumbBar.visibility = View.GONE
        }
    }

    private fun reloadLibrary(refreshFromDisk: Boolean) {
        val folderId = currentFolderId
        val query = currentSearchQuery
        val sort = currentSortOrder

        lifecycleScope.launch {
            val (items, snapshot) = withContext(Dispatchers.IO) {
                val snap = if (refreshFromDisk) {
                    val synced = libraryRepository.refreshAnnotatedCounts(sidecarRepository)
                    coverStore.pruneOrphans(synced.documents.map { it.documentKey }.toSet())
                    synced
                } else {
                    libraryRepository.load()
                }
                val visible = libraryRepository.queryVisibleItems(folderId, query, sort)
                visible to snap
            }
            if (isFinishing || isDestroyed) return@launch

            if (folderId != null) {
                val folder = snapshot.folders.firstOrNull { it.id == folderId }
                if (folder == null) {
                    navigateToRootFolder()
                    return@launch
                }
                currentFolderName = folder.name
                currentFolderColor = folder.color
                updateBreadcrumbUi()
            }

            libraryAdapter.submitList(items)
            if (items.isEmpty()) {
                binding.rvLibrary.visibility = View.GONE
                binding.emptyStateContainer.visibility = View.VISIBLE
                when {
                    query.isNotBlank() -> {
                        binding.tvEmptyTitle.setText(R.string.library_empty_search_title)
                        binding.tvEmptySubtitle.setText(R.string.library_empty_search_subtitle)
                        binding.btnEmptyOpenPdf.visibility = View.GONE
                        binding.btnEmptyGuide.visibility = View.GONE
                    }
                    folderId != null -> {
                        binding.tvEmptyTitle.setText(R.string.library_empty_folder_title)
                        binding.tvEmptySubtitle.setText(R.string.library_empty_folder_subtitle)
                        binding.btnEmptyOpenPdf.visibility = View.VISIBLE
                        binding.btnEmptyGuide.visibility = View.GONE
                    }
                    else -> {
                        binding.tvEmptyTitle.setText(R.string.library_empty_title)
                        binding.tvEmptySubtitle.setText(R.string.library_empty_subtitle)
                        binding.btnEmptyOpenPdf.visibility = View.VISIBLE
                        binding.btnEmptyGuide.visibility = View.VISIBLE
                    }
                }
            } else {
                binding.emptyStateContainer.visibility = View.GONE
                binding.rvLibrary.visibility = View.VISIBLE
            }
        }
    }

    private fun openLibraryDocument(document: LibraryDocument) {
        val uri = runCatching { Uri.parse(document.uriString) }.getOrNull()
        if (uri == null) {
            showMissingUriDialog(document)
            return
        }

        lifecycleScope.launch {
            val readable = withContext(Dispatchers.IO) { isUriReadable(uri) }
            if (isFinishing || isDestroyed) return@launch
            if (readable) {
                startActivity(
                    EditorActivity.createIntent(
                        context = this@MainActivity,
                        pdfUri = uri,
                        initialPage = document.lastPageIndex,
                        folderId = document.folderId
                    )
                )
            } else {
                showMissingUriDialog(document)
            }
        }
    }

    private fun showMissingUriDialog(document: LibraryDocument) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.library_relink_title)
            .setMessage(getString(R.string.library_relink_message, document.displayName))
            .setPositiveButton(R.string.library_relink_action) { _, _ ->
                pendingRelinkDocument = document
                relinkPdfLauncher.launch(arrayOf("application/pdf"))
            }
            .setNeutralButton(R.string.library_relink_remove) { _, _ ->
                removeDocumentRecord(document)
            }
            .setNegativeButton(R.string.editor_cancel, null)
            .show()
    }

    private fun showFolderPopupMenu(anchor: View, folder: LibraryFolder) {
        PopupMenu(this, anchor).apply {
            menu.add(0, MENU_FOLDER_RENAME, 0, R.string.library_menu_edit_folder)
            menu.add(0, MENU_FOLDER_DELETE, 1, R.string.library_menu_delete)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    MENU_FOLDER_RENAME -> {
                        showCreateOrRenameFolderDialog(folder)
                        true
                    }
                    MENU_FOLDER_DELETE -> {
                        confirmDeleteFolder(folder)
                        true
                    }
                    else -> false
                }
            }
            show()
        }
    }

    private fun showDocumentPopupMenu(anchor: View, document: LibraryDocument) {
        PopupMenu(this, anchor).apply {
            menu.add(0, MENU_DOC_MOVE, 0, R.string.library_menu_move_folder)
            menu.add(0, MENU_DOC_REMOVE, 1, R.string.library_menu_remove_doc)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    MENU_DOC_MOVE -> {
                        showMoveDocumentDialog(document)
                        true
                    }
                    MENU_DOC_REMOVE -> {
                        confirmRemoveDocument(document)
                        true
                    }
                    else -> false
                }
            }
            show()
        }
    }

    private fun showSortPopupMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, MENU_SORT_RECENT, 0, R.string.library_sort_recent)
            menu.add(0, MENU_SORT_NAME, 1, R.string.library_sort_name)
            menu.add(0, MENU_SORT_ANNOTATED, 2, R.string.library_sort_annotated)
            setOnMenuItemClickListener { item ->
                val chosen = when (item.itemId) {
                    MENU_SORT_NAME -> LibrarySortOrder.NAME_ASC
                    MENU_SORT_ANNOTATED -> LibrarySortOrder.ANNOTATED_DESC
                    else -> LibrarySortOrder.RECENT
                }
                if (chosen != currentSortOrder) {
                    currentSortOrder = chosen
                    saveSortOrder(chosen)
                    reloadLibrary(refreshFromDisk = false)
                }
                true
            }
            show()
        }
    }

    private fun showCreateOrRenameFolderDialog(existingFolder: LibraryFolder?) {
        val dp = resources.displayMetrics.density
        val isDark = isDarkMode()
        var selectedColor = existingFolder?.color ?: FolderColor.AMBER

        val input = EditText(this).apply {
            hint = getString(R.string.library_folder_name_hint)
            if (existingFolder != null) {
                setText(existingFolder.name)
                selectAll()
            }
        }

        val colorLabel = TextView(this).apply {
            text = getString(R.string.library_folder_color_label)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            alpha = 0.78f
            setPadding(0, (14f * dp).roundToInt(), 0, (8f * dp).roundToInt())
        }

        val strokeHighlightColor = resolveAttrColor(android.R.attr.textColorPrimary)
        val swatchViews = ArrayList<Pair<FolderColor, View>>()
        val swatchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((2f * dp).roundToInt(), (4f * dp).roundToInt(), (2f * dp).roundToInt(), (4f * dp).roundToInt())
        }

        fun refreshSwatches() {
            for ((color, view) in swatchViews) {
                val isSelected = color == selectedColor
                view.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color.accentArgb(isDark))
                    if (isSelected) {
                        setStroke((3f * dp).roundToInt(), strokeHighlightColor)
                    } else {
                        setStroke((1f * dp).roundToInt(), color.bgArgb(isDark))
                    }
                }
                val scale = if (isSelected) 1.12f else 1.0f
                view.scaleX = scale
                view.scaleY = scale
                view.isSelected = isSelected
            }
        }

        val swatchSizePx = (36f * dp).roundToInt()
        val swatchGapPx = (10f * dp).roundToInt()
        for ((index, color) in FolderColor.entries.withIndex()) {
            val swatch = View(this).apply {
                contentDescription = getString(folderColorContentDescRes(color))
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(swatchSizePx, swatchSizePx).apply {
                    if (index < FolderColor.entries.size - 1) {
                        marginEnd = swatchGapPx
                    }
                }
                setOnClickListener {
                    selectedColor = color
                    refreshSwatches()
                }
            }
            swatchViews.add(color to swatch)
            swatchRow.addView(swatch)
        }
        refreshSwatches()

        val colorScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(swatchRow)
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padH = (24f * dp).roundToInt()
            val padV = (8f * dp).roundToInt()
            setPadding(padH, padV, padH, 0)
            addView(input)
            addView(colorLabel)
            addView(colorScroll)
        }

        val isEdit = existingFolder != null
        MaterialAlertDialogBuilder(this)
            .setTitle(
                if (isEdit) R.string.library_folder_edit_title
                else R.string.library_folder_create_title
            )
            .setView(container)
            .setPositiveButton(
                if (isEdit) R.string.library_folder_rename_confirm
                else R.string.library_folder_create_confirm
            ) { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isEmpty()) return@setPositiveButton
                val chosenColor = selectedColor
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        if (existingFolder != null) {
                            libraryRepository.updateFolder(existingFolder.id, name, chosenColor)
                        } else {
                            libraryRepository.createFolder(name, chosenColor)
                        }
                    }
                    if (!isFinishing && !isDestroyed) {
                        reloadLibrary(refreshFromDisk = false)
                    }
                }
            }
            .setNegativeButton(R.string.editor_cancel, null)
            .show()
    }

    private fun confirmDeleteFolder(folder: LibraryFolder) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.library_folder_delete_title)
            .setMessage(getString(R.string.library_folder_delete_message, folder.name))
            .setPositiveButton(R.string.library_folder_delete_confirm) { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        libraryRepository.deleteFolder(folder.id)
                    }
                    if (!isFinishing && !isDestroyed) {
                        if (currentFolderId == folder.id) {
                            navigateToRootFolder()
                        } else {
                            reloadLibrary(refreshFromDisk = false)
                        }
                    }
                }
            }
            .setNegativeButton(R.string.editor_cancel, null)
            .show()
    }

    private fun showMoveDocumentDialog(document: LibraryDocument) {
        lifecycleScope.launch {
            val folders = withContext(Dispatchers.IO) {
                libraryRepository.load().folders.sortedBy { it.name.lowercase() }
            }
            if (isFinishing || isDestroyed) return@launch

            val labels = Array<CharSequence>(folders.size + 1) { idx ->
                if (idx == 0) getString(R.string.library_move_root) else folders[idx - 1].name
            }
            val checkedIndex = if (document.folderId == null) {
                0
            } else {
                val found = folders.indexOfFirst { it.id == document.folderId }
                if (found >= 0) found + 1 else 0
            }

            MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle(R.string.library_move_title)
                .setSingleChoiceItems(labels, checkedIndex) { dialog, which ->
                    val targetFolderId = if (which == 0) null else folders[which - 1].id
                    dialog.dismiss()
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) {
                            libraryRepository.moveDocumentToFolder(document.documentKey, targetFolderId)
                        }
                        if (!isFinishing && !isDestroyed) {
                            reloadLibrary(refreshFromDisk = false)
                        }
                    }
                }
                .setNegativeButton(R.string.editor_cancel, null)
                .show()
        }
    }

    private fun confirmRemoveDocument(document: LibraryDocument) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.library_remove_doc_title)
            .setMessage(getString(R.string.library_remove_doc_message, document.displayName))
            .setPositiveButton(R.string.library_folder_delete_confirm) { _, _ ->
                removeDocumentRecord(document)
            }
            .setNegativeButton(R.string.editor_cancel, null)
            .show()
    }

    private fun removeDocumentRecord(document: LibraryDocument) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                libraryRepository.removeDocument(document.documentKey)
                coverLoader.invalidate(document.documentKey)
            }
            if (!isFinishing && !isDestroyed) {
                reloadLibrary(refreshFromDisk = false)
            }
        }
    }

    private fun takePersistableReadPermission(uri: Uri) {
        runCatching {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    private fun isUriReadable(uri: Uri): Boolean {
        return runCatching {
            contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrDefault(false)
    }

    private fun resolveDisplayName(uri: Uri): String {
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "document.pdf"
    }

    private fun folderColorContentDescRes(color: FolderColor): Int {
        return when (color) {
            FolderColor.AMBER -> R.string.library_folder_color_amber
            FolderColor.BLUE -> R.string.library_folder_color_blue
            FolderColor.EMERALD -> R.string.library_folder_color_emerald
            FolderColor.ROSE -> R.string.library_folder_color_rose
            FolderColor.VIOLET -> R.string.library_folder_color_violet
            FolderColor.TEAL -> R.string.library_folder_color_teal
            FolderColor.SLATE -> R.string.library_folder_color_slate
        }
    }

    private fun isDarkMode(): Boolean {
        return (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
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

    private fun loadSortOrder(): LibrarySortOrder {
        val raw = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getString(KEY_SORT_ORDER, LibrarySortOrder.RECENT.name)
        return runCatching {
            LibrarySortOrder.valueOf(raw ?: LibrarySortOrder.RECENT.name)
        }.getOrDefault(LibrarySortOrder.RECENT)
    }

    private fun saveSortOrder(sortOrder: LibrarySortOrder) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString(KEY_SORT_ORDER, sortOrder.name)
            .apply()
    }

    private fun loadViewMode(): LibraryViewMode {
        val raw = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getString(KEY_VIEW_MODE, LibraryViewMode.GRID.name)
        return runCatching {
            LibraryViewMode.valueOf(raw ?: LibraryViewMode.GRID.name)
        }.getOrDefault(LibraryViewMode.GRID)
    }

    private fun saveViewMode(viewMode: LibraryViewMode) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString(KEY_VIEW_MODE, viewMode.name)
            .apply()
    }

    private fun showBackupPopupMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, MENU_BACKUP_EXPORT, 0, R.string.backup_menu_export)
            menu.add(0, MENU_BACKUP_IMPORT, 1, R.string.backup_menu_import)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    MENU_BACKUP_EXPORT -> {
                        createBackupLauncher.launch(CpinkBackupManager.buildSuggestedBackupFileName())
                        true
                    }
                    MENU_BACKUP_IMPORT -> {
                        importBackupLauncher.launch(arrayOf("*/*"))
                        true
                    }
                    else -> false
                }
            }
            show()
        }
    }

    private fun showIndeterminateProgressDialog(titleRes: Int, messageRes: Int): androidx.appcompat.app.AlertDialog {
        val dp = resources.displayMetrics.density
        val padH = (24 * dp).roundToInt()
        val padV = (16 * dp).roundToInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, (12 * dp).roundToInt())
        }
        val msgView = TextView(this).apply {
            setText(messageRes)
            textSize = 14f
        }
        val bar = LinearProgressIndicator(this).apply {
            isIndeterminate = true
            setPadding(0, (14 * dp).roundToInt(), 0, 0)
        }
        container.addView(msgView)
        container.addView(bar)
        return MaterialAlertDialogBuilder(this)
            .setTitle(titleRes)
            .setView(container)
            .setCancelable(false)
            .show()
    }

    private fun startBackupExport(destinationUri: Uri) {
        val progressDialog = showIndeterminateProgressDialog(
            titleRes = R.string.backup_export_progress_title,
            messageRes = R.string.backup_export_progress_message
        )
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val out = contentResolver.openOutputStream(destinationUri, "w")
                        ?: throw IOException("Unable to open backup destination")
                    out.use { stream ->
                        CpinkBackupManager.exportBackup(
                            libraryRepo = libraryRepository,
                            sidecarRepo = sidecarRepository,
                            out = stream,
                            appVersion = BuildConfig.VERSION_NAME
                        )
                    }
                }
            }
            if (isFinishing || isDestroyed) return@launch
            progressDialog.dismiss()
            result.onSuccess { res ->
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle(R.string.backup_export_success_title)
                    .setMessage(
                        getString(
                            R.string.backup_export_success_message,
                            res.folderCount,
                            res.documentCount,
                            res.sidecarFileCount
                        )
                    )
                    .setPositiveButton(R.string.backup_ok_button, null)
                    .show()
            }.onFailure {
                withContext(Dispatchers.IO) {
                    runCatching { DocumentsContract.deleteDocument(contentResolver, destinationUri) }
                }
                Toast.makeText(
                    this@MainActivity,
                    R.string.backup_export_failed,
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun startBackupImport(sourceUri: Uri) {
        val progressDialog = showIndeterminateProgressDialog(
            titleRes = R.string.backup_import_progress_title,
            messageRes = R.string.backup_import_progress_message
        )
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val input = contentResolver.openInputStream(sourceUri)
                        ?: throw IOException("Unable to open backup file")
                    input.use { stream ->
                        CpinkBackupManager.importBackup(
                            libraryRepo = libraryRepository,
                            sidecarRepo = sidecarRepository,
                            input = stream
                        )
                    }
                }
            }
            if (isFinishing || isDestroyed) return@launch
            progressDialog.dismiss()
            result.onSuccess { res ->
                coverLoader.clearFailures()
                coverLoader.clearMemory()
                reloadLibrary(refreshFromDisk = true)
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle(R.string.backup_import_success_title)
                    .setMessage(
                        getString(
                            R.string.backup_import_success_message,
                            res.appVersionFromBackup,
                            res.addedFolders,
                            res.addedDocuments,
                            res.updatedDocuments,
                            res.mergedSidecarPages,
                            res.mergedBookmarkFiles,
                            res.mergedNoteManifests
                        )
                    )
                    .setPositiveButton(R.string.backup_ok_button, null)
                    .show()
            }.onFailure {
                Toast.makeText(
                    this@MainActivity,
                    R.string.backup_import_failed,
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "cpdf_prefs"
        private const val KEY_SORT_ORDER = "library_sort_order"
        private const val KEY_VIEW_MODE = "library_view_mode"
        private const val MENU_FOLDER_RENAME = 1
        private const val MENU_FOLDER_DELETE = 2
        private const val MENU_DOC_MOVE = 3
        private const val MENU_DOC_REMOVE = 4
        private const val MENU_SORT_RECENT = 5
        private const val MENU_SORT_NAME = 6
        private const val MENU_SORT_ANNOTATED = 7
        private const val MENU_BACKUP_EXPORT = 8
        private const val MENU_BACKUP_IMPORT = 9
    }
}
