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
import android.util.Base64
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
    private var directCommandMode = false
    private val mainHandler = Handler(Looper.getMainLooper())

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

            
                    
        
