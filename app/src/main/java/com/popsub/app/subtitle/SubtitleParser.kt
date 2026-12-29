package com.popsub.app.subtitle

import com.popsub.app.data.SubtitleCue
import org.json.JSONArray
import org.json.JSONObject

object SubtitleParser {
    private val timeRegex = Regex(
        """(\d{1,2}):(\d{2}):(\d{2})[,.](\d{3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{3})"""
    )
    private val htmlTagRegex = Regex("""<[^>]+>""")
    private val assTagRegex = Regex("""\{[^}]+\}""")

    fun parse(rawContent: String): List<SubtitleCue> {
        val cleaned = rawContent
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")

        val blocks = cleaned.split(Regex("""\n{2,}"""))
        val cues = mutableListOf<SubtitleCue>()
        var idx = 1

        for (block in blocks) {
            val lines = block.trim().lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue

            val timeLineIndex = lines.indexOfFirst { timeRegex.containsMatchIn(it) }
            if (timeLineIndex == -1) continue

            val match = timeRegex.find(lines[timeLineIndex]) ?: continue
            val startMs = toMillis(
                match.groupValues[1].toLong(),
                match.groupValues[2].toLong(),
                match.groupValues[3].toLong(),
                match.groupValues[4].toLong()
            )
            val endMs = toMillis(
                match.groupValues[5].toLong(),
                match.groupValues[6].toLong(),
                match.groupValues[7].toLong(),
                match.groupValues[8].toLong()
            )

            val textLines = lines.drop(timeLineIndex + 1)
            val text = textLines
                .joinToString("\n")
                .replace(htmlTagRegex, "")
                .replace(assTagRegex, "")
                .trim()

            if (text.isNotEmpty() && endMs > startMs) {
                cues.add(
                    SubtitleCue(
                        index = idx++,
                        startMs = startMs,
                        endMs = endMs,
                        originalText = text
                    )
                )
            }
        }
        return cues.sortedBy { it.startMs }
    }

    private fun toMillis(h: Long, m: Long, s: Long, ms: Long): Long =
        (((h * 60) + m) * 60 + s) * 1000 + ms

    fun formatTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalSeconds = safe / 1000
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return if (h > 0) {
            String.format("%d:%02d:%02d", h, m, s)
        } else {
            String.format("%02d:%02d", m, s)
        }
    }

    fun toJson(cues: List<SubtitleCue>): String {
        val arr = JSONArray()
        for (cue in cues) {
            val obj = JSONObject()
            obj.put("i", cue.index)
            obj.put("s", cue.startMs)
            obj.put("e", cue.endMs)
            obj.put("o", cue.originalText)
            obj.put("t", cue.translatedText)
            if (cue.secondaryText.isNotEmpty()) {
                obj.put("s2", cue.secondaryText)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    fun fromJson(json: String): List<SubtitleCue> {
        val arr = JSONArray(json)
        val result = ArrayList<SubtitleCue>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            result.add(
                SubtitleCue(
                    index = obj.optInt("i", i + 1),
                    startMs = obj.optLong("s", 0L),
                    endMs = obj.optLong("e", 0L),
                    originalText = obj.optString("o", ""),
                    translatedText = obj.optString("t", ""),
                    secondaryText = obj.optString("s2", "")
                )
            )
        }
        return result
    }

    /**
     * Built-in sample subtitle so the user can test the floating pop-up overlay instantly.
     */
    fun demoSrt(): String = """
        1
        00:00:00,500 --> 00:00:03,800
        Welcome to PopSub! This is your floating subtitle overlay.

        2
        00:00:04,200 --> 00:00:07,800
        You can drag me anywhere on the screen while watching a movie.

        3
        00:00:08,200 --> 00:00:12,000
        Use the -0.5s and +0.5s buttons to sync subtitles with any video.

        4
        00:00:12,400 --> 00:00:16,200
        Tap the lock icon so touches pass straight through to the video player.

        5
        00:00:16,600 --> 00:00:20,500
        Toggle Dual Subtitles to learn English while enjoying your favorite films!

        6
        00:00:21,000 --> 00:00:25,000
        Everything runs smoothly on top of Netflix, YouTube, VLC, or MX Player.

        7
        00:00:25,500 --> 00:00:29,500
        Ready? Search a movie or import an .SRT file to start watching.
    """.trimIndent()
}
