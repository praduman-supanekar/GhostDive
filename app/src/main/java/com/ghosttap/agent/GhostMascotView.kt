package com.ghosttap.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin

class GhostMascotView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var ghostState: GhostState = GhostState.IDLE
        set(value) {
            field = value
            invalidate()
        }

    var lookX: Float = 0f
    var lookY: Float = 0f
    var pressScale: Float = 1f
        set(value) {
            field = value
            invalidate()
        }

    private var phase = 0f
    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 2600L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val propPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animator.isRunning) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val rad = Math.toRadians(phase.toDouble())
        val speed = if (ghostState == GhostState.THINKING || ghostState == GhostState.TAPPING) 2.5 else 1.5
        val bob = (sin(rad * speed) * (h * 0.055f)).toFloat()
        val cy = h * 0.48f + bob
        val r = minOf(w, h) * 0.27f

        val accent = when (ghostState) {
            GhostState.IDLE -> 0xFF38BDF8.toInt()
            GhostState.LISTENING -> 0xFF22D3EE.toInt()
            GhostState.THINKING -> 0xFFA78BFA.toInt()
            GhostState.TAPPING -> 0xFF34D399.toInt()
            GhostState.DRAWING -> 0xFFF472B6.toInt()
            GhostState.TYPING -> 0xFF60A5FA.toInt()
            GhostState.WAITING_PERMISSION -> 0xFFFBBF24.toInt()
            GhostState.PRIVACY_LOCK -> 0xFFFB923C.toInt()
            GhostState.KILLED -> 0xFFF43F5E.toInt()
        }

        canvas.save()
        canvas.scale(pressScale, pressScale, cx, cy)

        val auraR = r * (1.72f + (sin(rad * 2.0) * 0.08f).toFloat())
        auraPaint.shader = RadialGradient(
            cx, cy, auraR,
            intArrayOf(accent and 0x77FFFFFF, accent and 0x22FFFFFF, Color.TRANSPARENT),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, auraR, auraPaint)

        if (ghostState == GhostState.LISTENING) {
            for (i in 0..2) {
                val p = ((phase / 360f) + i * 0.33f) % 1f
                strokePaint.color = accent
                strokePaint.alpha = ((1f - p) * 185).toInt()
                strokePaint.strokeWidth = r * 0.07f
                canvas.drawCircle(cx, cy, r * (1.05f + p * 0.72f), strokePaint)
            }
        } else if (ghostState == GhostState.TAPPING || ghostState == GhostState.KILLED) {
            val p = (phase % 180f) / 180f
            strokePaint.color = accent
            strokePaint.alpha = ((1f - p) * 200).toInt()
            strokePaint.strokeWidth = r * 0.08f
            canvas.drawCircle(cx, cy, r * (1.02f + p * 0.75f), strokePaint)
        }

        propPaint.color = Color.argb(65, 2, 132, 199)
        val shadowScale = 1f - (bob / (h * 0.25f))
        canvas.drawOval(
            cx - r * 0.65f * shadowScale,
            h * 0.84f - r * 0.10f,
            cx + r * 0.65f * shadowScale,
            h * 0.84f + r * 0.10f,
            propPaint
        )

        val squash = 1f + (sin(rad * speed) * 0.035f).toFloat()
        val rx = r * (2f - squash)
        val left = cx - rx
        val right = cx + rx
        val top = cy - r * squash
        val bottom = cy + r * 0.96f * squash

        val w1 = (sin(rad * 3.0) * r * 0.12f).toFloat()
        val w2 = (sin(rad * 3.0 + 1.8) * r * 0.12f).toFloat()

        val path = Path().apply {
            moveTo(left, bottom - r * 0.12f)
            lineTo(left, cy)
            arcTo(RectF(left, top, right, cy + r * squash), 180f, 180f, false)
            lineTo(right, bottom - r * 0.12f)
            quadTo(cx + rx * 0.66f, bottom + w1, cx + rx * 0.34f, bottom - r * 0.18f)
            quadTo(cx, bottom + w2, cx - rx * 0.34f, bottom - r * 0.18f)
            quadTo(cx - rx * 0.66f, bottom + w1, left, bottom - r * 0.12f)
            close()
        }

        val topCol = if (ghostState == GhostState.KILLED) 0xFF334155.toInt() else 0xFFFFFFFF.toInt()
        val botCol = if (ghostState == GhostState.KILLED) 0xFF1E293B.toInt() else 0xFFCBD5E1.toInt()
        bodyPaint.shader = LinearGradient(cx, top, cx, bottom, topCol, botCol, Shader.TileMode.CLAMP)
        canvas.drawPath(path, bodyPaint)

        strokePaint.color = accent
        strokePaint.alpha = if (ghostState == GhostState.KILLED) 200 else 190
        strokePaint.strokeWidth = r * 0.085f
        canvas.drawPath(path, strokePaint)

        shinePaint.color = Color.argb(if (ghostState == GhostState.KILLED) 25 else 150, 255, 255, 255)
        canvas.drawOval(cx - rx * 0.58f, top + r * 0.18f, cx - rx * 0.18f, top + r * 0.52f, shinePaint)

        val exOff = rx * 0.34f
        val ey = cy - r * 0.10f
        val gx = lookX.coerceIn(-1f, 1f) * r * 0.11f
        val gy = lookY.coerceIn(-1f, 1f) * r * 0.09f
        val blink = (phase > 336f && phase < 352f && ghostState == GhostState.IDLE)

        when {
            ghostState == GhostState.PRIVACY_LOCK -> {
                propPaint.color = accent
                canvas.drawRoundRect(cx - rx * 0.72f, ey - r * 0.14f, cx - rx * 0.06f, ey + r * 0.18f, r * 0.16f, r * 0.16f, propPaint)
                canvas.drawRoundRect(cx + rx * 0.06f, ey - r * 0.14f, cx + rx * 0.72f, ey + r * 0.18f, r * 0.16f, r * 0.16f, propPaint)
            }
            ghostState == GhostState.KILLED -> {
                strokePaint.color = accent
                strokePaint.alpha = 255
                strokePaint.strokeWidth = r * 0.10f
                val s = r * 0.14f
                canvas.drawLine(cx - exOff - s, ey - s, cx - exOff + s, ey + s, strokePaint)
                canvas.drawLine(cx - exOff + s, ey - s, cx - exOff - s, ey + s, strokePaint)
                canvas.drawLine(cx + exOff - s, ey - s, cx + exOff + s, ey + s, strokePaint)
                canvas.drawLine(cx + exOff + s, ey - s, cx + exOff - s, ey + s, strokePaint)
            }
            blink -> {
                strokePaint.color = 0xFF0F172A.toInt()
                strokePaint.alpha = 230
                strokePaint.strokeWidth = r * 0.09f
                canvas.drawLine(cx - exOff - r * 0.13f, ey, cx - exOff + r * 0.13f, ey, strokePaint)
                canvas.drawLine(cx + exOff - r * 0.13f, ey, cx + exOff + r * 0.13f, ey, strokePaint)
            }
            else -> {
                eyePaint.color = if (ghostState == GhostState.IDLE) 0xFF0369A1.toInt() else accent
                val ew = r * 0.14f
                val eh = r * 0.21f
                canvas.drawOval(cx - exOff - ew + gx, ey - eh + gy, cx - exOff + ew + gx, ey + eh + gy, eyePaint)
                canvas.drawOval(cx + exOff - ew + gx, ey - eh + gy, cx + exOff + ew + gx, ey + eh + gy, eyePaint)
                shinePaint.color = Color.WHITE
                canvas.drawCircle(cx - exOff - ew * 0.25f + gx, ey - eh * 0.35f + gy, r * 0.055f, shinePaint)
                canvas.drawCircle(cx + exOff - ew * 0.25f + gx, ey - eh * 0.35f + gy, r * 0.055f, shinePaint)
            }
        }

        when (ghostState) {
            GhostState.THINKING -> {
                for (i in 0..2) {
                    val a = rad * 2.2 + i * (Math.PI * 2.0 / 3.0)
                    val px = cx + (cos(a) * rx * 0.92f).toFloat()
                    val py = (top - r * 0.22f) + (sin(a) * r * 0.18f).toFloat()
                    propPaint.color = accent
                    propPaint.alpha = 220
                    canvas.drawCircle(px, py, r * 0.10f, propPaint)
                }
            }
            GhostState.DRAWING -> {
                val swing = (sin(rad * 4.0) * r * 0.24f).toFloat()
                strokePaint.color = 0xFFFDE047.toInt()
                strokePaint.alpha = 255
                strokePaint.strokeWidth = r * 0.13f
                canvas.drawLine(cx + rx * 0.65f, cy + r * 0.2f, cx + rx * 1.28f, cy - r * 0.55f + swing, strokePaint)
                propPaint.color = 0xFFF472B6.toInt()
                canvas.drawCircle(cx + rx * 1.32f, cy - r * 0.60f + swing, r * 0.14f, propPaint)
            }
            GhostState.TYPING -> {
                for (i in -1..1) {
                    val jump = (sin(rad * 6.0 + i * 1.1) * r * 0.12f).toFloat()
                    propPaint.color = accent
                    canvas.drawCircle(cx + i * r * 0.34f, cy + r * 0.42f + jump, r * 0.09f, propPaint)
                }
            }
            GhostState.WAITING_PERMISSION -> {
                propPaint.color = 0xFFF59E0B.toInt()
                canvas.drawCircle(cx + rx * 0.86f, top + r * 0.16f, r * 0.34f, propPaint)
                propPaint.color = 0xFF06090F.toInt()
                propPaint.textSize = r * 0.44f
                propPaint.textAlign = Paint.Align.CENTER
                propPaint.typeface = Typeface.DEFAULT_BOLD
                canvas.drawText("!", cx + rx * 0.86f, top + r * 0.32f, propPaint)
            }
            else -> {}
        }

        canvas.restore()
    }
}
