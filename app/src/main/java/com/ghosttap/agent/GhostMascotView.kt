package com.ghosttap.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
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
        duration = 2800L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.MITER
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
        val speed = if (ghostState == GhostState.THINKING || ghostState == GhostState.TAPPING) 2.4 else 1.2
        val hover = (sin(rad * speed) * (h * 0.032f)).toFloat()
        val cy = h * 0.50f + hover
        val r = minOf(w, h) * 0.34f

        val visorColor = when (ghostState) {
            GhostState.IDLE -> 0xFFFAFAFA.toInt()
            GhostState.LISTENING -> 0xFF34D399.toInt()
            GhostState.THINKING -> 0xFF38BDF8.toInt()
            GhostState.TAPPING -> 0xFFFFFFFF.toInt()
            GhostState.DRAWING -> 0xFFFDE047.toInt()
            GhostState.TYPING -> 0xFF60A5FA.toInt()
            GhostState.WAITING_PERMISSION -> 0xFFEAB308.toInt()
            GhostState.PRIVACY_LOCK -> 0xFFF87171.toInt()
            GhostState.KILLED -> 0xFF71717A.toInt()
        }

        canvas.save()
        canvas.scale(pressScale, pressScale, cx, cy)

        // Subtle Stealth Ambient Halo
        val auraR = r * (1.42f + (sin(rad * 2.0) * 0.05f).toFloat())
        auraPaint.shader = RadialGradient(
            cx, cy, auraR,
            intArrayOf(visorColor and 0x36FFFFFF, Color.TRANSPARENT),
            floatArrayOf(0.35f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, auraR, auraPaint)

        // Tactical Sonar / Strike Rings
        if (ghostState == GhostState.LISTENING) {
            for (i in 0..1) {
                val p = ((phase / 360f) + i * 0.5f) % 1f
                strokePaint.color = visorColor
                strokePaint.alpha = ((1f - p) * 190).toInt()
                strokePaint.strokeWidth = r * 0.06f
                canvas.drawCircle(cx, cy, r * (1.02f + p * 0.55f), strokePaint)
            }
        } else if (ghostState == GhostState.TAPPING || ghostState == GhostState.THINKING) {
            val p = (phase % 180f) / 180f
            strokePaint.color = visorColor
            strokePaint.alpha = ((1f - p) * 165).toInt()
            strokePaint.strokeWidth = r * 0.055f
            canvas.drawCircle(cx, cy, r * (1.00f + p * 0.45f), strokePaint)
        }

        // Matte Obsidian Medallion Backing (crisp on any wallpaper!)
        fillPaint.shader = LinearGradient(
            cx, cy - r, cx, cy + r,
            0xF0141418.toInt(), 0xF5070709.toInt(),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r * 1.02f, fillPaint)
        strokePaint.color = if (ghostState == GhostState.IDLE) 0xFF34343E.toInt() else (visorColor and 0x99FFFFFF.toInt())
        strokePaint.alpha = 235
        strokePaint.strokeWidth = r * 0.065f
        canvas.drawCircle(cx, cy, r * 1.02f, strokePaint)

        // Faceted Stealth Titanium Hood — Left Plate
        val leftHood = Path().apply {
            moveTo(cx, cy - r * 0.78f)
            lineTo(cx - r * 0.50f, cy - r * 0.44f)
            lineTo(cx - r * 0.72f, cy + r * 0.24f)
            lineTo(cx - r * 0.36f, cy + r * 0.62f)
            lineTo(cx, cy + r * 0.84f)
            close()
        }
        fillPaint.shader = LinearGradient(
            cx - r * 0.7f, cy - r * 0.7f, cx, cy + r * 0.7f,
            0xFF52525B.toInt(), 0xFF1F1F24.toInt(),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(leftHood, fillPaint)

        // Faceted Stealth Titanium Hood — Right Plate
        val rightHood = Path().apply {
            moveTo(cx, cy - r * 0.78f)
            lineTo(cx + r * 0.50f, cy - r * 0.44f)
            lineTo(cx + r * 0.72f, cy + r * 0.24f)
            lineTo(cx + r * 0.36f, cy + r * 0.62f)
            lineTo(cx, cy + r * 0.84f)
            close()
        }
        fillPaint.shader = LinearGradient(
            cx, cy - r * 0.7f, cx + r * 0.7f, cy + r * 0.7f,
            0xFF34343B.toInt(), 0xFF141418.toInt(),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(rightHood, fillPaint)

        // Inner Obsidian Void Face Cavity
        val faceVoid = Path().apply {
            moveTo(cx, cy - r * 0.46f)
            lineTo(cx - r * 0.38f, cy - r * 0.20f)
            lineTo(cx - r * 0.50f, cy + r * 0.22f)
            lineTo(cx - r * 0.20f, cy + r * 0.54f)
            lineTo(cx, cy + r * 0.66f)
            lineTo(cx + r * 0.20f, cy + r * 0.54f)
            lineTo(cx + r * 0.50f, cy + r * 0.22f)
            lineTo(cx + r * 0.38f, cy - r * 0.20f)
            close()
        }
        fillPaint.shader = null
        fillPaint.color = 0xFF050507.toInt()
        canvas.drawPath(faceVoid, fillPaint)

        // Razor-Sharp Metallic Hood Edge Highlights
        strokePaint.color = 0xFFA1A1AA.toInt()
        strokePaint.alpha = 185
        strokePaint.strokeWidth = r * 0.045f
        val hoodOutline = Path().apply {
            moveTo(cx, cy - r * 0.78f)
            lineTo(cx - r * 0.50f, cy - r * 0.44f)
            lineTo(cx - r * 0.72f, cy + r * 0.24f)
            lineTo(cx - r * 0.36f, cy + r * 0.62f)
            lineTo(cx, cy + r * 0.84f)
            lineTo(cx + r * 0.36f, cy + r * 0.62f)
            lineTo(cx + r * 0.72f, cy + r * 0.24f)
            lineTo(cx + r * 0.50f, cy - r * 0.44f)
            close()
        }
        canvas.drawPath(hoodOutline, strokePaint)

        // Fierce Narrow Slanted Glowing Visor Eyes
        val gx = lookX.coerceIn(-1f, 1f) * r * 0.08f
        val gy = lookY.coerceIn(-1f, 1f) * r * 0.06f
        val blink = (phase > 344f && phase < 354f && ghostState == GhostState.IDLE)

        if (ghostState == GhostState.KILLED) {
            strokePaint.color = 0xFFF87171.toInt()
            strokePaint.alpha = 240
            strokePaint.strokeWidth = r * 0.08f
            val s = r * 0.11f
            canvas.drawLine(cx - r * 0.22f - s, cy - s, cx - r * 0.22f + s, cy + s, strokePaint)
            canvas.drawLine(cx - r * 0.22f + s, cy - s, cx - r * 0.22f - s, cy + s, strokePaint)
            canvas.drawLine(cx + r * 0.22f - s, cy - s, cx + r * 0.22f + s, cy + s, strokePaint)
            canvas.drawLine(cx + r * 0.22f + s, cy - s, cx + r * 0.22f - s, cy + s, strokePaint)
        } else if (!blink) {
            val pulseAlpha = if (ghostState == GhostState.THINKING) {
                (175 + (sin(rad * 4.0) * 80).toInt()).coerceIn(110, 255)
            } else 255

            // Eye glow halo
            eyePaint.color = visorColor
            eyePaint.alpha = (pulseAlpha * 0.32f).toInt()
            canvas.drawCircle(cx - r * 0.22f + gx, cy + r * 0.02f + gy, r * 0.19f, eyePaint)
            canvas.drawCircle(cx + r * 0.22f + gx, cy + r * 0.02f + gy, r * 0.19f, eyePaint)

            // Razor-sharp slanted eye polygons
            val leftEye = Path().apply {
                moveTo(cx - r * 0.37f + gx, cy - r * 0.08f + gy)
                lineTo(cx - r * 0.08f + gx, cy + r * 0.04f + gy)
                lineTo(cx - r * 0.16f + gx, cy + r * 0.11f + gy)
                lineTo(cx - r * 0.33f + gx, cy + r * 0.05f + gy)
                close()
            }
            val rightEye = Path().apply {
                moveTo(cx + r * 0.37f + gx, cy - r * 0.08f + gy)
                lineTo(cx + r * 0.08f + gx, cy + r * 0.04f + gy)
                lineTo(cx + r * 0.16f + gx, cy + r * 0.11f + gy)
                lineTo(cx + r * 0.33f + gx, cy + r * 0.05f + gy)
                close()
            }
            eyePaint.color = visorColor
            eyePaint.alpha = pulseAlpha
            canvas.drawPath(leftEye, eyePaint)
            canvas.drawPath(rightEye, eyePaint)
        }

        // Precision State Indicators
        when (ghostState) {
            GhostState.THINKING -> {
                for (i in 0..2) {
                    val a = rad * 2.5 + i * (Math.PI * 2.0 / 3.0)
                    val px = cx + (cos(a) * r * 1.15f).toFloat()
                    val py = cy + (sin(a) * r * 1.15f).toFloat()
                    propPaint.color = visorColor
                    propPaint.alpha = 220
                    canvas.drawCircle(px, py, r * 0.075f, propPaint)
                }
            }
            GhostState.WAITING_PERMISSION -> {
                propPaint.color = 0xFFEAB308.toInt()
                canvas.drawCircle(cx + r * 0.72f, cy - r * 0.68f, r * 0.28f, propPaint)
                propPaint.color = 0xFF09090B.toInt()
                propPaint.textSize = r * 0.38f
                propPaint.textAlign = Paint.Align.CENTER
                propPaint.typeface = Typeface.DEFAULT_BOLD
                canvas.drawText("!", cx + r * 0.72f, cy - r * 0.54f, propPaint)
            }
            else -> {}
        }

        canvas.restore()
    }
}
