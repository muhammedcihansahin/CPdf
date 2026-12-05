package com.cpdf.app.library

data class LibraryFolder(
    val id: String,
    val name: String,
    val createdAtMs: Long
)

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
        val folderName: String?
    ) : LibraryListItem
}
