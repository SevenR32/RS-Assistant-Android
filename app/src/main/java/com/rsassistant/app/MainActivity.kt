package com.rsassistant.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.provider.MediaStore
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var webView: WebView
    private var tts: TextToSpeech? = null
    private var offlineTts: OfflineTtsManager? = null
    private var currentRate: Float = 1.0f
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    private val speechLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                val escaped = spoken
                    .replace("\\", "\\\\")
                    .replace("'", "\\'")
                    .replace("\n", " ")
                webView.post {
                    webView.evaluateJavascript("onSpeechResult('$escaped');", null)
                }
            }
        }
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val results = if (result.resultCode == RESULT_OK) {
            result.data?.data?.let { arrayOf(it) }
        } else {
            null
        }
        filePathCallback?.onReceiveValue(results)
        filePathCallback = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK

        tts = TextToSpeech(this, this)
        offlineTts = OfflineTtsManager(this).also { it.init() }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 101)
        }

        webView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.allowFileAccess = true
            settings.allowContentAccess = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            settings.cacheMode = WebSettings.LOAD_DEFAULT

            addJavascriptInterface(AndroidBridge(), "AndroidBridge")
            webViewClient = WebViewClient()
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    runOnUiThread {
                        request.grant(request.resources)
                    }
                }

                override fun onShowFileChooser(
                    webView: WebView?,
                    callback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    filePathCallback?.onReceiveValue(null)
                    filePathCallback = callback

                    val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                    }
                    return try {
                        fileChooserLauncher.launch(Intent.createChooser(intent, "Select Background Photo"))
                        true
                    } catch (_: Exception) {
                        filePathCallback = null
                        false
                    }
                }
            }
        }

        setContentView(webView)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    finish()
                }
            }
        })

        webView.loadUrl("file:///android_asset/index.html")
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.getDefault()
            tts?.setPitch(1.0f)
            tts?.setSpeechRate(currentRate)
        }
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        offlineTts?.release()
        super.onDestroy()
    }

    private fun speakText(text: String, utteranceId: String) {
        offlineTts?.stop()
        tts?.stop()
        val started = offlineTts?.speak(text, currentRate) {
            runOnUiThread {
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            }
        } == true
        if (!started) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        }
    }

    inner class AndroidBridge {
        @JavascriptInterface
        fun processCommand(message: String): String {
            val lower = message.trim().lowercase(Locale.getDefault())
            val calcResult = tryCalculate(lower)

            val reply = when {
                lower in listOf("hi", "hello", "hey", "hii", "yo", "namaste") ->
                    "Hi! How can I help you today?"
                lower.contains("good morning") ->
                    "Good morning! Ready to help whenever you need."
                lower.contains("good afternoon") ->
                    "Good afternoon! What can I do for you?"
                lower.contains("good evening") ->
                    "Good evening! How's your day going?"
                lower.contains("good night") ->
                    "Good night! Sleep well."
                lower in listOf("ok", "okay", "alright", "got it", "nice", "good", "cool", "hmm", "yes", "yeah") ->
                    listOf(
                        "Got it! Let me know what's next.",
                        "Sounds good!",
                        "Alright, I'm here if you need anything else."
                    ).random()
                lower.contains("thank") ->
                    listOf("You're welcome!", "Anytime!", "Happy to help.").random()
                lower.contains("bye") || lower.contains("see you") ->
                    "See you soon!"
                lower.contains("who are you") || lower.contains("your name") ->
                    "I am RS-Assistant, your personal Android assistant."
                lower.contains("how are you") ->
                    "I'm doing great and ready to help. How are you?"
                lower.contains("can do it") || lower.contains("good job") || lower.contains("smart") ->
                    "Thanks! Always getting better."
                lower.contains("time") || lower.contains("teme") || lower.contains("tym") ->
                    "It is ${SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())}."
                lower.contains("date") || lower.contains("today") || lower.contains("what day") ->
                    "Today is ${SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault()).format(Date())}."
                lower.contains("battery") || lower.contains("charge") ->
                    getBatteryStatus()
                lower.contains("open youtube") ->
                    openApp("com.google.android.youtube", "Opening YouTube.")
                lower.contains("open whatsapp") ->
                    openApp("com.whatsapp", "Opening WhatsApp.")
                lower.contains("open chrome") || lower.contains("open google chrome") ->
                    openApp("com.android.chrome", "Opening Google Chrome.")
                lower.contains("open calculator") ->
                    openCalculator()
                lower.contains("open camera") ->
                    openCamera()
                lower.contains("joke") ->
                    listOf(
                        "Why do programmers prefer dark mode? Because light attracts bugs.",
                        "Why did the phone go to sleep? It needed to recharge its energy.",
                        "I told my computer I needed a break, and now it won't stop sending me Kit-Kat ads."
                    ).random()
                calcResult != null ->
                    "The answer is $calcResult."
                isQuestion(lower) ->
                    "I don't know."
                else ->
                    "I am unable to do this or am not prepared to do this."
            }

            speakText(reply, "rs_reply")
            return reply
        }

        private fun getBatteryStatus(): String {
            return try {
                val intent = applicationContext.registerReceiver(
                    null,
                    IntentFilter(Intent.ACTION_BATTERY_CHANGED)
                )
                val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                if (level >= 0 && scale > 0) {
                    "Your battery is at ${(level * 100) / scale}%."
                } else {
                    "I couldn't read the battery level right now."
                }
            } catch (e: Exception) {
                "Battery check failed: ${e.message}"
            }
        }

        private fun openApp(packageName: String, successMsg: String): String {
            val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
                ?: return "That app isn't installed or isn't visible on this phone."
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runOnUiThread { startActivity(launchIntent) }
            return successMsg
        }

        private fun openCalculator(): String {
            val packages = listOf(
                "com.sec.android.app.popupcalculator",
                "com.google.android.calculator"
            )
            for (pkg in packages) {
                val intent = packageManager.getLaunchIntentForPackage(pkg)
                if (intent != null) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runOnUiThread { startActivity(intent) }
                    return "Opening Calculator."
                }
            }
            return "Calculator app isn't installed or isn't visible on this phone."
        }

        private fun openCamera(): String {
            return try {
                val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runOnUiThread { startActivity(intent) }
                "Opening Camera."
            } catch (_: Exception) {
                "Couldn't open the camera right now."
            }
        }

        private fun tryCalculate(expr: String): String? {
            val match = Regex("""(-?\d+(?:\.\d+)?)\s*([\+\-\*x/])\s*(-?\d+(?:\.\d+)?)""")
                .find(expr) ?: return null
            val a = match.groupValues[1].toDoubleOrNull() ?: return null
            val op = match.groupValues[2]
            val b = match.groupValues[3].toDoubleOrNull() ?: return null
            val result = when (op) {
                "+" -> a + b
                "-" -> a - b
                "*", "x" -> a * b
                "/" -> if (b != 0.0) a / b else return "undefined (cannot divide by zero)"
                else -> return null
            }
            return if (result % 1.0 == 0.0) {
                result.toLong().toString()
            } else {
                String.format(Locale.getDefault(), "%.2f", result)
            }
        }

        private fun isQuestion(text: String): Boolean {
            if (text.endsWith("?")) return true
            val questionStarters = listOf(
                "what ", "what's ", "who ", "who's ", "where ", "where's ",
                "when ", "when's ", "why ", "how ", "which ", "is ", "are ",
                "am ", "was ", "were ", "can ", "could ", "do ", "does ",
                "did ", "will ", "would ", "should ", "tell me about "
            )
            return questionStarters.any { text.startsWith(it) }
        }

        @JavascriptInterface
        fun startListening() {
            runOnUiThread {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                }
                try {
                    speechLauncher.launch(intent)
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun setVoiceSettings(pitch: Float, rate: Float) {
            currentRate = rate.coerceIn(0.5f, 2.0f)
            tts?.setPitch(pitch)
            tts?.setSpeechRate(currentRate)
        }

        @JavascriptInterface
        fun speakTest(text: String) {
            speakText(text, "rs_test")
        }

        @JavascriptInterface
        fun getAvailableVoices(): String {
            val voices = tts?.voices ?: return "[]"
            val list = voices
                .filter { it.locale.language == "en" }
                .sortedBy { it.name }
                .take(15)
                .map { v ->
                    val label = v.name
                        .replace("en-in-x-", "IN ")
                        .replace("en-us-x-", "US ")
                        .replace("en-gb-x-", "UK ")
                        .replace("-local", "")
                        .replace("-network", " (HD)")
                        .replace("\"", "")
                    """{"name":"${v.name}","label":"$label"}"""
                }
            return "[${list.joinToString(",")}]"
        }

        @JavascriptInterface
        fun setVoiceByName(voiceName: String) {
            if (voiceName.isBlank()) {
                tts?.language = Locale.getDefault()
                return
            }
            tts?.voices?.firstOrNull { it.name == voiceName }?.let {
                tts?.voice = it
            }
        }
    }
}
