package com.cpdf.app.editor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.cpdf.app.R
import com.cpdf.app.ink.PenPreset
import com.cpdf.app.ink.PenPresets
import com.cpdf.app.ink.PenRenderer
import com.cpdf.app.model.EraserMode
import com.cpdf.app.model.PenType
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import kotlin.math.roundToInt

class PenSettingsSheet(
    private val context: Context,
    private val presets: List<PenPreset>,
    private val editingIndex: Int,
    private val initialEraserMode: EraserMode,
    private val initialEraserRadiusPt: Float,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onSavePreset(
            index: Int,
            updated: PenPreset,
            eraserMode: EraserMode,
            eraserRadiusPt: Float
        )

        fun onAddPreset(
            created: PenPreset,
            eraserMode: EraserMode,
            eraserRadiusPt: Float
        )

        fun onDeletePreset(
            index: Int,
            eraserMode: EraserMode,
            eraserRadiusPt: Float
        )
    }

    private val density = context.resources.displayMetrics.density
    private val currentPreset = presets[editingIndex.coerceIn(0, presets.lastIndex)]

    private var draftType: PenType = currentPreset.penType
    private var draftColor: Int = currentPreset.colorArgb
    private var draftWidthPt: Float = currentPreset.widthPt
    private var draftEraserMode: EraserMode = initialEraserMode
    private var draftEraserRadiusPt: Float = initialEraserRadiusPt.coerceIn(6f, 32f)

    fun show() {
        val dialog = BottomSheetDialog(context)
        val rootScroll = ScrollView(context)
        val padH = (20 * density).roundToInt()
        val padV = (18 * density).roundToInt()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, padV)
        }
        rootScroll.addView(root)

        val titleView = TextView(context).apply {
            text = context.getString(R.string.pen_settings_title)
            textSize = 18f
            setPadding(0, 0, 0, (12 * density).roundToInt())
        }
        root.addView(titleView)

        // Live Stroke Preview Canvas
        val previewView = object : View(context) {
            private val previewRenderer = PenRenderer()
            override fun onDraw(canvas: Canvas) {
                canvas.drawColor(Color.WHITE)
                previewRenderer.drawPreviewCurve(
                    canvas = canvas,
                    viewWidth = width.toFloat(),
                    viewHeight = height.toFloat(),
                    penType = draftType,
                    colorArgb = draftColor,
                    widthPt = draftWidthPt,
                    displayScale = density * 1.4f
                )
            }
        }
        val previewCard = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (60 * density).roundToInt()
            ).apply {
                bottomMargin = (14 * density).roundToInt()
            }
            background = GradientDrawable().apply {
                cornerRadius = 14f * density
                setColor(Color.WHITE)
                setStroke(
                    (1 * density).roundToInt(),
                    ContextCompat.getColor(context, R.color.cpdf_dock_outline)
                )
            }
            clipToOutline = true
            addView(
                previewView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }
        root.addView(previewCard)

        // Pen Type Selector
        root.addView(sectionLabel(R.string.pen_settings_type_label))
        val typeGroup = ChipGroup(context).apply {
            isSingleSelection = true
            isSelectionRequired = true
        }
        val chipBallpoint = createFilterChip(R.string.pen_type_ballpoint)
        val chipFountain = createFilterChip(R.string.pen_type_fountain)
        val chipHighlighter = createFilterChip(R.string.pen_type_highlighter)
        typeGroup.addView(chipBallpoint)
        typeGroup.addView(chipFountain)
        typeGroup.addView(chipHighlighter)
        when (draftType) {
            PenType.BALLPOINT -> chipBallpoint.isChecked = true
            PenType.FOUNTAIN -> chipFountain.isChecked = true
            PenType.HIGHLIGHTER -> chipHighlighter.isChecked = true
        }
        root.addView(typeGroup)

        // Width Slider + Value Label
        val widthHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (12 * density).roundToInt(), 0, 0)
        }
        val widthLabel = TextView(context).apply {
            text = context.getString(R.string.pen_settings_width_label)
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val widthValueLabel = TextView(context).apply {
            textSize = 14f
            text = context.getString(R.string.pen_settings_width_format, draftWidthPt)
        }
        widthHeader.addView(widthLabel)
        widthHeader.addView(widthValueLabel)
        root.addView(widthHeader)

        val widthSlider = Slider(context).apply {
            labelBehavior = LabelFormatter.LABEL_GONE
            stepSize = 0.2f
        }
        fun syncWidthSliderRange(resetToDefault: Boolean) {
            val minW = PenPresets.minWidthPt(draftType)
            val maxW = PenPresets.maxWidthPt(draftType)
            if (resetToDefault) {
                draftWidthPt = PenPresets.defaultWidthPt(draftType)
            } else {
                draftWidthPt = draftWidthPt.coerceIn(minW, maxW)
            }
            val snapped = ((draftWidthPt / 0.2f).roundToInt() * 0.2f).coerceIn(minW, maxW)
            draftWidthPt = snapped
            widthSlider.valueFrom = minW
            widthSlider.valueTo = maxW
            widthSlider.value = snapped
            widthValueLabel.text = context.getString(R.string.pen_settings_width_format, snapped)
        }
        syncWidthSliderRange(resetToDefault = false)
        widthSlider.addOnChangeListener { _, v, fromUser ->
            if (fromUser) {
                draftWidthPt = v
                widthValueLabel.text = context.getString(R.string.pen_settings_width_format, v)
                previewView.invalidate()
            }
        }
        root.addView(widthSlider)

        typeGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val newType = when (checkedId) {
                chipBallpoint.id -> PenType.BALLPOINT
                chipFountain.id -> PenType.FOUNTAIN
                chipHighlighter.id -> PenType.HIGHLIGHTER
                else -> draftType
            }
            if (newType != draftType) {
                val switchingHighlighter =
                    (draftType == PenType.HIGHLIGHTER) != (newType == PenType.HIGHLIGHTER)
                draftType = newType
                syncWidthSliderRange(resetToDefault = switchingHighlighter)
                previewView.invalidate()
            }
        }

        // Color Palette Swatches
        root.addView(sectionLabel(R.string.pen_settings_color_label, topDp = 10))
        val colorScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
        }
        val colorRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (6 * density).roundToInt(), 0, (10 * density).roundToInt())
        }
        colorScroll.addView(colorRow)

        val swatchViews = ArrayList<View>(PenPresets.PALETTE_COLORS.size)
        val primaryColor = ContextCompat.getColor(context, R.color.cpdf_primary)

        fun refreshSwatches() {
            for (i in PenPresets.PALETTE_COLORS.indices) {
                val color = PenPresets.PALETTE_COLORS[i]
                val selected = color == draftColor
                swatchViews[i].background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    val strokePx = if (selected) (3 * density).roundToInt() else (1 * density).roundToInt()
                    setStroke(strokePx, if (selected) primaryColor else 0x44000000)
                }
                swatchViews[i].scaleX = if (selected) 1.12f else 1.0f
                swatchViews[i].scaleY = if (selected) 1.12f else 1.0f
            }
        }

        val swatchSize = (34 * density).roundToInt()
        val swatchMargin = (5 * density).roundToInt()
        for (color in PenPresets.PALETTE_COLORS) {
            val v = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(swatchSize, swatchSize).apply {
                    setMargins(swatchMargin, swatchMargin, swatchMargin, swatchMargin)
                }
                setOnClickListener {
                    draftColor = color
                    refreshSwatches()
                    previewView.invalidate()
                }
            }
            swatchViews.add(v)
            colorRow.addView(v)
        }
        refreshSwatches()
        root.addView(colorScroll)

        // Eraser Mode Section
        root.addView(sectionLabel(R.string.pen_settings_eraser_label, topDp = 8))
        val eraserGroup = ChipGroup(context).apply {
            isSingleSelection = true
            isSelectionRequired = true
        }
        val chipStrokeEraser = createFilterChip(R.string.eraser_mode_stroke)
        val chipAreaEraser = createFilterChip(R.string.eraser_mode_area)
        eraserGroup.addView(chipStrokeEraser)
        eraserGroup.addView(chipAreaEraser)
        if (draftEraserMode == EraserMode.AREA) {
            chipAreaEraser.isChecked = true
        } else {
            chipStrokeEraser.isChecked = true
        }
        root.addView(eraserGroup)

        val eraserDescView = TextView(context).apply {
            textSize = 12.5f
            alpha = 0.78f
            setPadding(0, (4 * density).roundToInt(), 0, (8 * density).roundToInt())
            text = context.getString(
                if (draftEraserMode == EraserMode.AREA) {
                    R.string.eraser_mode_area_desc
                } else {
                    R.string.eraser_mode_stroke_desc
                }
            )
        }
        root.addView(eraserDescView)

        eraserGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            draftEraserMode = if (checkedId == chipAreaEraser.id) {
                EraserMode.AREA
            } else {
                EraserMode.STROKE
            }
            eraserDescView.text = context.getString(
                if (draftEraserMode == EraserMode.AREA) {
                    R.string.eraser_mode_area_desc
                } else {
                    R.string.eraser_mode_stroke_desc
                }
            )
        }

        // Eraser Radius Slider
        val eraserSizeHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (4 * density).roundToInt(), 0, 0)
        }
        val eraserSizeLabel = TextView(context).apply {
            text = context.getString(R.string.pen_settings_eraser_size_label)
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val eraserSizeValue = TextView(context).apply {
            textSize = 14f
            text = context.getString(R.string.pen_settings_width_format, draftEraserRadiusPt)
        }
        eraserSizeHeader.addView(eraserSizeLabel)
        eraserSizeHeader.addView(eraserSizeValue)
        root.addView(eraserSizeHeader)

        val snappedRadius = ((draftEraserRadiusPt / 2f).roundToInt() * 2f).coerceIn(6f, 32f)
        draftEraserRadiusPt = snappedRadius
        val eraserSlider = Slider(context).apply {
            valueFrom = 6f
            valueTo = 32f
            stepSize = 2f
            value = snappedRadius
            labelBehavior = LabelFormatter.LABEL_GONE
            addOnChangeListener { _, v, _ ->
                draftEraserRadiusPt = v
                eraserSizeValue.text = context.getString(R.string.pen_settings_width_format, v)
            }
        }
        root.addView(eraserSlider)

        // Action Buttons Row
        val actionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, (14 * density).roundToInt(), 0, 0)
        }

        if (presets.size > 1) {
            val btnDelete = MaterialButton(
                context,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = context.getString(R.string.pen_settings_delete)
                setOnClickListener {
                    callbacks.onDeletePreset(editingIndex, draftEraserMode, draftEraserRadiusPt)
                    dialog.dismiss()
                }
            }
            actionsRow.addView(btnDelete)
        }

        if (presets.size < PenPresets.MAX_FAVORITES) {
            val btnAdd = MaterialButton(
                context,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = context.getString(R.string.pen_settings_add_favorite)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = (8 * density).roundToInt()
                }
                setOnClickListener {
                    val created = PenPreset(
                        id = PenPresets.nextPresetId(presets),
                        penType = draftType,
                        colorArgb = draftColor,
                        widthPt = draftWidthPt
                    )
                    callbacks.onAddPreset(created, draftEraserMode, draftEraserRadiusPt)
                    dialog.dismiss()
                }
            }
            actionsRow.addView(btnAdd)
        }

        val btnSave = MaterialButton(context).apply {
            text = context.getString(R.string.pen_settings_save)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = (8 * density).roundToInt()
            }
            setOnClickListener {
                val updated = currentPreset.copy(
                    penType = draftType,
                    colorArgb = draftColor,
                    widthPt = draftWidthPt
                )
                callbacks.onSavePreset(editingIndex, updated, draftEraserMode, draftEraserRadiusPt)
                dialog.dismiss()
            }
        }
        actionsRow.addView(btnSave)
        root.addView(actionsRow)

        dialog.setContentView(rootScroll)
        dialog.show()
    }

    private fun sectionLabel(resId: Int, topDp: Int = 0): TextView {
        return TextView(context).apply {
            text = context.getString(resId)
            textSize = 14f
            setPadding(0, (topDp * density).roundToInt(), 0, (4 * density).roundToInt())
        }
    }

    private fun createFilterChip(resId: Int): Chip {
        return Chip(context).apply {
            id = View.generateViewId()
            text = context.getString(resId)
            isCheckable = true
        }
    }
}
