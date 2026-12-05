package com.cpdf.app.library

data class LibraryFolder(
    val id: String,
    val name: String,
    val createdAtMs: Long,
    val color: FolderColor = FolderColor.AMBER
)

enum class FolderColor(
    val key: String,
    val accentLightArgb: Int,
    val bgLightArgb: Int,
    val accentDarkArgb: Int,
    val bgDarkArgb: Int
) {
    AMBER("amber", 0xFFD97706.toInt(), 0xFFFEF3C7.toInt(), 0xFFFBBF24.toInt(), 0xFF451A03.toInt()),
    BLUE("blue", 0xFF2563EB.toInt(), 0xFFDBEAFE.toInt(), 0xFF60A5FA.toInt(), 0xFF172554.toInt()),
    EMERALD("emerald", 0xFF059669.toInt(), 0xFFD1FAE5.toInt(), 0xFF34D399.toInt(), 0xFF064E3B.toInt()),
    ROSE("rose", 0xFFE11D48.toInt(), 0xFFFFE4E6.toInt(), 0xFFFB7185.toInt(), 0xFF4C0519.toInt()),
    VIOLET("violet", 0xFF7C3AED.toInt(), 0xFFEDE9FE.toInt(), 0xFFA78BFA.toInt(), 0xFF2E1065.toInt()),
    TEAL("teal", 0xFF0D9488.toInt(), 0xFFCCFBF1.toInt(), 0xFF2DD4BF.toInt(), 0xFF134E4A.toInt()),
    SLATE("slate", 0xFF475569.toInt(), 0xFFE2E8F0.toInt(), 0xFF94A3B8.toInt(), 0xFF1E293B.toInt());

    fun accentArgb(isDark: Boolean): Int = if (isDark) accentDarkArgb else accentLightArgb

    fun bgArgb(isDark: Boolean): Int = if (isDark) bgDarkArgb else bgLightArgb

    companion object {
        fun fromKey(raw: String?): FolderColor {
            val normalized = raw?.trim().orEmpty()
            return entries.firstOrNull { it.key.equals(normalized, ignoreCase = true) } ?: AMBER
        }
    }
}

enum class LibraryViewMode {
    LIST,
    GRID
}

data class LibraryDocument(
    val documentKey: String,
    val uriString: String,
    val displayName: String,
    val folderId: String?,
    val pageCount: Int,
    val lastPageIndex: Int,
    val annotatedPageCount: Int,
    val lastOpenedAtMs: Long,
    val lastModifiedAtMs: Long
)

enum class LibrarySortOrder {
    RECENT,
    NAME_ASC,
    ANNOTATED_DESC
}

enum class LibrarySectionKind {
    RECENT,
    FOLDERS,
    DOCUMENTS
}

data class LibrarySnapshot(
    val folders: List<LibraryFolder>,
    val documents: List<LibraryDocument>
)

sealed interface LibraryListItem {
    data class SectionHeader(
        val kind: LibrarySectionKind,
        val count: Int
    ) : LibraryListItem

    data class FolderItem(
        val folder: LibraryFolder,
        val documentCount: Int
    ) : LibraryListItem

    data class DocumentItem(
        val document: LibraryDocument,
        val folderName: String?,
        val folderColor: FolderColor? = null
    ) : LibraryListItem
}
