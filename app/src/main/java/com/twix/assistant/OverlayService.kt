package com.twix.assistant

import android.animation.ValueAnimator
import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.IBinder
import android.view.*
import android.view.animation.LinearInterpolator
import android.widget.Toast

class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var portalView: PixelPortalView
    private var pulseAnimator: ValueAnimator? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        createFloatingPortal()
    }

    private fun startForegroundNotification() {
        val channelId = "twix_overlay_channel"
        val channel = NotificationChannel(channelId, "Твикс активен", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notification = Notification.Builder(this, channelId)
            .setContentTitle("TWIX // PORTAL ACTIVE")
            .setContentText("Тап — голос | Удержание — окно | Двойной — терминал")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
        startForeground(1, notification)
    }

    private fun createFloatingPortal() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        portalView = PixelPortalView(this)
        pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2200
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = LinearInterpolator()
            addUpdateListener { portalView.phase = it.animatedValue as Float; portalView.invalidate() }
            start()
        }
        val params = WindowManager.LayoutParams(
            156, 156, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 100; y = 300 }
        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                portalView.isListening = !portalView.isListening; portalView.invalidate()
                Toast.makeText(this@OverlayService, if (portalView.isListening) "● СЛУШАЮ ГОЛОС..." else "■ ПАУЗА", Toast.LENGTH_SHORT).show()
                return true
            }
            override fun onLongPress(e: MotionEvent) {
                Toast.makeText(this@OverlayService, "▣ МИНИ-ОКНО ПОРТАЛА", Toast.LENGTH_SHORT).show()
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                startActivity(Intent(this@OverlayService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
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
        super.onDestroy(); pulseAnimator?.cancel()
        if (::portalView.isInitialized) windowManager.removeView(portalView)
    }

    class PixelPortalView(context: Context) : View(context) {
        var phase = 0f; var isListening = false
        private val paint = Paint().apply { isAntiAlias = false }
        override fun onDraw(canvas: Canvas) {
            val grid = 12; val cell = width / grid.toFloat(); val c = grid / 2f - 0.5f
            for (r in 0 until grid) for (col in 0 until grid) {
                val dist = kotlin.math.sqrt((col - c) * (col - c) + (r - c) * (r - c))
                if (dist > 5.6f) continue
                paint.color = when {
                    dist > 4.6f -> if (isListening) (if ((r + col + (phase * 4).toInt()) % 2 == 0) Color.parseColor("#4ADE80") else Color.parseColor("#38BDF8")) else (if (phase > 0.5f) Color.parseColor("#38BDF8") else Color.parseColor("#1E293B"))
                    r >= 7 -> if ((r + col) % 2 == 0) Color.parseColor("#22C55E") else Color.parseColor("#4ADE80")
                    else -> if ((r * 3 + col + (phase * 3).toInt()) % 5 == 0) Color.parseColor("#38BDF8") else Color.parseColor("#0A0C0E")
                }
                canvas.drawRect(col * cell, r * cell, (col + 1) * cell - 1f, (r + 1) * cell - 1f, paint)
            }
        }
    }
}
