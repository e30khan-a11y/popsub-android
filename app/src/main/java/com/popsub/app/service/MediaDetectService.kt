package com.popsub.app.service

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.popsub.app.data.ActiveMediaInfo
import com.popsub.app.data.SubtitleSession

class MediaDetectService : NotificationListenerService() {

    private var sessionManager: MediaSessionManager? = null
    private var activeControllersListener: MediaSessionManager.OnActiveSessionsChangedListener? = null

    override fun onListenerConnected() {
        super.onListenerConnected()
        startWatchingSessions()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        pollActiveMedia()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        pollActiveMedia()
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            activeControllersListener?.let { sessionManager?.removeOnActiveSessionsChangedListener(it) }
        } catch (_: Exception) {
        }
    }

    private fun startWatchingSessions() {
        try {
            val mgr = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
            sessionManager = mgr
            val component = ComponentName(this, MediaDetectService::class.java)
            val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
                updateFromControllers(controllers)
            }
            activeControllersListener = listener
            mgr.addOnActiveSessionsChangedListener(listener, component)
            updateFromControllers(mgr.getActiveSessions(component))
        } catch (_: SecurityException) {
            // Notification access not yet granted
        }
    }

    private fun pollActiveMedia() {
        try {
            val mgr = sessionManager
                ?: (getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return)
            val component = ComponentName(this, MediaDetectService::class.java)
            updateFromControllers(mgr.getActiveSessions(component))
        } catch (_: Exception) {
        }
    }

    private fun updateFromControllers(controllers: List<MediaController>?) {
        if (controllers.isNullOrEmpty()) {
            return
        }

        // Prefer a currently playing controller, else fall back to the first one with a title
        val chosen = controllers.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING &&
                !extractTitle(it.metadata).isNullOrBlank()
        } ?: controllers.firstOrNull {
            !extractTitle(it.metadata).isNullOrBlank()
        } ?: return

        val title = extractTitle(chosen.metadata) ?: return
        val pkg = chosen.packageName ?: ""
        val appName = try {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (_: Exception) {
            pkg
        }

        val state = chosen.playbackState
        val isPlaying = state?.state == PlaybackState.STATE_PLAYING
        val basePos = state?.position ?: 0L
        val lastUpdate = state?.lastPositionUpdateTime ?: 0L
        val livePos = if (isPlaying && lastUpdate > 0L) {
            val elapsed = (SystemClock.elapsedRealtime() - lastUpdate).coerceAtLeast(0L)
            (basePos + (elapsed * (state?.playbackSpeed ?: 1f)).toLong()).coerceAtLeast(0L)
        } else {
            basePos.coerceAtLeast(0L)
        }

        val duration = chosen.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L

        SubtitleSession.updateActiveMedia(
            ActiveMediaInfo(
                title = title,
                appName = appName,
                packageName = pkg,
                positionMs = livePos,
                durationMs = duration,
                isPlaying = isPlaying,
                updatedAtMs = System.currentTimeMillis()
            )
        )
    }

    private fun extractTitle(metadata: MediaMetadata?): String? {
        if (metadata == null) return null
        return metadata.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.takeIf { it.isNotBlank() }
    }

    companion object {
        fun isNotificationAccessEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val componentName = ComponentName(context, MediaDetectService::class.java).flattenToString()
            return flat.contains(componentName)
        }

        fun tryPollNow(context: Context): ActiveMediaInfo? {
            if (!isNotificationAccessEnabled(context)) return null
            return try {
                val mgr = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                    ?: return null
                val component = ComponentName(context, MediaDetectService::class.java)
                val controllers = mgr.getActiveSessions(component)
                val chosen = controllers.firstOrNull {
                    it.playbackState?.state == PlaybackState.STATE_PLAYING
                } ?: controllers.firstOrNull() ?: return null

                val meta = chosen.metadata
                val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
                    ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.takeIf { it.isNotBlank() }
                    ?: return null

                val pkg = chosen.packageName ?: ""
                val appName = try {
                    val ai = context.packageManager.getApplicationInfo(pkg, 0)
                    context.packageManager.getApplicationLabel(ai).toString()
                } catch (_: Exception) {
                    pkg
                }
                val state = chosen.playbackState
                val isPlaying = state?.state == PlaybackState.STATE_PLAYING
                val basePos = state?.position ?: 0L
                val lastUpdate = state?.lastPositionUpdateTime ?: 0L
                val livePos = if (isPlaying && lastUpdate > 0L) {
                    val elapsed = (SystemClock.elapsedRealtime() - lastUpdate).coerceAtLeast(0L)
                    (basePos + (elapsed * (state?.playbackSpeed ?: 1f)).toLong()).coerceAtLeast(0L)
                } else {
                    basePos.coerceAtLeast(0L)
                }

                ActiveMediaInfo(
                    title = title,
                    appName = appName,
                    packageName = pkg,
                    positionMs = livePos,
                    durationMs = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
                    isPlaying = isPlaying
                ).also { SubtitleSession.updateActiveMedia(it) }
            } catch (_: Exception) {
                null
            }
        }
    }
}
