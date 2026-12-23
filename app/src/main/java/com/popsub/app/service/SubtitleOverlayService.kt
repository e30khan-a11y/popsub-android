package com.popsub.app.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.popsub.app.MainActivity
import com.popsub.app.R
import com.popsub.app.data.PrefsManager
import com.popsub.app.data.SubtitleSession
import com.popsub.app.data.SupportedLanguages
import com.popsub.app.subtitle.SubtitleParser
import kotlin.math.abs

class SubtitleOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var prefs: PrefsManager
    private var overlayView: View? = null
    private lateinit var params: WindowManager.LayoutParams

    private val handler = Handler(Looper.getMainLooper())
    private var isPlaying = true
    private var controlsVisible = true
    private var positionMs = 0L
    private var offsetMs = 0L
    private var lastTickMs = 0L
    private var lastMediaPollMs = 0L

    private var tvTranslated: TextView? = null
    private var tvOriginal: TextView? = null
    private var tvStatus: TextView? = null
    private var controlsBar: LinearLayout? = null
    private var btnPlayPause: ImageButton? = null
    private var btnDual: TextView? = null
    private var btnColor: TextView? = null
    private var btnOpacity: TextView? = null
    private var cardContainer: LinearLayout? = null

    private val textColorPalette = listOf(
        Color.parseColor("#FFFFFF") to "White",
        Color.parseColor("#FDE047") to "Yellow",
        Color.parseColor("#67E8F9") to "Cyan",
        Color.parseColor("#86EFAC") to "Green"
    )
    private val opacitySteps = listOf(0, 40, 75, 92)

    private val tickRunnable = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val dt = if (lastTickMs > 0L) (now - lastTickMs).coerceIn(0L, 1000L) else 0L
            lastTickMs = now

            if (prefs.autoSyncMedia && now - lastMediaPollMs >= 1200L) {
                lastMediaPollMs = now
                val media = MediaDetectService.tryPollNow(this@SubtitleOverlayService)
                if (media != null && media.positionMs > 0L) {
                    isPlaying = media.isPlaying
                    if (abs(media.positionMs - positionMs) > 900L || !isPlaying) {
                        positionMs = media.positionMs
                    }
                    updatePlayPauseIcon()
                }
            }

            if (isPlaying) {
                positionMs += dt
            }

            renderCue()
            handler.postDelayed(this, 100L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = PrefsManager(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_REFRESH) {
            applyStylePrefs()
            return START_STICKY
        }

        startForeground(NOTIFICATION_ID, buildNotification())

        val startPos = intent?.getLongExtra(EXTRA_START_POS_MS, -1L) ?: -1L
        if (startPos >= 0L) {
            positionMs = startPos
        }

        if (overlayView == null) {
            showOverlay()
            lastTickMs = System.currentTimeMillis()
            handler.post(tickRunnable)
            SubtitleSession.setOverlayRunning(true)
        } else {
            applyStylePrefs()
        }

        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(tickRunnable)
        overlayView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        overlayView = null
        SubtitleSession.setOverlayRunning(false)
    }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    private fun showOverlay() {
        val inflater = LayoutInflater.from(this)
        val root = inflater.inflate(R.layout.overlay_subtitle, null)
        overlayView = root

        cardContainer = root.findViewById(R.id.overlayCard)
        tvTranslated = root.findViewById(R.id.tvOverlayTranslated)
        tvOriginal = root.findViewById(R.id.tvOverlayOriginal)
        tvStatus = root.findViewById(R.id.tvOverlayStatus)
        controlsBar = root.findViewById(R.id.overlayControls)
        btnPlayPause = root.findViewById(R.id.btnOverlayPlayPause)
        btnDual = root.findViewById(R.id.btnOverlayDual)
        btnColor = root.findViewById(R.id.btnOverlayColor)
        btnOpacity = root.findViewById(R.id.btnOverlayOpacity)

        val btnMinus = root.findViewById<TextView>(R.id.btnOverlayMinus)
        val btnPlus = root.findViewById<TextView>(R.id.btnOverlayPlus)
        val btnReset = root.findViewById<TextView>(R.id.btnOverlayReset)
        val btnSizeDown = root.findViewById<TextView>(R.id.btnOverlaySizeDown)
        val btnSizeUp = root.findViewById<TextView>(R.id.btnOverlaySizeUp)
        val btnHome = root.findViewById<TextView>(R.id.btnOverlayHome)
        val btnToggleBar = root.findViewById<TextView>(R.id.btnOverlayToggleBar)
        val btnClose = root.findViewById<TextView>(R.id.btnOverlayClose)

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val maxWidth = (resources.displayMetrics.widthPixels * 0.94f).toInt()

        params = WindowManager.LayoutParams(
            maxWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = prefs.overlayX
            y = prefs.overlayY
        }

        applyStylePrefs()
        updatePlayPauseIcon()

        btnPlayPause?.setOnClickListener {
            isPlaying = !isPlaying
            updatePlayPauseIcon()
        }

        btnMinus.setOnClickListener {
            offsetMs -= 500L
            renderCue()
        }

        btnPlus.setOnClickListener {
            offsetMs += 500L
            renderCue()
        }

        btnReset.setOnClickListener {
            offsetMs = 0L
            positionMs = 0L
            isPlaying = true
            updatePlayPauseIcon()
            params.x = 0
            params.y = 220
            prefs.overlayX = 0
            prefs.overlayY = 220
            try {
                windowManager.updateViewLayout(root, params)
            } catch (_: Exception) {
            }
            renderCue()
        }

        btnDual?.setOnClickListener {
            prefs.dualSubtitles = !prefs.dualSubtitles
            applyStylePrefs()
            renderCue()
        }

        btnColor?.setOnClickListener {
            prefs.textColorIndex = (prefs.textColorIndex + 1) % textColorPalette.size
            applyStylePrefs()
        }

        btnSizeDown.setOnClickListener {
            prefs.textSizeSp = (prefs.textSizeSp - 2f).coerceAtLeast(13f)
            applyStylePrefs()
        }

        btnSizeUp.setOnClickListener {
            prefs.textSizeSp = (prefs.textSizeSp + 2f).coerceAtMost(28f)
            applyStylePrefs()
        }

        btnOpacity?.setOnClickListener {
            val currentIdx = opacitySteps.indexOfFirst { it >= prefs.bgOpacityPercent }
                .takeIf { it >= 0 } ?: 0
            val next = opacitySteps[(currentIdx + 1) % opacitySteps.size]
            prefs.bgOpacityPercent = next
            applyStylePrefs()
        }

        btnHome.setOnClickListener {
            val launch = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(launch)
        }

        btnToggleBar.setOnClickListener {
            controlsVisible = false
            controlsBar?.visibility = View.GONE
        }

        btnClose.setOnClickListener {
            stopSelf()
        }

        // Drag to reposition smoothly + tap subtitle text to show/hide controls
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        val dragListener = View.OnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 6 || abs(dy) > 6) moved = true
                    params.x = initialX + dx
                    params.y = (initialY - dy).coerceAtLeast(0)
                    try {
                        windowManager.updateViewLayout(root, params)
                    } catch (_: Exception) {
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        controlsVisible = !controlsVisible
                        controlsBar?.visibility = if (controlsVisible) View.VISIBLE else View.GONE
                    } else {
                        prefs.overlayX = params.x
                        prefs.overlayY = params.y
                    }
                    true
                }
                else -> false
            }
        }

        cardContainer?.setOnTouchListener(dragListener)
        tvTranslated?.setOnTouchListener(dragListener)
        tvOriginal?.setOnTouchListener(dragListener)

        windowManager.addView(root, params)
    }

    private fun applyStylePrefs() {
        val lang = SupportedLanguages.byCode(prefs.targetLanguage)
        val colorPair = textColorPalette[prefs.textColorIndex.coerceIn(0, textColorPalette.lastIndex)]

        tvTranslated?.textSize = prefs.textSizeSp
        tvTranslated?.setTextColor(colorPair.first)
        tvTranslated?.textDirection =
            if (lang.isRtl) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
        btnColor?.setTextColor(colorPair.first)

        tvOriginal?.textSize = (prefs.textSizeSp - 4f).coerceAtLeast(12f)
        tvOriginal?.visibility = if (prefs.dualSubtitles) View.VISIBLE else View.GONE
        btnDual?.alpha = if (prefs.dualSubtitles) 1f else 0.45f
        btnOpacity?.text = "BG ${prefs.bgOpacityPercent}%"

        val alpha = ((prefs.bgOpacityPercent / 100f) * 255).toInt().coerceIn(0, 245)
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(Color.argb(alpha, 10, 14, 24))
            setStroke(
                dp(1),
                Color.argb(if (alpha == 0) 80 else (alpha * 0.45f).toInt(), 99, 102, 241)
            )
        }
        cardContainer?.background = bg
    }

    private fun renderCue() {
        val cues = SubtitleSession.cues.value
        val effectivePos = (positionMs + offsetMs).coerceAtLeast(0L)
        val cue = SubtitleSession.findCueAt(cues, effectivePos)

        if (cues.isEmpty()) {
            tvTranslated?.text = "No subtitle loaded — tap App to load a movie."
            tvOriginal?.visibility = View.GONE
        } else if (cue != null) {
            val primary = cue.translatedText.ifBlank { cue.originalText }
            tvTranslated?.text = primary
            if (prefs.dualSubtitles && cue.translatedText.isNotBlank() && cue.translatedText != cue.originalText) {
                tvOriginal?.visibility = View.VISIBLE
                tvOriginal?.text = cue.originalText
            } else {
                tvOriginal?.visibility = View.GONE
            }
        } else {
            tvTranslated?.text = ""
            tvOriginal?.visibility = View.GONE
        }

        val sign = if (offsetMs >= 0) "+" else ""
        val syncText = String.format("%s%.1fs", sign, offsetMs / 1000f)
        tvStatus?.text = "${SubtitleParser.formatTime(effectivePos)} • $syncText"
    }

    private fun updatePlayPauseIcon() {
        btnPlayPause?.setImageResource(
            if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "PopSub Floating Subtitles",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps translated floating subtitles running over video apps."
            }
            val mgr = getSystemService(NotificationManager::class.java)
            mgr?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, SubtitleOverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val movie = SubtitleSession.movieTitle.value.ifBlank { "Floating Subtitle Active" }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_popsub_logo)
            .setContentTitle("PopSub Running")
            .setContentText(movie)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "popsub_overlay_channel"
        const val NOTIFICATION_ID = 7042
        const val ACTION_STOP = "com.popsub.app.STOP_OVERLAY"
        const val ACTION_REFRESH = "com.popsub.app.REFRESH_OVERLAY"
        const val EXTRA_START_POS_MS = "extra_start_pos_ms"

        fun start(context: Context, startPosMs: Long = -1L) {
            val intent = Intent(context, SubtitleOverlayService::class.java).apply {
                if (startPosMs >= 0L) putExtra(EXTRA_START_POS_MS, startPosMs)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SubtitleOverlayService::class.java))
        }

        fun refresh(context: Context) {
            val intent = Intent(context, SubtitleOverlayService::class.java).apply {
                action = ACTION_REFRESH
            }
            context.startService(intent)
        }
    }
}
