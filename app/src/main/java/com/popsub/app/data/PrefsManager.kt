package com.popsub.app.data

import android.content.Context
import android.content.SharedPreferences

class PrefsManager(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("popsub_prefs", Context.MODE_PRIVATE)

    var targetLanguage: String
        get() = prefs.getString("target_lang", "fa") ?: "fa"
        set(value) = prefs.edit().putString("target_lang", value).apply()

    var openSubtitlesApiKey: String
        get() = prefs.getString("opensub_api_key", "") ?: ""
        set(value) = prefs.edit().putString("opensub_api_key", value.trim()).apply()

    var dualSubtitles: Boolean
        get() = prefs.getBoolean("dual_subs", true)
        set(value) = prefs.edit().putBoolean("dual_subs", value).apply()

    var textSizeSp: Float
        get() = prefs.getFloat("text_size_sp", 18f)
        set(value) = prefs.edit().putFloat("text_size_sp", value.coerceIn(13f, 28f)).apply()

    var bgOpacityPercent: Int
        get() = prefs.getInt("bg_opacity", 75)
        set(value) = prefs.edit().putInt("bg_opacity", value.coerceIn(0, 95)).apply()

    var autoSyncMedia: Boolean
        get() = prefs.getBoolean("auto_sync_media", true)
        set(value) = prefs.edit().putBoolean("auto_sync_media", value).apply()

    var overlayX: Int
        get() = prefs.getInt("overlay_x", 0)
        set(value) = prefs.edit().putInt("overlay_x", value).apply()

    var overlayY: Int
        get() = prefs.getInt("overlay_y", 220)
        set(value) = prefs.edit().putInt("overlay_y", value).apply()

    var textColorIndex: Int
        get() = prefs.getInt("text_color_idx", 0)
        set(value) = prefs.edit().putInt("text_color_idx", value).apply()

    var userEmail: String
        get() = prefs.getString("user_email", "")?.trim() ?: ""
        set(value) = prefs.edit().putString("user_email", value.trim()).apply()

    var vipUnlocked: Boolean
        get() = prefs.getBoolean("vip_unlocked", false)
        set(value) = prefs.edit().putBoolean("vip_unlocked", value).apply()
}
