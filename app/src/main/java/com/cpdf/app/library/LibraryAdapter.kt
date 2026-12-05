package com.cpdf.app.library

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.cpdf.app.R
import com.cpdf.app.databinding.ItemLibraryEntryBinding
import com.cpdf.app.databinding.ItemLibraryGridDocBinding
import com.cpdf.app.databinding.ItemLibraryGridFolderBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class LibraryAdapter(
    private val listener: Listener,
    private val coverLoader: CoverThumbnailLoader,
    private val coroutineScope: CoroutineScope
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    interface Listener {
        fun onFolderClicked(folder: LibraryFolder)
        fun onFolderMenuClicked(anchor: View, folder: LibraryFolder)
        fun onDocumentClicked(document: LibraryDocument)
        fun onDocumentMenuClicked(anchor: View, document: LibraryDocument)
    }

    private val items = ArrayList<LibraryListItem>()
    private val dateFormatter = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())
    var viewMode: LibraryViewMode = LibraryViewMode.GRID
        private set

    fun setViewMode(mode: LibraryViewMode) {
        if (viewMode != mode) {
            viewMode = mode
            notifyDataSetChanged()
        }
    }

    fun isFullSpanHeader(position: Int): Boolean {
        return position in 0 until items.size && items[position] is LibraryListItem.SectionHeader
    }

    fun submitList(newItems: List<LibraryListItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun getItemViewType(position: Int): Int {
        return when (items[position]) {
            is LibraryListItem.SectionHeader -> VIEW_TYPE_HEADER
            is LibraryListItem.FolderItem -> {
                if (viewMode == LibraryViewMode.GRID) VIEW_TYPE_GRID_FOLDER else VIEW_TYPE_LIST_ENTRY
            }
            is LibraryListItem.DocumentItem -> {
                if (viewMode == LibraryViewMode.GRID) VIEW_TYPE_GRID_DOC else VIEW_TYPE_LIST_ENTRY
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_HEADER -> {
                val dp = parent.resources.displayMetrics.density
                val tv = TextView(parent.context).apply {
                    layoutParams = RecyclerView.LayoutParams(
                        RecyclerView.LayoutParams.MATCH_PARENT,
                        RecyclerView.LayoutParams.WRAP_CONTENT
                    )
                    val topPad = (12 * dp).roundToInt()
                    val bottomPad = (6 * dp).roundToInt()
                    setPadding((5 * dp).roundToInt(), topPad, (5 * dp).roundToInt(), bottomPad)
                    textSize = 13f
                    alpha = 0.74f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                }
                HeaderViewHolder(tv)
            }
            VIEW_TYPE_GRID_FOLDER -> {
                val binding = ItemLibraryGridFolderBinding.inflate(inflater, parent, false)
                GridFolderViewHolder(binding)
            }
            VIEW_TYPE_GRID_DOC -> {
                val binding = ItemLibraryGridDocBinding.inflate(inflater, parent, false)
                GridDocViewHolder(binding)
            }
            else -> {
                val binding = ItemLibraryEntryBinding.inflate(inflater, parent, false)
                ListEntryViewHolder(binding)
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is LibraryListItem.SectionHeader -> (holder as HeaderViewHolder).bind(item)
            is LibraryListItem.FolderItem -> when (holder) {
                is GridFolderViewHolder -> holder.bind(item)
                is ListEntryViewHolder -> holder.bindFolder(item)
            }
            is LibraryListItem.DocumentItem -> when (holder) {
                is GridDocViewHolder -> holder.bind(item)
                is ListEntryViewHolder -> holder.bindDocument(item)
            }
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        if (holder is CoverBindable) {
            holder.cancelPendingCover()
        }
    }

    private interface CoverBindable {
        fun cancelPendingCover()
    }

    private class HeaderViewHolder(
        private val titleView: TextView
    ) : RecyclerView.ViewHolder(titleView) {

        fun bind(item: LibraryListItem.SectionHeader) {
            val ctx = titleView.context
            val title = when (item.kind) {
                LibrarySectionKind.RECENT -> ctx.getString(R.string.library_section_recent)
                LibrarySectionKind.FOLDERS -> ctx.getString(R.string.library_section_folders)
                LibrarySectionKind.DOCUMENTS -> ctx.getString(R.string.library_section_documents)
            }
            titleView.text = "$title (${item.count})"
        }
    }

    private inner class ListEntryViewHolder(
        private val binding: ItemLibraryEntryBinding
    ) : RecyclerView.ViewHolder(binding.root), CoverBindable {

        private val dp = binding.root.resources.displayMetrics.density
        private var boundDocumentKey: String? = null
        private var coverJob: Job? = null

        override fun cancelPendingCover() {
            boundDocumentKey = null
            coverJob?.cancel()
            coverJob = null
            binding.ivEntryCover.setImageDrawable(null)
            binding.ivEntryCover.visibility = View.GONE
        }

        fun bindFolder(item: LibraryListItem.FolderItem) {
            cancelPendingCover()
            val ctx = binding.root.context
            val isDark = isDarkMode(ctx)
            val folder = item.folder

            binding.badgeContainer.setCardBackgroundColor(folder.color.bgArgb(isDark))
            binding.ivEntryIcon.visibility = View.VISIBLE
            binding.ivEntryIcon.setImageResource(R.drawable.ic_folder)
            binding.ivEntryIcon.setColorFilter(folder.color.accentArgb(isDark))

            binding.tvEntryTitle.text = folder.name
            binding.tvEntrySubtitle.text = ctx.getString(
                R.string.library_folder_count_format,
                item.documentCount
            )
            binding.metaRow.visibility = View.GONE
            binding.viewFolderColorDot.visibility = View.GONE
            binding.progressReading.visibility = View.GONE

            binding.cardLibraryEntry.setOnClickListener {
                listener.onFolderClicked(folder)
            }
            binding.btnEntryMore.setOnClickListener {
                listener.onFolderMenuClicked(it, folder)
            }
        }

        fun bindDocument(item: LibraryListItem.DocumentItem) {
            cancelPendingCover()
            val ctx = binding.root.context
            val isDark = isDarkMode(ctx)
            val doc = item.document
            boundDocumentKey = doc.documentKey

            binding.badgeContainer.setCardBackgroundColor(
                ContextCompat.getColor(ctx, R.color.cpdf_cover_surface)
            )
            bindCoverAsync(
                document = doc,
                ivCover = binding.ivEntryCover,
                ivFallback = binding.ivEntryIcon,
                fallbackTint = ContextCompat.getColor(ctx, R.color.cpdf_pdf_badge_fg),
                getCurrentKey = { boundDocumentKey },
                assignJob = { coverJob = it }
            )

            binding.tvEntryTitle.text = doc.displayName
            binding.tvEntrySubtitle.text = formatDocumentSubtitle(ctx, doc)

            val dateStr = dateFormatter.format(Date(doc.lastOpenedAtMs))
            binding.metaRow.visibility = View.VISIBLE
            if (item.folderColor != null) {
                binding.viewFolderColorDot.visibility = View.VISIBLE
                binding.viewFolderColorDot.background = createCircleDrawable(
                    item.folderColor.accentArgb(isDark)
                )
            } else {
                binding.viewFolderColorDot.visibility = View.GONE
            }
            binding.tvEntryMeta.text = if (!item.folderName.isNullOrBlank()) {
                "${item.folderName} • $dateStr"
            } else {
                dateStr
            }

            val progressPct = computeReadingPercent(doc)
            if (progressPct > 0) {
                binding.progressReading.visibility = View.VISIBLE
                binding.progressReading.progress = progressPct
            } else {
                binding.progressReading.visibility = View.GONE
            }

            binding.cardLibraryEntry.setOnClickListener {
                listener.onDocumentClicked(doc)
            }
            binding.btnEntryMore.setOnClickListener {
                listener.onDocumentMenuClicked(it, doc)
            }
        }
    }

    private inner class GridFolderViewHolder(
        private val binding: ItemLibraryGridFolderBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        private val dp = binding.root.resources.displayMetrics.density

        fun bind(item: LibraryListItem.FolderItem) {
            val ctx = binding.root.context
            val isDark = isDarkMode(ctx)
            val folder = item.folder
            val accent = folder.color.accentArgb(isDark)
            val bg = folder.color.bgArgb(isDark)

            binding.viewFolderAccentBar.setBackgroundColor(accent)
            binding.gridFolderBadge.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 11f * dp
                setColor(bg)
            }
            binding.ivGridFolderIcon.setColorFilter(accent)

            binding.tvGridFolderTitle.text = folder.name
            binding.tvGridFolderCount.text = ctx.getString(
                R.string.library_folder_count_format,
                item.documentCount
            )

            binding.cardGridFolder.setOnClickListener {
                listener.onFolderClicked(folder)
            }
            binding.btnGridFolderMore.setOnClickListener {
                listener.onFolderMenuClicked(it, folder)
            }
        }
    }

    private inner class GridDocViewHolder(
        private val binding: ItemLibraryGridDocBinding
    ) : RecyclerView.ViewHolder(binding.root), CoverBindable {

        private val dp = binding.root.resources.displayMetrics.density
        private var boundDocumentKey: String? = null
        private var coverJob: Job? = null

        override fun cancelPendingCover() {
            boundDocumentKey = null
            coverJob?.cancel()
            coverJob = null
            binding.ivGridCover.setImageDrawable(null)
            binding.ivGridCover.visibility = View.GONE
        }

        fun bind(item: LibraryListItem.DocumentItem) {
            cancelPendingCover()
            val ctx = binding.root.context
            val isDark = isDarkMode(ctx)
            val doc = item.document
            boundDocumentKey = doc.documentKey

            bindCoverAsync(
                document = doc,
                ivCover = binding.ivGridCover,
                ivFallback = binding.ivGridFallbackIcon,
                fallbackTint = ContextCompat.getColor(ctx, R.color.cpdf_pdf_badge_fg),
                getCurrentKey = { boundDocumentKey },
                assignJob = { coverJob = it }
            )

            if (doc.annotatedPageCount > 0) {
                binding.tvGridAnnotatedBadge.visibility = View.VISIBLE
                binding.tvGridAnnotatedBadge.text = ctx.getString(
                    R.string.library_grid_annotated_badge_format,
                    doc.annotatedPageCount
                )
                binding.tvGridAnnotatedBadge.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10f * dp
                    setColor(ContextCompat.getColor(ctx, R.color.cpdf_pill_bg))
                }
            } else {
                binding.tvGridAnnotatedBadge.visibility = View.GONE
            }

            val progressPct = computeReadingPercent(doc)
            if (progressPct > 0) {
                binding.progressGridReading.visibility = View.VISIBLE
                binding.progressGridReading.progress = progressPct
            } else {
                binding.progressGridReading.visibility = View.GONE
            }

            binding.tvGridDocTitle.text = doc.displayName
            binding.tvGridDocSubtitle.text = if (doc.pageCount > 0) {
                ctx.getString(
                    R.string.library_doc_page_format,
                    (doc.lastPageIndex + 1).coerceIn(1, doc.pageCount),
                    doc.pageCount
                )
            } else {
                ctx.getString(R.string.library_doc_opened)
            }

            val dateStr = dateFormatter.format(Date(doc.lastOpenedAtMs))
            if (item.folderColor != null) {
                binding.viewGridFolderDot.visibility = View.VISIBLE
                binding.viewGridFolderDot.background = createCircleDrawable(
                    item.folderColor.accentArgb(isDark)
                )
            } else {
                binding.viewGridFolderDot.visibility = View.GONE
            }
            binding.tvGridDocMeta.text = if (!item.folderName.isNullOrBlank()) {
                "${item.folderName} • $dateStr"
            } else {
                dateStr
            }

            binding.cardGridDoc.setOnClickListener {
                listener.onDocumentClicked(doc)
            }
            binding.btnGridDocMore.setOnClickListener {
                listener.onDocumentMenuClicked(it, doc)
            }
        }
    }

    private fun bindCoverAsync(
        document: LibraryDocument,
        ivCover: ImageView,
        ivFallback: ImageView,
        fallbackTint: Int,
        getCurrentKey: () -> String?,
        assignJob: (Job?) -> Unit
    ) {
        val key = document.documentKey
        val cached = coverLoader.getCachedSync(key)
        if (cached != null) {
            showCoverBitmap(ivCover, ivFallback, cached)
            assignJob(null)
            return
        }

        ivCover.setImageDrawable(null)
        ivCover.visibility = View.GONE
        ivFallback.visibility = View.VISIBLE
        ivFallback.setImageResource(R.drawable.ic_pdf_doc)
        ivFallback.setColorFilter(fallbackTint)

        val job = coroutineScope.launch {
            val loaded = coverLoader.loadCover(key, document.uriString)
            if (getCurrentKey() == key && loaded != null) {
                showCoverBitmap(ivCover, ivFallback, loaded)
            }
        }
        assignJob(job)
    }

    private fun showCoverBitmap(
        ivCover: ImageView,
        ivFallback: ImageView,
        bitmap: Bitmap
    ) {
        ivCover.setImageBitmap(bitmap)
        ivCover.visibility = View.VISIBLE
        ivFallback.visibility = View.GONE
    }

    private fun formatDocumentSubtitle(ctx: Context, doc: LibraryDocument): String {
        val pagePart = if (doc.pageCount > 0) {
            ctx.getString(
                R.string.library_doc_page_format,
                (doc.lastPageIndex + 1).coerceIn(1, doc.pageCount),
                doc.pageCount
            )
        } else {
            ctx.getString(R.string.library_doc_opened)
        }
        return if (doc.annotatedPageCount > 0) {
            val annotatedPart = ctx.getString(
                R.string.library_doc_annotated_format,
                doc.annotatedPageCount
            )
            "$pagePart • $annotatedPart"
        } else {
            pagePart
        }
    }

    private fun computeReadingPercent(doc: LibraryDocument): Int {
        if (doc.pageCount <= 0) return 0
        val current = (doc.lastPageIndex + 1).coerceIn(1, doc.pageCount)
        return ((current * 100f) / doc.pageCount.toFloat()).roundToInt().coerceIn(1, 100)
    }

    private fun createCircleDrawable(colorArgb: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(colorArgb)
        }
    }

    private fun isDarkMode(context: Context): Boolean {
        return (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    companion object {
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_LIST_ENTRY = 1
        private const val VIEW_TYPE_GRID_FOLDER = 2
        private const val VIEW_TYPE_GRID_DOC = 3
    }
}
