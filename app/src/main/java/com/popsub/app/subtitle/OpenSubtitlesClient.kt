package com.popsub.app.subtitle

import com.popsub.app.data.SubtitleResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class OpenSubtitlesClient(private val apiKey: String) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val baseUrl = "https://api.opensubtitles.com/api/v1"
    private val userAgent = "PopSub v1.0.0"

    suspend fun search(query: String, languages: String = "en"): Result<List<SubtitleResult>> =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("OpenSubtitles API key is required. Add it in Settings or import a local .SRT file.")
                )
            }
            try {
                val encoded = URLEncoder.encode(query.trim(), "UTF-8")
                val url = "$baseUrl/subtitles?query=$encoded&languages=$languages&order_by=download_count&order_direction=desc"
                val request = Request.Builder()
                    .url(url)
                    .header("Api-Key", apiKey)
                    .header("User-Agent", userAgent)
                    .header("Accept", "application/json")
                    .get()
                    .build()

                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(
                            IllegalStateException("Search failed (HTTP ${response.code}). Check your API key.")
                        )
                    }
                    val root = JSONObject(body)
                    val data = root.optJSONArray("data") ?: return@withContext Result.success(emptyList())
                    val results = mutableListOf<SubtitleResult>()

                    for (i in 0 until minOf(data.length(), 15)) {
                        val item = data.optJSONObject(i) ?: continue
                        val attrs = item.optJSONObject("attributes") ?: continue
                        val files = attrs.optJSONArray("files") ?: continue
                        if (files.length() == 0) continue
                        val fileId = files.optJSONObject(0)?.optInt("file_id", 0) ?: 0
                        if (fileId == 0) continue

                        val feature = attrs.optJSONObject("feature_details")
                        val title = feature?.optString("movie_name")?.takeIf { it.isNotBlank() }
                            ?: feature?.optString("title")?.takeIf { it.isNotBlank() }
                            ?: query

                        results.add(
                            SubtitleResult(
                                fileId = fileId,
                                title = title,
                                releaseName = attrs.optString("release", "Subtitle #$fileId"),
                                language = attrs.optString("language", "en"),
                                downloadCount = attrs.optInt("download_count", 0),
                                hearingImpaired = attrs.optBoolean("hearing_impaired", false)
                            )
                        )
                    }
                    Result.success(results)
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun downloadSrt(fileId: Int): Result<String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("OpenSubtitles API key missing."))
        }
        try {
            val payload = JSONObject().put("file_id", fileId).toString()
            val postReq = Request.Builder()
                .url("$baseUrl/download")
                .header("Api-Key", apiKey)
                .header("User-Agent", userAgent)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()

            val downloadLink = client.newCall(postReq).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("Download link failed (HTTP ${response.code}).")
                    )
                }
                JSONObject(body).optString("link", "")
            }

            if (downloadLink.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Empty download link returned."))
            }

            val fileReq = Request.Builder()
                .url(downloadLink)
                .header("User-Agent", userAgent)
                .get()
                .build()

            client.newCall(fileReq).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("Failed to fetch subtitle file (HTTP ${response.code}).")
                    )
                }
                Result.success(response.body?.string().orEmpty())
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
