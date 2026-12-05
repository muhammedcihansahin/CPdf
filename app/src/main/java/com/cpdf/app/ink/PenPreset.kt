package com.cpdf.app.ink

import com.cpdf.app.model.PenType

data class PenPreset(
    val id: Int,
    val penType: PenType,
    val colorArgb: Int,
    val widthPt: Float
)

object PenPresets {
    const val MAX_FAVORITES = 8

    val PALETTE_COLORS: IntArray = intArrayOf(
        0xFF0F172A.toInt(), // Slate Black
        0xFF1D4ED8.toInt(), // Royal Blue
        0xFFDC2626.toInt(), // Crimson Red
        0xFF059669.toInt(), // Emerald Green
        0xFF7C3AED.toInt(), // Violet Purple
        0xFFEA580C.toInt(), // Vivid Orange
        0xFFFACC15.toInt(), // Highlighter Yellow
        0xFF4ADE80.toInt(), // Highlighter Green
        0xFFF472B6.toInt(), // Highlighter Pink
        0xFF0284C7.toInt()  // Cyan Blue
    )

    fun defaultFavorites(): List<PenPreset> = listOf(
        PenPreset(id = 1, penType = PenType.BALLPOINT, colorArgb = 0xFF1D4ED8.toInt(), widthPt = 2.2f),
        PenPreset(id = 2, penType = PenType.FOUNTAIN, colorArgb = 0xFF0F172A.toInt(), widthPt = 2.8f),
        PenPreset(id = 3, penType = PenType.BALLPOINT, colorArgb = 0xFFDC2626.toInt(), widthPt = 2.2f),
        PenPreset(id = 4, penType = PenType.HIGHLIGHTER, colorArgb = 0xFFFACC15.toInt(), widthPt = 14.0f),
        PenPreset(id = 5, penType = PenType.HIGHLIGHTER, colorArgb = 0xFF4ADE80.toInt(), widthPt = 14.0f)
    )

    fun minWidthPt(type: PenType): Float = when (type) {
        PenType.BALLPOINT -> 0.8f
        PenType.FOUNTAIN -> 1.0f
        PenType.HIGHLIGHTER -> 6.0f
    }

    fun maxWidthPt(type: PenType): Float = when (type) {
        PenType.BALLPOINT -> 10.0f
        PenType.FOUNTAIN -> 12.0f
        PenType.HIGHLIGHTER -> 28.0f
    }

    fun defaultWidthPt(type: PenType): Float = when (type) {
        PenType.BALLPOINT -> 2.2f
        PenType.FOUNTAIN -> 2.8f
        PenType.HIGHLIGHTER -> 14.0f
    }

    fun encode(presets: List<PenPreset>): String {
        if (presets.isEmpty()) return ""
        return presets.take(MAX_FAVORITES).joinToString(";") { preset ->
            val clampedWidth = preset.widthPt.coerceIn(
                minWidthPt(preset.penType),
                maxWidthPt(preset.penType)
            )
            "${preset.id},${preset.penType.name},${preset.colorArgb},$clampedWidth"
        }
    }

    fun decode(raw: String?): List<PenPreset> {
        if (raw.isNullOrBlank()) return defaultFavorites()
        val parsed = ArrayList<PenPreset>(MAX_FAVORITES)
        val entries = raw.split(';')
        for (entry in entries) {
            if (entry.isBlank() || parsed.size >= MAX_FAVORITES) continue
            val parts = entry.split(',')
            if (parts.size != 4) continue
            val id = parts[0].toIntOrNull() ?: continue
            val penType = runCatching { PenType.valueOf(parts[1]) }.getOrNull() ?: continue
            val color = parts[2].toIntOrNull() ?: continue
            val width = parts[3].toFloatOrNull() ?: continue
            if (!width.isFinite()) continue
            parsed.add(
                PenPreset(
                    id = id,
                    penType = penType,
                    colorArgb = color,
                    widthPt = width.coerceIn(minWidthPt(penType), maxWidthPt(penType))
                )
            )
        }
        return if (parsed.isEmpty()) defaultFavorites() else parsed
    }

    fun nextPresetId(presets: List<PenPreset>): Int {
        return (presets.maxOfOrNull { it.id } ?: 0) + 1
    }
}
