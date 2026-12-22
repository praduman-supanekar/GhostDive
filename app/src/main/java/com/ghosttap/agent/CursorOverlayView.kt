package com.ghosttap.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

enum class CursorStyle(val label: String) {
    GHOST_ARROW("Phantom + Arrow"),
    CLASSIC_ARROW("Stealth Arrow");

    companion object {
        fun fromName(name: String?): CursorStyle = entries.firstOrNull { it.name == name } ?: GHOST_ARROW
    }
}

enum class CursorSpeed(val label: String, val glideMs: Long, val postStepDelayMs: Long) {
    DELIBERATE("Slow", 480L, 1250L),
    BALANCED("Balanced", 290L, 950L),
    TURBO("Turbo", 150L, 680L);

    companion object {
        fun fromName(name: String?): CursorSpeed = entries.firstOrNull { it.name == name } ?: BALANCED
    }
}

class CursorOverlayView(context: Context) : View(context) {

    var cursorStyle: CursorStyle = CursorStyle.GHOST_ARROW
    var cursorSpeed: CursorSpeed = CursorSpeed.BALANCED

    private var cursorX = -250f
    private var cursorY = -250f
    private var clickScale = 1f
    private var rippleProgress = 1f
    private var isTypingGlow = false
    private var targetBox: RectF? = null

    private val trail = mutableListOf<PointF>()
    private val swipeTrail = mutableListOf<PointF>()
    private var swipeAngle = 0f

    // Teach / Point Mode (on-screen guidance)
    private var teachX = -1f
    private var teachY = -1f
    private var teachLabel = ""
    private var teachPulse = 0f
    private var teachAnim: ValueAnimator? = null

    private var glideAnim: ValueAnimator? = null
    private var rippleAnim: ValueAnimator? = null

    private val arrowPath = Path()
    private val leftWingPath = Path()
    private val miniPath = Path()

    // Badass Matte Obsidian-Black + Titanium Rim Paints
    private val arrowShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x88000000.toInt()
        style = Paint.Style.FILL
    }
    private val arrowOuterGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x38FFFFFF
        style = Paint.Style.STROKE
        strokeWidth = 6.5f
        strokeJoin = Paint.Join.MITER
    }
    private val arrowDarkFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF09090B.toInt()
        style = Paint.Style.FILL
    }
    private val arrowFacetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF27272A.toInt()
        style = Paint.Style.FILL
    }
    private val arrowRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFAFAFA.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2.6f
        strokeJoin = Paint.Join.MITER
    }
    private val arrowSpinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF71717A.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.4f
        strokeCap = Paint.Cap.ROUND
    }

    private val miniHoodPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF18181B.toInt()
        style = Paint.Style.FILL
    }
    private val miniVoidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF050507.toInt()
        style = Paint.Style.FILL
    }
    private val miniRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFA1A1AA.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.6f
        strokeJoin = Paint.Join.MITER
    }
    private val miniEyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFAFAFA.toInt()
        style = Paint.Style.FILL
    }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFAFAFA.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 4.0f
    }
    private val targetBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE4E4E7.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 3.0f
    }
    private val targetFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x1AFFFFFF
        style = Paint.Style.FILL
    }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x88E4E4E7.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
        strokeCap = Paint.Cap.ROUND
    }
    private val swipePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE4E4E7.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 7.5f
        strokeCap = Paint.Cap.ROUND
    }
    private val teachRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFEAB308.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val teachBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xF509090B.toInt()
        style = Paint.Style.FILL
    }
    private val teachTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFAFAFA.toInt()
        textSize = 32f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    fun animateTap(x: Float, y: Float, box: RectF? = null) {
        clearTeach()
        isTypingGlow = false
        swipeTrail.clear()
        targetBox = box ?: RectF(x - 56f, y - 36f, x + 56f, y + 36f)
        glideTo(x, y) {
            triggerClickRipple()
        }
    }

    fun animateType(x: Float, y: Float) {
        clearTeach()
        swipeTrail.clear()
        isTypingGlow = true
        targetBox = RectF(x - 120f, y - 38f, x + 120f, y + 38f)
        glideTo(x, y) {
            triggerClickRipple()
        }
    }

    fun animateSwipe(x1: Float, y1: Float, x2: Float, y2: Float) {
        clearTeach()
        isTypingGlow = false
        targetBox = null
        swipeTrail.clear()
        swipeAngle = atan2((y2 - y1).toDouble(), (x2 - x1).toDouble()).toFloat()

        glideTo(x1, y1, durationOverride = (cursorSpeed.glideMs * 0.65f).toLong()) {
            glideAnim?.cancel()
            glideAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = (cursorSpeed.glideMs * 1.15f).toLong().coerceAtLeast(220L)
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    val t = anim.animatedValue as Float
                    cursorX = x1 + (x2 - x1) * t
                    cursorY = y1 + (y2 - y1) * t
                    swipeTrail.add(PointF(cursorX, cursorY))
                    if (swipeTrail.size > 26) swipeTrail.removeAt(0)
                    invalidate()
                }
                start()
            }
            postDelayed({
                swipeTrail.clear()
                invalidate()
            }, 900L)
        }
    }

    fun showTeachAnnotation(x: Float, y: Float, label: String) {
        isTypingGlow = false
        targetBox = null
        swipeTrail.clear()
        teachX = x
        teachY = y
        teachLabel = label.take(48)
        glideTo(x + 22f, y + 22f) {}
        teachAnim?.cancel()
        teachAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 950L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener {
                teachPulse = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        postDelayed({ clearTeach() }, 5200L)
    }

    fun runDemoShowcase(screenW: Int, screenH: Int) {
        val cx = screenW * 0.5f
        val cy = screenH * 0.42f
        animateTap(cx - 120f, cy - 80f)
        postDelayed({ animateTap(cx + 130f, cy + 40f) }, 850L)
        postDelayed({ animateSwipe(cx, cy + 260f, cx, cy - 180f) }, 1700L)
        postDelayed({ showTeachAnnotation(cx, cy, "Teach Mode: Tap here!") }, 2700L)
        postDelayed({ hideCursor() }, 4800L)
    }

    private fun glideTo(tx: Float, ty: Float, durationOverride: Long? = null, onArrive: () -> Unit) {
        val sx = if (cursorX < 0f) (width * 0.5f).coerceAtLeast(240f) else cursorX
        val sy = if (cursorY < 0f) (height * 0.5f).coerceAtLeast(420f) else cursorY
        val ctrlX = (sx + tx) * 0.5f + (ty - sy) * 0.14f
        val ctrlY = (sy + ty) * 0.5f - (tx - sx) * 0.14f
        glideAnim?.cancel()
        trail.clear()
        var fired = false
        glideAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationOverride ?: cursorSpeed.glideMs
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                val inv = 1f - t
                cursorX = inv * inv * sx + 2f * inv * t * ctrlX + t * t * tx
                cursorY = inv * inv * sy + 2f * inv * t * ctrlY + t * t * ty
                trail.add(PointF(cursorX, cursorY))
                if (trail.size > 14) trail.removeAt(0)
                if (t >= 0.98f && !fired) {
                    fired = true
                    onArrive()
                }
                invalidate()
            }
            start()
        }
    }

    private fun triggerClickRipple() {
        rippleAnim?.cancel()
        rippleAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 440L
            addUpdateListener { anim ->
                rippleProgress = anim.animatedValue as Float
                clickScale = if (rippleProgress < 0.35f) {
                    1f - (rippleProgress / 0.35f) * 0.18f
                } else {
                    0.82f + ((rippleProgress - 0.35f) / 0.65f) * 0.18f
                }
                invalidate()
            }
            start()
        }
        postDelayed({
            trail.clear()
            targetBox = null
            invalidate()
        }, 680L)
    }

    private fun clearTeach() {
        teachAnim?.cancel()
        teachAnim = null
        teachX = -1f
        teachY = -1f
        teachLabel = ""
        invalidate()
    }

    fun hideCursor() {
        glideAnim?.cancel()
        rippleAnim?.cancel()
        clearTeach()
        cursorX = -250f
        cursorY = -250f
        trail.clear()
        swipeTrail.clear()
        targetBox = null
        isTypingGlow = false
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        // 1. Monochrome Precision Target Highlight Box
        targetBox?.let { box ->
            val alpha = ((1f - rippleProgress * 0.6f) * 210).toInt().coerceIn(45, 210)
            targetBoxPaint.color = if (isTypingGlow) 0xFF60A5FA.toInt() else 0xFFE4E4E7.toInt()
            targetBoxPaint.alpha = alpha
            canvas.drawRoundRect(box, 16f, 16f, targetFillPaint)
            canvas.drawRoundRect(box, 16f, 16f, targetBoxPaint)
        }

        // 2. Sleek Silver Glide Trail
        if (trail.size >= 2) {
            val p = Path()
            p.moveTo(trail[0].x, trail[0].y)
            for (i in 1 until trail.size) p.lineTo(trail[i].x, trail[i].y)
            trailPaint.alpha = 95
            canvas.drawPath(p, trailPaint)
        }

        // 3. Tactical Swipe Vector Trail + Sharp Chevron
        if (swipeTrail.size >= 2) {
            val sp = Path()
            sp.moveTo(swipeTrail[0].x, swipeTrail[0].y)
            for (i in 1 until swipeTrail.size) sp.lineTo(swipeTrail[i].x, swipeTrail[i].y)
            canvas.drawPath(sp, swipePaint)
            val end = swipeTrail.last()
            val len = 26f
            val a1 = swipeAngle + 2.55f
            val a2 = swipeAngle - 2.55f
            canvas.drawLine(end.x, end.y, end.x + cos(a1) * len, end.y + sin(a1) * len, swipePaint)
            canvas.drawLine(end.x, end.y, end.x + cos(a2) * len, end.y + sin(a2) * len, swipePaint)
        }

        // 4. Teach Mode Ring + Matte Obsidian Pill
        if (teachX >= 0f && teachY >= 0f) {
            val radius = 44f + teachPulse * 14f
            teachRingPaint.alpha = (230 - teachPulse * 70).toInt()
            canvas.drawCircle(teachX, teachY, radius, teachRingPaint)
            if (teachLabel.isNotBlank()) {
                val tw = teachTextPaint.measureText(teachLabel)
                val bx = (teachX - tw * 0.5f).coerceIn(28f, (width - tw - 56f).coerceAtLeast(28f))
                val by = (teachY - radius - 26f).coerceAtLeast(90f)
                val pill = RectF(bx - 18f, by - 40f, bx + tw + 18f, by + 14f)
                canvas.drawRoundRect(pill, 18f, 18f, teachBgPaint)
                canvas.drawRoundRect(pill, 18f, 18f, teachRingPaint)
                canvas.drawText(teachLabel, bx, by - 4f, teachTextPaint)
            }
        }

        // 5. Concentric Strike Ripple + Badass Matte-Black Stealth Arrow + Mini Stealth Phantom Crest
        if (cursorX >= 0f && cursorY >= 0f) {
            if (rippleProgress < 0.99f) {
                ringPaint.alpha = ((1f - rippleProgress) * 230).toInt()
                canvas.drawCircle(cursorX, cursorY, 16f + rippleProgress * 54f, ringPaint)
                ringPaint.alpha = ((1f - rippleProgress) * 110).toInt()
                canvas.drawCircle(cursorX, cursorY, 8f + rippleProgress * 32f, ringPaint)
            }

            canvas.save()
            canvas.translate(cursorX, cursorY)
            canvas.scale(clickScale, clickScale)

            // Razor-Sharp Swept Stealth-Fighter Tactical Arrow (exact tip at 0,0)
            arrowPath.reset()
            arrowPath.moveTo(0f, 0f)
            arrowPath.lineTo(3f, 56f)
            arrowPath.lineTo(17f, 41f)
            arrowPath.lineTo(29f, 64f)
            arrowPath.lineTo(37f, 60f)
            arrowPath.lineTo(25f, 37f)
            arrowPath.lineTo(44f, 34f)
            arrowPath.close()

            // Left titanium faceted bevel for 3D machined-metal depth
            leftWingPath.reset()
            leftWingPath.moveTo(0f, 0f)
            leftWingPath.lineTo(3f, 56f)
            leftWingPath.lineTo(17f, 41f)
            leftWingPath.lineTo(19f, 34f)
            leftWingPath.close()

            // Grounded shadow
            canvas.save()
            canvas.translate(4f, 6f)
            canvas.drawPath(arrowPath, arrowShadowPaint)
            canvas.restore()

            // Subtle white edge halo (visible on pitch black) + Matte Obsidian body + Facet + Crisp White Rim
            canvas.drawPath(arrowPath, arrowOuterGlowPaint)
            canvas.drawPath(arrowPath, arrowDarkFillPaint)
            canvas.drawPath(leftWingPath, arrowFacetPaint)
            canvas.drawLine(2f, 4f, 19f, 35f, arrowSpinePaint)
            canvas.drawPath(arrowPath, arrowRimPaint)

            // Mini Stealth Phantom Crest beside the arrow tail
            if (cursorStyle == CursorStyle.GHOST_ARROW) {
                drawMiniPhantom(canvas, 44f, 52f)
            }

            canvas.restore()
        }
    }

    private fun drawMiniPhantom(canvas: Canvas, ox: Float, oy: Float) {
        canvas.save()
        canvas.translate(ox, oy)

        // Sharp Angular Mini Stealth Hood
        miniPath.reset()
        miniPath.moveTo(0f, -15f)
        miniPath.lineTo(-11f, -7f)
        miniPath.lineTo(-14f, 6f)
        miniPath.lineTo(-7f, 13f)
        miniPath.lineTo(0f, 16f)
        miniPath.lineTo(7f, 13f)
        miniPath.lineTo(14f, 6f)
        miniPath.lineTo(11f, -7f)
        miniPath.close()
        canvas.drawPath(miniPath, miniHoodPaint)
        canvas.drawPath(miniPath, miniRimPaint)

        // Inner Obsidian Face Void
        miniPath.reset()
        miniPath.moveTo(0f, -8f)
        miniPath.lineTo(-7f, -2f)
        miniPath.lineTo(-8f, 5f)
        miniPath.lineTo(0f, 11f)
        miniPath.lineTo(8f, 5f)
        miniPath.lineTo(7f, -2f)
        miniPath.close()
        canvas.drawPath(miniPath, miniVoidPaint)

        // Fierce Narrow Slanted Glowing White Eyes
        miniPath.reset()
        miniPath.moveTo(-6.5f, -0.5f)
        miniPath.lineTo(-1.5f, 1.5f)
        miniPath.lineTo(-3.0f, 3.2f)
        miniPath.lineTo(-6.0f, 1.8f)
        miniPath.close()
        canvas.drawPath(miniPath, miniEyePaint)

        miniPath.reset()
        miniPath.moveTo(6.5f, -0.5f)
        miniPath.lineTo(1.5f, 1.5f)
        miniPath.lineTo(3.0f, 3.2f)
        miniPath.lineTo(6.0f, 1.8f)
        miniPath.close()
        canvas.drawPath(miniPath, miniEyePaint)

        canvas.restore()
    }
}
