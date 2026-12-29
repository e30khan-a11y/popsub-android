package com.popsub.app.data

data class SubtitleCue(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val originalText: String,
    val translatedText: String = "",
    val secondaryText: String = ""
)

data class SubtitleResult(
    val fileId: Int,
    val title: String,
    val releaseName: String,
    val language: String,
    val downloadCount: Int,
    val hearingImpaired: Boolean,
    val directUrl: String = ""
)

data class ActiveMediaInfo(
    val title: String,
    val appName: String,
    val packageName: String,
    val positionMs: Long,
    val durationMs: Long,
    val isPlaying: Boolean,
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class LanguageOption(
    val code: String,
    val displayName: String,
    val isRtl: Boolean = false
)

object SupportedLanguages {
    const val ORIGINAL_CODE = "orig"
    val originalOption = LanguageOption(ORIGINAL_CODE, "Original (Default)", isRtl = false)

    val all = listOf(
        LanguageOption("fa", "Persian (فارسی)", isRtl = true),
        LanguageOption("en", "English"),
        LanguageOption("es", "Spanish (Español)"),
        LanguageOption("ar", "Arabic (العربية)", isRtl = true),
        LanguageOption("zh-CN", "Chinese Simplified (中文)"),
        LanguageOption("tr", "Turkish (Türkçe)"),
        LanguageOption("fr", "French (Français)"),
        LanguageOption("de", "German (Deutsch)"),
        LanguageOption("ru", "Russian (Русский)"),
        LanguageOption("pt", "Portuguese (Português)"),
        LanguageOption("hi", "Hindi (हिन्दी)"),
        LanguageOption("ko", "Korean (한국어)"),
        LanguageOption("ja", "Japanese (日本語)"),
        LanguageOption("it", "Italian (Italiano)"),
        LanguageOption("vi", "Vietnamese (Tiếng Việt)")
    )

    val dualOptions: List<LanguageOption> = listOf(originalOption) + all

    fun byCode(code: String): LanguageOption =
        all.find { it.code == code } ?: all.first()

    fun byCodeOrOriginal(code: String): LanguageOption =
        if (code == ORIGINAL_CODE) originalOption else byCode(code)
}
