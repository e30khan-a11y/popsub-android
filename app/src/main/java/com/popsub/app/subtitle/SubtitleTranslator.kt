package com.popsub.app.subtitle

import android.content.Context
import com.popsub.app.data.SubtitleCue
import com.popsub.app.data.SupportedLanguages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class SubtitleTranslator(private val context: Context) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()

    private val separator = " ||| "
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    /**
     * Translates cues in fast batches.
     * - When [geminiApiKey] is provided, uses Google Gemini 2.5 Flash AI for natural movie/subtitle translation
     *   (with automatic fallback to Google Translate GTX if any batch fails).
     * - When [secondaryLang] is set to a non-Original language (and dual subtitles are enabled),
     *   also populates [SubtitleCue.secondaryText] in that second language.
     */
    suspend fun translateCues(
        cues: List<SubtitleCue>,
        targetLang: String,
        secondaryLang: String = SupportedLanguages.ORIGINAL_CODE,
        geminiApiKey: String = "",
        cacheKey: String? = null,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): List<SubtitleCue> = withContext(Dispatchers.IO) {
        if (cues.isEmpty()) return@withContext emptyList()

        val cleanGeminiKey = geminiApiKey.trim()
        val useGemini = cleanGeminiKey.length > 10
        val needSecondary = secondaryLang != SupportedLanguages.ORIGINAL_CODE && secondaryLang != targetLang
        val engineTag = if (useGemini) "ai_v3" else "free_v3"
        val fullLangTag = if (needSecondary) "${targetLang}_${secondaryLang}_${engineTag}" else "${targetLang}_${engineTag}"

        // Check local cache first so each movie+language+engine is only translated once
        if (!cacheKey.isNullOrBlank()) {
            val cached = loadFromCache(cacheKey, fullLangTag)
            if (!cached.isNullOrEmpty()) {
                onProgress(cached.size, cached.size)
                return@withContext cached
            }
        }

        val totalSteps = if (needSecondary) cues.size * 2 else cues.size
        var doneSteps = 0

        val primaryTexts = translateAllLines(
            lines = cues.map { it.originalText.replace("\n", " ").trim() },
            targetLang = targetLang,
            geminiApiKey = if (useGemini) cleanGeminiKey else ""
        ) { batchDone ->
            doneSteps += batchDone
            onProgress(doneSteps.coerceAtMost(totalSteps), totalSteps)
        }

        val secondaryTexts = if (needSecondary) {
            translateAllLines(
                lines = cues.map { it.originalText.replace("\n", " ").trim() },
                targetLang = secondaryLang,
                geminiApiKey = if (useGemini) cleanGeminiKey else ""
            ) { batchDone ->
                doneSteps += batchDone
                onProgress(doneSteps.coerceAtMost(totalSteps), totalSteps)
            }
        } else {
            null
        }

        val result = ArrayList<SubtitleCue>(cues.size)
        var primaryChanged = 0
        var secondaryChanged = 0
        for (i in cues.indices) {
            val orig = cues[i].originalText.replace("\n", " ").trim()
            val pText = primaryTexts.getOrNull(i).orEmpty().ifBlank { cues[i].originalText }
            if (!pText.equals(orig, ignoreCase = true)) primaryChanged++
            val sText = when {
                needSecondary -> {
                    val v = secondaryTexts?.getOrNull(i).orEmpty().ifBlank { cues[i].originalText }
                    if (!v.equals(orig, ignoreCase = true)) secondaryChanged++
                    v
                }
                secondaryLang == targetLang -> pText
                else -> ""
            }
            result.add(cues[i].copy(translatedText = pText, secondaryText = sText))
        }

        // Only cache if translation actually succeeded (never cache failed English fallbacks!)
        val primaryOk = (targetLang == "en") || (primaryChanged > 0)
        val secondaryOk = (!needSecondary) || (secondaryLang == "en") || (secondaryChanged > 0)
        if (!cacheKey.isNullOrBlank() && primaryOk && secondaryOk) {
            saveToCache(cacheKey, fullLangTag, result)
        }

        result
    }

    private suspend fun translateAllLines(
        lines: List<String>,
        targetLang: String,
        geminiApiKey: String,
        onBatchDone: (Int) -> Unit
    ): List<String> {
        val output = ArrayList<String>(lines.size)
        val batchSize = if (geminiApiKey.isNotEmpty()) 25 else 15
        val chunks = lines.chunked(batchSize)

        for (chunk in chunks) {
            var batchTranslated: List<String>? = null

            // 1) Try Google Gemini AI if user provided an API key
            if (geminiApiKey.isNotEmpty()) {
                batchTranslated = translateBatchWithGemini(chunk, targetLang, geminiApiKey)
            }

            // 2) Try fast clients5.google.com batch endpoint (reliable on mobile IPs)
            if (batchTranslated == null) {
                val joined = chunk.joinToString(separator)
                val translatedBatch = translateTextClients5(joined, targetLang)
                    ?: translateTextGtx(joined, targetLang)
                val splitParts = translatedBatch
                    ?.split(Regex("""\s*\|\|\|\s*"""))
                    ?.map { it.trim() }
                if (splitParts != null && splitParts.size == chunk.size) {
                    batchTranslated = splitParts
                }
            }

            if (batchTranslated != null && batchTranslated.size == chunk.size) {
                output.addAll(batchTranslated)
            } else {
                // 3) Cue-by-cue cascade: clients5 -> GTX -> MyMemory official free API
                for (line in chunk) {
                    val single = translateTextClients5(line, targetLang)
                        ?: translateTextGtx(line, targetLang)
                        ?: translateTextMyMemory(line, targetLang)
                    output.add(single ?: line)
                    delay(45)
                }
            }

            onBatchDone(chunk.size)
            delay(80)
        }
        return output
    }

    private fun translateBatchWithGemini(
        lines: List<String>,
        targetLangCode: String,
        apiKey: String
    ): List<String>? {
        return try {
            val langName = SupportedLanguages.byCode(targetLangCode).displayName
            val inputArr = JSONArray()
            lines.forEach { inputArr.put(it) }

            val prompt = buildString {
                append("Translate these movie subtitle lines naturally into ")
                append(langName)
                append(" (language code: ")
                append(targetLangCode)
                append("). Keep slang, tone, and conciseness natural for subtitles. ")
                append("Return ONLY a valid JSON array of strings with the EXACT same length (")
                append(lines.size)
                append(" items) in the exact same order.\n")
                append(inputArr.toString())
            }

            val reqJson = JSONObject().apply {
                put("contents", JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(
                        JSONObject().put("text", prompt)
                    ))
                ))
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.2)
                    put("responseMimeType", "application/json")
                })
            }

            val url =
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"
            val request = Request.Builder()
                .url(url)
                .post(reqJson.toString().toRequestBody(jsonMediaType))
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val root = JSONObject(body)
                val text = root.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?.optJSONObject(0)
                    ?.optString("text", "")
                    ?.trim()
                    .orEmpty()
                if (text.isEmpty()) return null

                val cleanJson = text
                    .removePrefix("```json")
                    .removePrefix("```")
                    .removeSuffix("```")
                    .trim()
                val arr = JSONArray(cleanJson)
                if (arr.length() != lines.size) return null

                List(arr.length()) { idx -> arr.optString(idx, lines[idx]).trim() }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun translateTextClients5(text: String, targetLang: String): String? {
        if (text.isBlank()) return ""
        return try {
            val encoded = URLEncoder.encode(text, "UTF-8")
            val url =
                "https://clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=auto&tl=$targetLang&q=$encoded"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string()?.trim() ?: return null
                if (!body.startsWith("[")) return null
                val root = JSONArray(body)
                if (root.length() == 0) return null
                val first = root.opt(0)
                when (first) {
                    is JSONArray -> first.optString(0, "").trim().takeIf { it.isNotEmpty() }
                    is String -> first.trim().takeIf { it.isNotEmpty() }
                    else -> null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun translateTextMyMemory(text: String, targetLang: String): String? {
        if (text.isBlank()) return ""
        return try {
            val encoded = URLEncoder.encode(text.take(480), "UTF-8")
            val tl = if (targetLang.equals("zh-CN", ignoreCase = true)) "zh-CN" else targetLang
            val url = "https://api.mymemory.translated.net/get?q=$encoded&langpair=en|$tl"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "AuraSubtitle/1.6")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string()?.trim() ?: return null
                if (!body.startsWith("{")) return null
                val root = JSONObject(body)
                if (root.optInt("responseStatus", 0) != 200) return null
                val translated = root.optJSONObject("responseData")
                    ?.optString("translatedText", "")
                    ?.trim()
                    .orEmpty()
                if (translated.isEmpty() || translated.contains("MYMEMORY WARNING", ignoreCase = true)) {
                    null
                } else {
                    translated
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun translateTextGtx(text: String, targetLang: String): String? {
        if (text.isBlank()) return ""
        return try {
            val encoded = URLEncoder.encode(text, "UTF-8")
            val url =
                "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=$targetLang&dt=t&q=$encoded"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val root = JSONArray(body)
                val sentences = root.optJSONArray(0) ?: return null
                val sb = StringBuilder()
                for (i in 0 until sentences.length()) {
                    val pair = sentences.optJSONArray(i) ?: continue
                    sb.append(pair.optString(0, ""))
                }
                sb.toString().trim()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun cacheFile(cacheKey: String, targetLang: String): File {
        val safeKey = cacheKey.replace(Regex("""[^a-zA-Z0-9_-]"""), "_").take(80)
        val dir = File(context.cacheDir, "sub_cache")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "${safeKey}_${targetLang}.json")
    }

    private fun loadFromCache(cacheKey: String, targetLang: String): List<SubtitleCue>? {
        return try {
            val file = cacheFile(cacheKey, targetLang)
            if (!file.exists()) return null
            SubtitleParser.fromJson(file.readText())
        } catch (_: Exception) {
            null
        }
    }

    private fun saveToCache(cacheKey: String, targetLang: String, cues: List<SubtitleCue>) {
        try {
            val file = cacheFile(cacheKey, targetLang)
            file.writeText(SubtitleParser.toJson(cues))
        } catch (_: Exception) {
            // Non-fatal cache write error
        }
    }
}
