package com.dundueni.app.feature.floatingbutton

import android.content.Context
import android.content.SharedPreferences

/** Shared settings used by the Settings screen, floating overlay, and inspection result UI. */
data class FloatingButtonPreferences(
    val sizeDp: Int,
    val opacity: Float,
    val menuTextScale: Float,
    val hapticsEnabled: Boolean,
) {
    companion object {
        const val PREFERENCES_NAME = "dundueni_settings"
        const val KEY_ENABLED = "floating_button_enabled"
        const val KEY_SIZE = "button_size"
        const val KEY_OPACITY = "button_opacity"
        const val KEY_FONT_SCALE = "font_scale"
        const val KEY_FONT_SIZE = "font_size"
        const val KEY_HAPTICS = "haptics"
        const val KEY_EASY_MODE = "easy_mode"

        fun read(context: Context): FloatingButtonPreferences {
            val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            val sizeDp = buttonSizeDp(preferences.getString(KEY_SIZE, "보통"))
            return FloatingButtonPreferences(
                sizeDp = sizeDp,
                opacity = buttonOpacity(preferences.getFloat(KEY_OPACITY, .85f)),
                menuTextScale = (sizeDp / 72f).coerceIn(.7f, 1.5f),
                hapticsEnabled = preferences.getBoolean(KEY_HAPTICS, true),
            )
        }

        internal fun buttonSizeDp(size: String?): Int = when (size) {
            "작게" -> 56
            "크게" -> 88
            else -> 72
        }

        internal fun buttonOpacity(opacity: Float): Float = opacity.coerceIn(.25f, 1f)

        internal fun readFontSize(preferences: SharedPreferences): String {
            preferences.getString(KEY_FONT_SIZE, null)?.let { return it }
            val legacyScale = preferences.getFloat(KEY_FONT_SCALE, 1f)
            return when {
                legacyScale < .93f -> "작게"
                legacyScale > 1.08f -> "크게"
                else -> "보통"
            }
        }

        fun appTextScale(context: Context): Float {
            val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            return when (readFontSize(preferences)) {
                "작게" -> 1f
                "크게" -> 1.4f
                else -> 1.2f
            }
        }
    }
}
