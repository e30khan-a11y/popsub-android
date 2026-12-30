package com.popsub.app.data

import android.content.Context
import android.content.SharedPreferences

class PrefsManager(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("popsub_prefs", Context.MODE_PRIVATE)

    companion object {
        // 7 font sizes with "Normal" (index 3 = 18sp) right in the middle
        val FONT_SIZES_SP = listOf(12f, 14f, 16f, 18f, 21f, 24f, 28f)
        val FONT_SIZE_LABELS = listOf("Tiny", "Small", "Compact", "Normal", "Large", "X-Large", "Huge")

        // 6 discrete opacity steps: 0, 20, 40, 60, 80, 100
        val OPACITY_STEPS = listOf(0, 20, 40, 60, 80, 100)

        // 6 free preset subtitle colors
        val PRESET_COLORS = listOf(
            0xFFFFFFFF.toInt(), // White
            0xFFFDE047.toInt(), // Yellow
            0xFF67E8F9.toInt(), // Cyan
            0xFF86EFAC.toInt(), // Green
            0xFFFB923C.toInt(), // Orange
            0xFFF472B6.toInt()  // Pink
        )

        fun nearestFontIndex(sp: Float): Int =
            FONT_SIZES_SP.indices.minByOrNull { kotlin.math.abs(FONT_SIZES_SP[it] - sp) } ?: 3

        fun nearestOpacityIndex(pct: Int): Int =
            OPACITY_STEPS.indices.minByOrNull { kotlin.math.abs(OPACITY_STEPS[it] - pct) } ?: 4
    }

    var targetLanguage: String
        get() = prefs.getString("target_lang", "fa") ?: "fa"
        set(value) = prefs.edit().putString("target_lang", value).apply()

    var secondaryLanguage: String
        get() = prefs.getString("secondary_lang", SupportedLanguages.ORIGINAL_CODE)
            ?: SupportedLanguages.ORIGINAL_CODE
        set(value) = prefs.edit().putString("secondary_lang", value).apply()

    var geminiApiKey: String
        get() = prefs.getString("gemini_api_key", "") ?: ""
        set(value) = prefs.edit().putString("gemini_api_key", value.trim()).apply()

    var openSubtitlesApiKey: String
        get() = prefs.getString("opensub_api_key", "") ?: ""
        set(value) = prefs.edit().putString("opensub_api_key", value.trim()).apply()

    var dualSubtitles: Boolean
        get() = prefs.getBoolean("dual_subs", true)
        set(value) = prefs.edit().putBoolean("dual_subs", value).apply()

    var textSizeSp: Float
        get() {
            val saved = prefs.getFloat("text_size_sp", 18f)
            return FONT_SIZES_SP[nearestFontIndex(saved)]
        }
        set(value) {
            val snapped = FONT_SIZES_SP[nearestFontIndex(value)]
            prefs.edit().putFloat("text_size_sp", snapped).apply()
        }

    var textSizeIndex: Int
        get() = nearestFontIndex(textSizeSp)
        set(index) {
            textSizeSp = FONT_SIZES_SP[index.coerceIn(0, FONT_SIZES_SP.lastIndex)]
        }

    var bgOpacityPercent: Int
        get() {
            val saved = prefs.getInt("bg_opacity", 80)
            return OPACITY_STEPS[nearestOpacityIndex(saved)]
        }
        set(value) {
            val snapped = OPACITY_STEPS[nearestOpacityIndex(value)]
            prefs.edit().putInt("bg_opacity", snapped).apply()
        }

    var opacityStepIndex: Int
        get() = nearestOpacityIndex(bgOpacityPercent)
        set(index) {
            bgOpacityPercent = OPACITY_STEPS[index.coerceIn(0, OPACITY_STEPS.lastIndex)]
        }

    var autoSyncMedia: Boolean
        get() = prefs.getBoolean("auto_sync_media", true)
        set(value) = prefs.edit().putBoolean("auto_sync_media", value).apply()

    var overlayX: Int
        get() = prefs.getInt("overlay_x", 0)
        set(value) = prefs.edit().putInt("overlay_x", value).apply()

    var overlayY: Int
        get() = prefs.getInt("overlay_y", 220)
        set(value) = prefs.edit().putInt("overlay_y", value).apply()

    var appLanguage: String
        get() = prefs.getString("app_ui_lang", "en") ?: "en"
        set(value) = prefs.edit().putString("app_ui_lang", value).apply()

    var overlayScale: Float
        get() = prefs.getFloat("overlay_scale", 1.0f).coerceIn(0.75f, 1.35f)
        set(value) = prefs.edit().putFloat("overlay_scale", value.coerceIn(0.75f, 1.35f)).apply()

    var secondaryTextSizeIndex: Int
        get() = prefs.getInt("sec_text_size_idx", 1).coerceIn(0, FONT_SIZES_SP.lastIndex)
        set(index) = prefs.edit().putInt("sec_text_size_idx", index.coerceIn(0, FONT_SIZES_SP.lastIndex)).apply()

    val secondaryTextSizeSp: Float
        get() = FONT_SIZES_SP[secondaryTextSizeIndex]

    var secondaryColorIndex: Int
        get() = prefs.getInt("sec_color_idx", 0)
        set(value) = prefs.edit().putInt("sec_color_idx", value).apply()

    var useSecondaryCustomColor: Boolean
        get() = prefs.getBoolean("use_sec_custom_color", false)
        set(value) = prefs.edit().putBoolean("use_sec_custom_color", value).apply()

    var secondaryCustomColor: Int
        get() = prefs.getInt("sec_custom_color", 0xFFCBD5E1.toInt())
        set(value) = prefs.edit().putInt("sec_custom_color", value).apply()

    fun effectiveSecondaryTextColor(): Int {
        if (vipUnlocked && useSecondaryCustomColor) return secondaryCustomColor
        return if (secondaryColorIndex == 0 && !prefs.contains("sec_color_idx")) {
            0xFFCBD5E1.toInt()
        } else {
            PRESET_COLORS[secondaryColorIndex.coerceIn(0, PRESET_COLORS.lastIndex)]
        }
    }

    var textColorIndex: Int
        get() = prefs.getInt("text_color_idx", 0)
        set(value) = prefs.edit().putInt("text_color_idx", value).apply()

    var useCustomTextColor: Boolean
        get() = prefs.getBoolean("use_custom_text_color", false)
        set(value) = prefs.edit().putBoolean("use_custom_text_color", value).apply()

    var customTextColor: Int
        get() = prefs.getInt("custom_text_color", 0xFFFFFFFF.toInt())
        set(value) = prefs.edit().putInt("custom_text_color", value).apply()

    fun effectiveTextColor(): Int {
        if (vipUnlocked && useCustomTextColor) return customTextColor
        return PRESET_COLORS[textColorIndex.coerceIn(0, PRESET_COLORS.lastIndex)]
    }

    val isDualEffective: Boolean
        get() = vipUnlocked && dualSubtitles

    val isAutoSyncEffective: Boolean
        get() = vipUnlocked && autoSyncMedia

    val effectiveGeminiApiKey: String
        get() = if (vipUnlocked) geminiApiKey else ""

    var userEmail: String
        get() = prefs.getString("user_email", "")?.trim() ?: ""
        set(value) = prefs.edit().putString("user_email", value.trim()).apply()

    var vipUnlocked: Boolean
        get() = prefs.getBoolean("vip_unlocked", false)
        set(value) = prefs.edit().putBoolean("vip_unlocked", value).apply()
}
