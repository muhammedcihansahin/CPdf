package com.cpdf.app.editor

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import androidx.recyclerview.widget.GridLayoutManager
import com.cpdf.app.R
import com.cpdf.app.databinding.SheetPageNavigatorBinding
import com.cpdf.app.pdf.PageSlot
import com.cpdf.app.pdf.PdfDocumentSession
import com.cpdf.app.pdf.PdfTileCache
import com.cpdf.app.pdf.ReadingFilterMode
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class PageNavigatorSheet(
    private val context: Context,
    private val session: PdfDocumentSession,
    private val tileCache: PdfTileCache?,
    private val currentPageIndex: Int,
    initialBookmarks: Set<Int>,
    private val annotatedPages: Set<Int>,
    private val readingFilterMode: ReadingFilterMode,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onPageSelected(pageIndex: Int)
        fun onBookmarkToggled(pageIndex: Int): Set<Int>
        fun onGoToPageRequested()
        fun onInsertNoteRequested() {}
        fun onDeleteNoteRequested(pageIndex: Int) {}
    }

    private var bookmarkedPages: Set<Int> = LinkedHashSet(initialBookmarks)
    private var activeFilter: PageNavigatorFilter = PageNavigatorFilter.ALL

    fun show() {
        val binding = SheetPageNavigatorBinding.inflate(LayoutInflater.from(context))
        val dialog = BottomSheetDialog(context)
        dialog.setContentView(binding.root)

        val metrics = context.resources.displayMetrics
        val listHeight = (metrics.heightPixels * 0.58f).roundToInt().coerceAtLeast((260f * metrics.density).roundToInt())
        binding.rvPageThumbnails.layoutParams = binding.rvPageThumbnails.layoutParams.apply {
            height = listHeight
        }

        val spanCount = (context.resources.configuration.screenWidthDp / 118).coerceIn(3, 5)
        val gridLayoutManager = GridLayoutManager(context, spanCount)
        binding.rvPageThumbnails.layoutManager = gridLayoutManager

        val sheetScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val loader = PageThumbnailLoader(session, tileCache)
        val virtualNotePages = session.pageSlots
            .filterIsInstance<PageSlot.NotePage>()
            .mapTo(HashSet()) { it.displayIndex }

        lateinit var adapter: PageThumbnailAdapter

        fun refreshChipLabels() {
            val total = session.pageCount
            binding.chipFilterAll.text = context.getString(R.string.page_nav_filter_all, total)
            binding.chipFilterBookmarked.text = context.getString(
                R.string.page_nav_filter_bookmarked,
                bookmarkedPages.count { it in 0 until total }
            )
            binding.chipFilterAnnotated.text = context.getString(
                R.string.page_nav_filter_annotated,
                annotatedPages.count { it in 0 until total }
            )
        }

        fun refreshEntries(scrollToCurrent: Boolean) {
            val entries = PageNavigatorFilterMath.buildVisibleEntries(
                totalPages = session.pageCount,
                currentPageIndex = currentPageIndex,
                bookmarkedPages = bookmarkedPages,
                annotatedPages = annotatedPages,
                filter = activeFilter,
                virtualNotePages = virtualNotePages
            )
            refreshChipLabels()
            adapter.submitEntries(entries)

            if (entries.isEmpty()) {
                binding.rvPageThumbnails.visibility = View.GONE
                binding.tvNavigatorEmpty.visibility = View.VISIBLE
                binding.tvNavigatorEmpty.setText(
                    when (activeFilter) {
                        PageNavigatorFilter.BOOKMARKED -> R.string.page_nav_empty_bookmarked
                        PageNavigatorFilter.ANNOTATED -> R.string.page_nav_empty_annotated
                        PageNavigatorFilter.ALL -> R.string.page_nav_empty_annotated
                    }
                )
            } else {
                binding.tvNavigatorEmpty.visibility = View.GONE
                binding.rvPageThumbnails.visibility = View.VISIBLE
                if (scrollToCurrent && activeFilter == PageNavigatorFilter.ALL) {
                    val targetPos = entries.indexOfFirst { it.isCurrent }
                        .takeIf { it >= 0 }
                        ?: currentPageIndex.coerceIn(0, entries.lastIndex)
                    binding.rvPageThumbnails.post {
                        gridLayoutManager.scrollToPositionWithOffset(targetPos, (24f * metrics.density).roundToInt())
                    }
                }
            }
        }

        adapter = PageThumbnailAdapter(
            loader = loader,
            coroutineScope = sheetScope,
            readingFilterMode = readingFilterMode,
            onPageClicked = { pageIdx ->
                dialog.dismiss()
                callbacks.onPageSelected(pageIdx)
            },
            onBookmarkToggleClicked = { pageIdx ->
                bookmarkedPages = LinkedHashSet(callbacks.onBookmarkToggled(pageIdx))
                refreshEntries(scrollToCurrent = false)
            },
            onDeleteNoteClicked = { pageIdx ->
                dialog.dismiss()
                callbacks.onDeleteNoteRequested(pageIdx)
            }
        )
        binding.rvPageThumbnails.adapter = adapter

        binding.chipGroupFilter.setOnCheckedStateChangeListener { group, _ ->
            val nextFilter = when (group.checkedChipId) {
                binding.chipFilterBookmarked.id -> PageNavigatorFilter.BOOKMARKED
                binding.chipFilterAnnotated.id -> PageNavigatorFilter.ANNOTATED
                else -> PageNavigatorFilter.ALL
            }
            if (nextFilter != activeFilter) {
                activeFilter = nextFilter
                refreshEntries(scrollToCurrent = activeFilter == PageNavigatorFilter.ALL)
            }
        }

        binding.btnNavigatorAddNote.setOnClickListener {
            dialog.dismiss()
            callbacks.onInsertNoteRequested()
        }
        binding.btnNavigatorGoToPage.visibility = if (session.pageCount > 1) View.VISIBLE else View.GONE
        binding.btnNavigatorGoToPage.setOnClickListener {
            dialog.dismiss()
            callbacks.onGoToPageRequested()
        }
        binding.btnNavigatorClose.setOnClickListener { dialog.dismiss() }

        dialog.setOnShowListener {
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dialog.behavior.skipCollapsed = true
        }
        dialog.setOnDismissListener {
            sheetScope.cancel()
            loader.clear()
        }

        refreshEntries(scrollToCurrent = true)
        dialog.show()
    }
}
