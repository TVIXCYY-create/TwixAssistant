package com.twix.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.*
import kotlin.math.*

class LegoMosaicHomeView(
    context: Context,
    private val onQuickSend: (String) -> Unit,
    private val onOpenChat: () -> Unit,
    private val onOpenVoice: () -> Unit
) : FrameLayout(context) {

    private val artCanvas: PixelStarburstHomeCanvas
    private val quickInput: EditText

    init {
        artCanvas = PixelStarburstHomeCanvas(context).apply {
            layoutParams = LayoutParams(-1, -1)
        }
        addView(artCanvas)

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 24, 32, 24)
            layoutParams = LayoutParams(-1, -1)
        }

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
                    setColor(Color.parseColor("#E607240F"))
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
        addChip("3D в Nomad Sculpt", "#09BBC8", "Подключись к Nomad Sculpt и создай гладкую 3D-модель морской черепашки")
        addChip("Презентация в WPS", "#D9FCED", "Сделай презентацию про Петра 1 в стиле Пинтерест и открой в WPS Office")
        addChip("Интерактивный тест", "#09BBC8", "Сделай интерактивный тест про меня на 10 вопросов прямо в чате")
        addChip("Постер / Арт", "#405FFA", "Сгенерируй концепт-постер про морских черепах")
        chipsScroll.addView(chipsRow)
        content.addView(chipsScroll)

        val inputCapsule = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EB07240F"))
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

    private class PixelStarburstHomeCanvas(ctx: Context) : View(ctx) {
        private var phase = 0f
        private var introProgress = 0f
        private var loopAnim: ValueAnimator? = null
        private var introAnim: ValueAnimator? = null
        private var rippleX = -1f
        private var rippleY = -1f
        private var rippleR = 0f
        private var rippleA = 0f
        private var rippleAnim: ValueAnimator? = null

        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val blockPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val asciiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textAlign = Paint.Align.CENTER
        }

        private data class StarBurst(val nx: Float, val ny: Float, val nr: Float, val color: Int, val points: Int, val rotOffset: Float)
        private val stars = listOf(
            StarBurst(0.14f, 0.16f, 0.16f, Color.parseColor("#09BBC8"), 8, 0.2f),
            StarBurst(0.38f, 0.14f, 0.18f, Color.parseColor("#405FFA"), 4, 0.0f),
            StarBurst(0.62f, 0.18f, 0.17f, Color.parseColor("#3B3664"), 10, 0.4f),
            StarBurst(0.86f, 0.24f, 0.20f, Color.parseColor("#09BBC8"), 8, 0.1f),
            StarBurst(0.16f, 0.42f, 0.19f, Color.parseColor("#3B3664"), 8, 0.3f),
            StarBurst(0.45f, 0.36f, 0.16f, Color.parseColor("#D9FCED"), 4, 0.0f),
            StarBurst(0.22f, 0.66f, 0.18f, Color.parseColor("#09BBC8"), 8, 0.5f),
            StarBurst(0.48f, 0.62f, 0.21f, Color.parseColor("#405FFA"), 10, 0.15f),
            StarBurst(0.76f, 0.68f, 0.17f, Color.parseColor("#D9FCED"), 4, 0.0f),
            StarBurst(0.32f, 0.80f, 0.15f, Color.parseColor("#07240F"), 6, 0.25f)
        )

        private val tvixGlyphs = listOf(
            listOf("1111111", "0001000", "0001000", "0001000", "0001000", "0001000", "0001000"), // T
            listOf("1100011", "1100011", "1100011", "0110110", "0110110", "0011100", "0001000"), // V
            listOf("0111110", "0001000", "0001000", "0001000", "0001000", "0001000", "0111110"), // I
            listOf("1100011", "0110110", "0011100", "0001000", "0011100", "0110110", "1100011")  // X
        )

        private val asciiChars = arrayOf("@", "S", "X", "8", "9", "0", "+", "=", "π", "√", "~")

        init { setLayerType(LAYER_TYPE_HARDWARE, null) }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            introAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1100
                interpolator = DecelerateInterpolator()
                addUpdateListener { introProgress = it.animatedValue as Float; invalidate() }
                start()
            }
            loopAnim = ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat()).apply {
                duration = 8000
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { phase = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            introAnim?.cancel()
            loopAnim?.cancel()
            super.onDetachedFromWindow()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
                rippleX = event.x; rippleY = event.y
                rippleAnim?.cancel()
                rippleAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 850
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        val f = it.animatedValue as Float
                        rippleR = f * (width.coerceAtLeast(600) * 0.72f)
                        rippleA = 1f - f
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

            canvas.drawColor(Color.parseColor("#040906"))

            val step = 16f
            val cols = (w / step).toInt() + 1
            val rows = (h / step).toInt() + 1
            val minDim = min(w, h)

            for (r in 0 until rows) {
                for (c in 0 until cols) {
                    val x = c * step + step * 0.5f
                    val y = r * step + step * 0.5f
                    val checker = (r + c) % 2 == 0
                    var bestWeight = 0f
                    var bestColor = Color.parseColor("#07240F")

                    for (s in stars) {
                        val sx = s.nx * w; val sy = s.ny * h
                        val dx = x - sx; val dy = y - sy
                        val dist = hypot(dx, dy)
                        val maxR = s.nr * minDim * introProgress * (0.91f + 0.09f * sin(phase * 1.4f + s.rotOffset * 12f))
                        if (dist > maxR) continue
                        val ang = atan2(dy, dx) + s.rotOffset + phase * 0.18f
                        val ray = abs(cos(ang * (s.points / 2f))).pow(if (s.points == 4) 2.2f else 1.4f)
                        val starR = maxR * (0.34f + 0.66f * ray)
                        if (dist <= starR) {
                            val wgt = (1f - dist / starR).coerceIn(0f, 1f)
                            if (wgt > bestWeight) {
                                bestWeight = wgt
                                bestColor = s.color
                            }
                        }
                    }

                    // Интерактивная волна от касания пальцем
                    if (rippleA > 0.01f && rippleX >= 0f) {
                        val band = abs(hypot(x - rippleX, y - rippleY) - rippleR)
                        if (band < 70f) {
                            val boost = (1f - band / 70f) * rippleA
                            if (boost > bestWeight) {
                                bestWeight = boost
                                bestColor = Color.parseColor("#D9FCED")
                            }
                        }
                    }

                    if (bestWeight > 0.04f) {
                        val rad = (step * 0.46f) * (0.35f + 0.65f * bestWeight)
                        dotPaint.color = if (!checker && bestWeight < 0.65f) Color.parseColor("#07240F") else bestColor
                        canvas.drawCircle(x, y, rad, dotPaint)
                    } else if ((r * 7 + c * 13) % 19 == 0) {
                        val twinkle = (55 + 55 * sin(phase * 2f + r + c)).toInt()
                        dotPaint.color = Color.argb(twinkle.coerceIn(15, 130), 217, 252, 237)
                        canvas.drawCircle(x, y, 2.3f, dotPaint)
                    }
                }
            }

            drawAsciiTurtle(canvas, w, h)
            drawTvixAsciiTitle(canvas, w, h)
        }
        private fun drawAsciiTurtle(canvas: Canvas, w: Float, h: Float) {
            val turtleGrid = listOf(
                "0000011100000",
                "0000122210000",
                "0000012100000",
                "0111013101110",
                "1232123212321",
                "1221233321221",
                "0110233320110",
                "0000233320000",
                "0000123210000",
                "0011012101100",
                "0121001001210",
                "0000001000000"
            )
            val cell = (min(w, h) * 0.036f).coerceIn(22f, 36f)
            val swimX = w * 0.10f + cos(phase * 0.8f) * 8f
            val swimY = h * 0.34f + sin(phase * 1.2f) * 14f
            val flipperShift = sin(phase * 2.4f) * 4f
            asciiPaint.textSize = cell * 0.44f

            canvas.save()
            canvas.rotate(sin(phase * 0.9f) * 3.5f, swimX + cell * 6.5f, swimY + cell * 6f)

            glowPaint.shader = RadialGradient(
                swimX + cell * 6.5f, swimY + cell * 6f, cell * 8f,
                Color.parseColor("#6609BBC8"), Color.TRANSPARENT, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(swimX + cell * 6.5f, swimY + cell * 6f, cell * 8f, glowPaint)

            for (r in turtleGrid.indices) {
                val row = turtleGrid[r]
                for (c in row.indices) {
                    val v = row[c]
                    if (v == '0') continue
                    val isFlipper = (c <= 3 || c >= 9) && r in 3..6
                    val px = swimX + c * cell
                    val py = swimY + r * cell + (if (isFlipper) flipperShift else 0f)
                    val pulse = 0.84f + 0.16f * sin(phase * 1.8f + r * 0.4f + c * 0.3f)

                    blockPaint.color = when (v) {
                        '3' -> Color.argb((235 * pulse * introProgress).toInt(), 217, 252, 237)
                        '2' -> Color.argb((205 * pulse * introProgress).toInt(), 9, 187, 200)
                        else -> Color.argb((160 * pulse * introProgress).toInt(), 64, 95, 250)
                    }
                    canvas.drawRect(px + 1f, py + 1f, px + cell - 1f, py + cell - 1f, blockPaint)

                    asciiPaint.color = if (v == '3') Color.parseColor("#07240F") else Color.parseColor("#D9FCED")
                    val ch = asciiChars[(r * 5 + c * 3 + (phase * 3).toInt()) % asciiChars.size]
                    canvas.drawText(ch, px + cell * 0.5f, py + cell * 0.66f, asciiPaint)
                }
            }
            canvas.restore()
        }

        private fun drawTvixAsciiTitle(canvas: Canvas, w: Float, h: Float) {
            val pxSize = (w * 0.0175f).coerceIn(11f, 20f)
            val letterW = 7 * pxSize
            val gap = pxSize * 1.6f
            val totalW = 4 * letterW + 3 * gap
            val startX = (w - totalW - w * 0.05f).coerceAtLeast(w * 0.34f)
            val startY = h * 0.47f
            asciiPaint.textSize = pxSize * 0.78f

            for (li in tvixGlyphs.indices) {
                val letterReveal = ((introProgress * 1.4f) - li * 0.12f).coerceIn(0f, 1f)
                if (letterReveal <= 0.02f) continue
                val glyph = tvixGlyphs[li]
                val gx = startX + li * (letterW + gap)
                val floatY = startY + sin(phase * 1.3f + li * 0.9f) * 4f + (1f - letterReveal) * 24f

                for (r in glyph.indices) {
                    for (c in glyph[r].indices) {
                        val bx = gx + c * pxSize
                        val by = floatY + r * pxSize
                        if (glyph[r][c] == '1') {
                            blockPaint.color = Color.argb((255 * letterReveal).toInt(), 217, 252, 237)
                            canvas.drawRect(bx, by, bx + pxSize, by + pxSize, blockPaint)
                            if ((r + c) % 3 == 0) {
                                asciiPaint.color = Color.parseColor("#07240F")
                                asciiPaint.drawText(asciiChars[(r + c + li + (phase * 2).toInt()) % asciiChars.size], bx + pxSize * 0.5f, by + pxSize * 0.78f, asciiPaint)
                            }
                        } else if ((r + c) % 2 == 0) {
                            asciiPaint.color = Color.argb((150 * letterReveal).toInt(), 217, 252, 237)
                            canvas.drawText(asciiChars[(r * 3 + c + li + (phase * 2).toInt()) % asciiChars.size], bx + pxSize * 0.5f, by + pxSize * 0.78f, asciiPaint)
                        }
                    }
                }
            }

            val sparkScale = 0.85f + 0.25f * sin(phase * 2.5f)
            drawPixelSparkle(canvas, startX + totalW - pxSize * 1.5f, startY - pxSize * 1.2f, pxSize * 0.85f * sparkScale)
            drawPixelSparkle(canvas, startX + pxSize * 1.5f, startY + 7 * pxSize + pxSize * 1.4f, pxSize * 0.95f * sparkScale)
        }

        private fun drawPixelSparkle(canvas: Canvas, cx: Float, cy: Float, u: Float) {
            blockPaint.color = Color.parseColor("#D9FCED")
            canvas.drawRect(cx - u * 0.5f, cy - u * 3.5f, cx + u * 0.5f, cy + u * 3.5f, blockPaint)
            canvas.drawRect(cx - u * 3.5f, cy - u * 0.5f, cx + u * 3.5f, cy + u * 0.5f, blockPaint)
            canvas.drawRect(cx - u * 1.5f, cy - u * 1.5f, cx + u * 1.5f, cy + u * 1.5f, blockPaint)
        }
    }
}


