package com.rsassistant.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private val defaultUrl = "http://10.115.64.212:8765"

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 101)
        }

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        webView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            settings.cacheMode = WebSettings.LOAD_DEFAULT

            webViewClient = object : WebViewClient() {
                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        val currentUrl = getSavedUrl()
                        val html = """
                            <html><body style="background:#000;color:#e3e3e3;font-family:sans-serif;text-align:center;padding:40px 20px;">
                            <h2 style="color:#00E5FF;">Cannot reach RS-Assistant</h2>
                            <p style="color:#94a3b8;">Make sure <b>Main.py</b> is running on your PC and both devices are on the same Wi-Fi or hotspot.</p>
                            <p style="font-size:13px;color:#64748b;">Current URL: $currentUrl</p>
                            <p style="font-size:13px;color:#00E5FF;">Tap the gear icon (⚙) in the top-left corner to update your PC IP.</p>
                            </body></html>
                        """.trimIndent()
                        loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                    }
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    runOnUiThread {
                        request.grant(request.resources)
                    }
                }
            }
        }

        val settingsBtn = TextView(this).apply {
            text = "⚙"
            textSize = 16f
            setTextColor(Color.parseColor("#00E5FF"))
            setBackgroundColor(Color.parseColor("#661E1F20"))
            setPadding(24, 12, 24, 12)
            setOnClickListener { showServerUrlDialog() }
        }

        val btnParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        ).apply {
            setMargins(16, 12, 0, 0)
        }

        root.addView(webView)
        root.addView(settingsBtn, btnParams)
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    finish()
                }
            }
        })

        webView.loadUrl(getSavedUrl())
    }

    private fun getSavedUrl(): String {
        val prefs = getSharedPreferences("rs_assistant_prefs", Context.MODE_PRIVATE)
        return prefs.getString("server_url", defaultUrl) ?: defaultUrl
    }

    private fun saveUrl(url: String) {
        val clean = if (url.startsWith("http://") || url.startsWith("https://")) url else "http://$url"
        getSharedPreferences("rs_assistant_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("server_url", clean.trimEnd('/'))
            .apply()
        webView.loadUrl(clean.trimEnd('/'))
    }

    private fun showServerUrlDialog() {
        val input = EditText(this).apply {
            setText(getSavedUrl())
            hint = "http://10.115.64.212:8765"
        }
        AlertDialog.Builder(this)
            .setTitle("PC Server URL")
            .setMessage("Enter the [Android LAN URL] shown by Main.py:")
            .setView(input)
            .setPositiveButton("Connect") { _, _ ->
                val entered = input.text.toString().trim()
                if (entered.isNotEmpty()) saveUrl(entered)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
