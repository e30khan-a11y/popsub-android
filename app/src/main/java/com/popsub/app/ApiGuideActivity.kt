package com.popsub.app

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.popsub.app.data.PrefsManager

class ApiGuideActivity : AppCompatActivity() {

    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val dp = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B1120"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#111827"))
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
        }

        val uiLang = PrefsManager(this).appLanguage
        val btnBack = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = com.popsub.app.data.AppStrings.t(uiLang, "guide_back")
            textSize = 13f
            setOnClickListener { finish() }
        }
        val title = TextView(this).apply {
            text = com.popsub.app.data.AppStrings.t(uiLang, "guide_title")
            textSize = 15f
            setTextColor(Color.parseColor("#F1F5F9"))
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding((12 * dp).toInt(), 0, 0, 0)
        }
        topBar.addView(btnBack)
        topBar.addView(title)

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setBackgroundColor(Color.parseColor("#0B1120"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return false
                    if (uri.scheme == "http" || uri.scheme == "https") {
                        startActivity(Intent(Intent.ACTION_VIEW, uri))
                        return true
                    }
                    if (uri.toString().endsWith("index.html") || uri.toString().contains("close")) {
                        finish()
                        return true
                    }
                    return false
                }
            }
        }

        root.addView(topBar)
        root.addView(webView)
        setContentView(root)

        webView.loadUrl("file:///android_asset/gemini-api-guide.html?lang=$uiLang")
    }
}
