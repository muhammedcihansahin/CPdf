package com.cpdf.app.editor

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import com.cpdf.app.R
import com.cpdf.app.databinding.ViewFavoritePensBarBinding
import com.cpdf.app.ink.PenPreset
import com.cpdf.app.ink.PenPresets
import com.cpdf.app.model.EraserMode
import com.cpdf.app.model.PenType
import kotlin.math.roundToInt

class FavoritePensBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    interface Listener {
        fun onPenPresetSelected(index: Int, preset: PenPreset)
        fun onEditPenPresetRequested(index: Int, preset: PenPreset)
        fun onEraserModeToggled(newMode: EraserMode)
        fun onOpenSettingsRequested()
        fun onCollapseToggled(collapsed: Boolean) {}
        fun onLassoModeToggled(enabled: Boolean) {}
    }

    var listener: Listener? = null

    private val binding = ViewFavoritePensBarBinding.inflate(LayoutInflater.from(context), this, true)
    private val density = resources.displayMetrics.density

    private var presets: List<PenPreset> = PenPresets.defaultFavorites()
    private var selectedIndex: Int = 0
    private var eraserMode: EraserMode = EraserMode.STROKE
    private var isCollapsed: Boolean = false
    private var isLassoActive: Boolean = false

    private val primaryColor = ContextCompat.getColor(context, R.color.cpdf_primary)

    init {
        binding.btnToggleCollapse.setOnClickListener {
            setCollapsed(!isCollapsed)
            listener?.onCollapseToggled(isCollapsed)
        }
        binding.btnOpenPenSettings.setOnClickListener {
            listener?.onOpenSettingsRequested()
        }
        binding.btnLassoToggle.setOnClickListener {
            isLassoActive = !isLassoActive
            renderLassoButton()
            listener?.onLassoModeToggled(isLassoActive)
        }
        binding.btnEraserToggle.setOnClickListener {
            val nextMode = if (eraserMode == EraserMode.STROKE) {
                EraserMode.AREA
            } else {
                EraserMode.STROKE
            }
            eraserMode = nextMode
            renderEraserPill()
            listener?.onEraserModeToggled(nextMode)
        }
        binding.btnEraserToggle.setOnLongClickListener {
            listener?.onOpenSettingsRequested()
            true
        }
        renderBar()
    }

    fun setState(presets: List<PenPreset>, selectedIndex: Int, eraserMode: EraserMode) {
        this.presets = presets.ifEmpty { PenPresets.defaultFavorites() }
        this.selectedIndex = selectedIndex.coerceIn(0, this.presets.lastIndex)
        this.eraserMode = eraserMode
        renderBar()
    }

    fun setCollapsed(collapsed: Boolean) {
        if (isCollapsed == collapsed) return
        isCollapsed = collapsed
        renderBar()
    }

    fun isBarCollapsed(): Boolean = isCollapsed

    fun setLassoActive(active: Boolean) {
        if (isLassoActive == active) return
        isLassoActive = active
        renderLassoButton()
    }

    private fun renderBar() {
        val cardLp = binding.dockCard.layoutParams as LayoutParams
        if (isCollapsed) {
            cardLp.width = LayoutParams.WRAP_CONTENT
            cardLp.gravity = Gravity.START
            binding.scrollFavoritePens.layoutParams =
                (binding.scrollFavoritePens.layoutParams as LinearLayout.LayoutParams).apply {
                    width = LinearLayout.LayoutParams.WRAP_CONTENT
                    weight = 0f
                }
            binding.btnToggleCollapse.rotation = 180f
            binding.btnOpenPenSettings.visibility = View.GONE
            binding.btnLassoToggle.visibility = View.GONE
            binding.dividerEraser.visibility = View.GONE
            binding.btnEraserToggle.visibility = View.GONE
        } else {
            cardLp.width = LayoutParams.MATCH_PARENT
            cardLp.gravity = Gravity.CENTER_HORIZONTAL
            binding.scrollFavoritePens.layoutParams =
                (binding.scrollFavoritePens.layoutParams as LinearLayout.LayoutParams).apply {
                    width = 0
                    weight = 1f
                }
            binding.btnToggleCollapse.rotation = 0f
            binding.btnOpenPenSettings.visibility = View.VISIBLE
            binding.btnLassoToggle.visibility = View.VISIBLE
            binding.dividerEraser.visibility = View.VISIBLE
            binding.btnEraserToggle.visibility = View.VISIBLE
        }
        binding.dockCard.layoutParams = cardLp

        renderPenSlots()
        renderLassoButton()
        renderEraserPill()
    }

    private fun renderLassoButton() {
        if (isLassoActive) {
            binding.btnLassoToggle.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(primaryColor)
            }
            binding.btnLassoToggle.setColorFilter(Color.WHITE)
        } else {
            binding.btnLassoToggle.setBackgroundResource(0)
            binding.btnLassoToggle.setColorFilter(resolveAttrColor(android.R.attr.textColorPrimary))
        }
    }

    private fun resolveAttrColor(attrRes: Int): Int {
        val typedValue = android.util.TypedValue()
        return if (context.theme.resolveAttribute(attrRes, typedValue, true)) {
            if (typedValue.resourceId != 0) {
                ContextCompat.getColor(context, typedValue.resourceId)
            } else {
                typedValue.data
            }
        } else {
            0xFF0F172A.toInt()
        }
    }

    private fun renderPenSlots() {
        val container = binding.containerPenSlots
        container.removeAllViews()

        val slotSizePx = (36f * density).roundToInt()
        val marginPx = (4f * density).roundToInt()
        val iconPadPx = (8f * density).roundToInt()

        for (index in presets.indices) {
            if (isCollapsed && index != selectedIndex) continue

            val preset = presets[index]
            val isSelected = index == selectedIndex

            val slot = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(slotSizePx, slotSizePx).apply {
                    setMargins(marginPx, 0, marginPx, 0)
                }
                scaleX = if (isSelected) 1.07f else 1.0f
                scaleY = if (isSelected) 1.07f else 1.0f
                background = createSwatchDrawable(preset.colorArgb, isSelected)
                contentDescription = penTypeLabel(preset.penType)
                setOnClickListener {
                    if (isCollapsed) {
                        setCollapsed(false)
                        listener?.onCollapseToggled(false)
                    } else if (isLassoActive) {
                        isLassoActive = false
                        renderLassoButton()
                        selectedIndex = index
                        renderPenSlots()
                        listener?.onPenPresetSelected(index, preset)
                        listener?.onLassoModeToggled(false)
                    } else if (index == selectedIndex) {
                        listener?.onEditPenPresetRequested(index, preset)
                    } else {
                        selectedIndex = index
                        renderPenSlots()
                        listener?.onPenPresetSelected(index, preset)
                    }
                }
            }

            val iconView = ImageView(context).apply {
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
                setPadding(iconPadPx, iconPadPx, iconPadPx, iconPadPx)
                setImageResource(penIconRes(preset.penType))
                setColorFilter(contrastingIconTint(preset.colorArgb))
            }
            slot.addView(iconView)
            container.addView(slot)
        }
    }

    private fun renderEraserPill() {
        val isArea = eraserMode == EraserMode.AREA
        val bgColor = ContextCompat.getColor(
            context,
            if (isArea) R.color.cpdf_eraser_area_bg else R.color.cpdf_eraser_chip_bg
        )
        val fgColor = ContextCompat.getColor(
            context,
            if (isArea) R.color.cpdf_eraser_area_text else R.color.cpdf_eraser_chip_text
        )

        binding.btnEraserToggle.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 18f * density
            setColor(bgColor)
        }
        binding.ivEraserIcon.setColorFilter(fgColor)
        binding.tvEraserMode.setTextColor(fgColor)
        binding.tvEraserMode.text = context.getString(
            if (isArea) R.string.eraser_mode_area_short else R.string.eraser_mode_stroke_short
        )
    }

    private fun createSwatchDrawable(colorArgb: Int, selected: Boolean): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(colorArgb)
            val strokePx = if (selected) (2.5f * density).roundToInt() else (1f * density).roundToInt()
            val strokeCol = if (selected) primaryColor else 0x33000000
            setStroke(strokePx, strokeCol)
        }
    }

    private fun penIconRes(type: PenType): Int = when (type) {
        PenType.BALLPOINT -> R.drawable.ic_pen_ballpoint
        PenType.FOUNTAIN -> R.drawable.ic_pen_fountain
        PenType.HIGHLIGHTER -> R.drawable.ic_pen_highlighter
    }

    private fun penTypeLabel(type: PenType): String = when (type) {
        PenType.BALLPOINT -> context.getString(R.string.pen_type_ballpoint)
        PenType.FOUNTAIN -> context.getString(R.string.pen_type_fountain)
        PenType.HIGHLIGHTER -> context.getString(R.string.pen_type_highlighter)
    }

    private fun contrastingIconTint(bgArgb: Int): Int {
        val r = Color.red(bgArgb) / 255.0
        val g = Color.green(bgArgb) / 255.0
        val b = Color.blue(bgArgb) / 255.0
        val luminance = 0.299 * r + 0.587 * g + 0.114 * b
        return if (luminance > 0.62) 0xFF0F172A.toInt() else Color.WHITE
    }
}
