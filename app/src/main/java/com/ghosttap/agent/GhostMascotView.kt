package com.ghosttap.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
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

    private var phase = 0f
    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 2400L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val propPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }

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
        val bob = (sin(rad * 2.0) * (h * 0.045f)).toFloat()
        val cy = h * 0.50f + bob
        val r = minOf(w, h) * 0.28f

        val accent = when (ghostState) {
            GhostState.IDLE -> Color.parseColor("#38BDF8")
            GhostState.LISTENING -> Color.parseColor("#22D3EE")
            GhostState.THINKING -> Color.parseColor("#A78BFA")
            GhostState.TAPPING -> Color.parseColor("#34D399")
            GhostState.DRAWING -> Color.parseColor("#F472B6")
            GhostState.TYPING -> Color.parseColor("#60A5FA")
            GhostState.WAITING_PERMISSION -> Color.parseColor("#FBBF24")
            GhostState.PRIVACY_LOCK -> Color.parseColor("#FB923C")
            GhostState.KILLED -> Color.parseColor("#F87171")
        }

        glowPaint.color = accent
        glowPaint.alpha = 55
        canvas.drawCircle(cx, cy, r * 1.48f, glowPaint)

        if (ghostState == GhostState.LISTENING) {
            for (i in 0..2) {
                val p = ((phase / 360f) + i * 0.33f) % 1f
                ringPaint.color = accent
                ringPaint.alpha = ((1f - p) * 190).toInt()
                canvas.drawCircle(cx, cy, r * (1.1f + p * 0.75f), ringPaint)
            }
        } else if (ghostState == GhostState.TAPPING || ghostState == GhostState.KILLED) {
            val p = (phase % 180f) / 180f
            ringPaint.color = accent
            ringPaint.alpha = ((1f - p) * 220).toInt()
            canvas.drawCircle(cx, cy, r * (1.05f + p * 0.8f), ringPaint)
        }

        val path = Path()
        val left = cx - r
        val right = cx + r
        val top = cy - r
        val bottom = cy + r * 0.95f
        path.moveTo(left, bottom)
        path.lineTo(left, cy)
        path.arcTo(RectF(left, top, right, cy + r), 180f, 180f, false)
        path.lineTo(right, bottom)
        val wave = (sin(rad * 3.0) * 5f).toFloat()
        path.quadTo(cx + r * 0.55f, bottom - 10f + wave, cx + r * 0.25f, bottom)
        path.quadTo(cx, bottom - 10f - wave, cx - r * 0.25f, bottom)
        path.quadTo(cx - r * 0.55f, bottom - 10f + wave, left, bottom)
        path.close()

        bodyPaint.color = Color.parseColor("#111827")
        canvas.drawPath(path, bodyPaint)
        ringPaint.color = accent
        ringPaint.alpha = 240
        ringPaint.strokeWidth = 4.5f
        canvas.drawPath(path, ringPaint)

        val blink = (phase > 335f && phase < 350f && ghostState == GhostState.IDLE)
        eyePaint.color = accent
        if (ghostState == GhostState.PRIVACY_LOCK) {
            propPaint.color = accent
            canvas.drawRoundRect(cx - r * 0.72f, cy - r * 0.34f, cx - r * 0.06f, cy + r * 0.06f, 12f, 12f, propPaint)
            canvas.drawRoundRect(cx + r * 0.06f, cy - r * 0.34f, cx + r * 0.72f, cy + r * 0.06f, 12f, 12f, propPaint)
        } else if (ghostState == GhostState.KILLED) {
            ringPaint.strokeWidth = 4f
            val ex = r * 0.34f
            val ey = cy - r * 0.14f
            val s = r * 0.14f
            canvas.drawLine(cx - ex - s, ey - s, cx - ex + s, ey + s, ringPaint)
            canvas.drawLine(cx - ex + s, ey - s, cx - ex - s, ey + s, ringPaint)
            canvas.drawLine(cx + ex - s, ey - s, cx + ex + s, ey + s, ringPaint)
            canvas.drawLine(cx + ex + s, ey - s, cx + ex - s, ey + s, ringPaint)
        } else if (blink) {
            ringPaint.strokeWidth = 3.5f
            canvas.drawLine(cx - r * 0.45f, cy - r * 0.12f, cx - r * 0.18f, cy - r * 0.12f, ringPaint)
            canvas.drawLine(cx + r * 0.18f, cy - r * 0.12f, cx + r * 0.45f, cy - r * 0.12f, ringPaint)
        } else {
            val eyeR = r * 0.14f
            canvas.drawCircle(cx - r * 0.32f, cy - r * 0.14f, eyeR, eyePaint)
            canvas.drawCircle(cx + r * 0.32f, cy - r * 0.14f, eyeR, eyePaint)
        }

        when (ghostState) {
            GhostState.THINKING -> {
                propPaint.color = accent
                for (i in 0..2) {
                    val a = rad * 2.0 + i * (Math.PI * 2.0 / 3.0)
                    val px = cx + (cos(a) * r * 0.85f).toFloat()
                    val py = (cy - r * 1.15f) + (sin(a) * r * 0.22f).toFloat()
                    canvas.drawCircle(px, py, 6f, propPaint)
                }
            }
            GhostState.DRAWING -> {
                val swing = (sin(rad * 4.0) * 14f).toFloat()
                propPaint.color = Color.parseColor("#FDE047")
                propPaint.strokeWidth = 6f
                propPaint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(cx + r * 0.65f, cy + r * 0.25f, cx + r * 1.32f, cy - r * 0.45f + swing, propPaint)
                propPaint.color = Color.parseColor("#F472B6")
                canvas.drawCircle(cx + r * 1.36f, cy - r * 0.50f + swing, 8f, propPaint)
            }
            GhostState.TYPING -> {
                propPaint.color = Color.parseColor("#93C5FD")
                for (i in -1..1) {
                    val jump = (sin(rad * 6.0 + i) * 5f).toFloat()
                    canvas.drawRoundRect(
                        cx + i * 16f - 6f, cy + r * 0.38f + jump,
                        cx + i * 16f + 6f, cy + r * 0.52f + jump,
                        4f, 4f, propPaint
                    )
                }
            }
            GhostState.WAITING_PERMISSION -> {
                propPaint.color = Color.parseColor("#FBBF24")
                canvas.drawCircle(cx + r * 0.85f, cy - r * 0.65f, r * 0.36f, propPaint)
                propPaint.color = Color.parseColor("#111827")
                propPaint.textSize = r * 0.48f
                propPaint.textAlign = Paint.Align.CENTER
                propPaint.typeface = Typeface.DEFAULT_BOLD
                canvas.drawText("?", cx + r * 0.85f, cy - r * 0.48f, propPaint)
            }
            else -> {}
        }
    }
}
