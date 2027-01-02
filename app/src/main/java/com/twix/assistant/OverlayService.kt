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
    private val mainHandler = Handler(Looper.getMainLooper())

    private val wakeAliases = listOf("твикс", "twix", "твик", "твикса", "твиксу", "фикс", "микс", "двикс")
    private val models = listOf(
        "rg-nvidia-nemotron-3.5-super-vl-free",
        "rg-nvidia-nemotron-3-ultra-550b-a55b-free",
        "rg-google-gemma-4-31b-it-free",
        "rg-openrouter-free"
    )
    private val client = OkHttpClient.Builder().connectTimeout(25, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS).build()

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
        val channel = NotificationChannel(channelId, "Твикс активен", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notification = Notification.Builder(this, channelId)
            .setContentTitle("TWIX // PORTAL ACTIVE")
            .setContentText("Скажи «Твикс» или нажми на кружочек")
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
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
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
                    activeQueryMode = false
                    portalView.isListening = false
                    portalView.invalidate()
                    scheduleBackgroundListen(if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1200L else 450L)
                }

                override fun onResults(results: Bundle?) {
                    val variants = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
                    val wasActive = activeQueryMode
                    activeQueryMode = false
                    portalView.isListening = false
                    portalView.invalidate()

                    val bestMatch = variants.firstOrNull { v -> wakeAliases.any { v.lowercase().contains(it) } }
                        ?: variants.firstOrNull()?.trim() ?: ""

                    if (bestMatch.isNotEmpty()) {
                        val lower = bestMatch.lowercase()
                        val hasWake = wakeAliases.any { lower.contains(it) }
                        if (wasActive || hasWake) {
                            var cleanCmd = bestMatch
                            for (w in wakeAliases) {
                                cleanCmd = cleanCmd.replace(Regex("(?i)\\b$w\\b[,:\\s-]*"), "").trim()
                            }
                            if (cleanCmd.isEmpty()) {
                                speakText("Да, слушаю?")
                                mainHandler.postDelayed({ startSingleListening() }, 1200L)
                                return
                            } else {
                                sendVoiceQuery(cleanCmd)
                                return
                            }
                        }
                    }
                    scheduleBackgroundListen(350L)
                }
            })
            scheduleBackgroundListen(600L)
        }
    }
    private fun scheduleBackgroundListen(delayMs: Long) {
        if (!isServiceAlive) return
        mainHandler.postDelayed({
            if (!isServiceAlive || isSpeaking || activeQueryMode) {
                if (isServiceAlive && !activeQueryMode) scheduleBackgroundListen(800L)
                return@postDelayed
            }
            startRecognizer(isManualTap = false)
        }, delayMs)
    }

    private fun startSingleListening() {
        if (isSpeaking) {
            tts?.stop()
            isSpeaking = false
        }
        startRecognizer(isManualTap = true)
    }

    private fun startRecognizer(isManualTap: Boolean) {
        try {
            activeQueryMode = isManualTap
            portalView.isListening = isManualTap
            portalView.invalidate()
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            }
            speechRecognizer?.cancel()
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            activeQueryMode = false
            portalView.isListening = false
            portalView.invalidate()
            scheduleBackgroundListen(1000L)
        }
    }

    private fun stopListening() {
        activeQueryMode = false
        portalView.isListening = false
        portalView.invalidate()
        try { speechRecognizer?.cancel() } catch (_: Exception) {}
        scheduleBackgroundListen(1500L)
    }

    private fun speakText(text: String) {
        if (!isTtsReady) {
            scheduleBackgroundListen(500L)
            return
        }
        isSpeaking = true
        try { speechRecognizer?.cancel() } catch (_: Exception) {}
        val clean = text.replace(Regex("[*#\\[\\]]"), "")
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "twix_utt")
        val waitMs = (clean.length * 65L).coerceIn(1500L, 15000L)
        mainHandler.postDelayed({
            isSpeaking = false
            scheduleBackgroundListen(400L)
        }, waitMs)
    }

    private fun isScreenRequest(q: String): Boolean {
        val l = q.lowercase()
        val keys = listOf("экран", "нажми", "кликни", "открой", "листай", "пролистай", "свайп", "назад", "домой", "что тут", "что здесь", "посмотри", "видишь")
        return keys.any { l.contains(it) }
    }

    private fun sendVoiceQuery(prompt: String) {
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
        val gKey = (prefs.getString("key_prov_0", "") ?: "").trim()
        val rgKey = (prefs.getString("key_prov_1", "") ?: "").trim()

        if (gKey.isBlank() && rgKey.isBlank()) {
            speakText("Сначала впиши ключ API в настройках.")
            return
        }

        val acc = TwixAccessibilityService.instance
        val screenInfo = if (isScreenRequest(prompt)) {
            if (acc != null) {
                "\n\nСОДЕРЖИМОЕ ТЕКУЩЕГО ЭКРАНА ПЛАНШЕТА:\n${acc.dumpScreenElements()}\n" +
                "Если тебя просят нажать, открыть, пролистать или вернуться назад — ответь коротко голосом и добавь в конце ОДНУ команду:\n" +
                "[TAP: X, Y] — чтобы нажать по координатам\n" +
                "[SWIPE: вниз] (или вверх/влево/вправо) — чтобы пролистать\n" +
                "[BACK] — кнопка Назад\n" +
                "[HOME] — на рабочий стол"
            } else {
                "\n\n(Примечание: служба управления экраном выключена. Скажи хозяйке, чтобы включила «Твикс» в Настройках -> Специальные возможности)."
            }
        } else ""

        val sys = VaultManager.systemPrompt + "\nОтвечай коротко и по делу, так как ответ будет зачитан голосом.\nПАМЯТЬ:\n" + VaultManager.readMemoryCompact(this) + screenInfo
        val start = prefs.getInt("model_index", 0)

        CoroutineScope(Dispatchers.IO).launch {
            val webContext = if (WebSearch.needsSearch(prompt)) WebSearch.search(prompt) else ""
            val finalSys = if (webContext.isNotEmpty()) "$sys\n\n$webContext" else sys
            var ans: String? = null

            if (gKey.isNotEmpty()) {
                try {
                    val gHost = "generativelanguage." + "googleapis.com"
                    val chatUrl = if (gKey.startsWith("AIza")) "https://$gHost/v1beta/openai/chat/completions?key=$gKey" else "https://$gHost/v1beta/openai/chat/completions"
                    val msgs = JSONArray()
                        .put(JSONObject().put("role", "system").put("content", finalSys))
                        .put(JSONObject().put("role", "user").put("content", prompt))
                    val reqB = Request.Builder()
                        .url(chatUrl)
                        .post(JSONObject().put("model", "gemini-2.5-flash").put("messages", msgs).toString().toRequestBody("application/json".toMediaType()))
                    if (!gKey.startsWith("AIza")) reqB.addHeader("Authorization", "Bearer $gKey")
                    client.newCall(reqB.build()).execute().use { r ->
                        if (r.isSuccessful) {
                            ans = JSONObject(r.body?.string() ?: "").getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
                        }
                    }
                } catch (_: Exception) {}
            }

            if (ans == null && rgKey.isNotEmpty()) {
                val rgHost = "rgrouter" + ".ru"
                val url = "https://$rgHost/v1/chat/completions"
                for (i in models.indices) {
                    val m = models[(start + i) % models.size]
                    try {
                        val msgs = JSONArray()
                            .put(JSONObject().put("role", "system").put("content", finalSys))
                            .put(JSONObject().put("role", "user").put("content", prompt))
                        val req = Request.Builder()
                            .url(url)
                            .addHeader("Authorization", "Bearer $rgKey")
                            .post(JSONObject().put("model", m).put("messages", msgs).toString().toRequestBody("application/json".toMediaType()))
                            .build()
                        client.newCall(req).execute().use { r ->
                            if (r.isSuccessful) {
                                ans = JSONObject(r.body?.string() ?: "").getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
                            }
                        }
                        if (ans != null) break
                    } catch (_: Exception) {}
                }
            }

            withContext(Dispatchers.Main) {
                if (ans != null) {
                    val raw = ans!!
                    Regex("\\[TAP:\\s*(\\d+)\\s*,\\s*(\\d+)\\]").find(raw)?.let { m ->
                        val tx = m.groupValues[1].toFloatOrNull()
                        val ty = m.groupValues[2].toFloatOrNull()
                        if (tx != null && ty != null) TwixAccessibilityService.instance?.clickAt(tx, ty)
                    }
                    Regex("\\[SWIPE:\\s*([^\\]]+)\\]").find(raw)?.let { m ->
                        TwixAccessibilityService.instance?.swipeDirection(m.groupValues[1].trim())
                    }
                    if (raw.contains("[BACK]")) TwixAccessibilityService.instance?.goBack()
                    if (raw.contains("[HOME]")) TwixAccessibilityService.instance?.goHome()

                    val noCmd = raw
                        .replace(Regex("\\[TAP:[^\\]]+\\]"), "")
                        .replace(Regex("\\[SWIPE:[^\\]]+\\]"), "")
                        .replace("[BACK]", "")
                        .replace("[HOME]", "")
                        .trim()
                    VaultManager.autoUpsertNode(this@OverlayService, noCmd)
                    val replyClean = VaultManager.cleanReply(noCmd)
                    Toast.makeText(this@OverlayService, replyClean, Toast.LENGTH_LONG).show()
                    speakText(replyClean)
                } else {
                    speakText("Не удалось связаться с моделью.")
                }
            }
        }
    }
    private fun createFloatingPortal() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        portalView = PixelPortalView(this)
        pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2800
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener { portalView.phase = it.animatedValue as Float; portalView.invalidate() }
            start()
        }
        val params = WindowManager.LayoutParams(
            168, 168, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 100; y = 300 }

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (!activeQueryMode) {
                    Toast.makeText(this@OverlayService, "● ЗАПИСЬ...", Toast.LENGTH_SHORT).show()
                    startSingleListening()
                } else {
                    Toast.makeText(this@OverlayService, "■ ОТМЕНА ЗАПИСИ", Toast.LENGTH_SHORT).show()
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

    class PixelPortalView(context: Context) : View(context) {
        var phase = 0f
        var isListening = false

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val maxR = minOf(cx, cy) - 6f

            bgPaint.color = Color.parseColor("#07080C")
            bgPaint.maskFilter = null
            canvas.drawCircle(cx, cy, maxR, bgPaint)

            val speed = if (isListening) 2.5f else 1f
            val angleBase = phase * 360f * speed

            val colors = intArrayOf(
                Color.parseColor("#38BDF8"),
                Color.parseColor("#F43F5E"),
                Color.parseColor("#A3E635"),
                Color.parseColor("#FB923C"),
                Color.parseColor("#C084FC")
            )

            for (i in colors.indices) {
                arcPaint.color = colors[i]
                arcPaint.strokeWidth = if (isListening) 4.5f else 3f
                arcPaint.alpha = if (isListening) 230 else 175
                arcPaint.maskFilter = BlurMaskFilter(if (isListening) 8f else 5f, BlurMaskFilter.Blur.NORMAL)

                val inset = 12f + i * 7f
                val rect = RectF(cx - maxR + inset, cy - maxR + inset, cx + maxR - inset, cy + maxR - inset)
                val startAngle = angleBase * (if (i % 2 == 0) 1f else -1.3f) + i * 72f
                val sweep = 110f + (phase * 50f)
                canvas.drawArc(rect, startAngle, sweep, false, arcPaint)
            }

            val pulse = 0.85f + 0.15f * sin(phase * Math.PI * 2).toFloat()
            corePaint.color = if (isListening) Color.parseColor("#67E8F9") else Color.parseColor("#38BDF8")
            corePaint.maskFilter = BlurMaskFilter(if (isListening) 16f else 10f, BlurMaskFilter.Blur.NORMAL)
            canvas.drawCircle(cx, cy + maxR * 0.25f, maxR * 0.24f * pulse, corePaint)

            corePaint.color = Color.parseColor("#E0F2FE")
            corePaint.maskFilter = null
            canvas.drawCircle(cx, cy + maxR * 0.25f, maxR * 0.14f * pulse, corePaint)

            arcPaint.color = if (isListening) Color.parseColor("#4ADE80") else Color.parseColor("#38BDF8")
            arcPaint.strokeWidth = if (isListening) 3.5f else 2f
            arcPaint.alpha = 200
            arcPaint.maskFilter = BlurMaskFilter(4f, BlurMaskFilter.Blur.OUTER)
            canvas.drawCircle(cx, cy, maxR - 2f, arcPaint)
        }
    }
}
