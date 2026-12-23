package com.popsub.app.subtitle

import android.content.Context
import com.popsub.app.data.SubtitleCue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class SubtitleTranslator(private val context: Context) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val separator = " ||| "

    /**
     * Translates cues in fast batches using the lightweight Google Translate endpoint.
     * Supports progress callbacks and local disk caching per movie+language key.
     */
    suspend fun translateCues(
        cues: List<SubtitleCue>,
        targetLang: String,
        cacheKey: String? = null,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): List<SubtitleCue> = withContext(Dispatchers.IO) {
        if (cues.isEmpty()) return@withContext emptyList()

        // Check local cache first so each movie is only translated once
        if (!cacheKey.isNullOrBlank()) {
            val cached = loadFromCache(cacheKey, targetLang)
            if (!cached.isNullOrEmpty()) {
                onProgress(cached.size, cached.size)
                return@withContext cached
            }
        }

        val result = ArrayList<SubtitleCue>(cues.size)
        val batchSize = 20
        val chunks = cues.chunked(batchSize)
        var done = 0

        for (chunk in chunks) {
            val joined = chunk.joinToString(separator) {
                it.originalText.replace("\n", " ").trim()
            }
            val translatedBatch = translateText(joined, targetLang)
            val splitParts = translatedBatch
                ?.split(Regex("""\s*\|\|\|\s*"""))
                ?.map { it.trim() }

            if (splitParts != null && splitParts.size == chunk.size) {
                for (i in chunk.indices) {
                    result.add(chunk[i].copy(translatedText = splitParts[i]))
                }
            } else {
                // Fallback: translate cue-by-cue so alignment never breaks
                for (cue in chunk) {
                    val single = translateText(cue.originalText.replace("\n", " "), targetLang)
                    result.add(cue.copy(translatedText = single ?: cue.originalText))
                    delay(40)
                }
            }

            done += chunk.size
            onProgress(done.coerceAtMost(cues.size), cues.size)
            delay(80)
        }

        if (!cacheKey.isNullOrBlank()) {
            saveToCache(cacheKey, targetLang, result)
        }

        result
    }

    private fun translateText(text: String, targetLang: String): String? {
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
