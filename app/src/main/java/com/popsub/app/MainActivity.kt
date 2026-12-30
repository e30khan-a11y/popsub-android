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
import com.google.android.material.textfield.TextInputLayout
import com.popsub.app.data.AppStrings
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

    private var lastBackPressMs = 0L
    private var versionTapCount = 0
    private var lastVersionTapMs = 0L
    private var billingManager: com.popsub.app.billing.PlayBillingManager? = null
    private var onBillingUpdated: (() -> Unit)? = null

    private val vipEmails = setOf("e30khan@gmail.com")

    private val ownerVerifyLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == RESULT_OK) {
            val email = res.data?.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME)
                ?.trim()?.lowercase().orEmpty()
            if (email in vipEmails) {
                prefs.userEmail = email
                prefs.vipUnlocked = true
                onBillingUpdated?.invoke()
                Toast.makeText(this, "👑 VIP Pro unlocked ($email)", Toast.LENGTH_LONG).show()
            } else if (email.isNotEmpty()) {
                Toast.makeText(this, "Account $email is not in VIP list.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun tr(key: String): String = AppStrings.t(prefs.appLanguage, key)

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
        if (prefs.userEmail.lowercase() in vipEmails) {
            prefs.vipUnlocked = true
        }
        translator = SubtitleTranslator(this)

        bindViews()
        setupSettings()
        applyAppLanguage()
        setupObservers()
        requestPostNotificationsIfNeeded()

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs <= 2000L) {
                    finishAndRemoveTask()
                } else {
                    lastBackPressMs = now
                    Toast.makeText(this@MainActivity, tr("toast_back_exit"), Toast.LENGTH_SHORT).show()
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
        val tvAppVersion = findViewById<TextView>(R.id.tvAppVersion)
        tvAppVersion.text = "v${currentVersionName()} • Floating Subtitle Translator & Sync"
        tvAppVersion.setOnClickListener {
            val now = System.currentTimeMillis()
            if (now - lastVersionTapMs > 2500L) versionTapCount = 0
            lastVersionTapMs = now
            versionTapCount++
            if (versionTapCount >= 5) {
                versionTapCount = 0
                try {
                    val intent = android.accounts.AccountManager.newChooseAccountIntent(
                        null, null, arrayOf("com.google"), null, null, null, null
                    )
                    ownerVerifyLauncher.launch(intent)
                } catch (_: Exception) {
                    Toast.makeText(this, "No Google account picker found.", Toast.LENGTH_SHORT).show()
                }
            }
        }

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
        val rvResults = findViewById<RecyclerView>(R.id.rvResults)

        val spinnerAppLang = findViewById<Spinner>(R.id.spinnerAppLang)
        spinnerAppLang.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            AppStrings.uiLanguages.map { it.label }
        )
        val uiIdx = AppStrings.uiLanguages.indexOfFirst { it.code == prefs.appLanguage }.coerceAtLeast(0)
        spinnerAppLang.setSelection(uiIdx)
        spinnerAppLang.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val chosen = AppStrings.uiLanguages[pos].code
                if (chosen != prefs.appLanguage) {
                    prefs.appLanguage = chosen
                    applyAppLanguage()
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val tvSubPlanStatus = findViewById<TextView>(R.id.tvSubPlanStatus)
        val btnSubSubscribe = findViewById<MaterialButton>(R.id.btnSubSubscribe)
        val btnSubLifetime = findViewById<MaterialButton>(R.id.btnSubLifetime)

        fun syncSubAccountUI() {
            if (prefs.vipUnlocked) {
                tvSubPlanStatus.text = tr("plan_active")
                btnSubSubscribe.text = tr("btn_sub_active")
                btnSubLifetime.visibility = View.GONE
            } else {
                tvSubPlanStatus.text = tr("plan_promo")
                btnSubSubscribe.text = tr("btn_sub_yearly")
                btnSubLifetime.visibility = View.VISIBLE
            }
            syncProFeatureGates()
        }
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

        btnSubSubscribe.setOnClickListener {
            if (prefs.vipUnlocked) {
                Toast.makeText(this, tr("toast_already_pro"), Toast.LENGTH_SHORT).show()
            } else {
                billingManager?.launchSubscription(this)
            }
        }

        btnSubLifetime.setOnClickListener {
            if (prefs.vipUnlocked) {
                Toast.makeText(this, tr("toast_already_pro"), Toast.LENGTH_SHORT).show()
            } else {
                billingManager?.launchLifetimePurchase(this)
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
                val chosen = SupportedLanguages.all[pos].code
                val changed = chosen != prefs.targetLanguage
                prefs.targetLanguage = chosen
                if (changed) retranslateCurrentCuesIfLoaded()
                else refreshOverlayIfRunning()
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
                val chosen = SupportedLanguages.dualOptions[pos].code
                val changed = chosen != prefs.secondaryLanguage
                prefs.secondaryLanguage = chosen
                updateLivePreview()
                if (changed) retranslateCurrentCuesIfLoaded()
                else refreshOverlayIfRunning()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        switchDual.isChecked = prefs.isDualEffective
        layoutDualLang.visibility = if (prefs.isDualEffective) View.VISIBLE else View.GONE
        switchDual.setOnCheckedChangeListener { _, checked ->
            if (checked && !prefs.vipUnlocked) {
                switchDual.isChecked = false
                promptUpgradePro("Dual Subtitles (2 Languages)")
                return@setOnCheckedChangeListener
            }
            val changed = checked != prefs.dualSubtitles
            prefs.dualSubtitles = checked
            layoutDualLang.visibility = if (checked) View.VISIBLE else View.GONE
            updateLivePreview()
            if (changed && checked && prefs.secondaryLanguage != SupportedLanguages.ORIGINAL_CODE) {
                retranslateCurrentCuesIfLoaded()
            } else {
                refreshOverlayIfRunning()
            }
        }

        val switchAutoSync = findViewById<SwitchMaterial>(R.id.switchAutoSync)
        switchAutoSync.isChecked = prefs.isAutoSyncEffective
        switchAutoSync.setOnCheckedChangeListener { _, checked ->
            if (checked && !prefs.vipUnlocked) {
                switchAutoSync.isChecked = false
                promptUpgradePro("Auto-Sync with Video Player")
                return@setOnCheckedChangeListener
            }
            prefs.autoSyncMedia = checked
            refreshOverlayIfRunning()
        }

        val tvTextSizeLabel = findViewById<TextView>(R.id.tvTextSizeLabel)
        val seekTextSize = findViewById<SeekBar>(R.id.seekTextSize)
        val initFontIdx = prefs.textSizeIndex
        seekTextSize.max = PrefsManager.FONT_SIZES_SP.lastIndex
        seekTextSize.progress = initFontIdx
        tvTextSizeLabel.text = "${tr("lbl_text_size")}: ${AppStrings.fontSizeLabel(prefs.appLanguage, initFontIdx)} (${PrefsManager.FONT_SIZES_SP[initFontIdx].toInt()}sp)"
        seekTextSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val idx = progress.coerceIn(0, PrefsManager.FONT_SIZES_SP.lastIndex)
                prefs.textSizeIndex = idx
                val sp = PrefsManager.FONT_SIZES_SP[idx].toInt()
                val label = AppStrings.fontSizeLabel(prefs.appLanguage, idx)
                tvTextSizeLabel.text = "${tr("lbl_text_size")}: $label (${sp}sp)"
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
        tvOpacityLabel.text = "${tr("lbl_opacity")}: ${PrefsManager.OPACITY_STEPS[initOpIdx]}%"
        seekOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val idx = progress.coerceIn(0, PrefsManager.OPACITY_STEPS.lastIndex)
                prefs.opacityStepIndex = idx
                tvOpacityLabel.text = "${tr("lbl_opacity")}: ${PrefsManager.OPACITY_STEPS[idx]}%"
                updateLivePreview()
                refreshOverlayIfRunning()
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        updateLivePreview()

        val tvAiEngineInfo = findViewById<TextView>(R.id.tvAiEngineInfo)
        val etGeminiApiKey = findViewById<TextInputEditText>(R.id.etGeminiApiKey)
        fun updateAiEngineLabel(key: String) {
            tvAiEngineInfo.text = when {
                !prefs.vipUnlocked -> "Engine: ⚡ Built-in Google Translate (Free) • 👑 Gemini AI is Pro"
                key.trim().length > 10 -> "Engine: ✨ Google Gemini AI (Active)"
                else -> "Engine: ⚡ Built-in Google Translate (Free)"
            }
        }
        etGeminiApiKey.setText(prefs.geminiApiKey)
        etGeminiApiKey.isFocusable = prefs.vipUnlocked
        etGeminiApiKey.isFocusableInTouchMode = prefs.vipUnlocked
        etGeminiApiKey.setOnClickListener {
            if (!prefs.vipUnlocked) promptUpgradePro("Google Gemini AI API Translation")
        }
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
            startActivity(Intent(this, ApiGuideActivity::class.java))
        }

        syncProFeatureGates()
    }

    private fun setupObservers() {
        lifecycleScope.launch {
            SubtitleSession.overlayRunning.collectLatest { running ->
                btnToggleOverlay.text = if (running) {
                    tr("btn_stop_overlay")
                } else {
                    tr("btn_start_overlay")
                }
                btnDemoMode.text = if (running) {
                    tr("btn_demo_stop")
                } else {
                    tr("btn_demo_try")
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
        tvOverlayPermStatus.text = if (hasOverlay) tr("perm_overlay_ok") else tr("perm_overlay_req")
        tvOverlayPermStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (hasOverlay) R.color.accent_green else R.color.accent_amber
            )
        )
        btnGrantOverlay.visibility = if (hasOverlay) View.GONE else View.VISIBLE

        val hasMedia = MediaDetectService.isNotificationAccessEnabled(this)
        tvMediaPermStatus.text = if (hasMedia) tr("perm_media_ok") else tr("perm_media_opt")
        tvMediaPermStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (hasMedia) R.color.accent_green else R.color.text_secondary
            )
        )
        btnGrantMedia.visibility = if (hasMedia) View.GONE else View.VISIBLE
        tvPermsAllReady.visibility = if (hasOverlay && hasMedia) View.VISIBLE else View.GONE
    }

    private fun applyAppLanguage() {
        val lang = prefs.appLanguage
        window.decorView.layoutDirection =
            if (AppStrings.isRtl(lang)) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        findViewById<TextView>(R.id.tvAppVersion).text =
            "v${currentVersionName()} • ${tr("app_tagline")}"
        findViewById<TextView>(R.id.tvSecPerms).text = tr("sec_perms")
        tvPermsAllReady.text = tr("perms_all_ready")
        btnGrantOverlay.text = tr("btn_enable")
        btnGrantMedia.text = tr("btn_enable")
        findViewById<TextView>(R.id.tvDetectedLabel).text = tr("detected_playing")
        btnUseDetected.text = tr("btn_search")

        findViewById<TextView>(R.id.tvSecLoad).text = tr("sec_load")
        findViewById<TextInputLayout>(R.id.tilMovieQuery).hint = tr("hint_movie")
        findViewById<MaterialButton>(R.id.btnSearch).text = tr("btn_search")
        findViewById<MaterialButton>(R.id.btnImportSrt).text = tr("btn_import_srt")
        val running = SubtitleSession.overlayRunning.value
        btnDemoMode.text = if (running) tr("btn_demo_stop") else tr("btn_demo_try")
        btnToggleOverlay.text = if (running) tr("btn_stop_overlay") else tr("btn_start_overlay")
        tvStatusMessage.text = tr("status_default")

        findViewById<TextView>(R.id.tvSecStyle).text = tr("sec_style")
        tvPreviewTranslated.text = tr("preview_line1")
        findViewById<TextView>(R.id.tvPrimaryLangLabel).text = tr("lbl_primary_lang")
        findViewById<SwitchMaterial>(R.id.switchDual).text = tr("sw_dual")
        findViewById<TextView>(R.id.tvSecondLangLabel).text = tr("lbl_second_lang")
        findViewById<SwitchMaterial>(R.id.switchAutoSync).text = tr("sw_autosync")

        // Update localized "Original (Default)" item in secondary language spinner
        val spinnerSec = findViewById<Spinner>(R.id.spinnerSecondaryLanguage)
        val secPos = spinnerSec.selectedItemPosition.coerceAtLeast(0)
        val dualNames = SupportedLanguages.dualOptions.mapIndexed { i, opt ->
            if (i == 0) tr("orig_default") else opt.displayName
        }
        spinnerSec.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, dualNames)
        spinnerSec.setSelection(secPos.coerceAtMost(dualNames.lastIndex))

        val fontIdx = prefs.textSizeIndex
        findViewById<TextView>(R.id.tvTextSizeLabel).text =
            "${tr("lbl_text_size")}: ${AppStrings.fontSizeLabel(lang, fontIdx)} (${PrefsManager.FONT_SIZES_SP[fontIdx].toInt()}sp)"
        findViewById<TextView>(R.id.tvOpacityLabel).text =
            "${tr("lbl_opacity")}: ${prefs.bgOpacityPercent}%"

        findViewById<TextInputLayout>(R.id.tilGeminiApiKey).hint = tr("hint_gemini")
        findViewById<TextInputLayout>(R.id.tilOpenSubApiKey).hint = tr("hint_opensub")
        findViewById<MaterialButton>(R.id.btnApiGuide).text = tr("btn_api_guide")

        findViewById<TextView>(R.id.tvSecPro).text = tr("sec_pro")
        findViewById<TextView>(R.id.tvFreeTitle).text = tr("free_title")
        findViewById<TextView>(R.id.tvFreeBullets).text = tr("free_bullets")
        findViewById<TextView>(R.id.tvProTitle).text = tr("pro_title")
        findViewById<TextView>(R.id.tvProBullets).text = tr("pro_bullets")
        findViewById<MaterialButton>(R.id.btnSubLifetime).text = tr("btn_sub_lifetime")

        updatePermissionUI()
        onBillingUpdated?.invoke()
        updateLivePreview()
        refreshOverlayIfRunning()
    }

    private fun promptUpgradePro(featureName: String) {
        Toast.makeText(this, tr("toast_pro_needed"), Toast.LENGTH_LONG).show()
        val scroll = findViewById<android.widget.ScrollView>(R.id.mainScrollView)
        val proCard = findViewById<View>(R.id.cardProPlan)
        scroll?.post { scroll.smoothScrollTo(0, proCard.top) }
    }

    private fun syncProFeatureGates() {
        val isPro = prefs.vipUnlocked
        val switchDual = findViewById<SwitchMaterial?>(R.id.switchDual)
        val layoutDualLang = findViewById<View?>(R.id.layoutDualLang)
        val switchAutoSync = findViewById<SwitchMaterial?>(R.id.switchAutoSync)
        val etGemini = findViewById<TextInputEditText?>(R.id.etGeminiApiKey)
        val tvAi = findViewById<TextView?>(R.id.tvAiEngineInfo)

        if (switchDual != null) {
            switchDual.isChecked = prefs.isDualEffective
            layoutDualLang?.visibility = if (prefs.isDualEffective) View.VISIBLE else View.GONE
        }
        if (switchAutoSync != null) {
            switchAutoSync.isChecked = prefs.isAutoSyncEffective
        }
        if (etGemini != null) {
            etGemini.isFocusable = isPro
            etGemini.isFocusableInTouchMode = isPro
            etGemini.alpha = if (isPro) 1f else 0.55f
        }
        if (tvAi != null) {
            tvAi.text = when {
                !isPro -> tr("engine_free_pro")
                prefs.geminiApiKey.trim().length > 10 -> tr("engine_gemini_on")
                else -> tr("engine_free_ready")
            }
        }
        updateLivePreview()
        refreshOverlayIfRunning()
    }

    private fun updateLivePreview() {
        val textCol = prefs.effectiveTextColor()
        tvPreviewTranslated.textSize = prefs.textSizeSp
        tvPreviewTranslated.setTextColor(textCol)
        tvPreviewOriginal.textSize = prefs.secondaryTextSizeSp
        tvPreviewOriginal.setTextColor(prefs.effectiveSecondaryTextColor())
        tvPreviewOriginal.visibility = if (prefs.isDualEffective) View.VISIBLE else View.GONE
        val secLang = SupportedLanguages.byCodeOrOriginal(prefs.secondaryLanguage)
        val secName = if (secLang.code == SupportedLanguages.ORIGINAL_CODE) tr("orig_default") else secLang.displayName
        tvPreviewOriginal.text = "${tr("preview_dual_prefix")} $secName"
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
                val secLang = if (prefs.isDualEffective) prefs.secondaryLanguage else SupportedLanguages.ORIGINAL_CODE
                val geminiKey = prefs.effectiveGeminiApiKey
                val cacheKey = "os_${item.fileId}"
                progressBar.isIndeterminate = false
                progressBar.max = cues.size
                progressBar.progress = 0
                val engLabel = if (geminiKey.trim().length > 10) "Gemini AI" else "Translate"
                tvStatusMessage.text =
                    "$engLabel: ${cues.size} lines to ${SupportedLanguages.byCode(lang).displayName}..."

                val translated = translator.translateCues(
                    cues = cues,
                    targetLang = lang,
                    secondaryLang = secLang,
                    geminiApiKey = geminiKey,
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
            val secLang = if (prefs.isDualEffective) prefs.secondaryLanguage else SupportedLanguages.ORIGINAL_CODE
            val geminiKey = prefs.effectiveGeminiApiKey
            val engLabel = if (geminiKey.trim().length > 10) "Gemini AI" else "Translate"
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
                    geminiApiKey = geminiKey,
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

    private fun retranslateCurrentCuesIfLoaded() {
        val current = SubtitleSession.cues.value
        if (current.isEmpty()) {
            refreshOverlayIfRunning()
            return
        }
        val title = SubtitleSession.movieTitle.value.ifBlank { "Subtitle" }
        val lang = prefs.targetLanguage
        val secLang = if (prefs.isDualEffective) prefs.secondaryLanguage else SupportedLanguages.ORIGINAL_CODE
        val geminiKey = prefs.effectiveGeminiApiKey
        setLoading(true, "Translating to ${SupportedLanguages.byCode(lang).displayName}...")
        progressBar.isIndeterminate = false
        progressBar.max = current.size
        progressBar.progress = 0
        lifecycleScope.launch {
            val cleanBase = current.map { it.copy(translatedText = "", secondaryText = "") }
            val translated = translator.translateCues(
                cues = cleanBase,
                targetLang = lang,
                secondaryLang = secLang,
                geminiApiKey = geminiKey,
                cacheKey = "live_${title}_${cleanBase.size}"
            ) { done, total ->
                runOnUiThread {
                    progressBar.max = total
                    progressBar.progress = done
                    tvStatusMessage.text = "Translating... $done / $total"
                }
            }
            SubtitleSession.setLoadedSubtitles(title, translated)
            setLoading(false, "Ready! Translated ${translated.size} lines.")
            refreshOverlayIfRunning()
        }
    }

    private fun loadDemoAndLaunch() {
        val cues = SubtitleParser.parse(SubtitleParser.demoSrt())
        val lang = prefs.targetLanguage
        val secLang = if (prefs.isDualEffective) prefs.secondaryLanguage else SupportedLanguages.ORIGINAL_CODE
        val geminiKey = prefs.effectiveGeminiApiKey
        setLoading(true, "Translating demo subtitles...")
        lifecycleScope.launch {
            val translated = translator.translateCues(
                cues = cues,
                targetLang = lang,
                secondaryLang = secLang,
                geminiApiKey = geminiKey,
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
}
