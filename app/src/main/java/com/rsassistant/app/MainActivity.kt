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
import android.speech.tts.Voice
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
import java.math.BigDecimal
import java.math.MathContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var webView: WebView
    private var tts: TextToSpeech? = null
    private var offlineTts: OfflineTtsManager? = null
    private var currentRate: Float = 1.0f
    private var selectedEngine: String = "male"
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

    private fun pickVoiceByGender(wantFemale: Boolean): Voice? {
        val enVoices = tts?.voices
            ?.filter { it.locale.language == "en" }
            ?.sortedBy { it.name }
            .orEmpty()
        if (enVoices.isEmpty()) return null

        val femaleHints = listOf(
            "female", "sfg", "tpc", "samantha", "karen", "moira",
            "zira", "aria", "jenny", "en-us-x-sfg", "en-gb-x-gba", "en-in-x-ene"
        )
        val maleHints = listOf(
            "male", "iom", "tpd", "daniel", "david", "mark",
            "guy", "en-us-x-iom", "en-gb-x-gbb", "en-in-x-end"
        )

        val hints = if (wantFemale) femaleHints else maleHints
        return enVoices.firstOrNull { v ->
            val n = v.name.lowercase(Locale.getDefault())
            hints.any { n.contains(it) }
        } ?: if (wantFemale) enVoices.last() else enVoices.first()
    }

    private fun speakText(text: String, utteranceId: String) {
        offlineTts?.stop()
        tts?.stop()

        if (selectedEngine == "female") {
            pickVoiceByGender(wantFemale = true)?.let { tts?.voice = it }
            tts?.setPitch(1.25f)
            tts?.setSpeechRate((currentRate * 1.08f).coerceIn(0.5f, 2.0f))
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            return
        }

        // Male voice: try offline Piper first, otherwise use male Android TTS fallback
        val started = offlineTts?.speak(text, (currentRate * 0.95f).coerceIn(0.5f, 2.0f)) {
            runOnUiThread {
                pickVoiceByGender(wantFemale = false)?.let { tts?.voice = it }
                tts?.setPitch(0.85f)
                tts?.setSpeechRate((currentRate * 0.95f).coerceIn(0.5f, 2.0f))
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            }
        } == true
        if (!started) {
            pickVoiceByGender(wantFemale = false)?.let { tts?.voice = it }
            tts?.setPitch(0.85f)
            tts?.setSpeechRate((currentRate * 0.95f).coerceIn(0.5f, 2.0f))
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        }
    }

    inner class AndroidBridge {
        @JavascriptInterface
        fun processCommand(message: String): String {
            val lower = message.trim().lowercase(Locale.getDefault())
            val calcResult = tryCalculate(lower)
            val isFriend = selectedEngine == "female"

            val reply = when {
                lower in listOf("hi", "hello", "hey", "hii", "yo", "namaste") ->
                    if (isFriend) "Hey! Great to hear from you. What's up?" else "Hello. How may I assist you today?"
                lower.contains("good morning") ->
                    if (isFriend) "Good morning! Hope you have an awesome day." else "Good morning. Systems are ready."
                lower.contains("good afternoon") ->
                    if (isFriend) "Good afternoon! How's your day going so far?" else "Good afternoon. How can I help?"
                lower.contains("good evening") ->
                    if (isFriend) "Good evening! Winding down for the day?" else "Good evening. Ready for your command."
                lower.contains("good night") ->
                    if (isFriend) "Good night! Get some great rest." else "Good night. Standing by."
                lower in listOf("ok", "okay", "alright", "got it", "nice", "good", "cool", "hmm", "yes", "yeah") ->
                    if (isFriend) {
                        listOf("Awesome, let me know what's next!", "Sounds good!").random()
                    } else {
                        listOf("Understood.", "Acknowledged. Ready for the next task.").random()
                    }
                lower.contains("thank") ->
                    if (isFriend) listOf("Anytime!", "No problem at all!").random() else "You are welcome."
                lower.contains("bye") || lower.contains("see you") ->
                    if (isFriend) "Catch you later!" else "Goodbye."
                lower.contains("who are you") || lower.contains("your name") ->
                    if (isFriend) "I'm RS-Assistant, your friendly companion." else "I am RS-Assistant, your personal offline assistant."
                lower.contains("how are you") ->
                    if (isFriend) "I'm doing awesome! How about you?" else "All systems are operating normally."
                lower.contains("can do it") || lower.contains("good job") || lower.contains("smart") ->
                    if (isFriend) "Thanks, appreciate that!" else "Thank you. Glad to be of help."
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
                    if (isFriend) "That comes out to $calcResult!" else "The answer is $calcResult."
                isQuestion(lower) ->
                    if (isFriend) "Not sure about that one yet—I'm offline right now." else "I do not have that information while offline."
                else ->
                    if (isFriend) "I can't do that just yet, sorry!" else "I am unable to perform that action right now."
            }

            // Avoid making TTS read out huge 40+ digit numbers aloud
            val spokenReply = if (calcResult != null && calcResult.length > 25) {
                if (isFriend) "That's a huge number! I put the exact answer on your screen." else "The exact answer is displayed on your screen."
            } else {
                reply
            }

            speakText(spokenReply, "rs_reply")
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

        private fun tryCalculate(raw: String): String? {
            val expr = raw.lowercase(Locale.getDefault())
                .replace(Regex("""(?:square\s*root|squre\s*root|sq\s*root|root)\s*(?:of\s*)?(\d+(?:\.\d+)?)"""), "sqrt($1)")
                .replace(Regex("""√\s*(\d+(?:\.\d+)?)"""), "sqrt($1)")
                .replace(Regex("""√\s*\(([^)]+)\)"""), "sqrt($1)")
                .replace("what is", "")
                .replace("what id", "")
                .replace("calculate", "")
                .replace("solve", "")
                .replace("equals", "")
                .replace("plus", "+")
                .replace("minus", "-")
                .replace("times", "*")
                .replace("multiplied by", "*")
                .replace("divided by", "/")
                .replace("x", "*")
                .replace("×", "*")
                .replace("÷", "/")
                .replace("pi", Math.PI.toString())
                .replace("?", "")
                .replace(",", "")
                .replace("\\s+".toRegex(), "")

            if (!expr.any { it.isDigit() }) return null
            if (!Regex("""^[0-9+\-*/^().%a-z]+$""").matches(expr)) return null
            if (!Regex("""[+\-*/^%(]|sqrt|sin|cos|tan|log|ln""").containsMatchIn(expr)) return null

            return try {
                val result = evalBigMath(expr)
                result.stripTrailingZeros().toPlainString()
            } catch (_: Exception) {
                null
            }
        }

        private fun evalBigMath(expr: String): BigDecimal {
            val mc = MathContext(40)
            var pos = 0

            fun peek(): Char = if (pos < expr.length) expr[pos] else '\u0000'
            fun consume(): Char = expr[pos++]

            class Parser {
                fun parseExpression(): BigDecimal {
                    var v = parseTerm()
                    while (true) {
                        v = when (peek()) {
                            '+' -> { consume(); v.add(parseTerm(), mc) }
                            '-' -> { consume(); v.subtract(parseTerm(), mc) }
                            else -> return v
                        }
                    }
                }

                fun parseTerm(): BigDecimal {
                    var v = parsePower()
                    while (true) {
                        v = when (peek()) {
                            '*' -> { consume(); v.multiply(parsePower(), mc) }
                            '/' -> { consume(); v.divide(parsePower(), mc) }
                            '%' -> { consume(); v.remainder(parsePower(), mc) }
                            else -> return v
                        }
                    }
                }

                fun parsePower(): BigDecimal {
                    var base = parseFactor()
                    if (peek() == '^') {
                        consume()
                        val exp = parsePower()
                        val expDouble = exp.toDouble()
                        base = if (exp.stripTrailingZeros().scale() <= 0 && expDouble in 0.0..1000.0) {
                            base.pow(exp.intValueExact(), mc)
                        } else {
                            BigDecimal(base.toDouble().pow(expDouble), mc)
                        }
                    }
                    return base
                }

                fun parseFactor(): BigDecimal {
                    if (peek() == '+') { consume(); return parseFactor() }
                    if (peek() == '-') { consume(); return parseFactor().negate() }

                    if (peek() == '(') {
                        consume()
                        val v = parseExpression()
                        if (peek() == ')') consume()
                        return v
                    }

                    if (peek().isLetter()) {
                        val start = pos
                        while (peek().isLetter()) consume()
                        val func = expr.substring(start, pos)
                        val arg = parseFactor().toDouble()
                        val res = when (func) {
                            "sqrt" -> sqrt(arg)
                            "sin" -> sin(Math.toRadians(arg))
                            "cos" -> cos(Math.toRadians(arg))
                            "tan" -> tan(Math.toRadians(arg))
                            "log" -> log10(arg)
                            "ln" -> ln(arg)
                            else -> throw IllegalArgumentException("Unknown function: $func")
                        }
                        return BigDecimal(res, mc)
                    }

                    val start = pos
                    while (peek().isDigit() || peek() == '.') consume()
                    if (start == pos) throw IllegalArgumentException("Unexpected char: ${peek()}")
                    return BigDecimal(expr.substring(start, pos), mc)
                }
            }

            val result = Parser().parseExpression()
            if (pos < expr.length) throw IllegalArgumentException("Trailing chars")
            return result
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
            val testLine = if (selectedEngine == "female") {
                "Hey! This is your friendly female voice speaking."
            } else {
                text
            }
            speakText(testLine, "rs_test")
        }

        @JavascriptInterface
        fun getAvailableVoices(): String {
            return """[{"name":"male","label":"Male Voice (Assistant)"},{"name":"female","label":"Female Voice (Friend)"}]"""
        }

        @JavascriptInterface
        fun setVoiceByName(voiceName: String) {
            selectedEngine = if (voiceName == "female") "female" else "male"
        }
    }
}
