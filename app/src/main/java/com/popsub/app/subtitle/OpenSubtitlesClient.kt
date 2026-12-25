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

class OpenSubtitlesClient(private val apiKey: String = "") {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val baseUrl = "https://api.opensubtitles.com/api/v1"
    private val cinemetaBase = "https://v3-cinemeta.strem.io/catalog"
    private val publicSubsBase = "https://opensubtitles-v3.strem.io/subtitles"
    private val userAgent = "AuraSubtitle v1.3.0"

    private val episodeRegex = Regex("""(?i)\bS(\d{1,2})\s*E(\d{1,2})\b""")

    /**
     * Searches subtitles:
     * - Automatically uses the free, zero-API-key Cinemeta + OpenSubtitles v3 pipeline when no API key is set.
     * - Uses the official OpenSubtitles REST API v1 when a user provides their own API key.
     */
    suspend fun search(query: String, languages: String = "en"): Result<List<SubtitleResult>> =
        withContext(Dispatchers.IO) {
            if (apiKey.isNotBlank()) {
                val official = searchOfficialApi(query, languages)
                if (official.isSuccess && !official.getOrNull().isNullOrEmpty()) {
                    return@withContext official
                }
            }
            searchFreeNoKey(query)
        }

    suspend fun downloadSrt(item: SubtitleResult): Result<String> = withContext(Dispatchers.IO) {
        if (item.directUrl.isNotBlank()) {
            return@withContext fetchRawUrl(item.directUrl)
        }
        downloadViaOfficialApi(item.fileId)
    }

    private fun searchFreeNoKey(rawQuery: String): Result<List<SubtitleResult>> {
        return try {
            val epMatch = episodeRegex.find(rawQuery)
            val season = epMatch?.groupValues?.get(1)?.toIntOrNull()
            val episode = epMatch?.groupValues?.get(2)?.toIntOrNull()
            val cleanTitle = rawQuery.replace(episodeRegex, "").trim()
            if (cleanTitle.isEmpty()) {
                return Result.failure(IllegalStateException("Enter a movie or series name."))
            }

            val encoded = URLEncoder.encode(cleanTitle, "UTF-8")
            val isSeriesHint = season != null && episode != null

            // Look up IMDb ID from Cinemeta (series first if SxxExx is present, otherwise movie then series)
            val candidates = if (isSeriesHint) {
                fetchCinemetaCandidates("series", encoded) + fetchCinemetaCandidates("movie", encoded)
            } else {
                fetchCinemetaCandidates("movie", encoded) + fetchCinemetaCandidates("series", encoded)
            }

            if (candidates.isEmpty()) {
                return Result.success(emptyList())
            }

            val results = mutableListOf<SubtitleResult>()
            // Query up to top 2 matching titles so results stay fast and relevant
            for (cand in candidates.take(2)) {
                val subPath = if (cand.type == "series" && season != null && episode != null) {
                    "$publicSubsBase/series/${cand.imdbId}:$season:$episode.json"
                } else if (cand.type == "series") {
                    // Default to S1E1 if user searched a series name without episode number
                    "$publicSubsBase/series/${cand.imdbId}:1:1.json"
                } else {
                    "$publicSubsBase/movie/${cand.imdbId}.json"
                }

                val req = Request.Builder()
                    .url(subPath)
                    .header("User-Agent", userAgent)
                    .get()
                    .build()

                client.newCall(req).execute().use { response ->
                    if (!response.isSuccessful) return@use
                    val body = response.body?.string().orEmpty()
                    val subs = JSONObject(body).optJSONArray("subtitles") ?: return@use

                    var addedForTitle = 0
                    for (i in 0 until subs.length()) {
                        if (addedForTitle >= 8) break
                        val obj = subs.optJSONObject(i) ?: continue
                        val lang = obj.optString("lang", "").lowercase()
                        if (lang != "eng" && lang != "en") continue
                        val url = obj.optString("url", "")
                        if (url.isBlank()) continue

                        val idNum = obj.optString("id", "0").toIntOrNull() ?: (i + 1)
                        val label = when {
                            cand.type == "series" && season != null && episode != null ->
                                "${cand.name} (S${season}E${episode})"
                            cand.type == "series" -> "${cand.name} (S1E1)"
                            cand.year.isNotBlank() -> "${cand.name} (${cand.year})"
                            else -> cand.name
                        }

                        results.add(
                            SubtitleResult(
                                fileId = idNum,
                                title = label,
                                releaseName = "OpenSubtitles Free • #${addedForTitle + 1} (${cand.imdbId})",
                                language = "en",
                                downloadCount = 0,
                                hearingImpaired = obj.optString("SubHearingImpaired", "0") == "1",
                                directUrl = url
                            )
                        )
                        addedForTitle++
                    }
                }
                if (results.isNotEmpty()) break
            }

            Result.success(results)
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Free subtitle lookup failed: ${e.message}"))
        }
    }

    private data class MediaCandidate(
        val imdbId: String,
        val name: String,
        val year: String,
        val type: String
    )

    private fun fetchCinemetaCandidates(type: String, encodedQuery: String): List<MediaCandidate> {
        return try {
            val url = "$cinemetaBase/$type/top/search=$encodedQuery.json"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .get()
                .build()
            client.newCall(req).execute().use { response ->
                if (!response.isSuccessful) return emptyList()
                val metas = JSONObject(response.body?.string().orEmpty()).optJSONArray("metas")
                    ?: return emptyList()
                val list = mutableListOf<MediaCandidate>()
                for (i in 0 until minOf(metas.length(), 4)) {
                    val m = metas.optJSONObject(i) ?: continue
                    val id = m.optString("id", "")
                    val name = m.optString("name", "")
                    if (id.startsWith("tt") && name.isNotBlank()) {
                        list.add(
                            MediaCandidate(
                                imdbId = id,
                                name = name,
                                year = m.optString("releaseInfo", "").take(4),
                                type = type
                            )
                        )
                    }
                }
                list
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun fetchRawUrl(url: String): Result<String> {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .get()
                .build()
            client.newCall(req).execute().use { response ->
                if (!response.isSuccessful) {
                    return Result.failure(IllegalStateException("Download failed (HTTP ${response.code})."))
                }
                Result.success(response.body?.string().orEmpty())
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun searchOfficialApi(query: String, languages: String): Result<List<SubtitleResult>> {
        return try {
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
                    return Result.failure(IllegalStateException("HTTP ${response.code}"))
                }
                val root = JSONObject(body)
                val data = root.optJSONArray("data") ?: return Result.success(emptyList())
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

    private fun downloadViaOfficialApi(fileId: Int): Result<String> {
        if (apiKey.isBlank()) {
            return Result.failure(IllegalStateException("OpenSubtitles API key missing."))
        }
        return try {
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
                    return Result.failure(IllegalStateException("Download link failed (HTTP ${response.code})."))
                }
                JSONObject(body).optString("link", "")
            }

            if (downloadLink.isBlank()) {
                return Result.failure(IllegalStateException("Empty download link returned."))
            }

            fetchRawUrl(downloadLink)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
