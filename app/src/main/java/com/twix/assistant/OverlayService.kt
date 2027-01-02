package com.twix.assistant

import android.animation.ValueAnimator
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.media.AudioManager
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
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.sin

class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var portalView: PixelPortalView
    private var pulseAnimator: ValueAnimator? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var isListeningNow = false
    private var isWakeMode = false
    private var isServiceAlive = true
    private val mainHandler = Handler(Looper.getMainLooper())
    private val wakeAliases = listOf("твикс", "twix", "твик", "твикса")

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
            .setContentText("Скажи «Твикс» или нажми • Удержи для чата")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, notification)
        }
    }

    private fun getOrCreateVoiceChatId(): String {
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
        val savedId = prefs.getString("voice_portal_chat_id", "") ?: ""
        val existing = ChatStore.getChats(this).find { it.id == savedId }
        if (existing != null) return existing.id
        val created = ChatStore.createChat(this, null, "🎙 Голосовой Портал")
        prefs.edit().putString("voice_portal_chat_id", created.id).apply()
        return created.id
    }

    private fun setSystemBeepMuted(mute: Boolean) {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val dir = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
            am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, dir, 0)
            am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, dir, 0)
        } catch (_: Exception) {}
    }

    private fun initVoiceAndTts() {
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("ru", "RU")
                isTtsReady = true
            }
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListeningNow = true
                if (isWakeMode) mainHandler.postDelayed({ setSystemBeepMuted(false) }, 250L)
                portalView.isListening = !isWakeMode
                portalView.invalidate()
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                isListeningNow = false
                portalView.isListening = false
                portalView.invalidate()
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onPartialResults(partialResults: Bundle?) {
                if (isWakeMode) {
                    val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.joinToString(" ")?.lowercase() ?: ""
                    if (wakeAliases.any { p.contains(it) }) {
                        isWakeMode = false
                        portalView.isListening = true
                        portalView.invalidate()
                    }
                }
            }

            override fun onError(error: Int) {
                isListeningNow = false
                setSystemBeepMuted(false)
                portalView.isListening = false
                portalView.invalidate()
                if (isServiceAlive) {
                    val delay = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1500L else 600L
                    mainHandler.postDelayed({ startListening(wakeOnly = true) }, delay)
                }
            }

            override fun onResults(results: Bundle?) {
                isListeningNow = false
                setSystemBeepMuted(false)
                portalView.isListening = false
                portalView.invalidate()

                val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
                val text = list.firstOrNull()?.trim() ?: ""
                if (text.isEmpty()) {
                    if (isServiceAlive) mainHandler.postDelayed({ startListening(wakeOnly = true) }, 500L)
                    return
                }

                if (isWakeMode) {
                    val hasWake = wakeAliases.any { text.lowercase().contains(it) }
                    if (!hasWake) {
                        if (isServiceAlive) mainHandler.postDelayed({ startListening(wakeOnly = true) }, 400L)
                        return
                    }
                    isWakeMode = false
                }

                var cleanCmd = text
                for (w in wakeAliases) {
                    cleanCmd = cleanCmd.replace(Regex("(?i)\\b" + w + "\\b[,:\\s-]*"), "").trim()
                }
                if (cleanCmd.isEmpty()) {
                    speakText("Да, слушаю?", continueDialog = true)
                } else {
                    sendVoiceQuery(cleanCmd)
                }
            }
        })
        mainHandler.postDelayed({ startListening(wakeOnly = true) }, 800L)
    }

    private fun startListening(wakeOnly: Boolean) {
        if (!isServiceAlive || isListeningNow) return
        try {
            if (!wakeOnly) tts?.stop() else setSystemBeepMuted(true)
            isWakeMode = wakeOnly
            portalView.isListening = !wakeOnly
            portalView.invalidate()
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, if (wakeOnly) 1200L else 2000L)
            }
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            isListeningNow = false
            setSystemBeepMuted(false)
        }
    }

    private fun stopListening() {
        isListeningNow = false
        isWakeMode = false
        setSystemBeepMuted(false)
        portalView.isListening = false
        portalView.invalidate()
        try { speechRecognizer?.cancel() } catch (_: Exception) {}
    }

    private fun speakText(text: String, continueDialog: Boolean = true) {
        if (!isTtsReady) {
            if (isServiceAlive) startListening(wakeOnly = !continueDialog)
            return
        }
        val clean = text.replace(Regex("[*#\\[\\]`]"), "")
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "twix_utt")
        val waitMs = (clean.length * 60L).coerceIn(1400L, 12000L)
        mainHandler.postDelayed({
            if (isServiceAlive) startListening(wakeOnly = !continueDialog)
        }, waitMs)
    }

    private fun sendVoiceQuery(prompt: String) {
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
        val voiceChatId = getOrCreateVoiceChatId()
        ChatStore.appendMessage(this, voiceChatId, "user", "🎙 " + prompt)

        val gKey = TwixApiClient.getKeyForProvider(prefs, 0)
        val gBase = TwixApiClient.getBaseUrl(prefs, 0)
        if (gKey.isBlank()) {
            val err = "Впиши ключ Google Gemini в Настройках."
            ChatStore.appendMessage(this, voiceChatId, "assistant", err)
            speakText(err, continueDialog = false)
            return
        }

        val acc = TwixAccessibilityService.instance
        val screenInfo = if (acc != null) "\nЭКРАН:\n" + acc.dumpScreenElements() + "\nКоманды: [TAP: X, Y], [SWIPE: вниз/вверх], [BACK], [HOME]" else ""
        val sys = VaultManager.systemPrompt + "\nОтвечай живо и кратко для голосовой озвучки.\n" + VaultManager.readMemoryCompact(this) + screenInfo

        CoroutineScope(Dispatchers.IO).launch {
            val webCtx = if (WebSearch.needsSearch(prompt)) WebSearch.search(prompt) else ""
            val finalSys = if (webCtx.isNotEmpty()) sys + "\n\n" + webCtx else sys
            var ans: String? = null

            val voiceModels = listOf("gemini-3.5-flash-lite", "gemini-2.5-flash-lite", "gemini-2.0-flash")
            for (m in voiceModels) {
                try {
                    val url = if (gKey.startsWith("AIza")) gBase + "/models/" + m + ":generateContent?key=" + gKey else gBase + "/models/" + m + ":generateContent"
                    val body = JSONObject()
                        .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", finalSys))))
                        .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
                    val reqB = Request.Builder().url(url).post(body.toString().toRequestBody("application/json".toMediaType()))
                    if (!gKey.startsWith("AIza")) reqB.addHeader("Authorization", "Bearer " + gKey)
                    TwixApiClient.client.newCall(reqB.build()).execute().use { r ->
                        if (r.isSuccessful) {
                            ans = JSONObject(r.body?.string() ?: "").optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text", "")
                        }
                    }
                    if (!ans.isNullOrBlank()) break
                } catch (_: Exception) {}
            }

            withContext(Dispatchers.Main) {
                val raw = ans ?: "Не удалось получить ответ от Gemini."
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
                ChatStore.appendMessage(this@OverlayService, voiceChatId, "assistant", replyClean)
                Toast.makeText(this@OverlayService, replyClean, Toast.LENGTH_LONG).show()
                speakText(replyClean, continueDialog = true)
            }
        }
    }

    private fun createFloatingPortal() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        portalView = PixelPortalView(this)
        pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2600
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
                if (isWakeMode || !isListeningNow) {
                    stopListening()
                    Toast.makeText(this@OverlayService, "● Слушаю...", Toast.LENGTH_SHORT).show()
                    startListening(wakeOnly = false)
                } else {
                    stopListening()
                    mainHandler.postDelayed({ startListening(wakeOnly = true) }, 800L)
                }
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                stopListening()
                val voiceChatId = getOrCreateVoiceChatId()
                val openChatIntent = Intent(this@OverlayService, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra("open_voice_chat_id", voiceChatId)
                }
                startActivity(openChatIntent)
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
        setSystemBeepMuted(false)
        speechRecognizer?.destroy()
        tts?.shutdown()
        if (::portalView.isInitialized) windowManager.removeView(portalView)
    }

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

