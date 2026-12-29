package com.popsub.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import com.popsub.app.data.PrefsManager
import com.popsub.app.data.SubtitleResult
import com.popsub.app.data.SubtitleSession
import com.popsub.app.data.SupportedLanguages
import com.popsub.app.service.MediaDetectService
import com.popsub.app.service.SubtitleOverlayService
import com.popsub.app.subtitle.OpenSubtitlesClient
import com.popsub.app.subtitle.SubtitleParser
import com.popsub.app.subtitle.SubtitleTranslator
import com.popsub.app.ui.SubtitleResultAdapter
import com.popsub.app.update.AppUpdater
import com.popsub.app.update.UpdateInfo
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: PrefsManager
    private lateinit var translator: SubtitleTranslator
    private lateinit var adapter: SubtitleResultAdapter

    private lateinit var tvOverlayPermStatus: TextView
    private lateinit var btnGrantOverlay: MaterialButton
    private lateinit var tvMediaPermStatus: TextView
    private lateinit var btnGrantMedia: MaterialButton
    private lateinit var tvPermsAllReady: TextView
    private lateinit var previewSubtitleBox: LinearLayout
    private lateinit var tvPreviewTranslated: TextView
    private lateinit var tvPreviewOriginal: TextView

    private lateinit var cardDetectedMedia: LinearLayout
    private lateinit var tvDetectedTitle: TextView
    private lateinit var tvDetectedMeta: TextView
    private lateinit var btnUseDetected: MaterialButton

    private lateinit var etMovieQuery: TextInputEditText
    private lateinit var progressBar: ProgressBar
    private lateinit var tvStatusMessage: TextView
    private lateinit var btnToggleOverlay: MaterialButton
    private lateinit var btnDemoMode: MaterialButton
    private lateinit var viewColorPreview: View

    private var lastBackPressMs = 0L
    private var billingManager: com.popsub.app.billing.PlayBillingManager? = null
    private var onBillingUpdated: (() -> Unit)? = null
    private var onGoogleAccountPicked: ((String) -> Unit)? = null

    private val googleAccountPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == RESULT_OK) {
            val email = res.data?.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME)?.trim().orEmpty()
            if (email.isNotEmpty()) {
                prefs.userEmail = email
                onGoogleAccountPicked?.invoke(email)
                Toast.makeText(this, "Signed in with $email", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val pickSrtLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importLocalSrt(uri)
        }
    }

    private val notificationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // Optional permission for Android 13+ foreground notification display
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = PrefsManager(this)
        translator = SubtitleTranslator(this)

        bindViews()
        setupSettings()
        setupObservers()
        requestPostNotificationsIfNeeded()

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs <= 2000L) {
                    finishAndRemoveTask()
                } else {
                    lastBackPressMs = now
                    Toast.makeText(this@MainActivity, "Press Back again to exit", Toast.LENGTH_SHORT).show()
                }
            }
        })
    }

    override fun onResume() {
        super.onResume()
        updatePermissionUI()
        MediaDetectService.tryPollNow(this)
        billingManager?.queryActiveSubscriptions()
    }

    override fun onDestroy() {
        billingManager?.endConnection()
        super.onDestroy()
    }

    private fun bindViews() {
        tvOverlayPermStatus = findViewById(R.id.tvOverlayPermStatus)
        btnGrantOverlay = findViewById(R.id.btnGrantOverlay)
        tvMediaPermStatus = findViewById(R.id.tvMediaPermStatus)
        btnGrantMedia = findViewById(R.id.btnGrantMedia)
        tvPermsAllReady = findViewById(R.id.tvPermsAllReady)
        previewSubtitleBox = findViewById(R.id.previewSubtitleBox)
        tvPreviewTranslated = findViewById(R.id.tvPreviewTranslated)
        tvPreviewOriginal = findViewById(R.id.tvPreviewOriginal)
        findViewById<TextView>(R.id.tvAppVersion).text =
            "v${currentVersionName()} • Floating Subtitle Translator & Sync"

        cardDetectedMedia = findViewById(R.id.cardDetectedMedia)
        tvDetectedTitle = findViewById(R.id.tvDetectedTitle)
        tvDetectedMeta = findViewById(R.id.tvDetectedMeta)
        btnUseDetected = findViewById(R.id.btnUseDetected)

        etMovieQuery = findViewById(R.id.etMovieQuery)
        progressBar = findViewById(R.id.progressBar)
        tvStatusMessage = findViewById(R.id.tvStatusMessage)
        btnToggleOverlay = findViewById(R.id.btnToggleOverlay)

        val btnSearch = findViewById<MaterialButton>(R.id.btnSearch)
        val btnImportSrt = findViewById<MaterialButton>(R.id.btnImportSrt)
        btnDemoMode = findViewById(R.id.btnDemoMode)
        val btnCheckUpdate = findViewById<MaterialButton>(R.id.btnCheckUpdate)
        val rvResults = findViewById<RecyclerView>(R.id.rvResults)

        btnCheckUpdate.setOnClickListener {
            checkAppUpdate(manual = true)
        }

        val btnSubSignIn = findViewById<MaterialButton>(R.id.btnSubSignIn)
        val btnSubSignOut = findViewById<MaterialButton>(R.id.btnSubSignOut)
        val tvSubPlanStatus = findViewById<TextView>(R.id.tvSubPlanStatus)
        val btnSubSubscribe = findViewById<MaterialButton>(R.id.btnSubSubscribe)
        val btnSubLifetime = findViewById<MaterialButton>(R.id.btnSubLifetime)
        val etSubPromoCode = findViewById<TextInputEditText>(R.id.etSubPromoCode)
        val btnSubRedeem = findViewById<MaterialButton>(R.id.btnSubRedeem)

        fun syncSubAccountUI() {
            val hasEmail = prefs.userEmail.isNotBlank()
            btnSubSignIn.text = if (hasEmail) "Google: ${prefs.userEmail}" else "Continue with Google (Gmail)"
            btnSubSignOut.visibility = if (hasEmail) View.VISIBLE else View.GONE
            if (prefs.vipUnlocked) {
                tvSubPlanStatus.text = "👑 VIP Unlimited Active — All Pro features unlocked!"
                btnSubSubscribe.text = "👑 Pro Plan Active"
                btnSubLifetime.visibility = View.GONE
            } else {
                tvSubPlanStatus.text = "🎁 1 Month Free Trial • \$10/year or \$20 Lifetime"
                btnSubSubscribe.text = "Start 1-Month Free Trial (\$10/year)"
                btnSubLifetime.visibility = View.VISIBLE
            }
        }
        onGoogleAccountPicked = { syncSubAccountUI() }
        onBillingUpdated = { syncSubAccountUI() }
        syncSubAccountUI()

        billingManager = com.popsub.app.billing.PlayBillingManager(this) { isSub, msg ->
            runOnUiThread {
                if (isSub) {
                    prefs.vipUnlocked = true
                    onBillingUpdated?.invoke()
                }
                if (!msg.isNullOrBlank()) {
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }
        }.also { it.connect() }

        btnSubSignIn.setOnClickListener {
            try {
                val intent = android.accounts.AccountManager.newChooseAccountIntent(
                    null, null, arrayOf("com.google"), null, null, null, null
                )
                googleAccountPickerLauncher.launch(intent)
            } catch (_: Exception) {
                Toast.makeText(this, "No Google account picker available on this device.", Toast.LENGTH_LONG).show()
            }
        }

        btnSubSignOut.setOnClickListener {
            prefs.userEmail = ""
            syncSubAccountUI()
            Toast.makeText(this, "Signed out.", Toast.LENGTH_SHORT).show()
        }

        btnSubSubscribe.setOnClickListener {
            if (prefs.vipUnlocked) {
                Toast.makeText(this, "AuraSubtitle Pro is already active!", Toast.LENGTH_SHORT).show()
            } else {
                billingManager?.launchSubscription(this)
            }
        }

        btnSubLifetime.setOnClickListener {
            if (prefs.vipUnlocked) {
                Toast.makeText(this, "AuraSubtitle Pro is already active!", Toast.LENGTH_SHORT).show()
            } else {
                billingManager?.launchLifetimePurchase(this)
            }
        }

        btnSubRedeem.setOnClickListener {
            val code = etSubPromoCode.text?.toString()?.trim()?.lowercase().orEmpty()
            when (code) {
                "ehsunny" -> {
                    prefs.vipUnlocked = true
                    etSubPromoCode.setText("")
                    syncSubAccountUI()
                    Toast.makeText(this, "👑 VIP Unlimited unlocked!", Toast.LENGTH_SHORT).show()
                }
                "nosub" -> {
                    prefs.vipUnlocked = false
                    etSubPromoCode.setText("")
                    syncSubAccountUI()
                    Toast.makeText(this, "🔒 Subscription closed (Preview Mode).", Toast.LENGTH_SHORT).show()
                }
                else -> Toast.makeText(this, "Invalid access code.", Toast.LENGTH_SHORT).show()
            }
        }

        adapter = SubtitleResultAdapter { result ->
            downloadAndTranslate(result)
        }
        rvResults.layoutManager = LinearLayoutManager(this)
        rvResults.adapter = adapter

        btnGrantOverlay.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        btnGrantMedia.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        btnUseDetected.setOnClickListener {
            val title = SubtitleSession.activeMedia.value?.title.orEmpty()
            if (title.isNotBlank()) {
                etMovieQuery.setText(title)
                searchMovies(title)
            }
        }

        btnSearch.setOnClickListener {
            searchMovies(etMovieQuery.text?.toString().orEmpty())
        }

        etMovieQuery.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                searchMovies(etMovieQuery.text?.toString().orEmpty())
                true
            } else {
                false
            }
        }

        btnImportSrt.setOnClickListener {
            pickSrtLauncher.launch(arrayOf("*/*"))
        }

        btnDemoMode.setOnClickListener {
            if (SubtitleSession.overlayRunning.value) {
                SubtitleOverlayService.stop(this)
                tvStatusMessage.text = "Floating subtitle stopped."
            } else {
                loadDemoAndLaunch()
            }
        }

        btnToggleOverlay.setOnClickListener {
            if (SubtitleSession.overlayRunning.value) {
                SubtitleOverlayService.stop(this)
            } else {
                ensureOverlayPermissionAndStart()
            }
        }
    }

    private fun setupSettings() {
        val spinner = findViewById<Spinner>(R.id.spinnerLanguage)
        val langNames = SupportedLanguages.all.map { it.displayName }
        spinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            langNames
        )
        val currentIdx = SupportedLanguages.all.indexOfFirst { it.code == prefs.targetLanguage }
            .coerceAtLeast(0)
        spinner.setSelection(currentIdx)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                prefs.targetLanguage = SupportedLanguages.all[pos].code
                refreshOverlayIfRunning()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val switchDual = findViewById<SwitchMaterial>(R.id.switchDual)
        val layoutDualLang = findViewById<LinearLayout>(R.id.layoutDualLang)
        val spinnerSecondary = findViewById<Spinner>(R.id.spinnerSecondaryLanguage)
        val dualLangNames = SupportedLanguages.dualOptions.map { it.displayName }
        spinnerSecondary.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            dualLangNames
        )
        val secIdx = SupportedLanguages.dualOptions
            .indexOfFirst { it.code == prefs.secondaryLanguage }
            .coerceAtLeast(0)
        spinnerSecondary.setSelection(secIdx)
        spinnerSecondary.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                prefs.secondaryLanguage = SupportedLanguages.dualOptions[pos].code
                viewColorPreview = findViewById(R.id.viewColorPreview)
        findViewById<MaterialButton>(R.id.btnCustomColor).setOnClickListener {
            showCustomColorDialog()
        }

        updateLivePreview()
                refreshOverlayIfRunning()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        switchDual.isChecked = prefs.dualSubtitles
        layoutDualLang.visibility = if (prefs.dualSubtitles) View.VISIBLE else View.GONE
        switchDual.setOnCheckedChangeListener { _, checked ->
            prefs.dualSubtitles = checked
            layoutDualLang.visibility = if (checked) View.VISIBLE else View.GONE
            viewColorPreview = findViewById(R.id.viewColorPreview)
        findViewById<MaterialButton>(R.id.btnCustomColor).setOnClickListener {
            showCustomColorDialog()
        }

        updateLivePreview()
            refreshOverlayIfRunning()
        }

        val switchAutoSync = findViewById<SwitchMaterial>(R.id.switchAutoSync)
        switchAutoSync.isChecked = prefs.autoSyncMedia
        switchAutoSync.setOnCheckedChangeListener { _, checked ->
            prefs.autoSyncMedia = checked
            refreshOverlayIfRunning()
        }

        val tvTextSizeLabel = findViewById<TextView>(R.id.tvTextSizeLabel)
        val seekTextSize = findViewById<SeekBar>(R.id.seekTextSize)
        val initFontIdx = prefs.textSizeIndex
        seekTextSize.max = PrefsManager.FONT_SIZES_SP.lastIndex
        seekTextSize.progress = initFontIdx
        tvTextSizeLabel.text = "Text Size: ${PrefsManager.FONT_SIZE_LABELS[initFontIdx]} (${PrefsManager.FONT_SIZES_SP[initFontIdx].toInt()}sp)"
        seekTextSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val idx = progress.coerceIn(0, PrefsManager.FONT_SIZES_SP.lastIndex)
                prefs.textSizeIndex = idx
                val sp = PrefsManager.FONT_SIZES_SP[idx].toInt()
                val label = PrefsManager.FONT_SIZE_LABELS[idx]
                tvTextSizeLabel.text = "Text Size: $label (${sp}sp)"
                viewColorPreview = findViewById(R.id.viewColorPreview)
        findViewById<MaterialButton>(R.id.btnCustomColor).setOnClickListener {
            showCustomColorDialog()
        }

        updateLivePreview()
                refreshOverlayIfRunning()
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        val tvOpacityLabel = findViewById<TextView>(R.id.tvOpacityLabel)
        val seekOpacity = findViewById<SeekBar>(R.id.seekOpacity)
        val initOpIdx = prefs.opacityStepIndex
        seekOpacity.max = PrefsManager.OPACITY_STEPS.lastIndex
        seekOpacity.progress = initOpIdx
        tvOpacityLabel.text = "Background Opacity: ${PrefsManager.OPACITY_STEPS[initOpIdx]}%"
        seekOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val idx = progress.coerceIn(0, PrefsManager.OPACITY_STEPS.lastIndex)
                prefs.opacityStepIndex = idx
                tvOpacityLabel.text = "Background Opacity: ${PrefsManager.OPACITY_STEPS[idx]}%"
                viewColorPreview = findViewById(R.id.viewColorPreview)
        findViewById<MaterialButton>(R.id.btnCustomColor).setOnClickListener {
            showCustomColorDialog()
        }

        updateLivePreview()
                refreshOverlayIfRunning()
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        viewColorPreview = findViewById(R.id.viewColorPreview)
        findViewById<MaterialButton>(R.id.btnCustomColor).setOnClickListener {
            showCustomColorDialog()
        }

        updateLivePreview()

        val tvAiEngineInfo = findViewById<TextView>(R.id.tvAiEngineInfo)
        val etGeminiApiKey = findViewById<TextInputEditText>(R.id.etGeminiApiKey)
        fun updateAiEngineLabel(key: String) {
            tvAiEngineInfo.text = if (key.trim().length > 10) {
                "Engine: ✨ Google Gemini AI (Active)"
            } else {
                "Engine: ⚡ Built-in Google Translate (Free)"
            }
        }
        etGeminiApiKey.setText(prefs.geminiApiKey)
        updateAiEngineLabel(prefs.geminiApiKey)
        etGeminiApiKey.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val v = s?.toString().orEmpty()
                prefs.geminiApiKey = v
                updateAiEngineLabel(v)
            }
        })

        val etApiKey = findViewById<TextInputEditText>(R.id.etApiKey)
        etApiKey.setText(prefs.openSubtitlesApiKey)
        etApiKey.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                prefs.openSubtitlesApiKey = s?.toString().orEmpty()
            }
        })

        findViewById<MaterialButton>(R.id.btnApiGuide).setOnClickListener {
            showApiGuideDialog()
        }
    }

    private fun setupObservers() {
        lifecycleScope.launch {
            SubtitleSession.overlayRunning.collectLatest { running ->
                btnToggleOverlay.text = if (running) {
                    "Stop Floating Subtitle"
                } else {
                    "Start Floating Subtitle"
                }
                btnDemoMode.text = if (running) {
                    "Stop Demo Pop-up"
                } else {
                    "Try Demo Pop-up"
                }
            }
        }

        lifecycleScope.launch {
            SubtitleSession.activeMedia.collectLatest { media ->
                if (media != null && media.title.isNotBlank()) {
                    cardDetectedMedia.visibility = View.VISIBLE
                    tvDetectedTitle.text = media.title
                    val stateStr = if (media.isPlaying) "Playing" else "Paused"
                    tvDetectedMeta.text =
                        "${media.appName} • $stateStr • ${SubtitleParser.formatTime(media.positionMs)}"
                } else {
                    cardDetectedMedia.visibility = View.GONE
                }
            }
        }
    }

    private fun updatePermissionUI() {
        val hasOverlay = Settings.canDrawOverlays(this)
        tvOverlayPermStatus.text = if (hasOverlay) {
            "Floating Window: Ready ✓"
        } else {
            "Floating Window: Required"
        }
        tvOverlayPermStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (hasOverlay) R.color.accent_green else R.color.accent_amber
            )
        )
        btnGrantOverlay.visibility = if (hasOverlay) View.GONE else View.VISIBLE

        val hasMedia = MediaDetectService.isNotificationAccessEnabled(this)
        tvMediaPermStatus.text = if (hasMedia) {
            "Auto-Detect Movie: Ready ✓"
        } else {
            "Auto-Detect Movie: Optional"
        }
        tvMediaPermStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (hasMedia) R.color.accent_green else R.color.text_secondary
            )
        )
        btnGrantMedia.visibility = if (hasMedia) View.GONE else View.VISIBLE
        tvPermsAllReady.visibility = if (hasOverlay && hasMedia) View.VISIBLE else View.GONE
    }

    private fun showCustomColorDialog() {
        val current = prefs.effectiveTextColor()
        var r = android.graphics.Color.red(current)
        var g = android.graphics.Color.green(current)
        var b = android.graphics.Color.blue(current)

        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad / 2)
        }

        val preview = TextView(this).apply {
            text = "AuraSubtitle Preview  •  #${String.format("%02X%02X%02X", r, g, b)}"
            textSize = 16f
            gravity = android.view.Gravity.CENTER
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(android.graphics.Color.parseColor("#0F172A"))
            setTextColor(android.graphics.Color.rgb(r, g, b))
        }
        root.addView(preview)

        fun updatePreviewColor() {
            val col = android.graphics.Color.rgb(r, g, b)
            preview.setTextColor(col)
            preview.text = "AuraSubtitle Preview  •  #${String.format("%02X%02X%02X", r, g, b)}"
        }

        // Quick preset swatches row
        val presets = listOf(
            0xFFFFFFFF.toInt() to "White",
            0xFFFDE047.toInt() to "Yellow",
            0xFF67E8F9.toInt() to "Cyan",
            0xFF86EFAC.toInt() to "Green",
            0xFFFB923C.toInt() to "Orange",
            0xFFF472B6.toInt() to "Pink"
        )
        val swatchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            setPadding(0, pad / 2, 0, pad / 2)
        }

        lateinit var sbR: SeekBar
        lateinit var sbG: SeekBar
        lateinit var sbB: SeekBar

        for ((hex, _) in presets) {
            val dot = View(this).apply {
                val sz = (32 * resources.displayMetrics.density).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                    setMargins(8, 0, 8, 0)
                }
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(hex)
                    setStroke(3, android.graphics.Color.parseColor("#475569"))
                }
                setOnClickListener {
                    r = android.graphics.Color.red(hex)
                    g = android.graphics.Color.green(hex)
                    b = android.graphics.Color.blue(hex)
                    sbR.progress = r
                    sbG.progress = g
                    sbB.progress = b
                    updatePreviewColor()
                }
            }
            swatchRow.addView(dot)
        }
        root.addView(swatchRow)

        fun addChannel(label: String, init: Int, onChange: (Int) -> Unit): SeekBar {
            val tv = TextView(this).apply {
                text = "$label: $init"
                textSize = 12f
                setPadding(0, 8, 0, 2)
            }
            val sb = SeekBar(this).apply {
                max = 255
                progress = init
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        tv.text = "$label: $p"
                        onChange(p)
                        updatePreviewColor()
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            }
            root.addView(tv)
            root.addView(sb)
            return sb
        }

        sbR = addChannel("Red", r) { r = it }
        sbG = addChannel("Green", g) { g = it }
        sbB = addChannel("Blue", b) { b = it }

        AlertDialog.Builder(this)
            .setTitle("🎨 Subtitle Text Color")
            .setView(root)
            .setPositiveButton("Apply") { _, _ ->
                prefs.customTextColor = android.graphics.Color.rgb(r, g, b)
                prefs.useCustomTextColor = true
                updateLivePreview()
                refreshOverlayIfRunning()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showApiGuideDialog() {
        val pad = (18 * resources.displayMetrics.density).toInt()
        val scroll = android.widget.ScrollView(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad / 2)
        }

        fun addHeading(text: String) {
            box.addView(TextView(this).apply {
                this.text = text
                textSize = 15f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, 12, 0, 6)
            })
        }

        fun addBody(text: String) {
            box.addView(TextView(this).apply {
                this.text = text
                textSize = 13.5f
                setLineSpacing(6f, 1.15f)
                setPadding(0, 0, 0, 10)
            })
        }

        addHeading("✨ 1. Free Google Gemini AI API Key")
        addBody(
            "For natural, movie-quality AI subtitle translation:\n\n" +
                "1. Tap \"Open Google AI Studio\" below.\n" +
                "2. Sign in with your Google (Gmail) account.\n" +
                "3. Tap \"Create API key\" and copy the key (starts with AIza...).\n" +
                "4. Paste it into the Gemini API Key box in AuraSubtitle.\n\n" +
                "Note: Without a key, AuraSubtitle works automatically using free built-in Google Translate."
        )

        addHeading("🎬 2. OpenSubtitles API Key (Optional)")
        addBody(
            "For higher daily online subtitle search limits:\n\n" +
                "1. Tap \"Open OpenSubtitles\" below and create a free account.\n" +
                "2. Open API Consumers → Create new consumer.\n" +
                "3. Copy your API Key and paste it into AuraSubtitle."
        )

        scroll.addView(box)

        AlertDialog.Builder(this)
            .setTitle("📖 API Key Setup Guide")
            .setView(scroll)
            .setPositiveButton("Open Google AI Studio") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
            }
            .setNeutralButton("Open OpenSubtitles") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.opensubtitles.com/consumers")))
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun updateLivePreview() {
        val textCol = prefs.effectiveTextColor()
        tvPreviewTranslated.textSize = prefs.textSizeSp
        tvPreviewTranslated.setTextColor(textCol)
        if (::viewColorPreview.isInitialized) {
            viewColorPreview.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(textCol)
                setStroke(3, android.graphics.Color.parseColor("#475569"))
            }
        }
        tvPreviewOriginal.textSize = (prefs.textSizeSp - 4f).coerceAtLeast(11f)
        tvPreviewOriginal.visibility = if (prefs.dualSubtitles) View.VISIBLE else View.GONE
        val secLang = SupportedLanguages.byCodeOrOriginal(prefs.secondaryLanguage)
        tvPreviewOriginal.text = "Dual line: ${secLang.displayName}"
        val alpha = ((prefs.bgOpacityPercent / 100f) * 255).toInt().coerceIn(0, 255)
        val bg = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = 24f
            setColor(android.graphics.Color.argb(alpha, 0, 0, 0))
            setStroke(2, android.graphics.Color.parseColor("#232F4D"))
        }
        previewSubtitleBox.background = bg
    }

    private fun searchMovies(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) {
            tvStatusMessage.text = "Enter a movie or series name first."
            return
        }
        setLoading(true, "Searching OpenSubtitles for \"$clean\"...")
        lifecycleScope.launch {
            val client = OpenSubtitlesClient(prefs.openSubtitlesApiKey)
            val result = client.search(clean, "en")
            setLoading(false, null)
            result.onSuccess { list ->
                adapter.submitList(list)
                tvStatusMessage.text = if (list.isEmpty()) {
                    "No English subtitles found for \"$clean\"."
                } else {
                    "Found ${list.size} subtitles. Tap one to translate & launch."
                }
            }.onFailure { err ->
                tvStatusMessage.text = err.message ?: "Search failed."
                Toast.makeText(this@MainActivity, err.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun downloadAndTranslate(item: SubtitleResult) {
        setLoading(true, "Downloading \"${item.title}\"...")
        lifecycleScope.launch {
            val client = OpenSubtitlesClient(prefs.openSubtitlesApiKey)
            val srtResult = client.downloadSrt(item)
            srtResult.onSuccess { rawSrt ->
                val cues = SubtitleParser.parse(rawSrt)
                if (cues.isEmpty()) {
                    setLoading(false, "Subtitle file was empty or unsupported.")
                    return@launch
                }
                val lang = prefs.targetLanguage
                val secLang = if (prefs.dualSubtitles) prefs.secondaryLanguage else SupportedLanguages.ORIGINAL_CODE
                val cacheKey = "os_${item.fileId}"
                progressBar.isIndeterminate = false
                progressBar.max = cues.size
                progressBar.progress = 0
                val engLabel = if (prefs.geminiApiKey.trim().length > 10) "Gemini AI" else "Translate"
                tvStatusMessage.text =
                    "$engLabel: ${cues.size} lines to ${SupportedLanguages.byCode(lang).displayName}..."

                val translated = translator.translateCues(
                    cues = cues,
                    targetLang = lang,
                    secondaryLang = secLang,
                    geminiApiKey = prefs.geminiApiKey,
                    cacheKey = cacheKey
                ) { done, total ->
                    runOnUiThread {
                        progressBar.max = total
                        progressBar.progress = done
                        tvStatusMessage.text = "Translating ($engLabel)... $done / $total"
                    }
                }

                SubtitleSession.setLoadedSubtitles(item.title, translated)
                setLoading(false, "Ready! Loaded ${translated.size} translated lines.")
                val startPos = SubtitleSession.activeMedia.value?.positionMs ?: 0L
                ensureOverlayPermissionAndStart(startPos)
            }.onFailure { err ->
                setLoading(false, err.message ?: "Download failed.")
            }
        }
    }

    private fun importLocalSrt(uri: Uri) {
        try {
            val content = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                .orEmpty()
            val cues = SubtitleParser.parse(content)
            if (cues.isEmpty()) {
                tvStatusMessage.text = "Could not parse any subtitles from that file."
                return
            }
            val lang = prefs.targetLanguage
            val secLang = if (prefs.dualSubtitles) prefs.secondaryLanguage else SupportedLanguages.ORIGINAL_CODE
            val engLabel = if (prefs.geminiApiKey.trim().length > 10) "Gemini AI" else "Translate"
            setLoading(true, "$engLabel: ${cues.size} lines from file...")
            progressBar.isIndeterminate = false
            progressBar.max = cues.size
            progressBar.progress = 0

            lifecycleScope.launch {
                val cacheKey = "local_${uri.lastPathSegment}_${cues.size}"
                val translated = translator.translateCues(
                    cues = cues,
                    targetLang = lang,
                    secondaryLang = secLang,
                    geminiApiKey = prefs.geminiApiKey,
                    cacheKey = cacheKey
                ) { done, total ->
                    runOnUiThread {
                        progressBar.max = total
                        progressBar.progress = done
                        tvStatusMessage.text = "Translating ($engLabel)... $done / $total"
                    }
                }
                SubtitleSession.setLoadedSubtitles(uri.lastPathSegment ?: "Imported Subtitle", translated)
                setLoading(false, "Ready! Loaded ${translated.size} translated lines.")
                val startPos = SubtitleSession.activeMedia.value?.positionMs ?: 0L
                ensureOverlayPermissionAndStart(startPos)
            }
        } catch (e: Exception) {
            setLoading(false, "Failed to read file: ${e.message}")
        }
    }

    private fun loadDemoAndLaunch() {
        val cues = SubtitleParser.parse(SubtitleParser.demoSrt())
        val lang = prefs.targetLanguage
        val secLang = if (prefs.dualSubtitles) prefs.secondaryLanguage else SupportedLanguages.ORIGINAL_CODE
        setLoading(true, "Translating demo subtitles...")
        lifecycleScope.launch {
            val translated = translator.translateCues(
                cues = cues,
                targetLang = lang,
                secondaryLang = secLang,
                geminiApiKey = prefs.geminiApiKey,
                cacheKey = "popsub_demo_v2"
            )
            SubtitleSession.setLoadedSubtitles("AuraSubtitle Demo", translated)
            setLoading(false, "Demo loaded! Floating subtitle launched.")
            ensureOverlayPermissionAndStart(0L)
        }
    }

    private fun ensureOverlayPermissionAndStart(startPosMs: Long = -1L) {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Please enable Floating Window permission first.", Toast.LENGTH_LONG)
                .show()
            btnGrantOverlay.performClick()
            return
        }
        SubtitleOverlayService.start(this, startPosMs)
    }

    private fun refreshOverlayIfRunning() {
        if (SubtitleSession.overlayRunning.value) {
            SubtitleOverlayService.refresh(this)
        }
    }

    private fun setLoading(loading: Boolean, message: String?) {
        progressBar.visibility = if (loading) View.VISIBLE else View.GONE
        progressBar.isIndeterminate = loading
        if (message != null) {
            tvStatusMessage.text = message
        }
    }

    private fun requestPostNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun currentVersionName(): String {
        return try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }
    }

    private fun checkAppUpdate(manual: Boolean) {
        val current = currentVersionName()
        if (manual) {
            setLoading(true, "Checking for updates (current v$current)...")
        }
        lifecycleScope.launch {
            val res = AppUpdater.checkForUpdate(current)
            if (manual) setLoading(false, null)
            res.onSuccess { info ->
                if (info == null) {
                    if (manual) {
                        tvStatusMessage.text = "You are on the latest version (v$current)."
                        Toast.makeText(this@MainActivity, "Already up to date (v$current)", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    showUpdateDialog(info, current)
                }
            }.onFailure { err ->
                if (manual) {
                    tvStatusMessage.text = err.message ?: "Update check failed."
                    Toast.makeText(this@MainActivity, err.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showUpdateDialog(info: UpdateInfo, current: String) {
        AlertDialog.Builder(this)
            .setTitle("Update Available: v${info.versionName}")
            .setMessage("Current: v$current\nNew: v${info.versionName}\n\n${info.notes.ifBlank { "New improvements and bug fixes." }}")
            .setPositiveButton("Download & Install") { _, _ ->
                setLoading(true, "Downloading v${info.versionName}... 0%")
                progressBar.isIndeterminate = false
                progressBar.max = 100
                progressBar.progress = 0
                lifecycleScope.launch {
                    val dl = AppUpdater.downloadAndInstall(this@MainActivity, info) { pct ->
                        runOnUiThread {
                            progressBar.progress = pct
                            tvStatusMessage.text = "Downloading v${info.versionName}... $pct%"
                        }
                    }
                    setLoading(false, null)
                    dl.onSuccess {
                        tvStatusMessage.text = "Update downloaded. Confirm install on screen."
                    }.onFailure { err ->
                        tvStatusMessage.text = err.message ?: "Download failed."
                    }
                }
            }
            .setNegativeButton("Later", null)
            .show()
    }
}
