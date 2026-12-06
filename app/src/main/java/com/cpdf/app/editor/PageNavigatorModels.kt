package com.cpdf.app.editor

enum class PageNavigatorFilter {
    ALL,
    BOOKMARKED,
    ANNOTATED
}

data class PageThumbnailEntry(
    val pageIndex: Int,
    val isCurrent: Boolean,
    val isBookmarked: Boolean,
    val isAnnotated: Boolean,
    val isVirtualNote: Boolean = false
)

object PageNavigatorFilterMath {

    fun resolveEffectiveAnnotatedPages(
        savedOnDisk: Set<Int>,
        inMemoryStrokeCounts: Map<Int, Int>
    ): Set<Int> {
        val effective = HashSet<Int>(savedOnDisk)
        for ((pageIndex, strokeCount) in inMemoryStrokeCounts) {
            if (pageIndex < 0) continue
            if (strokeCount > 0) {
                effective.add(pageIndex)
            } else {
                effective.remove(pageIndex)
            }
        }
        return effective
    }

    fun buildVisibleEntries(
        totalPages: Int,
        currentPageIndex: Int,
        bookmarkedPages: Set<Int>,
        annotatedPages: Set<Int>,
        filter: PageNavigatorFilter,
        virtualNotePages: Set<Int> = emptySet()
    ): List<PageThumbnailEntry> {
        if (totalPages <= 0) return emptyList()
        val result = ArrayList<PageThumbnailEntry>()
        when (filter) {
            PageNavigatorFilter.ALL -> {
                for (i in 0 until totalPages) {
                    result.add(
                        PageThumbnailEntry(
                            pageIndex = i,
                            isCurrent = i == currentPageIndex,
                            isBookmarked = i in bookmarkedPages,
                            isAnnotated = i in annotatedPages,
                            isVirtualNote = i in virtualNotePages
                        )
                    )
                }
            }
            PageNavigatorFilter.BOOKMARKED -> {
                val sorted = bookmarkedPages.filter { it in 0 until totalPages }.sorted()
                for (i in sorted) {
                    result.add(
                        PageThumbnailEntry(
                            pageIndex = i,
                            isCurrent = i == currentPageIndex,
                            isBookmarked = true,
                            isAnnotated = i in annotatedPages,
                            isVirtualNote = i in virtualNotePages
                        )
                    )
                }
            }
            PageNavigatorFilter.ANNOTATED -> {
                val sorted = annotatedPages.filter { it in 0 until totalPages }.sorted()
                for (i in sorted) {
                    result.add(
                        PageThumbnailEntry(
                            pageIndex = i,
                            isCurrent = i == currentPageIndex,
                            isBookmarked = i in bookmarkedPages,
                            isAnnotated = true,
                            isVirtualNote = i in virtualNotePages
                        )
                    )
                }
            }
        }
        return result
    }
}
