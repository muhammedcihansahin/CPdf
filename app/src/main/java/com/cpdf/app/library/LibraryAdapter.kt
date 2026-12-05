package com.cpdf.app.library

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.cpdf.app.R
import com.cpdf.app.databinding.ItemLibraryEntryBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class LibraryAdapter(
    private val listener: Listener
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    interface Listener {
        fun onFolderClicked(folder: LibraryFolder)
        fun onFolderMenuClicked(anchor: View, folder: LibraryFolder)
        fun onDocumentClicked(document: LibraryDocument)
        fun onDocumentMenuClicked(anchor: View, document: LibraryDocument)
    }

    private val items = ArrayList<LibraryListItem>()
    private val dateFormatter = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())

    fun submitList(newItems: List<LibraryListItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun getItemViewType(position: Int): Int {
        return when (items[position]) {
            is LibraryListItem.SectionHeader -> VIEW_TYPE_HEADER
            is LibraryListItem.FolderItem,
            is LibraryListItem.DocumentItem -> VIEW_TYPE_ENTRY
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
                    val topPad = (10 * dp).roundToInt()
                    val bottomPad = (6 * dp).roundToInt()
                    setPadding((4 * dp).roundToInt(), topPad, (4 * dp).roundToInt(), bottomPad)
                    textSize = 13f
                    alpha = 0.72f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                }
                HeaderViewHolder(tv)
            }
            else -> {
                val binding = ItemLibraryEntryBinding.inflate(inflater, parent, false)
                EntryViewHolder(binding)
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is LibraryListItem.SectionHeader -> (holder as HeaderViewHolder).bind(item)
            is LibraryListItem.FolderItem -> (holder as EntryViewHolder).bindFolder(item)
            is LibraryListItem.DocumentItem -> (holder as EntryViewHolder).bindDocument(item)
        }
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

    private inner class EntryViewHolder(
        private val binding: ItemLibraryEntryBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        private val dp = binding.root.resources.displayMetrics.density

        fun bindFolder(item: LibraryListItem.FolderItem) {
            val ctx = binding.root.context
            val folder = item.folder

            binding.badgeContainer.background = createBadgeBg(
                ContextCompat.getColor(ctx, R.color.cpdf_folder_badge_bg)
            )
            binding.ivEntryIcon.setImageResource(R.drawable.ic_folder)
            binding.ivEntryIcon.setColorFilter(
                ContextCompat.getColor(ctx, R.color.cpdf_folder_badge_fg)
            )

            binding.tvEntryTitle.text = folder.name
            binding.tvEntrySubtitle.text = ctx.getString(
                R.string.library_folder_count_format,
                item.documentCount
            )
            binding.tvEntryMeta.visibility = View.GONE

            binding.cardLibraryEntry.setOnClickListener {
                listener.onFolderClicked(folder)
            }
            binding.btnEntryMore.setOnClickListener {
                listener.onFolderMenuClicked(it, folder)
            }
        }

        fun bindDocument(item: LibraryListItem.DocumentItem) {
            val ctx = binding.root.context
            val doc = item.document

            binding.badgeContainer.background = createBadgeBg(
                ContextCompat.getColor(ctx, R.color.cpdf_pdf_badge_bg)
            )
            binding.ivEntryIcon.setImageResource(R.drawable.ic_pdf_doc)
            binding.ivEntryIcon.setColorFilter(
                ContextCompat.getColor(ctx, R.color.cpdf_pdf_badge_fg)
            )

            binding.tvEntryTitle.text = doc.displayName

            val pagePart = if (doc.pageCount > 0) {
                ctx.getString(
                    R.string.library_doc_page_format,
                    (doc.lastPageIndex + 1).coerceIn(1, doc.pageCount),
                    doc.pageCount
                )
            } else {
                ctx.getString(R.string.library_doc_opened)
            }

            binding.tvEntrySubtitle.text = if (doc.annotatedPageCount > 0) {
                val annotatedPart = ctx.getString(
                    R.string.library_doc_annotated_format,
                    doc.annotatedPageCount
                )
                "$pagePart • $annotatedPart"
            } else {
                pagePart
            }

            val dateStr = dateFormatter.format(Date(doc.lastOpenedAtMs))
            binding.tvEntryMeta.visibility = View.VISIBLE
            binding.tvEntryMeta.text = if (!item.folderName.isNullOrBlank()) {
                "${item.folderName} • $dateStr"
            } else {
                dateStr
            }

            binding.cardLibraryEntry.setOnClickListener {
                listener.onDocumentClicked(doc)
            }
            binding.btnEntryMore.setOnClickListener {
                listener.onDocumentMenuClicked(it, doc)
            }
        }

        private fun createBadgeBg(colorArgb: Int): GradientDrawable {
            return GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * dp
                setColor(colorArgb)
            }
        }
    }

    companion object {
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_ENTRY = 1
    }
}
