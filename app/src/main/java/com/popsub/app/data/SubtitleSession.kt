package com.popsub.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object SubtitleSession {
    private val _cues = MutableStateFlow<List<SubtitleCue>>(emptyList())
    val cues: StateFlow<List<SubtitleCue>> = _cues

    private val _movieTitle = MutableStateFlow("")
    val movieTitle: StateFlow<String> = _movieTitle

    private val _activeMedia = MutableStateFlow<ActiveMediaInfo?>(null)
    val activeMedia: StateFlow<ActiveMediaInfo?> = _activeMedia

    private val _overlayRunning = MutableStateFlow(false)
    val overlayRunning: StateFlow<Boolean> = _overlayRunning

    fun setLoadedSubtitles(title: String, loadedCues: List<SubtitleCue>) {
        _movieTitle.value = title
        _cues.value = loadedCues
    }

    fun updateActiveMedia(info: ActiveMediaInfo?) {
        _activeMedia.value = info
    }

    fun setOverlayRunning(running: Boolean) {
        _overlayRunning.value = running
    }

    /**
     * Binary search for the subtitle cue active at [positionMs].
     */
    fun findCueAt(cuesList: List<SubtitleCue>, positionMs: Long): SubtitleCue? {
        if (cuesList.isEmpty()) return null
        var low = 0
        var high = cuesList.lastIndex
        var candidate = -1

        while (low <= high) {
            val mid = (low + high) ushr 1
            if (cuesList[mid].startMs <= positionMs) {
                candidate = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }

        return if (candidate >= 0 && positionMs <= cuesList[candidate].endMs) {
            cuesList[candidate]
        } else {
            null
        }
    }
}
