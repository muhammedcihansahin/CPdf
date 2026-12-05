package com.cpdf.app.editor

import android.content.Context
import android.view.LayoutInflater
import com.cpdf.app.BuildConfig
import com.cpdf.app.R
import com.cpdf.app.databinding.DialogGestureGuideBinding
import com.cpdf.app.model.EraserMode
import com.cpdf.app.model.GestureConfig
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.roundToInt
import kotlin.math.roundToLong

object GestureGuideDialog {

    private const val PREFS_NAME = "cpdf_prefs"
    private const val KEY_DRAW_GRACE_MS = "draw_grace_window_ms"
    private const val KEY_STYLUS_DIRECT = "stylus_direct_write"
    private const val KEY_ERASER_MODE = "active_eraser_mode"
    private const val KEY_HAS_SEEN_GUIDE = "has_seen_gesture_guide"

    fun showIfFirstLaunch(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_HAS_SEEN_GUIDE, false)) {
            show(context)
        }
    }

    fun show(
        context: Context,
        onSettingsChanged: ((GestureConfig, EraserMode) -> Unit)? = null
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val initialGraceMs = prefs.getLong(KEY_DRAW_GRACE_MS, 800L).coerceIn(0L, 5000L)
        val initialStylusDirect = prefs.getBoolean(KEY_STYLUS_DIRECT, true)
        val initialEraserMode = runCatching {
            EraserMode.valueOf(
                prefs.getString(KEY_ERASER_MODE, EraserMode.STROKE.name) ?: EraserMode.STROKE.name
            )
        }.getOrDefault(EraserMode.STROKE)

        val binding = DialogGestureGuideBinding.inflate(LayoutInflater.from(context))
        binding.tvGuideVersion.text = context.getString(
            R.string.app_version_format,
            BuildConfig.VERSION_NAME
        )

        val snappedGrace = ((initialGraceMs.coerceIn(0L, 2500L) / 100f).roundToInt() * 100f)
            .coerceIn(0f, 2500f)
        binding.sliderGuideGrace.value = snappedGrace
        binding.tvGuideGraceValue.text = formatGrace(context, snappedGrace.roundToLong())
        binding.sliderGuideGrace.addOnChangeListener { _, value, _ ->
            binding.tvGuideGraceValue.text = formatGrace(context, value.roundToLong())
        }

        if (initialEraserMode == EraserMode.AREA) {
            binding.chipGuideEraserArea.isChecked = true
        } else {
            binding.chipGuideEraserStroke.isChecked = true
        }
        binding.switchGuideStylus.isChecked = initialStylusDirect

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.gesture_guide_dialog_title)
            .setView(binding.root)
            .setPositiveButton(R.string.gesture_guide_done_button) { _, _ ->
                val newGraceMs = binding.sliderGuideGrace.value.roundToLong().coerceIn(0L, 5000L)
                val newStylusDirect = binding.switchGuideStylus.isChecked
                val newEraserMode = if (binding.chipGuideEraserArea.isChecked) {
                    EraserMode.AREA
                } else {
                    EraserMode.STROKE
                }

                prefs.edit()
                    .putLong(KEY_DRAW_GRACE_MS, newGraceMs)
                    .putBoolean(KEY_STYLUS_DIRECT, newStylusDirect)
                    .putString(KEY_ERASER_MODE, newEraserMode.name)
                    .putBoolean(KEY_HAS_SEEN_GUIDE, true)
                    .apply()

                val updatedConfig = GestureConfig(
                    drawGraceWindowMs = newGraceMs,
                    stylusDirectWrite = newStylusDirect,
                    defaultEraserMode = newEraserMode
                )
                onSettingsChanged?.invoke(updatedConfig, newEraserMode)
            }
            .setOnDismissListener {
                if (!prefs.getBoolean(KEY_HAS_SEEN_GUIDE, false)) {
                    prefs.edit().putBoolean(KEY_HAS_SEEN_GUIDE, true).apply()
                }
            }
            .show()
    }

    private fun formatGrace(context: Context, ms: Long): String {
        return if (ms <= 0L) {
            context.getString(R.string.gesture_settings_grace_off)
        } else {
            context.getString(R.string.gesture_settings_grace_seconds, ms / 1000f)
        }
    }
}
