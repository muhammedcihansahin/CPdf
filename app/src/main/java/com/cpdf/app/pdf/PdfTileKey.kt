package com.cpdf.app.pdf

data class PdfTileKey(
    val pageIndex: Int,
    val isBasePreview: Boolean,
    val scaleBucket: Int,
    val col: Int,
    val row: Int
) {
    companion object {
        fun basePreview(pageIndex: Int): PdfTileKey = PdfTileKey(
            pageIndex = pageIndex,
            isBasePreview = true,
            scaleBucket = 0,
            col = 0,
            row = 0
        )

        fun tile(
            pageIndex: Int,
            scaleBucket: Int,
            col: Int,
            row: Int
        ): PdfTileKey = PdfTileKey(
            pageIndex = pageIndex,
            isBasePreview = false,
            scaleBucket = scaleBucket,
            col = col,
            row = row
        )
    }
}
