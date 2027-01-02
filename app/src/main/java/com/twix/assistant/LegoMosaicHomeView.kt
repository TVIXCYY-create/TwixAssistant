package com.twix.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.widget.*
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
            setPadding(32, 24, 32, 24)
            layoutParams = LayoutParams(-1, -1)
        }

        // Журнальная шапка-микротипографика (1-в-1 как на референсе)
        val microTop = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(4, 0, 4, 14)
        }
        microTop.addView(TextView(context).apply {
            text = "think. made. repeat."
            setTextColor(Color.parseColor("#9BB8B0"))
            textSize = 11f
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        microTop.addView(TextView(context).apply {
            text = "the details matter"
            setTextColor(Color.parseColor("#9BB8B0"))
            textSize = 11f
        })
        content.addView(microTop)

        // Жирная журнальная антиква в стиле постера
        content.addView(TextView(context).apply {
            text = "EVERYTHING I WANT\nWANTS ME MORE"
            setTextColor(Color.parseColor("#D9FCED"))
            textSize = 26f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            letterSpacing = 0.03f
        })
        content.addView(TextView(context).apply {
            text = "rethink everything  ✦  нажми на мозаику, чтобы пустить световую рябь"
            setTextColor(Color.parseColor("#09BBC8"))
            textSize = 11f
            setPadding(2, 8, 0, 12)
        })

        // Прозрачная интерактивная зона лего-полотна в центре
        content.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            isClickable = false
        })

        // Компактные чипы быстрых задач
        val chipsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, 12)
        }
        val chipsRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

        fun addChip(label: String, accentHex: String, prompt: String) {
            chipsRow.addView(TextView(context).apply {
                text = "✦ $label"
                setTextColor(Color.parseColor("#D9FCED"))
                textSize = 11f
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#CC0D1E1A"))
                    cornerRadius = 48f
                    setStroke(2, Color.parseColor(accentHex))
                }
                setPadding(24, 12, 24, 12)
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, 10, 0) }
                setOnClickListener { onQuickSend(prompt) }
            })
        }
        addChip("3D для Nomad Sculpt", "#09BBC8", "Создай гладкую симметричную 3D-модель в формате .OBJ для Nomad Sculpt")
        addChip("Сайт в 3 файлах", "#405FFA", "Сверстай стильный лендинг в 3 отдельных файлах index.html, style.css и script.js")
        addChip("Макет в Figma", "#D9FCED", "Создай векторный UI-макет экрана приложения в формате .SVG для Figma")
        addChip("Презентация WPS", "#09BBC8", "Сделай презентацию на 5 слайдов для открытия в WPS Office")
        addChip("Постер / Арт", "#405FFA", "Сгенерируй 2 концепт-постера с помощью нейросети")
        chipsScroll.addView(chipsRow)
        content.addView(chipsScroll)
        // Поле быстрого ввода прямо на главном экране + кнопки чата и голоса
        val inputCapsule = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E60B1916"))
                cornerRadius = 48f
                setStroke(2, Color.parseColor("#3B3664"))
            }
            setPadding(24, 10, 12, 10)
        }
        quickInput = EditText(context).apply {
            hint = "Напиши задачу прямо здесь..."
            setHintTextColor(Color.parseColor("#7D94B0"))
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
            setOnClickListener { onOpenVoice() }
        }
        inputCapsule.addView(quickInput)
        inputCapsule.addView(goBtn)
        inputCapsule.addView(voiceBtn)
        content.addView(inputCapsule)

        addView(content)
    }

    // Интерактивное лего-полотно со световой рябью и объёмными шипами
    private class InteractiveLegoCanvas(ctx: Context) : View(ctx) {
        private var rippleX = -1f
        private var rippleY = -1f
        private var rippleRadius = 0f
        private var rippleAlpha = 0f
        private var rippleAnim: ValueAnimator? = null

        private val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val studLightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val studShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#44000000") }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f; color = Color.parseColor("#22D9FCED") }

        init { setLayerType(LAYER_TYPE_HARDWARE, null) }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
                triggerRipple(event.x, event.y)
            }
            return true
        }

        private fun triggerRipple(x: Float, y: Float) {
            rippleX = x; rippleY = y
            rippleAnim?.cancel()
            rippleAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 950
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    val f = it.animatedValue as Float
                    rippleRadius = f * (width.coerceAtLeast(600) * 0.75f)
                    rippleAlpha = (1f - f)
                    invalidate()
                }
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            canvas.drawColor(Color.parseColor("#07240F"))

            val cell = 64f
            val cols = (w / cell).toInt() + 1
            val rows = (h / cell).toInt() + 1
            val cxCenter = w * 0.52f; val cyCenter = h * 0.50f

            for (r in 0 until rows) {
                for (c in 0 until cols) {
                    val left = c * cell; val top = r * cell
                    val cx = left + cell / 2f; val cy = top + cell / 2f
                    val distCenter = hypot(cx - cxCenter, cy - cyCenter)
                    val petalWave = sin(distCenter * 0.025f + (c - r) * 0.4f)

                    // Силуэт светлой лего-лилии на угольно-изумрудном фоне
                    val isFlower = distCenter < minOf(w, h) * 0.36f && petalWave > -0.25f
                    var baseColor = when {
                        isFlower && petalWave > 0.45f -> Color.parseColor("#D9FCED")
                        isFlower -> Color.parseColor("#547A74")
                        (r + c) % 5 == 0 -> Color.parseColor("#103322")
                        else -> Color.parseColor("#0A2916")
                    }

                    // Световая рябь при нажатии на мозаику
                    if (rippleAlpha > 0.01f && rippleX >= 0f) {
                        val dRip = hypot(cx - rippleX, cy - rippleY)
                        val band = kotlin.math.abs(dRip - rippleRadius)
                        if (band < 95f) {
                            val boost = ((1f - band / 95f) * rippleAlpha * 255).toInt().coerceIn(0, 255)
                            baseColor = Color.argb(255, (Color.red(baseColor) + boost / 3).coerceAtMost(255), (Color.green(baseColor) + boost / 2).coerceAtMost(255), (Color.blue(baseColor) + boost).coerceAtMost(255))
                        }
                    }

                    tilePaint.color = baseColor
                    canvas.drawRect(left + 2f, top + 2f, left + cell - 2f, top + cell - 2f, tilePaint)
                    canvas.drawRect(left + 2f, top + 2f, left + cell - 2f, top + cell - 2f, borderPaint)

                    // Объёмный круглый лего-шип в центре пикселя
                    val studR = cell * 0.27f
                    canvas.drawCircle(cx + 2.5f, cy + 3f, studR, studShadowPaint)
                    studLightPaint.shader = RadialGradient(cx - studR * 0.3f, cy - studR * 0.3f, studR * 1.4f, Color.parseColor("#66FFFFFF"), Color.parseColor("#11000000"), Shader.TileMode.CLAMP)
                    canvas.drawCircle(cx, cy, studR, studLightPaint)
                }
            }
        }
    }
}
