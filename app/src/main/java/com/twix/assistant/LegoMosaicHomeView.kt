package com.twix.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.*
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class LegoMosaicHomeView(
    context: Context,
    private val onQuickSend: (String) -> Unit,
    private val onOpenChat: () -> Unit,
    private val onOpenVoice: () -> Unit
) : FrameLayout(context) {

    private val mosaicCanvas: InteractiveLegoCanvas
    private val quickInput: EditText

    init {
        mosaicCanvas = InteractiveLegoCanvas(context).apply {
            layoutParams = LayoutParams(-1, -1)
        }
        addView(mosaicCanvas)

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 28, 36, 24)
            layoutParams = LayoutParams(-1, -1)
        }

        val microTop = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(4, 0, 4, 18)
        }
        microTop.addView(TextView(context).apply {
            text = "think. made. repeat."
            setTextColor(Color.parseColor("#8FB5AA"))
            textSize = 11f
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        microTop.addView(TextView(context).apply {
            text = "the details matter"
            setTextColor(Color.parseColor("#8FB5AA"))
            textSize = 11f
        })
        content.addView(microTop)

        val heroTitle = TextView(context).apply {
            text = "EVERYTHING I WANT\nWANTS ME MORE"
            setTextColor(Color.parseColor("#D9FCED"))
            textSize = 31f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            letterSpacing = 0.02f
            setLineSpacing(4f, 0.96f)
            alpha = 0f
            translationY = 28f
        }
        content.addView(heroTitle)
        heroTitle.animate().alpha(1f).translationY(0f).setDuration(550).setInterpolator(OvershootInterpolator(0.8f)).start()

        content.addView(TextView(context).apply {
            text = "rethink everything"
            setTextColor(Color.parseColor("#8FB5AA"))
            textSize = 12f
            setPadding(4, 14, 0, 12)
        })

        content.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            isClickable = false
        })

        val chipsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, 12)
        }
        val chipsRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

        fun addChip(label: String, accentHex: String, prompt: String) {
            chipsRow.addView(TextView(context).apply {
                text = "✦ " + label
                setTextColor(Color.parseColor("#D9FCED"))
                textSize = 11f
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#D907240F"))
                    cornerRadius = 48f
                    setStroke(2, Color.parseColor(accentHex))
                }
                setPadding(24, 12, 24, 12)
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, 10, 0) }
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onQuickSend(prompt)
                }
            })
        }
        addChip("Сайт в 3 файлах", "#405FFA", "Сделай сайт про курсы валют и как они рассчитываются")
        addChip("3D для Nomad Sculpt", "#09BBC8", "Создай гладкую симметричную 3D-модель морской черепашки в формате .OBJ для Nomad Sculpt")
        addChip("Макет в Figma", "#D9FCED", "Создай векторный UI-макет экрана приложения в формате .SVG для Figma")
        addChip("Интерактивный тест", "#09BBC8", "Сделай интерактивный тест про меня на 10 вопросов прямо в чате и запиши ответы в Obsidian")
        addChip("Постер / Арт", "#405FFA", "Сгенерируй концепт-постер про морских черепах")
        chipsScroll.addView(chipsRow)
        content.addView(chipsScroll)

        val inputCapsule = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E607240F"))
                cornerRadius = 48f
                setStroke(2, Color.parseColor("#3B3664"))
            }
            setPadding(24, 10, 12, 10)
        }
        quickInput = EditText(context).apply {
            hint = "Напиши задачу Твиксу..."
            setHintTextColor(Color.parseColor("#8FB5AA"))
            setTextColor(Color.parseColor("#D9FCED"))
            background = null
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val goBtn = TextView(context).apply {
            text = "→"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#07240F"))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#D9FCED"))
                cornerRadius = 36f
            }
            layoutParams = LinearLayout.LayoutParams(72, 64)
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                val q = quickInput.text.toString().trim()
                if (q.isNotEmpty()) {
                    quickInput.setText("")
                    onQuickSend(q)
                } else {
                    onOpenChat()
                }
            }
        }
        val voiceBtn = TextView(context).apply {
            text = "🎙"
            textSize = 15f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#405FFA"))
                cornerRadius = 36f
            }
            layoutParams = LinearLayout.LayoutParams(68, 64).apply { leftMargin = 8 }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onOpenVoice()
            }
        }
        inputCapsule.addView(quickInput)
        inputCapsule.addView(goBtn)
        inputCapsule.addView(voiceBtn)
        content.addView(inputCapsule)
        addView(content)
    }

    private class InteractiveLegoCanvas(ctx: Context) : View(ctx) {
        private var wavePhase = 0f
        private var breathAnim: ValueAnimator? = null
        private var rippleX = -1f
        private var rippleY = -1f
        private var rippleRadius = 0f
        private var rippleAlpha = 0f
        private var rippleAnim: ValueAnimator? = null

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val studLightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val studShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#55000000") }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f; color = Color.parseColor("#33D9FCED") }

        init { setLayerType(LAYER_TYPE_HARDWARE, null) }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            breathAnim = ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat()).apply {
                duration = 9000
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    wavePhase = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            breathAnim?.cancel()
            super.onDetachedFromWindow()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
                rippleX = event.x; rippleY = event.y
                rippleAnim?.cancel()
                rippleAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 950
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        val f = it.animatedValue as Float
                        rippleRadius = f * (width.coerceAtLeast(600) * 0.72f)
                        rippleAlpha = 1f - f
                        invalidate()
                    }
                    start()
                }
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            bgPaint.shader = LinearGradient(0f, 0f, 0f, h, Color.parseColor("#05170B"), Color.parseColor("#07240F"), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, bgPaint)

            val cell = 68f
            val cols = (w / cell).toInt() + 1
            val rows = (h / cell).toInt() + 1

            for (r in 0 until rows) {
                for (c in 0 until cols) {
                    val left = c * cell; val top = r * cell
                    val cx = left + cell / 2f; val cy = top + cell / 2f
                    val normY = cy / h
                    // Живая плавная волна стеклянных лего-блоков в нижней части постера
                    val waveEdge = 0.56f + 0.07f * sin(c * 0.65f + wavePhase) + 0.04f * cos(c * 1.2f - wavePhase * 0.7f)
                    if (normY < waveEdge) continue

                    val depth = ((normY - waveEdge) / (1f - waveEdge)).coerceIn(0f, 1f)
                    val checker = ((r * 3 + c * 7) % 5)
                    val shimmer = (18f * sin(wavePhase + r * 0.5f + c * 0.4f)).toInt()
                    val alpha = (45 + depth * 165 + shimmer).toInt().coerceIn(30, 225)
                    var baseColor = when (checker) {
                        0 -> Color.argb(alpha, 217, 252, 237) // Frozen Water
                        1 -> Color.argb(alpha, 9, 187, 200)   // Strong Cyan
                        2 -> Color.argb(alpha, 59, 54, 100)   // Twilight Indigo
                        else -> Color.argb(alpha, 16, 54, 38) // Deep Evergreen glass
                    }

                    if (rippleAlpha > 0.01f && rippleX >= 0f) {
                        val band = abs(hypot(cx - rippleX, cy - rippleY) - rippleRadius)
                        if (band < 105f) {
                            val boost = ((1f - band / 105f) * rippleAlpha * 210).toInt()
                            baseColor = Color.argb((alpha + boost).coerceAtMost(255), 217, 252, 237)
                        }
                    }

                    tilePaint.color = baseColor
                    canvas.drawRect(left + 2f, top + 2f, left + cell - 2f, top + cell - 2f, tilePaint)
                    canvas.drawRect(left + 2f, top + 2f, left + cell - 2f, top + cell - 2f, borderPaint)

                    val studR = cell * 0.27f
                    canvas.drawCircle(cx + 2.5f, cy + 3f, studR, studShadowPaint)
                    studLightPaint.shader = RadialGradient(cx - studR * 0.3f, cy - studR * 0.3f, studR * 1.4f, Color.parseColor("#77FFFFFF"), Color.parseColor("#11000000"), Shader.TileMode.CLAMP)
                    canvas.drawCircle(cx, cy, studR, studLightPaint)
                }
            }
        }
    }
}

