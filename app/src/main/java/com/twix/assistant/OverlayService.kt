package com.twix.assistant

import android.animation.ValueAnimator
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.os.*
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.*
import android.view.animation.LinearInterpolator
import android.widget.Toast
import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.sin

class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var portalView: PixelPortalView
    private var pulseAnimator: ValueAnimator? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var isSpeaking = false
    private var isServiceAlive = true
    private var activeQueryMode = false
    private var isRecognizerBusy = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private val wakeAliases = listOf("твикс", "twix", "твик", "твикса", "твиксу")
    private val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS).build()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isServiceAlive = true
        startForegroundNotification()
        createFloatingPortal()
        initVoiceAndTts()
    }

    private fun startForegroundNotification() {
        val channelId = "twix_overlay_channel"
        val channel = NotificationChannel(channelId, "Твикс Портал", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notification = Notification.Builder(this, channelId)
            .setContentTitle("✦ Твикс Портал")
            .setContentText("Нажми на кружок или скажи «Твикс»")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, notification)
        }
    }

    private fun initVoiceAndTts() {
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("ru", "RU")
                isTtsReady = true
            }
        }
        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
            speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { isRecognizerBusy = true }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { isRecognizerBusy = false }
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onPartialResults(partialResults: Bundle?) {
                    if (!activeQueryMode) {
                        val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.joinToString(" ")?.lowercase() ?: ""
                        if (wakeAliases.any { partial.contains(it) }) {
                            activeQueryMode = true
                            portalView.isListening = true
                            portalView.invalidate()
                        }
                    }
                }

                override fun onError(error: Int) {
                    isRecognizerBusy = false
                    activeQueryMode = false
                    portalView.isListening = false
                    portalView.invalidate()
                    // Увеличенная пауза исключает спам перезапуска микрофона
                    val delay = when (error) {
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 2500L
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 1800L
                        else -> 2200L
                    }
                    scheduleBackgroundListen(delay)
                }

                override fun onResults(results: Bundle?) {
                    isRecognizerBusy = false
                    val variants = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
                    val wasActive = activeQueryMode
                    activeQueryMode = false
                    portalView.isListening = false
                    portalView.invalidate()

                    val bestMatch = variants.firstOrNull { v -> wakeAliases.any { v.lowercase().contains(it) } }
                        ?: variants.firstOrNull()?.trim() ?: ""

                    if (bestMatch.isNotEmpty()) {
                        val hasWake = wakeAliases.any { bestMatch.lowercase().contains(it) }
                        if (wasActive || hasWake) {
                            var cleanCmd = bestMatch
                            for (w in wakeAliases) {
                                cleanCmd = cleanCmd.replace(Regex("(?i)\\b$w\\b[,:\\s-]*"), "").trim()
                            }
                            if (cleanCmd.isEmpty()) {
                                speakText("Да, слушаю?")
                                mainHandler.postDelayed({ startSingleListening() }, 1300L)
                            } else {
                                sendVoiceQuery(cleanCmd)
                            }
                            return
                        }
                    }
                    scheduleBackgroundListen(1500L)
                }
            })
            scheduleBackgroundListen(900L)
        }
    }

    private fun scheduleBackgroundListen(delayMs: Long) {
        if (!isServiceAlive) return
        mainHandler.removeCallbacksAndMessages("listen_token")
        mainHandler.postAtTime({
            if (!isServiceAlive || isSpeaking || activeQueryMode || isRecognizerBusy) return@postAtTime
            startRecognizer(isManualTap = false)
        }, "listen_token", SystemClock.uptimeMillis() + delayMs)
    }

    private fun startSingleListening() {
        if (isSpeaking) { tts?.stop(); isSpeaking = false }
        mainHandler.removeCallbacksAndMessages("listen_token")
        startRecognizer(isManualTap = true)
    }

    private fun startRecognizer(isManualTap: Boolean) {
        if (isRecognizerBusy) return
        try {
            activeQueryMode = isManualTap
            portalView.isListening = isManualTap
            portalView.invalidate()
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
            }
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            isRecognizerBusy = false
            activeQueryMode = false
            portalView.isListening = false
            portalView.invalidate()
            scheduleBackgroundListen(2500L)
        }
    }

    private fun stopListening() {
        activeQueryMode = false
        isRecognizerBusy = false
        portalView.isListening = false
        portalView.invalidate()
        try { speechRecognizer?.cancel() } catch (_: Exception) {}
        scheduleBackgroundListen(2500L)
    }

    private fun speakText(text: String) {
        if (!isTtsReady) { scheduleBackgroundListen(1000L); return }
        isSpeaking = true
        isRecognizerBusy = false
        try { speechRecognizer?.cancel() } catch (_: Exception) {}
        val clean = text.replace(Regex("[*#\\[\\]]"), "")
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "twix_utt")
        val waitMs = (clean.length * 62L).coerceIn(1500L, 14000L)
        mainHandler.postDelayed({
            isSpeaking = false
            scheduleBackgroundListen(900L)
        }, waitMs)
    }

    private fun sendVoiceQuery(prompt: String) {
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
        val gKey = (prefs.getString("key_prov_0", "") ?: "").trim()
        if (gKey.isBlank()) {
            speakText("Впиши ключ Google Gemini в настройках.")
            return
        }

        val acc = TwixAccessibilityService.instance
        val screenInfo = if (acc != null) "\nЭКРАН:\n${acc.dumpScreenElements()}\nКоманды: [TAP: X, Y], [SWIPE: вниз/вверх], [BACK], [HOME]" else ""
        val sys = VaultManager.systemPrompt + "\nОтвечай коротко для голосовой озвучки.\n" + VaultManager.readMemoryCompact(this) + screenInfo

        CoroutineScope(Dispatchers.IO).launch {
            val webCtx = if (WebSearch.needsSearch(prompt)) WebSearch.search(prompt) else ""
            val finalSys = if (webCtx.isNotEmpty()) "$sys\n\n$webCtx" else sys
            var ans: String? = null

            val candidateModels = listOf("gemini-3.5-flash-lite", "gemini-2.5-flash")
            val gHost = "generativelanguage." + "googleapis.com"
            val chatUrl = if (gKey.startsWith("AIza")) "https://$gHost/v1beta/openai/chat/completions?key=$gKey" else "https://$gHost/v1beta/openai/chat/completions"

            for (m in candidateModels) {
                try {
                    val msgs = JSONArray()
                        .put(JSONObject().put("role", "system").put("content", finalSys))
                        .put(JSONObject().put("role", "user").put("content", prompt))
                    val reqB = Request.Builder()
                        .url(chatUrl)
                        .post(JSONObject().put("model", m).put("messages", msgs).toString().toRequestBody("application/json".toMediaType()))
                    if (!gKey.startsWith("AIza")) reqB.addHeader("Authorization", "Bearer $gKey")
                    client.newCall(reqB.build()).execute().use { r ->
                        if (r.isSuccessful) {
                            ans = JSONObject(r.body?.string() ?: "").getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
                        }
                    }
                    if (ans != null) break
                } catch (_: Exception) {}
            }

            withContext(Dispatchers.Main) {
                if (ans != null) {
                    val raw = ans!!
                    Regex("\\[TAP:\\s*(\\d+)\\s*,\\s*(\\d+)\\]").find(raw)?.let { m ->
                        TwixAccessibilityService.instance?.clickAt(m.groupValues[1].toFloat(), m.groupValues[2].toFloat())
                    }
                    Regex("\\[SWIPE:\\s*([^\\]]+)\\]").find(raw)?.let { m ->
                        TwixAccessibilityService.instance?.swipeDirection(m.groupValues[1].trim())
                    }
                    if (raw.contains("[BACK]")) TwixAccessibilityService.instance?.goBack()
                    if (raw.contains("[HOME]")) TwixAccessibilityService.instance?.goHome()

                    val noCmd = raw.replace(Regex("\\[(TAP|SWIPE):[^\\]]+\\]|\\[BACK\\]|\\[HOME\\]"), "").trim()
                    VaultManager.autoUpsertNode(this@OverlayService, noCmd)
                    val replyClean = VaultManager.cleanReply(noCmd)
                    Toast.makeText(this@OverlayService, replyClean, Toast.LENGTH_LONG).show()
                    speakText(replyClean)
                } else {
                    speakText("Не удалось связаться с Gemini.")
                }
            }
        }
    }

    private fun createFloatingPortal() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        portalView = PixelPortalView(this)
        pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2400
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { portalView.phase = it.animatedValue as Float; portalView.invalidate() }
            start()
        }
        val params = WindowManager.LayoutParams(
            156, 156, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 100; y = 300 }

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (!activeQueryMode) {
                    Toast.makeText(this@OverlayService, "● Слушаю...", Toast.LENGTH_SHORT).show()
                    startSingleListening()
                } else {
                    stopListening()
                }
                return true
            }
            override fun onLongPress(e: MotionEvent) {
                stopListening()
                startActivity(Intent(this@OverlayService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        })

        var ix = 0; var iy = 0; var tx = 0f; var ty = 0f
        portalView.setOnTouchListener { _, ev ->
            gestureDetector.onTouchEvent(ev)
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { ix = params.x; iy = params.y; tx = ev.rawX; ty = ev.rawY; true }
                MotionEvent.ACTION_MOVE -> { params.x = ix + (ev.rawX - tx).toInt(); params.y = iy + (ev.rawY - ty).toInt(); windowManager.updateViewLayout(portalView, params); true }
                else -> false
            }
        }
        windowManager.addView(portalView, params)
    }

    override fun onDestroy() {
        isServiceAlive = false
        super.onDestroy()
        pulseAnimator?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        speechRecognizer?.destroy()
        tts?.shutdown()
        if (::portalView.isInitialized) windowManager.removeView(portalView)
    }

    // GPU-ускоренный 60 FPS портал без BlurMaskFilter
    class PixelPortalView(context: Context) : View(context) {
        var phase = 0f
        var isListening = false
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }

        init { setLayerType(LAYER_TYPE_HARDWARE, null) }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val r = minOf(cx, cy) - 4f
            glowPaint.shader = RadialGradient(cx, cy, r, if (isListening) Color.parseColor("#8809BBC8") else Color.parseColor("#66405FFA"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, r, glowPaint)

            bgPaint.color = Color.parseColor("#07240F")
            canvas.drawCircle(cx, cy, r * 0.78f, bgPaint)

            arcPaint.strokeWidth = if (isListening) 5f else 3.5f
            arcPaint.color = if (isListening) Color.parseColor("#D9FCED") else Color.parseColor("#09BBC8")
            val rect = RectF(cx - r * 0.68f, cy - r * 0.68f, cx + r * 0.68f, cy + r * 0.68f)
            canvas.drawArc(rect, phase * 360f, 135f, false, arcPaint)
            arcPaint.color = Color.parseColor("#405FFA")
            canvas.drawArc(rect, -phase * 360f + 180f, 110f, false, arcPaint)

            val pulse = 0.85f + 0.15f * sin(phase * Math.PI * 2).toFloat()
            bgPaint.color = if (isListening) Color.parseColor("#09BBC8") else Color.parseColor("#D9FCED")
            canvas.drawCircle(cx, cy, r * 0.24f * pulse, bgPaint)
        }
    }
}

