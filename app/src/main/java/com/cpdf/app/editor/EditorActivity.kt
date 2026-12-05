package com.cpdf.app.editor

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.cpdf.app.R
import com.cpdf.app.databinding.ActivityEditorBinding
import com.cpdf.app.pdf.PdfDocumentSession
import com.cpdf.app.pdf.PdfRenderCoordinator
import com.cpdf.app.pdf.PdfTileCache
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityEditorBinding

    private var documentSession: PdfDocumentSession? = null
    private var tileCache: PdfTileCache? = null
    private var renderCoordinator: PdfRenderCoordinator? = null

    private var totalPages = 0
    private var currentPageIndex = 0
    private var syncingSlider = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.editorRoot) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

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

    private fun setupUiCallbacks() {
        binding.btnBack.setOnClickListener { finish() }
        binding.btnErrorClose.setOnClickListener { finish() }
        binding.btnZoomReset.setOnClickListener {
            binding.pdfCanvasView.resetZoomToFit()
        }
        binding.btnPageJump.setOnClickListener { showGoToPageDialog() }
        binding.cardPageIndicator.setOnClickListener { showGoToPageDialog() }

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
                if (pageCount > 1 && binding.pageScrubber.visibility == View.VISIBLE) {
                    syncingSlider = true
                    binding.pageScrubber.value = (currentPage + 1)
                        .toFloat()
                        .coerceIn(1f, pageCount.toFloat())
                    syncingSlider = false
                }
            }
        }

        binding.pageScrubber.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !syncingSlider && totalPages > 1) {
                val targetIndex = (value.roundToInt() - 1).coerceIn(0, totalPages - 1)
                binding.pdfCanvasView.scrollToPage(targetIndex)
            }
        }
    }

    private fun openPdfAsync(uri: Uri) {
        showLoading()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { PdfDocumentSession.open(applicationContext, uri) }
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

        documentSession = session
        tileCache = cache
        renderCoordinator = coordinator
        totalPages = session.pageCount
        currentPageIndex = 0

        binding.tvDocTitle.text = session.displayName
        binding.loadingContainer.visibility = View.GONE
        binding.errorContainer.visibility = View.GONE
        binding.pdfCanvasView.visibility = View.VISIBLE
        binding.bottomControls.visibility = View.VISIBLE

        if (totalPages > 1) {
            syncingSlider = true
            binding.pageScrubber.valueFrom = 1f
            binding.pageScrubber.valueTo = totalPages.toFloat()
            binding.pageScrubber.value = 1f
            binding.pageScrubber.visibility = View.VISIBLE
            syncingSlider = false
        } else {
            binding.pageScrubber.visibility = View.GONE
        }

        binding.pdfCanvasView.attachDocument(session, cache, coordinator)
    }

    private fun showLoading() {
        binding.loadingContainer.visibility = View.VISIBLE
        binding.errorContainer.visibility = View.GONE
        binding.bottomControls.visibility = View.GONE
    }

    private fun showError(message: String) {
        binding.loadingContainer.visibility = View.GONE
        binding.pdfCanvasView.visibility = View.GONE
        binding.bottomControls.visibility = View.GONE
        binding.errorContainer.visibility = View.VISIBLE
        binding.tvErrorMessage.text = message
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
        renderCoordinator?.close()
        renderCoordinator = null
        tileCache?.clear()
        tileCache = null
        documentSession?.close()
        documentSession = null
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

        fun createIntent(context: Context, pdfUri: Uri): Intent {
            return Intent(context, EditorActivity::class.java).apply {
                data = pdfUri
                putExtra(EXTRA_PDF_URI, pdfUri.toString())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }
}
