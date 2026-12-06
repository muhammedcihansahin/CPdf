package com.cpdf.app.editor

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.cpdf.app.R
import com.cpdf.app.databinding.ItemPageThumbnailBinding
import com.cpdf.app.pdf.ReadingFilterMatrix
import com.cpdf.app.pdf.ReadingFilterMode
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class PageThumbnailAdapter(
    private val loader: PageThumbnailLoader,
    private val coroutineScope: CoroutineScope,
    readingFilterMode: ReadingFilterMode,
    private val onPageClicked: (Int) -> Unit,
    private val onBookmarkToggleClicked: (Int) -> Unit,
    private val onDeleteNoteClicked: (Int) -> Unit = {}
) : RecyclerView.Adapter<PageThumbnailAdapter.ThumbViewHolder>() {

    private val entries = ArrayList<PageThumbnailEntry>()
    private val thumbColorFilter: ColorMatrixColorFilter? =
        ReadingFilterMatrix.colorMatrixValues(readingFilterMode)?.let {
            ColorMatrixColorFilter(ColorMatrix(it))
        }
    private val paperBgColor: Int = ReadingFilterMatrix.paperFallbackColor(readingFilterMode)

    fun submitEntries(newEntries: List<PageThumbnailEntry>) {
        entries.clear()
        entries.addAll(newEntries)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = entries.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ThumbViewHolder {
        val binding = ItemPageThumbnailBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ThumbViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ThumbViewHolder, position: Int) {
        holder.bind(entries[position])
    }

    override fun onViewRecycled(holder: ThumbViewHolder) {
        super.onViewRecycled(holder)
        holder.cancelPending()
    }

    inner class ThumbViewHolder(
        private val binding: ItemPageThumbnailBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        private val dp = binding.root.resources.displayMetrics.density
        private val ctx = binding.root.context
        private val primaryColor = ContextCompat.getColor(ctx, R.color.cpdf_primary)
        private val outlineColor = ContextCompat.getColor(ctx, R.color.cpdf_dock_outline)
        private val pillBgColor = ContextCompat.getColor(ctx, R.color.cpdf_pill_bg)
        private val pillTextColor = ContextCompat.getColor(ctx, R.color.cpdf_pill_text)

        private var boundPageIndex: Int = -1
        private var thumbJob: Job? = null

        fun cancelPending() {
            boundPageIndex = -1
            thumbJob?.cancel()
            thumbJob = null
            binding.ivPageThumb.setImageDrawable(null)
            binding.ivPageThumb.visibility = View.GONE
        }

        fun bind(entry: PageThumbnailEntry) {
            cancelPending()
            val pageIdx = entry.pageIndex
            boundPageIndex = pageIdx
            val displayPageNum = (pageIdx + 1).toString()

            binding.tvThumbPlaceholder.text = displayPageNum
            binding.tvThumbPageNumber.text = if (entry.isVirtualNote) {
                ctx.getString(R.string.page_nav_note_label_format, pageIdx + 1)
            } else {
                displayPageNum
            }
            binding.thumbPaperFrame.setBackgroundColor(paperBgColor)
            binding.ivPageThumb.colorFilter = thumbColorFilter

            if (entry.isCurrent) {
                binding.cardPageThumb.strokeColor = primaryColor
                binding.cardPageThumb.strokeWidth = (2.5f * dp).roundToInt()
                binding.tvThumbPageNumber.setTextColor(primaryColor)
            } else {
                binding.cardPageThumb.strokeColor = outlineColor
                binding.cardPageThumb.strokeWidth = (1f * dp).roundToInt()
                binding.tvThumbPageNumber.setTextColor(binding.tvThumbPlaceholder.currentTextColor and 0x00FFFFFF or (0xFF shl 24))
            }

            if (entry.isAnnotated) {
                binding.tvThumbAnnotated.visibility = View.VISIBLE
                binding.tvThumbAnnotated.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 8f * dp
                    setColor(pillBgColor)
                }
            } else {
                binding.tvThumbAnnotated.visibility = View.GONE
            }

            binding.btnThumbBookmark.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor((pillBgColor and 0x00FFFFFF) or (190 shl 24))
            }
            if (entry.isBookmarked) {
                binding.btnThumbBookmark.setImageResource(R.drawable.ic_bookmark_filled)
                binding.btnThumbBookmark.setColorFilter(BOOKMARK_ACTIVE_COLOR)
            } else {
                binding.btnThumbBookmark.setImageResource(R.drawable.ic_bookmark_outline)
                binding.btnThumbBookmark.setColorFilter(pillTextColor)
            }

            if (entry.isVirtualNote) {
                binding.btnThumbDeleteNote.visibility = View.VISIBLE
                binding.btnThumbDeleteNote.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor((pillBgColor and 0x00FFFFFF) or (210 shl 24))
                }
                binding.btnThumbDeleteNote.setOnClickListener {
                    onDeleteNoteClicked(pageIdx)
                }
            } else {
                binding.btnThumbDeleteNote.visibility = View.GONE
                binding.btnThumbDeleteNote.setOnClickListener(null)
            }

            val cached = loader.getCachedSync(pageIdx)
            if (cached != null) {
                binding.ivPageThumb.setImageBitmap(cached)
                binding.ivPageThumb.visibility = View.VISIBLE
            } else {
                binding.ivPageThumb.visibility = View.GONE
                thumbJob = coroutineScope.launch {
                    val bmp = loader.loadThumbnail(pageIdx)
                    if (boundPageIndex == pageIdx && bmp != null) {
                        binding.ivPageThumb.setImageBitmap(bmp)
                        binding.ivPageThumb.visibility = View.VISIBLE
                    }
                }
            }

            binding.cardPageThumb.setOnClickListener {
                onPageClicked(pageIdx)
            }
            binding.btnThumbBookmark.setOnClickListener {
                onBookmarkToggleClicked(pageIdx)
            }
        }
    }

    companion object {
        private const val BOOKMARK_ACTIVE_COLOR = 0xFFF59E0B.toInt()
    }
}
