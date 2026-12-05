package com.cpdf.app.pdf

import kotlin.math.roundToInt

enum class ReadingFilterMode(val key: String) {
    NORMAL("normal"),
    NIGHT("night"),
    SEPIA("sepia");

    companion object {
        fun fromKey(raw: String?): ReadingFilterMode {
            val normalized = raw?.trim().orEmpty()
            return entries.firstOrNull { it.key.equals(normalized, ignoreCase = true) } ?: NORMAL
        }
    }
}

object ReadingFilterMatrix {

    fun colorMatrixValues(mode: ReadingFilterMode): FloatArray? {
        return when (mode) {
            ReadingFilterMode.NORMAL -> null
            ReadingFilterMode.NIGHT -> floatArrayOf(
                -0.82f, 0f, 0f, 0f, 232f,
                0f, -0.81f, 0f, 0f, 234f,
                0f, 0f, -0.78f, 0f, 238f,
                0f, 0f, 0f, 1f, 0f
            )
            ReadingFilterMode.SEPIA -> floatArrayOf(
                0.87f, 0f, 0f, 0f, 24f,
                0f, 0.83f, 0f, 0f, 18f,
                0f, 0f, 0.74f, 0f, 10f,
                0f, 0f, 0f, 1f, 0f
            )
        }
    }

    fun applyMatrixToRgb(matrix: FloatArray, r: Int, g: Int, b: Int): Triple<Int, Int, Int> {
        require(matrix.size >= 20) { "Color matrix must contain 20 values" }
        val rf = r.coerceIn(0, 255).toFloat()
        val gf = g.coerceIn(0, 255).toFloat()
        val bf = b.coerceIn(0, 255).toFloat()

        val outR = (matrix[0] * rf + matrix[1] * gf + matrix[2] * bf + matrix[4])
            .roundToInt().coerceIn(0, 255)
        val outG = (matrix[5] * rf + matrix[6] * gf + matrix[7] * bf + matrix[9])
            .roundToInt().coerceIn(0, 255)
        val outB = (matrix[10] * rf + matrix[11] * gf + matrix[12] * bf + matrix[14])
            .roundToInt().coerceIn(0, 255)
        return Triple(outR, outG, outB)
    }

    fun paperFallbackColor(mode: ReadingFilterMode): Int {
        return when (mode) {
            ReadingFilterMode.NORMAL -> 0xFFFFFFFF.toInt()
            ReadingFilterMode.NIGHT -> 0xFF171B27.toInt()
            ReadingFilterMode.SEPIA -> 0xFFF6E6C7.toInt()
        }
    }

    fun backdropColor(
        mode: ReadingFilterMode,
        defaultBackdropColor: Int,
        isSystemDark: Boolean
    ): Int {
        return when (mode) {
            ReadingFilterMode.NORMAL -> defaultBackdropColor
            ReadingFilterMode.NIGHT -> 0xFF0A0E17.toInt()
            ReadingFilterMode.SEPIA -> if (isSystemDark) 0xFF1F1A14.toInt() else 0xFFD9CEBC.toInt()
        }
    }

    fun pageBorderColor(mode: ReadingFilterMode, defaultBorderColor: Int): Int {
        return when (mode) {
            ReadingFilterMode.NORMAL -> defaultBorderColor
            ReadingFilterMode.NIGHT -> 0xFF2B3548.toInt()
            ReadingFilterMode.SEPIA -> 0xFFC4B59A.toInt()
        }
    }
}
